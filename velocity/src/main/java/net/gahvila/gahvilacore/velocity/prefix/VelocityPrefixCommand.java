package net.gahvila.gahvilacore.velocity.prefix;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.Prefix;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.PrefixTypes;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Gradient;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Single;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import java.util.Arrays;
import java.util.Locale;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityPrefixCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityPrefixManager prefixManager;
    private final VelocityPrefixDialogMenu dialogMenu;

    public VelocityPrefixCommand(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityPrefixManager prefixManager,
            VelocityPrefixDialogMenu dialogMenu
    ) {
        this.plugin = plugin;
        this.server = server;
        this.prefixManager = prefixManager;
        this.dialogMenu = dialogMenu;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = createNode();
        cmdMgr.register(cmdMgr.metaBuilder("prefix").plugin(plugin).build(), new BrigadierCommand(node));
    }

    private LiteralCommandNode<CommandSource> createNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("prefix")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        dialogMenu.showMain(player);
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(LiteralArgumentBuilder.<CommandSource>literal("setcolor")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                dialogMenu.showPrefixColor(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(LiteralArgumentBuilder.<CommandSource>literal("single")
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("color", StringArgumentType.string())
                                        .suggests((ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            Arrays.stream(Single.values())
                                                    .filter(s -> prefixManager.hasAccess(ctx.getSource(), s))
                                                    .map(Single::name)
                                                    .filter(entry -> entry.toLowerCase(Locale.ROOT).startsWith(rem))
                                                    .forEach(builder::suggest);
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> executeSetSingle(ctx.getSource(), StringArgumentType.getString(ctx, "color")))
                                )
                        )
                        .then(LiteralArgumentBuilder.<CommandSource>literal("gradient")
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("color", StringArgumentType.string())
                                        .suggests((ctx, builder) -> {
                                            String rem = builder.getRemainingLowerCase();
                                            Arrays.stream(Gradient.values())
                                                    .filter(g -> prefixManager.hasAccess(ctx.getSource(), g))
                                                    .map(Gradient::name)
                                                    .filter(entry -> entry.toLowerCase(Locale.ROOT).startsWith(rem))
                                                    .forEach(builder::suggest);
                                            return builder.buildFuture();
                                        })
                                        .executes(ctx -> executeSetGradient(ctx.getSource(), StringArgumentType.getString(ctx, "color")))
                                )
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("setprefix")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                dialogMenu.showPrefixType(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("prefix", StringArgumentType.string())
                                .suggests((ctx, builder) -> {
                                    String rem = builder.getRemainingLowerCase();
                                    Arrays.stream(Prefix.values())
                                            .filter(p -> ctx.getSource().hasPermission(p.getPermissionNode()))
                                            .map(Prefix::name)
                                            .filter(entry -> entry.toLowerCase(Locale.ROOT).startsWith(rem))
                                            .forEach(builder::suggest);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> executeSetPrefix(ctx.getSource(), StringArgumentType.getString(ctx, "prefix")))
                        )
                )
                .build();
    }

    private int executeSetSingle(CommandSource source, String inputArg) {
        if (!(source instanceof Player player)) return 0;
        Language lang = GahvilaLang.get(player.getUniqueId());

        Single single = findEnumIgnoreCase(Single.values(), inputArg);
        if (single == null) {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.PREFIX_COLOR_NOT_FOUND));
            return 0;
        }

        if (prefixManager.hasAccess(player, single)) {
            prefixManager.setPrefixType(player, PrefixTypes.SINGLE);
            prefixManager.setSingle(player, single);
            player.sendMessage(toMM(lang.pick(
                    "<white>Asetit itsellesi väriksi</white> <" + single.getColor() + ">" + single.getDisplayName() + "<white>.</white>",
                    "<white>Set your color to</white> <" + single.getColor() + ">" + single.getDisplayName() + "<white>.</white>")));
        } else {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeSetGradient(CommandSource source, String inputArg) {
        if (!(source instanceof Player player)) return 0;
        Language lang = GahvilaLang.get(player.getUniqueId());

        Gradient gradient = findEnumIgnoreCase(Gradient.values(), inputArg);
        if (gradient == null) {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.PREFIX_COLOR_NOT_FOUND));
            return 0;
        }

        if (prefixManager.hasAccess(player, gradient)) {
            prefixManager.setPrefixType(player, PrefixTypes.GRADIENT);
            prefixManager.setGradient(player, gradient);
            player.sendMessage(toMM(lang.pick(
                    "<white>Asetit itsellesi liukuväriksi</white> <gradient:" + gradient.getGradient() + ">" + gradient.getDisplayName() + "<white>.</white>",
                    "<white>Set your gradient to</white> <gradient:" + gradient.getGradient() + ">" + gradient.getDisplayName() + "<white>.</white>")));
        } else {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int executeSetPrefix(CommandSource source, String inputArg) {
        if (!(source instanceof Player player)) return 0;
        Language lang = GahvilaLang.get(player.getUniqueId());

        Prefix prefix = findEnumIgnoreCase(Prefix.values(), inputArg);
        if (prefix == null) {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.PREFIX_NOT_FOUND));
            return 0;
        }

        if (player.hasPermission(prefix.getPermissionNode())) {
            prefixManager.setPrefix(player, prefix);
            player.sendMessage(toMM(lang.pick(
                    "<white>Asetit itsellesi etuliitteeksi " + prefixManager.generatePrefix(player) + ".</white>",
                    "<white>Set your prefix to " + prefixManager.generatePrefix(player) + ".</white>")));
        } else {
            player.sendMessage(GahvilaLang.mm(lang, LangKey.NO_PERMISSION));
        }
        return Command.SINGLE_SUCCESS;
    }

    private static <E extends Enum<E>> E findEnumIgnoreCase(E[] values, String raw) {
        if (raw == null || raw.isBlank()) return null;
        for (E val : values) {
            if (val.name().equalsIgnoreCase(raw.trim())) {
                return val;
            }
        }
        return null;
    }
}
