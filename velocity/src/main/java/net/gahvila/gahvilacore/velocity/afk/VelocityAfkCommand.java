package net.gahvila.gahvilacore.velocity.afk;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;

public class VelocityAfkCommand {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityAfkManager afkManager;

    public VelocityAfkCommand(GahvilaCoreVelocity plugin, ProxyServer server, VelocityAfkManager afkManager) {
        this.plugin = plugin;
        this.server = server;
        this.afkManager = afkManager;
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = LiteralArgumentBuilder.<CommandSource>literal("afk")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        boolean currentlyAfk = afkManager.isPlayerAfk(player);
                        afkManager.setPlayerAfk(player, !currentlyAfk);
                    }
                    return Command.SINGLE_SUCCESS;
                })
                .build();
        cmdMgr.register(cmdMgr.metaBuilder("afk").plugin(plugin).build(), new BrigadierCommand(node));
    }
}
