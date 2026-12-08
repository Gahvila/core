package net.gahvila.gahvilacore.minestom.command;

import net.gahvila.gahvilacore.network.ChannelConstants;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.entity.Player;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

/**
 * Dispatches player commands to the Velocity proxy over {@code gahvila:command} using the exact same
 * wire protocol as {@code PaperCommandForwarder}.
 */
public class MinestomCommandForwarder {

    public static final String COMMAND_CHANNEL = ChannelConstants.COMMAND_CHANNEL;

    private final Logger logger;
    private Command proxyCmdCommand;

    public MinestomCommandForwarder(Logger logger) {
        this.logger = logger;
    }

    public void registerCommand() {
        if (proxyCmdCommand != null) {
            return;
        }
        Command cmd = new Command("proxycmd", "proxy", "forwardproxy", "pcmd");
        var arg = ArgumentType.StringArray("command");
        cmd.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                String[] parts = context.get(arg);
                if (parts != null && parts.length > 0) {
                    dispatchProxyCommand(player, String.join(" ", parts));
                }
            }
        }, arg);
        MinecraftServer.getCommandManager().register(cmd);
        this.proxyCmdCommand = cmd;
    }

    public void unregisterCommand() {
        if (proxyCmdCommand != null) {
            try {
                MinecraftServer.getCommandManager().unregister(proxyCmdCommand);
            } catch (Exception ignored) {
            }
            proxyCmdCommand = null;
        }
    }

    /**
     * Forwards a command to the Velocity proxy to be executed in the player's context
     * (e.g. {@code "profile"}, {@code "music"}, {@code "server survival"}).
     */
    public boolean dispatchProxyCommand(Player player, String commandLine) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        if (commandLine == null || commandLine.isBlank()) {
            return false;
        }

        String clean = commandLine.trim();
        while (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        if (clean.isEmpty() || clean.length() > 256) {
            return false;
        }

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF(ChannelConstants.COMMAND_DISPATCH_ACTION);
            out.writeUTF(player.getUuid().toString());
            out.writeUTF(clean);

            player.sendPluginMessage(COMMAND_CHANNEL, baos.toByteArray());
            return true;
        } catch (Exception e) {
            logger.warn("Failed to dispatch proxy command for {}: {}", player.getUsername(), e.getMessage());
            return false;
        }
    }
}
