package net.gahvila.gahvilacore.velocity.playtime;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.util.PlaytimeFormatter;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityPlaytimeCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityPlaytimeManager playtimeManager;

    public VelocityPlaytimeCommand(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityPlaytimeManager playtimeManager
    ) {
        this.plugin = plugin;
        this.server = server;
        this.playtimeManager = playtimeManager;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();

        LiteralCommandNode<CommandSource> playtimeNode = createPlaytimeNode();
        cmdMgr.register(cmdMgr.metaBuilder("playtime").plugin(plugin).build(), new BrigadierCommand(playtimeNode));

        LiteralCommandNode<CommandSource> adminNode = createPlaytimeAdminNode();
        cmdMgr.register(cmdMgr.metaBuilder("playtimeadmin").plugin(plugin).build(), new BrigadierCommand(adminNode));
    }

    private LiteralCommandNode<CommandSource> createPlaytimeNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("playtime")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        showOwnPlaytime(player);
                    } else {
                        ctx.getSource().sendMessage(toMM("<red>Käyttö konsolista: /playtime <pelaaja></red>"));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("player", StringArgumentType.word())
                        .suggests(this::suggestPlayers)
                        .executes(ctx -> {
                            String targetName = StringArgumentType.getString(ctx, "player");
                            showTargetPlaytime(ctx.getSource(), targetName);
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    private LiteralCommandNode<CommandSource> createPlaytimeAdminNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("playtimeadmin")
                .requires(src -> src.hasPermission("gahvilacore.command.admin"))
                .then(buildAdminSubcommand("add"))
                .then(buildAdminSubcommand("subtract"))
                .then(buildAdminSubcommand("set"))
                .build();
    }

    private LiteralArgumentBuilder<CommandSource> buildAdminSubcommand(String action) {
        return LiteralArgumentBuilder.<CommandSource>literal(action)
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("player", StringArgumentType.word())
                        .suggests(this::suggestPlayers)
                        .then(RequiredArgumentBuilder.<CommandSource, Long>argument("amount", LongArgumentType.longArg(0))
                                .executes(ctx -> executeAdminMutate(
                                        ctx.getSource(),
                                        action,
                                        StringArgumentType.getString(ctx, "player"),
                                        LongArgumentType.getLong(ctx, "amount"),
                                        null
                                ))
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("server", StringArgumentType.word())
                                        .suggests(this::suggestServers)
                                        .executes(ctx -> executeAdminMutate(
                                                ctx.getSource(),
                                                action,
                                                StringArgumentType.getString(ctx, "player"),
                                                LongArgumentType.getLong(ctx, "amount"),
                                                StringArgumentType.getString(ctx, "server")
                                        ))
                                )
                        )
                );
    }

    private void showOwnPlaytime(Player player) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        String currentServer = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        playtimeManager.getPlaytimeSnapshot(player.getUniqueId()).thenAccept(snap -> {
            long currentSecs = !currentServer.isEmpty()
                    ? snap.perServerSeconds().getOrDefault(currentServer.toLowerCase(Locale.ROOT), 0L)
                    : 0L;
            if (!currentServer.isEmpty()) {
                player.sendMessage(toMM("<yellow>" + GahvilaLang.escape(currentServer) + "</yellow> "
                        + lang.pick("peliaika", "playtime") + ": <gray>"
                        + PlaytimeFormatter.formatDuration(currentSecs, lang) + "</gray>."));
            }
            player.sendMessage(toMM("<gray>" + lang.pick("Kokonaispeliaika", "Total playtime") + ": <yellow>"
                    + PlaytimeFormatter.formatDuration(snap.totalSeconds(), lang) + "</yellow></gray>."));
            sendServerBreakdownIfMultiple(player, snap.perServerSeconds(), lang);
        });
    }

    private void showTargetPlaytime(CommandSource sender, String targetName) {
        Language lang = sender instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
        playtimeManager.resolveUuidByName(targetName).thenAccept(optUuid -> {
            if (optUuid.isEmpty()) {
                sender.sendMessage(toMM(lang.pick(
                        "<red>Pelaajaa '" + GahvilaLang.escape(targetName) + "' ei löytynyt.</red>",
                        "<red>Player '" + GahvilaLang.escape(targetName) + "' not found.</red>")));
                return;
            }
            UUID targetUuid = optUuid.get();
            String displayName = server.getPlayer(targetUuid).map(Player::getUsername).orElse(targetName);
            playtimeManager.getPlaytimeSnapshot(targetUuid).thenAccept(snap -> {
                sender.sendMessage(toMM(lang.pick(
                        "Pelaajan <yellow>" + GahvilaLang.escape(displayName) + "</yellow> kokonaispeliaika: <gray>"
                                + PlaytimeFormatter.formatDuration(snap.totalSeconds(), lang) + "</gray>.",
                        "<yellow>" + GahvilaLang.escape(displayName) + "</yellow>'s total playtime: <gray>"
                                + PlaytimeFormatter.formatDuration(snap.totalSeconds(), lang) + "</gray>.")));
                sendServerBreakdownIfMultiple(sender, snap.perServerSeconds(), lang);
            });
        });
    }

    private static void sendServerBreakdownIfMultiple(CommandSource target, Map<String, Long> perServer, Language lang) {
        if (perServer.size() <= 1) {
            return;
        }
        StringBuilder sb = new StringBuilder("<gray>" + lang.pick("Palvelinkohtainen", "Per server") + ": ");
        boolean first = true;
        for (Map.Entry<String, Long> e : perServer.entrySet()) {
            if (e.getValue() <= 0) continue;
            if (!first) sb.append("<dark_gray>, ");
            sb.append("<yellow>").append(GahvilaLang.escape(e.getKey())).append("</yellow> <white>")
                    .append(PlaytimeFormatter.formatDurationShort(e.getValue(), lang)).append("</white>");
            first = false;
        }
        if (!first) {
            target.sendMessage(toMM(sb.toString()));
        }
    }

    private int executeAdminMutate(
            CommandSource sender,
            String action,
            String targetName,
            long amount,
            String explicitServer
    ) {
        playtimeManager.resolveUuidByName(targetName).thenAccept(optUuid -> {
            if (optUuid.isEmpty()) {
                sender.sendMessage(toMM("<red>Pelaajaa '" + targetName + "' ei löytynyt.</red>"));
                return;
            }

            UUID targetUuid = optUuid.get();
            Player onlineTarget = server.getPlayer(targetUuid).orElse(null);
            String resolvedUsername = onlineTarget != null ? onlineTarget.getUsername() : targetName;

            String targetServer = explicitServer != null ? VelocityPlaytimeManager.normalizeServer(explicitServer) : "";
            if (targetServer.isEmpty() && onlineTarget != null) {
                targetServer = onlineTarget.getCurrentServer()
                        .map(s -> VelocityPlaytimeManager.normalizeServer(s.getServerInfo().getName()))
                        .orElse("");
            }
            if (targetServer.isEmpty()) {
                sender.sendMessage(toMM("<red>Anna palvelimen nimi offline-pelaajalle: /playtimeadmin "
                        + action + " " + targetName + " " + amount + " <palvelin></red>"));
                return;
            }

            CompletableFuture<Long> mutation = switch (action) {
                case "add" -> playtimeManager.addPlaytime(targetUuid, resolvedUsername, targetServer, amount);
                case "subtract" -> playtimeManager.subtractPlaytime(targetUuid, resolvedUsername, targetServer, amount);
                case "set" -> playtimeManager.setPlaytime(targetUuid, resolvedUsername, targetServer, amount);
                default -> CompletableFuture.completedFuture(0L);
            };

            final String finalSrv = targetServer;
            mutation.thenAccept(newTotal -> {
                String verb = switch (action) {
                    case "add" -> "Nostit pelaajan <yellow>" + resolvedUsername + "</yellow> peliaikaa palvelimella <aqua>"
                            + finalSrv + "</aqua> <white>" + amount + "</white> sekuntia";
                    case "subtract" -> "Laskit pelaajan <yellow>" + resolvedUsername + "</yellow> peliaikaa palvelimella <aqua>"
                            + finalSrv + "</aqua> <white>" + amount + "</white> sekuntia";
                    default -> "Asetit pelaajan <yellow>" + resolvedUsername + "</yellow> peliajan palvelimella <aqua>"
                            + finalSrv + "</aqua> arvoon <white>" + newTotal + "</white> sekuntia";
                };
                sender.sendMessage(toMM("<green>" + verb + " (nyt: <yellow>"
                        + PlaytimeFormatter.formatDuration(newTotal) + "</yellow>).</green>"));
            }).exceptionally(ex -> {
                sender.sendMessage(toMM("<red>Virhe peliaikaa muokatessa: " + ex.getMessage() + "</red>"));
                return null;
            });
        });
        return Command.SINGLE_SUCCESS;
    }

    private CompletableFuture<Suggestions> suggestPlayers(
            com.mojang.brigadier.context.CommandContext<CommandSource> ctx,
            SuggestionsBuilder builder
    ) {
        String rem = builder.getRemainingLowerCase();
        server.getAllPlayers().stream()
                .map(Player::getUsername)
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(rem))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }

    private CompletableFuture<Suggestions> suggestServers(
            com.mojang.brigadier.context.CommandContext<CommandSource> ctx,
            SuggestionsBuilder builder
    ) {
        String rem = builder.getRemainingLowerCase();
        server.getAllServers().stream()
                .map(s -> s.getServerInfo().getName())
                .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(rem))
                .forEach(builder::suggest);
        return builder.buildFuture();
    }
}
