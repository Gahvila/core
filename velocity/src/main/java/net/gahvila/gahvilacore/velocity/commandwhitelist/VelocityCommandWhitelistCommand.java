package net.gahvila.gahvilacore.velocity.commandwhitelist;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistEngine;
import net.gahvila.gahvilacore.commandwhitelist.CommandWhitelistGroup;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import java.util.Collection;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Velocity management command: {@code /vcommandwhitelist} (alias {@code /vcw}).
 */
public class VelocityCommandWhitelistCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityCommandWhitelistManager manager;

    public VelocityCommandWhitelistCommand(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityCommandWhitelistManager manager
    ) {
        this.plugin = plugin;
        this.server = server;
        this.manager = manager;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = buildRoot();
        cmdMgr.register(
                cmdMgr.metaBuilder("vcommandwhitelist").aliases("vcw").plugin(plugin).build(),
                new BrigadierCommand(node)
        );
    }

    private LiteralCommandNode<CommandSource> buildRoot() {
        return LiteralArgumentBuilder.<CommandSource>literal("vcommandwhitelist")
                .requires(this::hasAdminPermission)
                .executes(ctx -> {
                    sendHelp(ctx.getSource());
                    return Command.SINGLE_SUCCESS;
                })
                .then(LiteralArgumentBuilder.<CommandSource>literal("reload")
                        .executes(ctx -> {
                            manager.reload();
                            CommandWhitelistEngine engine = manager.getEngine();
                            ctx.getSource().sendMessage(engine.toComponent(engine.getMessages().configReloaded()));
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(LiteralArgumentBuilder.<CommandSource>literal("dump")
                        .executes(ctx -> {
                            sendDump(ctx.getSource());
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(buildGroupCommandMutation("add", true))
                .then(buildGroupCommandMutation("remove", false))
                .then(buildGroupSubcommandMutation("addsub", true))
                .then(buildGroupSubcommandMutation("removesub", false))
                .build();
    }

    private LiteralArgumentBuilder<CommandSource> buildGroupCommandMutation(String action, boolean add) {
        return LiteralArgumentBuilder.<CommandSource>literal(action)
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("group", StringArgumentType.word())
                        .suggests(this::suggestGroups)
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("command", StringArgumentType.word())
                                .suggests((ctx, builder) -> add ? suggestRegisteredCommands(builder) : suggestGroupCommands(ctx, builder))
                                .executes(ctx -> {
                                    CommandSource source = ctx.getSource();
                                    String group = StringArgumentType.getString(ctx, "group");
                                    String command = StringArgumentType.getString(ctx, "command");
                                    CommandWhitelistEngine engine = manager.getEngine();
                                    boolean ok = add
                                            ? engine.addCommand(group, command)
                                            : engine.removeCommand(group, command);
                                    if (ok) {
                                        String template = add
                                                ? engine.getMessages().addedToWhitelist()
                                                : engine.getMessages().removedFromWhitelist();
                                        source.sendMessage(engine.toComponent(
                                                template,
                                                CommandWhitelistGroup.normalizeCommand(command),
                                                engine.describeGroupPermission(group)
                                        ));
                                    } else {
                                        source.sendMessage(engine.toComponent(engine.getMessages().groupDoesntExist()));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private LiteralArgumentBuilder<CommandSource> buildGroupSubcommandMutation(String action, boolean add) {
        return LiteralArgumentBuilder.<CommandSource>literal(action)
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("group", StringArgumentType.word())
                        .suggests(this::suggestGroups)
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("subcommand", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> add ? builder.buildFuture() : suggestGroupSubcommands(ctx, builder))
                                .executes(ctx -> {
                                    CommandSource source = ctx.getSource();
                                    String group = StringArgumentType.getString(ctx, "group");
                                    String sub = StringArgumentType.getString(ctx, "subcommand");
                                    CommandWhitelistEngine engine = manager.getEngine();
                                    boolean ok = add
                                            ? engine.addSubcommand(group, sub)
                                            : engine.removeSubcommand(group, sub);
                                    if (ok) {
                                        source.sendMessage(toMM((add
                                                ? "<yellow>Added banned subcommand <gold>"
                                                : "<yellow>Removed banned subcommand <gold>")
                                                + CommandWhitelistGroup.normalizeSubcommand(sub)
                                                + " <yellow>in group <gold>" + group));
                                    } else {
                                        source.sendMessage(engine.toComponent(engine.getMessages().groupDoesntExist()));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private void sendHelp(CommandSource source) {
        source.sendMessage(toMM("<gold><b>CommandWhitelist (Velocity)</b></gold>"));
        source.sendMessage(toMM("<gray>/vcw reload <dark_gray>- <white>Reload config.yml command-whitelist"));
        source.sendMessage(toMM("<gray>/vcw add <group> <cmd> <dark_gray>- <white>Whitelist command"));
        source.sendMessage(toMM("<gray>/vcw remove <group> <cmd> <dark_gray>- <white>Unwhitelist command"));
        source.sendMessage(toMM("<gray>/vcw addsub <group> <subcmd...> <dark_gray>- <white>Blacklist subcommand"));
        source.sendMessage(toMM("<gray>/vcw removesub <group> <subcmd...> <dark_gray>- <white>Unblacklist subcommand"));
        source.sendMessage(toMM("<gray>/vcw dump <dark_gray>- <white>Show loaded groups"));
    }

    private void sendDump(CommandSource source) {
        CommandWhitelistEngine engine = manager.getEngine();
        source.sendMessage(toMM("<gold><b>Velocity CommandWhitelist</b></gold> <gray>(enabled=" + engine.isEnabled() + ")"));
        for (CommandWhitelistGroup group : engine.getAllGroups()) {
            source.sendMessage(toMM("<yellow>" + group.id() + "</yellow> <dark_gray>("
                    + engine.describeGroupPermission(group.id()) + ")<gray>: commands="
                    + String.join(", ", group.commands())
                    + " | subcommands=" + String.join(", ", group.subcommands())));
        }
    }

    private boolean hasAdminPermission(CommandSource source) {
        return source.hasPermission(CommandWhitelistEngine.PERM_ADMIN)
                || source.hasPermission(CommandWhitelistEngine.PERM_ADMIN_ALT)
                || source.hasPermission("gahvilacore.admin.reload")
                || source.hasPermission("gahvilacore.command.admin");
    }

    private CompletableFuture<Suggestions> suggestGroups(CommandContext<CommandSource> ctx, SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (String id : manager.getEngine().getGroupIds()) {
            if (id.startsWith(rem)) {
                builder.suggest(id);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestRegisteredCommands(SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        Collection<String> aliases = server.getCommandManager().getAliases();
        for (String alias : aliases) {
            String norm = CommandWhitelistGroup.normalizeCommand(alias);
            if (!norm.isEmpty() && norm.startsWith(rem)) {
                builder.suggest(norm);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestGroupCommands(CommandContext<CommandSource> ctx, SuggestionsBuilder builder) {
        String groupId = StringArgumentType.getString(ctx, "group");
        CommandWhitelistGroup group = manager.getEngine().getGroup(groupId);
        if (group != null) {
            String rem = builder.getRemainingLowerCase();
            for (String cmd : group.commands()) {
                if (cmd.startsWith(rem)) {
                    builder.suggest(cmd);
                }
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestGroupSubcommands(CommandContext<CommandSource> ctx, SuggestionsBuilder builder) {
        String groupId = StringArgumentType.getString(ctx, "group");
        CommandWhitelistGroup group = manager.getEngine().getGroup(groupId);
        if (group != null) {
            String rem = builder.getRemainingLowerCase();
            for (String sub : group.subcommands()) {
                if (sub.startsWith(rem)) {
                    builder.suggest(sub);
                }
            }
        }
        return builder.buildFuture();
    }
}
