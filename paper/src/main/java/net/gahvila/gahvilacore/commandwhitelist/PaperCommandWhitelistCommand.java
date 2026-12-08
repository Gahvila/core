package net.gahvila.gahvilacore.commandwhitelist;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Paper management command: {@code /commandwhitelist} (alias {@code /cw}).
 */
public class PaperCommandWhitelistCommand {

    private final GahvilaCore plugin;
    private final PaperCommandWhitelistManager manager;

    public PaperCommandWhitelistCommand(GahvilaCore plugin, PaperCommandWhitelistManager manager) {
        this.plugin = plugin;
        this.manager = manager;
    }

    public void registerCommands() {
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands ->
                commands.registrar().register(
                        buildRoot(),
                        "Hallitse GahvilaCoren komentolistaa",
                        List.of("cw")
                ));
    }

    private LiteralCommandNode<CommandSourceStack> buildRoot() {
        return Commands.literal("commandwhitelist")
                .requires(source -> hasAdminPermission(source.getSender()))
                .executes(ctx -> {
                    sendHelp(ctx.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                })
                .then(Commands.literal("reload")
                        .executes(ctx -> {
                            manager.reload();
                            CommandWhitelistEngine engine = manager.getEngine();
                            ctx.getSource().getSender().sendMessage(engine.toComponent(engine.getMessages().configReloaded()));
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(Commands.literal("dump")
                        .executes(ctx -> {
                            sendDump(ctx.getSource().getSender());
                            return Command.SINGLE_SUCCESS;
                        }))
                .then(buildGroupCommandMutation("add", true))
                .then(buildGroupCommandMutation("remove", false))
                .then(buildGroupSubcommandMutation("addsub", true))
                .then(buildGroupSubcommandMutation("removesub", false))
                .build();
    }

    private LiteralArgumentBuilder<CommandSourceStack> buildGroupCommandMutation(String action, boolean add) {
        return Commands.literal(action)
                .then(Commands.argument("group", StringArgumentType.word())
                        .suggests(this::suggestGroups)
                        .then(Commands.argument("command", StringArgumentType.word())
                                .suggests((ctx, builder) -> add ? suggestKnownCommands(builder) : suggestGroupCommands(ctx, builder))
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    String group = StringArgumentType.getString(ctx, "group");
                                    String command = StringArgumentType.getString(ctx, "command");
                                    CommandWhitelistEngine engine = manager.getEngine();
                                    boolean ok = add
                                            ? engine.addCommand(group, command)
                                            : engine.removeCommand(group, command);
                                    if (ok) {
                                        manager.refreshOnlinePlayers();
                                        String template = add
                                                ? engine.getMessages().addedToWhitelist()
                                                : engine.getMessages().removedFromWhitelist();
                                        sender.sendMessage(engine.toComponent(
                                                template,
                                                CommandWhitelistGroup.normalizeCommand(command),
                                                engine.describeGroupPermission(group)
                                        ));
                                    } else {
                                        sender.sendMessage(engine.toComponent(engine.getMessages().groupDoesntExist()));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private LiteralArgumentBuilder<CommandSourceStack> buildGroupSubcommandMutation(String action, boolean add) {
        return Commands.literal(action)
                .then(Commands.argument("group", StringArgumentType.word())
                        .suggests(this::suggestGroups)
                        .then(Commands.argument("subcommand", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> add ? builder.buildFuture() : suggestGroupSubcommands(ctx, builder))
                                .executes(ctx -> {
                                    CommandSender sender = ctx.getSource().getSender();
                                    String group = StringArgumentType.getString(ctx, "group");
                                    String sub = StringArgumentType.getString(ctx, "subcommand");
                                    CommandWhitelistEngine engine = manager.getEngine();
                                    boolean ok = add
                                            ? engine.addSubcommand(group, sub)
                                            : engine.removeSubcommand(group, sub);
                                    if (ok) {
                                        manager.refreshOnlinePlayers();
                                        sender.sendMessage(toMM((add
                                                ? "<yellow>Added banned subcommand <gold>"
                                                : "<yellow>Removed banned subcommand <gold>")
                                                + CommandWhitelistGroup.normalizeSubcommand(sub)
                                                + " <yellow>in group <gold>" + group));
                                    } else {
                                        sender.sendMessage(engine.toComponent(engine.getMessages().groupDoesntExist()));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })));
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(toMM("<gold><b>CommandWhitelist (Paper)</b></gold>"));
        sender.sendMessage(toMM("<gray>/cw reload <dark_gray>- <white>Reload config.yml command-whitelist"));
        sender.sendMessage(toMM("<gray>/cw add <group> <cmd> <dark_gray>- <white>Whitelist command"));
        sender.sendMessage(toMM("<gray>/cw remove <group> <cmd> <dark_gray>- <white>Unwhitelist command"));
        sender.sendMessage(toMM("<gray>/cw addsub <group> <subcmd...> <dark_gray>- <white>Blacklist subcommand"));
        sender.sendMessage(toMM("<gray>/cw removesub <group> <subcmd...> <dark_gray>- <white>Unblacklist subcommand"));
        sender.sendMessage(toMM("<gray>/cw dump <dark_gray>- <white>Show loaded groups"));
    }

    private void sendDump(CommandSender sender) {
        CommandWhitelistEngine engine = manager.getEngine();
        sender.sendMessage(toMM("<gold><b>Paper CommandWhitelist</b></gold> <gray>(enabled=" + engine.isEnabled() + ")"));
        for (CommandWhitelistGroup group : engine.getAllGroups()) {
            sender.sendMessage(toMM("<yellow>" + group.id() + "</yellow> <dark_gray>("
                    + engine.describeGroupPermission(group.id()) + ")<gray>: commands="
                    + String.join(", ", group.commands())
                    + " | subcommands=" + String.join(", ", group.subcommands())));
        }
    }

    private boolean hasAdminPermission(CommandSender sender) {
        return sender.isOp()
                || sender.hasPermission(CommandWhitelistEngine.PERM_ADMIN)
                || sender.hasPermission(CommandWhitelistEngine.PERM_ADMIN_ALT)
                || sender.hasPermission("gahvilacore.command.admin");
    }

    private CompletableFuture<Suggestions> suggestGroups(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (String id : manager.getEngine().getGroupIds()) {
            if (id.startsWith(rem)) {
                builder.suggest(id);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestKnownCommands(SuggestionsBuilder builder) {
        String rem = builder.getRemainingLowerCase();
        for (String known : Bukkit.getCommandMap().getKnownCommands().keySet()) {
            String norm = CommandWhitelistGroup.normalizeCommand(known);
            if (!norm.isEmpty() && norm.startsWith(rem)) {
                builder.suggest(norm);
            }
        }
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestGroupCommands(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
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

    private CompletableFuture<Suggestions> suggestGroupSubcommands(CommandContext<CommandSourceStack> ctx, SuggestionsBuilder builder) {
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
