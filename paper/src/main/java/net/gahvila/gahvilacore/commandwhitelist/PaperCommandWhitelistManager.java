package net.gahvila.gahvilacore.commandwhitelist;

import com.destroystokyo.paper.event.brigadier.AsyncPlayerSendCommandsEvent;
import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistEngine;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistGroup;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.server.TabCompleteEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Paper-side command whitelist and subcommand blacklist enforcer.
 * Filters Brigadier command trees, blocks execution with custom MiniMessage errors,
 * and scrubs disallowed tab-completions.
 */
public class PaperCommandWhitelistManager implements Listener {

    private final GahvilaCore plugin;
    private final CommandWhitelistEngine engine;
    private EventSubscription<UserDataRecalculateEvent> luckPermsSubscription;

    public PaperCommandWhitelistManager(GahvilaCore plugin) {
        this.plugin = plugin;
        this.engine = new CommandWhitelistEngine(
                plugin.getDataFolder().toPath(),
                plugin.getSLF4JLogger()
        );
    }

    public CommandWhitelistEngine getEngine() {
        return engine;
    }

    public void init() {
        try {
            if (Bukkit.getPluginManager().isPluginEnabled("LuckPerms")) {
                LuckPerms api = LuckPermsProvider.get();
                this.luckPermsSubscription = api.getEventBus().subscribe(
                        plugin,
                        UserDataRecalculateEvent.class,
                        event -> {
                            UUID uuid = event.getUser().getUniqueId();
                            Bukkit.getScheduler().runTask(plugin, () -> {
                                Player online = Bukkit.getPlayer(uuid);
                                if (online != null && online.isOnline()) {
                                    online.updateCommands();
                                }
                            });
                        }
                );
            }
        } catch (Throwable ignored) {
        }
    }

    public void shutdown() {
        if (luckPermsSubscription != null) {
            try {
                luckPermsSubscription.close();
            } catch (Exception ignored) {
            }
            luckPermsSubscription = null;
        }
    }

    public void reload() {
        engine.reload();
        refreshOnlinePlayers();
    }

    public void refreshOnlinePlayers() {
        Runnable task = () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                player.updateCommands();
            }
        };
        if (Bukkit.isPrimaryThread()) {
            task.run();
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerCommandSend(PlayerCommandSendEvent event) {
        if (!engine.isEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        Predicate<String> permCheck = perm -> hasPermission(player, perm);
        if (engine.isBypass(permCheck)) {
            return;
        }
        event.getCommands().removeIf(cmd -> !engine.isCommandAllowed(permCheck, cmd));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncPlayerSendCommands(AsyncPlayerSendCommandsEvent<?> event) {
        if (!engine.isEnabled()) {
            return;
        }
        if (event.hasFiredAsync() && !event.isAsynchronous()) {
            return;
        }

        Player player = event.getPlayer();
        Predicate<String> permCheck = perm -> hasPermission(player, perm);
        if (engine.isBypass(permCheck)) {
            return;
        }

        RootCommandNode<?> root = event.getCommandNode();
        root.getChildren().removeIf(child -> !engine.isCommandAllowed(permCheck, child.getName()));

        Set<String> bannedSubs = engine.getAllEffectiveBannedSubcommands(permCheck);
        if (bannedSubs.isEmpty()) {
            return;
        }

        Set<CommandNode<?>> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (CommandNode<?> child : new ArrayList<>(root.getChildren())) {
            if (child instanceof LiteralCommandNode<?>) {
                pruneSubcommands(child, child.getName().toLowerCase(Locale.ROOT), bannedSubs, visited);
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (!engine.isEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        Predicate<String> permCheck = perm -> hasPermission(player, perm);
        CommandWhitelistEngine.CheckResult check = engine.checkExecution(permCheck, event.getMessage());
        if (!check.isAllowed()) {
            event.setCancelled(true);
            player.sendMessage(engine.toComponent(check.rawMessage()));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAsyncTabComplete(AsyncTabCompleteEvent event) {
        if (!engine.isEnabled() || !event.isCommand() || !(event.getSender() instanceof Player player)) {
            return;
        }
        Predicate<String> permCheck = perm -> hasPermission(player, perm);
        if (engine.isBypass(permCheck)) {
            return;
        }

        String buffer = event.getBuffer();
        if (isDisallowedRootWithArgs(permCheck, buffer)) {
            event.setCancelled(true);
            return;
        }

        List<AsyncTabCompleteEvent.Completion> current = event.completions();
        if (current.isEmpty()) {
            return;
        }
        List<AsyncTabCompleteEvent.Completion> filtered = new ArrayList<>(current.size());
        for (AsyncTabCompleteEvent.Completion comp : current) {
            if (!engine.isTabCandidateBlocked(permCheck, buffer, comp.suggestion())) {
                filtered.add(comp);
            }
        }
        if (filtered.size() != current.size()) {
            event.completions(filtered);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTabComplete(TabCompleteEvent event) {
        if (!engine.isEnabled() || !event.isCommand() || !(event.getSender() instanceof Player player)) {
            return;
        }
        Predicate<String> permCheck = perm -> hasPermission(player, perm);
        if (engine.isBypass(permCheck)) {
            return;
        }

        String buffer = event.getBuffer();
        if (isDisallowedRootWithArgs(permCheck, buffer)) {
            event.setCancelled(true);
            return;
        }

        List<String> current = event.getCompletions();
        if (current.isEmpty()) {
            return;
        }
        List<String> filtered = new ArrayList<>(current.size());
        for (String comp : current) {
            if (!engine.isTabCandidateBlocked(permCheck, buffer, comp)) {
                filtered.add(comp);
            }
        }
        if (filtered.size() != current.size()) {
            event.setCompletions(filtered);
        }
    }

    private boolean isDisallowedRootWithArgs(Predicate<String> permCheck, String buffer) {
        if (buffer == null) {
            return false;
        }
        String stripped = buffer;
        while (stripped.startsWith("/")) {
            stripped = stripped.substring(1);
        }
        stripped = stripped.replaceFirst("^\\s+", "");
        if (!stripped.contains(" ")) {
            return false;
        }
        String root = CommandWhitelistEngine.parseCommand(stripped).root();
        return !root.isEmpty() && !engine.isCommandAllowed(permCheck, root);
    }

    private boolean hasPermission(Player player, String permission) {
        if (CommandWhitelistEngine.PERM_BYPASS.equals(permission)) {
            if (player.isPermissionSet(permission)) {
                return player.hasPermission(permission);
            }
            if (player.isPermissionSet(CommandWhitelistEngine.PERM_BYPASS_ALT)) {
                return false;
            }
            return player.isOp();
        }
        if (CommandWhitelistEngine.PERM_BYPASS_ALT.equals(permission)) {
            return player.isPermissionSet(permission) && player.hasPermission(permission);
        }
        return player.hasPermission(permission);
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
