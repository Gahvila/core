package net.gahvila.gahvilacore.velocity.currency;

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
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Global {@code /golikot} command on Velocity.
 *
 * <ul>
 *   <li>{@code /golikot} — view your own balance</li>
 *   <li>{@code /golikot <pelaaja>} — view another player's balance ({@code gahvilacore.currency.admin})</li>
 *   <li>{@code /golikot add <pelaaja> <määrä> [syy]} — add coins ({@code gahvilacore.currency.admin})</li>
 *   <li>{@code /golikot remove <pelaaja> <määrä> [syy]} — withdraw coins ({@code gahvilacore.currency.admin})</li>
 *   <li>{@code /golikot set <pelaaja> <määrä> [syy]} — set exact balance ({@code gahvilacore.currency.admin})</li>
 *   <li>{@code /golikot reset <pelaaja>} — reset balance to 0 ({@code gahvilacore.currency.admin})</li>
 * </ul>
 */
public class VelocityGolikotCommand {

    public static final String ADMIN_PERMISSION = "gahvilacore.currency.admin";

    private record ResolvedTarget(UUID uuid, String displayName, Player onlinePlayer) {}

    private final ProxyServer server;
    private final VelocityCurrencyManager currencyManager;
    private final VelocityRankShopDialogMenu rankShopDialogMenu;
    private final PlayerDataRepository playerDataRepository;

    public VelocityGolikotCommand(
            ProxyServer server,
            VelocityCurrencyManager currencyManager,
            VelocityRankShopDialogMenu rankShopDialogMenu,
            PlayerDataRepository playerDataRepository
    ) {
        this.server = server;
        this.currencyManager = currencyManager;
        this.rankShopDialogMenu = rankShopDialogMenu;
        this.playerDataRepository = playerDataRepository;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = buildCommandNode();
        cmdMgr.register(cmdMgr.metaBuilder("golikot").build(), new BrigadierCommand(node));
    }

    private LiteralCommandNode<CommandSource> buildCommandNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("golikot")
                .executes(this::executeSelfBalance)
                .then(LiteralArgumentBuilder.<CommandSource>literal("kauppa")
                        .executes(this::executeOpenShop))
                .then(LiteralArgumentBuilder.<CommandSource>literal("shop")
                        .executes(this::executeOpenShop))
                .then(buildAdminMutationSubcommand("add", MutationMode.ADD))
                .then(buildAdminMutationSubcommand("remove", MutationMode.REMOVE))
                .then(buildAdminMutationSubcommand("set", MutationMode.SET))
                .then(LiteralArgumentBuilder.<CommandSource>literal("reset")
                        .requires(src -> src.hasPermission(ADMIN_PERMISSION))
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM(GolikotFormat.message(
                                    "Käyttö: /golikot reset <pelaaja>")));
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("pelaaja", StringArgumentType.word())
                                .suggests(this::suggestPlayers)
                                .executes(this::executeReset)))
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("pelaaja", StringArgumentType.word())
                        .requires(src -> src.hasPermission(ADMIN_PERMISSION))
                        .suggests(this::suggestPlayers)
                        .executes(this::executeOtherBalance))
                .build();
    }

    private LiteralArgumentBuilder<CommandSource> buildAdminMutationSubcommand(String literal, MutationMode mode) {
        return LiteralArgumentBuilder.<CommandSource>literal(literal)
                .requires(src -> src.hasPermission(ADMIN_PERMISSION))
                .executes(ctx -> {
                    ctx.getSource().sendMessage(toMM(GolikotFormat.message(
                            "Käyttö: /golikot " + literal + " <pelaaja> <määrä> [syy]")));
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("pelaaja", StringArgumentType.word())
                        .suggests(this::suggestPlayers)
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM(GolikotFormat.message(
                                    "Käyttö: /golikot " + literal + " <pelaaja> <määrä> [syy]")));
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("maara", StringArgumentType.word())
                                .executes(ctx -> executeMutation(ctx, mode, null))
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("syy", StringArgumentType.greedyString())
                                        .executes(ctx -> executeMutation(ctx, mode, StringArgumentType.getString(ctx, "syy"))))));
    }

    private int executeSelfBalance(CommandContext<CommandSource> ctx) {
        CommandSource source = ctx.getSource();
        if (!(source instanceof Player player)) {
            source.sendMessage(toMM(GolikotFormat.message(
                    "Käyttö konsolista: /golikot <pelaaja|add|remove|set|reset>")));
            return Command.SINGLE_SUCCESS;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        currencyManager.getBalance(player.getUniqueId()).thenAccept(balance -> {
            if (player.isActive()) {
                player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                        "Golikkosaldosi on " + GolikotFormat.formatMiniMessage(balance) + "<white>.</white>",
                        "Your Golikot balance is " + GolikotFormat.formatMiniMessage(balance) + "<white>.</white>"))));
            }
        });
        return Command.SINGLE_SUCCESS;
    }

    private int executeOpenShop(CommandContext<CommandSource> ctx) {
        CommandSource source = ctx.getSource();
        if (!(source instanceof Player player)) {
            source.sendMessage(toMM(GolikotFormat.message(
                    "Arvokauppa on käytettävissä vain pelissä.")));
            return Command.SINGLE_SUCCESS;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        if (rankShopDialogMenu == null) {
            player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                    "Arvokauppa ei ole tällä hetkellä käytössä.",
                    "The Rank Shop is currently unavailable."))));
            return Command.SINGLE_SUCCESS;
        }
        rankShopDialogMenu.showShop(player, false);
        return Command.SINGLE_SUCCESS;
    }

    private int executeOtherBalance(CommandContext<CommandSource> ctx) {
        CommandSource source = ctx.getSource();
        String targetName = StringArgumentType.getString(ctx, "pelaaja");
        resolveTarget(targetName).thenAccept(optTarget -> {
            if (optTarget.isEmpty()) {
                source.sendMessage(toMM(GolikotFormat.message(
                        "Pelaajaa " + targetName + " ei löytynyt.")));
                return;
            }
            ResolvedTarget target = optTarget.get();
            currencyManager.getBalance(target.uuid()).thenAccept(balance ->
                    source.sendMessage(toMM(GolikotFormat.message(
                            "Pelaajan " + target.displayName() + " golikkosaldo on " + GolikotFormat.formatMiniMessage(balance) + "<white>.</white>"))));
        });
        return Command.SINGLE_SUCCESS;
    }

    private int executeMutation(CommandContext<CommandSource> ctx, MutationMode mode, String customReason) {
        CommandSource source = ctx.getSource();
        String targetName = StringArgumentType.getString(ctx, "pelaaja");
        String rawAmount = StringArgumentType.getString(ctx, "maara");

        BigDecimal amount;
        try {
            amount = GolikotFormat.parse(rawAmount);
        } catch (Exception e) {
            source.sendMessage(toMM(GolikotFormat.message(
                    "Virheellinen määrä: " + rawAmount)));
            return Command.SINGLE_SUCCESS;
        }

        if (mode == MutationMode.SET) {
            if (amount.signum() < 0) {
                source.sendMessage(toMM(GolikotFormat.message(
                        "Määrä ei voi olla negatiivinen.")));
                return Command.SINGLE_SUCCESS;
            }
        } else if (amount.signum() <= 0) {
            source.sendMessage(toMM(GolikotFormat.message(
                    "Määrän täytyy olla suurempi kuin <yellow>0</yellow><white>.</white>")));
            return Command.SINGLE_SUCCESS;
        }

        String actor = (source instanceof Player p) ? p.getUsername() : "CONSOLE";
        String reason = (customReason != null && !customReason.isBlank())
                ? "admin:" + actor + ":" + customReason.trim()
                : "admin:" + actor + ":" + mode.name().toLowerCase(Locale.ROOT);

        resolveTarget(targetName).thenAccept(optTarget -> {
            if (optTarget.isEmpty()) {
                source.sendMessage(toMM(GolikotFormat.message(
                        "Pelaajaa " + targetName + " ei löytynyt.")));
                return;
            }
            ResolvedTarget target = optTarget.get();
            var future = switch (mode) {
                case ADD -> currencyManager.add(target.uuid(), amount, reason);
                case REMOVE -> currencyManager.withdraw(target.uuid(), amount, reason);
                case SET -> currencyManager.set(target.uuid(), amount, reason);
            };

            future.thenAccept(result -> {
                if (!result.success()) {
                    if ("INSUFFICIENT_FUNDS".equals(result.error())) {
                        source.sendMessage(toMM(GolikotFormat.message(
                                "Pelaajalla " + target.displayName() + " ei ole tarpeeksi golikoita (saldo: "
                                        + GolikotFormat.formatMiniMessage(result.previousBalance()) + "<white>).</white>")));
                    } else {
                        source.sendMessage(toMM(GolikotFormat.message(
                                "Toiminto epäonnistui (" + result.error() + ").")));
                    }
                    return;
                }

                switch (mode) {
                    case ADD -> {
                        source.sendMessage(toMM(GolikotFormat.message(
                                "Lisättiin " + GolikotFormat.formatSignedDeltaMiniMessage(result.delta())
                                        + " <white>pelaajalle " + target.displayName() + ". Uusi saldo: </white>"
                                        + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>")));
                        notifyTargetIfOther(source, target,
                                "Sait " + GolikotFormat.formatSignedDeltaMiniMessage(result.delta())
                                        + "<white>! Golikkosaldosi on nyt </white>" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>",
                                "You received " + GolikotFormat.formatSignedDeltaMiniMessage(result.delta())
                                        + "<white>! Your balance is now </white>" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>");
                    }
                    case REMOVE -> {
                        source.sendMessage(toMM(GolikotFormat.message(
                                "Poistettiin " + GolikotFormat.formatMiniMessage(amount)
                                        + " <white>pelaajalta " + target.displayName() + ". Uusi saldo: </white>"
                                        + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>")));
                        notifyTargetIfOther(source, target,
                                "Golikkosaldostasi vähennettiin " + GolikotFormat.formatMiniMessage(amount)
                                        + "<white>. Uusi saldo: </white>" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>",
                                GolikotFormat.formatMiniMessage(amount) + " <white>was deducted from your balance. New balance: </white>"
                                        + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>");
                    }
                    case SET -> {
                        source.sendMessage(toMM(GolikotFormat.message(
                                "Pelaajan " + target.displayName() + " golikkosaldoksi asetettiin "
                                        + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>")));
                        notifyTargetIfOther(source, target,
                                "Golikkosaldoksesi asetettiin " + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>",
                                "Your balance was set to " + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>.</white>");
                    }
                }
            });
        });
        return Command.SINGLE_SUCCESS;
    }

    private int executeReset(CommandContext<CommandSource> ctx) {
        CommandSource source = ctx.getSource();
        String targetName = StringArgumentType.getString(ctx, "pelaaja");
        String actor = (source instanceof Player p) ? p.getUsername() : "CONSOLE";

        resolveTarget(targetName).thenAccept(optTarget -> {
            if (optTarget.isEmpty()) {
                source.sendMessage(toMM(GolikotFormat.message(
                        "Pelaajaa " + targetName + " ei löytynyt.")));
                return;
            }
            ResolvedTarget target = optTarget.get();
            currencyManager.reset(target.uuid(), "admin:" + actor + ":reset").thenAccept(result -> {
                if (!result.success()) {
                    source.sendMessage(toMM(GolikotFormat.message(
                            "Nollaus epäonnistui (" + result.error() + ").")));
                    return;
                }
                source.sendMessage(toMM(GolikotFormat.message(
                        "Pelaajan " + target.displayName() + " golikkosaldo nollattiin ("
                                + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>).</white>")));
                notifyTargetIfOther(source, target,
                        "Golikkosaldosi nollattiin (" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>).</white>",
                        "Your balance was reset (" + GolikotFormat.formatMiniMessage(result.newBalance()) + "<white>).</white>");
            });
        });
        return Command.SINGLE_SUCCESS;
    }

    private void notifyTargetIfOther(CommandSource source, ResolvedTarget target, String fiBody, String enBody) {
        Player online = target.onlinePlayer();
        if (online == null || !online.isActive()) {
            return;
        }
        if (source instanceof Player sender && sender.getUniqueId().equals(online.getUniqueId())) {
            return;
        }
        online.sendMessage(toMM(GolikotFormat.message(GahvilaLang.pick(online.getUniqueId(), fiBody, enBody))));
    }

    private CompletableFuture<Optional<ResolvedTarget>> resolveTarget(String input) {
        if (input == null || input.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String trimmed = input.trim();

        for (Player online : server.getAllPlayers()) {
            if (online.getUsername().equalsIgnoreCase(trimmed)) {
                return CompletableFuture.completedFuture(Optional.of(
                        new ResolvedTarget(online.getUniqueId(), online.getUsername(), online)));
            }
        }

        try {
            UUID directUuid = UUID.fromString(trimmed);
            Player online = server.getPlayer(directUuid).orElse(null);
            String name = online != null ? online.getUsername() : directUuid.toString();
            return CompletableFuture.completedFuture(Optional.of(new ResolvedTarget(directUuid, name, online)));
        } catch (IllegalArgumentException ignored) {}

        return playerDataRepository.findUuidByUsername(trimmed)
                .thenApply(optUuid -> optUuid.map(uuid -> {
                    Player online = server.getPlayer(uuid).orElse(null);
                    String name = online != null ? online.getUsername() : trimmed;
                    return new ResolvedTarget(uuid, name, online);
                }));
    }

    private CompletableFuture<Suggestions> suggestPlayers(CommandContext<CommandSource> ctx, SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (Player player : server.getAllPlayers()) {
            if (player.getUsername().toLowerCase(Locale.ROOT).startsWith(remaining)) {
                builder.suggest(player.getUsername());
            }
        }
        return builder.buildFuture();
    }

    private enum MutationMode {
        ADD,
        REMOVE,
        SET
    }
}
