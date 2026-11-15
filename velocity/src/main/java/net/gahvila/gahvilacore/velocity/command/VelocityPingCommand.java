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

import java.util.Locale;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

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
                            if (target == null) {
                                ctx.getSource().sendMessage(toMM("<gray>[<red><bold>!</bold></red>]</gray> <red>Pelaajaa '" + targetName + "' ei löytynyt.</red>"));
                                return Command.SINGLE_SUCCESS;
                            }
                            sendTargetPing(ctx.getSource(), target);
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    private void sendSelfPing(Player player) {
        long ping = player.getPing();
        if (ping == -1) {
            player.sendMessage(toMM("<gray>[<red><bold>!</bold></red>]</gray> <white>Viiveettäsi ei olla vielä laskettu, odota hetki.</white>"));
        } else {
            player.sendMessage(toMM("<gray>[<green><bold>!</bold></green>]</gray> <white>Viiveesi palvelimelle: <yellow>" + ping + "</yellow> <yellow>millisekuntia</yellow></white>"));
        }
    }

    private void sendTargetPing(CommandSource sender, Player target) {
        long ping = target.getPing();
        if (ping == -1) {
            sender.sendMessage(toMM("<gray>[<red><bold>!</bold></red>]</gray> <white>Pelaajan <yellow>" + target.getUsername() + "</yellow> viivettä ei olla vielä laskettu, odota hetki.</white>"));
        } else {
            sender.sendMessage(toMM("<gray>[<green><bold>!</bold></green>]</gray> <white>Pelaajan <yellow>" + target.getUsername() + "</yellow> viive palvelimelle: <yellow>" + ping + "</yellow> <yellow>millisekuntia</yellow></white>"));
        }
    }
}
