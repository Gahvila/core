package net.gahvila.gahvilacore.velocity.chat;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.gahvila.gahvilacore.velocity.discord.VelocityDiscordManager;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.UUID;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityChatManager {

    public static final MinecraftChannelIdentifier CHAT_CHANNEL = MinecraftChannelIdentifier.from("gahvila:chat");

    private final ProxyServer server;
    private final Logger logger;
    private final VelocityDiscordManager discordManager;

    public VelocityChatManager(ProxyServer server, Logger logger, VelocityDiscordManager discordManager) {
        this.server = server;
        this.logger = logger;
        this.discordManager = discordManager;
    }

    public void registerChannel() {
        server.getChannelRegistrar().register(CHAT_CHANNEL);
    }

    public void reload() {
        // Chat manager reload if needed
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CHAT_CHANNEL)) {
            return;
        }

        // Tell Velocity not to forward this custom payload packet downstream to player
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection)) {
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()));
            String type = in.readUTF();

            if ("chat".equals(type)) {
                UUID uuid = UUID.fromString(in.readUTF());
                String username = in.readUTF();
                String formattedMiniMessage = in.readUTF();
                String rawMessage = in.readUTF();

                Component chatComponent = toMM(formattedMiniMessage);

                // Broadcast to all players on the proxy network
                for (Player p : server.getAllPlayers()) {
                    p.sendMessage(chatComponent);
                }

                // Log to proxy console
                server.getConsoleCommandSource().sendMessage(chatComponent);

                // Forward to Discord
                if (discordManager != null) {
                    var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                            ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                            : null;
                    if (pm == null || pm.isDiscordEnabled(uuid)) {
                        discordManager.onPlayerChat(uuid, username, rawMessage, formattedMiniMessage);
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Failed to parse chat plugin message: {}", e.getMessage(), e);
        }
    }
}

