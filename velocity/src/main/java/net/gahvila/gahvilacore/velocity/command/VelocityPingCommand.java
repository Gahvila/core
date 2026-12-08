package net.gahvila.gahvilacore.velocity.command;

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
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;

import java.util.Locale;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityPingCommand {

    private final ProxyServer server;

    public VelocityPingCommand(ProxyServer server) {
        this.server = server;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> pingNode = createCommandNode();
        cmdMgr.register(cmdMgr.metaBuilder("ping").build(), new BrigadierCommand(pingNode));
    }

    private LiteralCommandNode<CommandSource> createCommandNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("ping")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        sendSelfPing(player);
                    } else {
                        ctx.getSource().sendMessage(toMM("<red>Määritä pelaaja: /ping <pelaaja>"));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .then(RequiredArgumentBuilder.<CommandSource, String>argument("target", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            String query = builder.getRemainingLowerCase();
                            server.getAllPlayers().stream()
                                    .map(Player::getUsername)
                                    .filter(pName -> pName.toLowerCase(Locale.ROOT).startsWith(query))
                                    .forEach(builder::suggest);
                            return builder.buildFuture();
                        })
                        .executes(ctx -> {
                            String targetName = StringArgumentType.getString(ctx, "target");
                            Player target = server.getPlayer(targetName).orElse(null);
                            Language lang = ctx.getSource() instanceof Player p ? GahvilaLang.get(p.getUniqueId()) : Language.DEFAULT;
                            if (target == null) {
                                ctx.getSource().sendMessage(toMM(lang.pick(
                                        "<gray>[<red><bold>!</bold></red>]</gray> <red>Pelaajaa '" + GahvilaLang.escape(targetName) + "' ei löytynyt.</red>",
                                        "<gray>[<red><bold>!</bold></red>]</gray> <red>Player '" + GahvilaLang.escape(targetName) + "' not found.</red>")));
                                return Command.SINGLE_SUCCESS;
                            }
                            sendTargetPing(ctx.getSource(), target, lang);
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    private void sendSelfPing(Player player) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        long ping = player.getPing();
        if (ping == -1) {
            player.sendMessage(toMM(lang.pick(
                    "<gray>[<red><bold>!</bold></red>]</gray> <white>Viiveettäsi ei olla vielä laskettu, odota hetki.</white>",
                    "<gray>[<red><bold>!</bold></red>]</gray> <white>Your ping has not been measured yet, please wait a moment.</white>")));
        } else {
            player.sendMessage(toMM(lang.pick(
                    "<gray>[<green><bold>!</bold></green>]</gray> <white>Viiveesi palvelimelle: <yellow>" + ping + "</yellow> <yellow>millisekuntia</yellow></white>",
                    "<gray>[<green><bold>!</bold></green>]</gray> <white>Your latency to the server: <yellow>" + ping + "</yellow> <yellow>ms</yellow></white>")));
        }
    }

    private void sendTargetPing(CommandSource sender, Player target, Language lang) {
        long ping = target.getPing();
        String safeTarget = GahvilaLang.escape(target.getUsername());
        if (ping == -1) {
            sender.sendMessage(toMM(lang.pick(
                    "<gray>[<red><bold>!</bold></red>]</gray> <white>Pelaajan <yellow>" + safeTarget + "</yellow> viivettä ei olla vielä laskettu, odota hetki.</white>",
                    "<gray>[<red><bold>!</bold></red>]</gray> <white><yellow>" + safeTarget + "</yellow>'s ping has not been measured yet, please wait a moment.</white>")));
        } else {
            sender.sendMessage(toMM(lang.pick(
                    "<gray>[<green><bold>!</bold></green>]</gray> <white>Pelaajan <yellow>" + safeTarget + "</yellow> viive palvelimelle: <yellow>" + ping + "</yellow> <yellow>millisekuntia</yellow></white>",
                    "<gray>[<green><bold>!</bold></green>]</gray> <white><yellow>" + safeTarget + "</yellow>'s latency to the server: <yellow>" + ping + "</yellow> <yellow>ms</yellow></white>")));
        }
    }
}
