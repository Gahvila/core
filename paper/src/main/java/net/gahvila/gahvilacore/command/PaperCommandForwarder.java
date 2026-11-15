package net.gahvila.gahvilacore.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.List;

/**
 * Dispatches player commands to the Velocity proxy over the gahvila:command channel.
 * No PlayerCommandPreprocessEvent or command interception is used.
 */
public class PaperCommandForwarder {

    public static final String COMMAND_CHANNEL = "gahvila:command";

    private final GahvilaCore plugin;

    public PaperCommandForwarder(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    public void registerCommands() {
        // Register an explicit /proxycmd command so commands can be forwarded to Velocity cleanly
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, commands -> {
            LiteralCommandNode<CommandSourceStack> proxyCmdNode = Commands.literal("proxycmd")
                    .then(Commands.argument("command", StringArgumentType.greedyString())
                            .executes(ctx -> {
                                if (ctx.getSource().getSender() instanceof Player player) {
                                    String cmd = StringArgumentType.getString(ctx, "command");
                                    dispatchProxyCommand(player, cmd);
                                }
                                return Command.SINGLE_SUCCESS;
                            }))
                    .build();

            commands.registrar().register(proxyCmdNode, "Välitä komento Velocity-proxylle", List.of("proxy", "forwardproxy", "pcmd"));
        });
    }

    /**
     * Forwards a command to the Velocity proxy to be executed in the player's context.
     *
     * @param player the player on whose behalf the command is executed
     * @param commandLine the command line (e.g. "music" or "server survival")
     * @return true if successfully sent to the channel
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
            out.writeUTF("dispatch");
            out.writeUTF(player.getUniqueId().toString());
            out.writeUTF(clean);

            player.sendPluginMessage(plugin, COMMAND_CHANNEL, baos.toByteArray());
            return true;
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to dispatch proxy command for " + player.getName() + ": " + e.getMessage());
            return false;
        }
    }
}
