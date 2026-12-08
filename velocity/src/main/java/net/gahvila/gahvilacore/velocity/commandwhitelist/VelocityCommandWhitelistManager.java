package net.gahvila.gahvilacore.velocity.commandwhitelist;

import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.event.player.TabCompleteEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistEngine;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistGroup;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;

/**
 * Proxy-side command whitelist & subcommand blacklist enforcer for Velocity-registered commands.
 * Backend server commands are filtered independently on Paper by {@code PaperCommandWhitelistManager}.
 */
public class VelocityCommandWhitelistManager {

    private final ProxyServer server;
    private final CommandWhitelistEngine engine;

    public VelocityCommandWhitelistManager(ProxyServer server, Path dataDirectory, Logger logger) {
        this.server = server;
        this.engine = new CommandWhitelistEngine(dataDirectory, logger);
    }

    public CommandWhitelistEngine getEngine() {
        return engine;
    }

    public void reload() {
        engine.reload();
    }

    @Subscribe(order = PostOrder.LATE)
    public void onAvailableCommands(PlayerAvailableCommandsEvent event) {
        Player player = event.getPlayer();
        if (!engine.isEnabled() || engine.isBypass(player::hasPermission)) {
            return;
        }

        RootCommandNode<?> rootNode = event.getRootNode();
        rootNode.getChildren().removeIf(child -> {
            String name = child.getName();
            return server.getCommandManager().hasCommand(name)
                    && !engine.isCommandAllowed(player::hasPermission, name);
        });

        Set<String> bannedSubs = engine.getAllEffectiveBannedSubcommands(player::hasPermission);
        if (bannedSubs.isEmpty()) {
            return;
        }

        Set<CommandNode<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (CommandNode<?> child : new ArrayList<>(rootNode.getChildren())) {
            String name = child.getName();
            if (server.getCommandManager().hasCommand(name)) {
                pruneSubcommands(child, name.toLowerCase(Locale.ROOT), bannedSubs, visited);
            }
        }
    }

    @Subscribe(order = PostOrder.EARLY)
    public void onCommandExecute(CommandExecuteEvent event) {
        if (!engine.isEnabled() || !(event.getCommandSource() instanceof Player player) || !event.getResult().isAllowed()) {
            return;
        }

        String rawCommand = event.getCommand();
        CommandWhitelistEngine.ParsedCommand parsed = CommandWhitelistEngine.parseCommand(rawCommand);
        if (parsed.root().isEmpty() || !server.getCommandManager().hasCommand(parsed.root())) {
            return;
        }

        CommandWhitelistEngine.CheckResult check = engine.checkExecution(player::hasPermission, rawCommand);
        if (!check.isAllowed()) {
            event.setResult(CommandExecuteEvent.CommandResult.denied());
            player.sendMessage(engine.toComponent(check.rawMessage()));
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void onTabComplete(TabCompleteEvent event) {
        Player player = event.getPlayer();
        if (!engine.isEnabled() || engine.isBypass(player::hasPermission)) {
            return;
        }

        String stripped = event.getPartialMessage();
        if (stripped == null) {
            return;
        }
        while (stripped.startsWith("/")) {
            stripped = stripped.substring(1);
        }
        stripped = stripped.replaceFirst("^\\s+", "");

        if (!stripped.contains(" ")) {
            event.getSuggestions().removeIf(sug -> {
                String norm = CommandWhitelistGroup.normalizeCommand(sug);
                return server.getCommandManager().hasCommand(norm)
                        && !engine.isCommandAllowed(player::hasPermission, norm);
            });
            return;
        }

        String root = CommandWhitelistEngine.parseCommand(stripped).root();
        if (root.isEmpty() || !server.getCommandManager().hasCommand(root)) {
            return;
        }

        if (!engine.isCommandAllowed(player::hasPermission, root)) {
            event.getSuggestions().clear();
            return;
        }

        final String bufferForCheck = stripped;
        event.getSuggestions().removeIf(sug -> engine.isTabCandidateBlocked(player::hasPermission, bufferForCheck, sug));
    }

    public static void pruneSubcommands(
            CommandNode<?> node,
            String currentPath,
            Set<String> bannedSubcommands,
            Set<CommandNode<?>> visited
    ) {
        if (node == null || bannedSubcommands == null || bannedSubcommands.isEmpty() || !visited.add(node)) {
            return;
        }

        String relevantPrefix = currentPath + " ";
        boolean hasChildBans = false;
        for (String sub : bannedSubcommands) {
            if (sub.startsWith(relevantPrefix)) {
                hasChildBans = true;
                break;
            }
        }
        if (!hasChildBans) {
            return;
        }

        node.getChildren().removeIf(child -> {
            if (!(child instanceof LiteralCommandNode<?>)) {
                return false;
            }
            String childPath = relevantPrefix + child.getName().toLowerCase(Locale.ROOT);
            for (String sub : bannedSubcommands) {
                if (CommandWhitelistGroup.matches(childPath, sub)) {
                    return true;
                }
            }
            return false;
        });

        for (CommandNode<?> child : new ArrayList<>(node.getChildren())) {
            String nextPath = relevantPrefix + child.getName().toLowerCase(Locale.ROOT);
            pruneSubcommands(child, nextPath, bannedSubcommands, visited);
        }
    }
}
