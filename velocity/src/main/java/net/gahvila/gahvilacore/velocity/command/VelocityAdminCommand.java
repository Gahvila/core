package net.gahvila.gahvilacore.velocity.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityAdminCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;

    public VelocityAdminCommand(GahvilaCoreVelocity plugin, ProxyServer server) {
        this.plugin = plugin;
        this.server = server;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> gahvilaNode = createCommandNode("gahvilacorev");
        cmdMgr.register(cmdMgr.metaBuilder("gahvilacorev").build(), new BrigadierCommand(gahvilaNode));
    }

    private LiteralCommandNode<CommandSource> createCommandNode(String rootLiteral) {
        return LiteralArgumentBuilder.<CommandSource>literal(rootLiteral)
                .executes(ctx -> {
                    ctx.getSource().sendMessage(toMM("<yellow>GahvilaCore (Velocity)</yellow> <white>v3.0-SNAPSHOT</white>"));
                    ctx.getSource().sendMessage(toMM("<gray>Käytä: /" + rootLiteral + " reload</gray>"));
                    return Command.SINGLE_SUCCESS;
                })
                .then(LiteralArgumentBuilder.<CommandSource>literal("reload")
                        .requires(src -> src.hasPermission("gahvilacore.admin.reload"))
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM("<yellow>Ladataan GahvilaCoren asetuksia..."));
                            if (plugin.getVersionBlocker() != null) {
                                plugin.getVersionBlocker().loadAllowedVersions();
                            }
                            if (plugin.getDiscordManager() != null) {
                                plugin.getDiscordManager().reload();
                            }
                            if (plugin.getPrivateMessageCommand() != null) {
                                plugin.getPrivateMessageCommand().reload();
                            }
                            if (plugin.getSlashServerManager() != null) {
                                plugin.getSlashServerManager().reload();
                            }
                            if (plugin.getCommandForwarder() != null) {
                                plugin.getCommandForwarder().reload();
                            }
                            if (plugin.getMotdManager() != null) {
                                plugin.getMotdManager().reload();
                            }
                            if (plugin.getReconnectManager() != null) {
                                plugin.getReconnectManager().loadConfig();
                            }
                            if (plugin.getPunishmentManager() != null) {
                                plugin.getPunishmentManager().reload();
                            }
                            if (plugin.getChatManager() != null) {
                                plugin.getChatManager().reload();
                            }
                            if (plugin.getAfkManager() != null) {
                                plugin.getAfkManager().reload();
                            }
                            if (plugin.getCommandWhitelistManager() != null) {
                                plugin.getCommandWhitelistManager().reload();
                            }
                            if (plugin.getCurrencyManager() != null) {
                                plugin.getCurrencyManager().reload();
                            }
                            if (plugin.getRankShopManager() != null) {
                                plugin.getRankShopManager().reload();
                            }
                            if (plugin.getMusicManager() != null) {
                                plugin.getMusicManager().reloadConfig();
                                plugin.getMusicManager().loadSongs(time -> {
                                    ctx.getSource().sendMessage(toMM("<green>Asetukset ja musiikit ladattu onnistuneesti (" + time + " ms)."));
                                });
                            } else {
                                ctx.getSource().sendMessage(toMM("<green>Asetukset ladattu onnistuneesti."));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }
}
