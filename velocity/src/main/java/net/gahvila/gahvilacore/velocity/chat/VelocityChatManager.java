package net.gahvila.gahvilacore.velocity.chat;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.utils.ChatLinkUtils;
import net.gahvila.gahvilacore.velocity.discord.VelocityDiscordManager;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixManager;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileManager;
import net.gahvila.gahvilacore.velocity.punish.PunishmentMessages;
import net.gahvila.gahvilacore.velocity.punish.VelocityPunishmentManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.slf4j.Logger;

import java.nio.file.Path;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Global proxy chat formatter and broadcaster using Velocity's PlayerChatEvent.
 * Relies on SignedVelocity to safely cancel backend forwarding without invalidating chat chains.
 */
public class VelocityChatManager {

    private static final String DEFAULT_FORMAT = "%gahvilacore_prefixandname% <yellow>»</yellow><reset> <message>";

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final VelocityDiscordManager discordManager;
    private final VelocityPrefixManager prefixManager;
    private final VelocityProfileManager profileManager;
    private volatile VelocityPunishmentManager punishmentManager;

    private volatile boolean enabled = true;
    private volatile boolean formatLinks = true;
    private volatile String format = DEFAULT_FORMAT;

    public VelocityChatManager(
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            VelocityDiscordManager discordManager,
            VelocityPrefixManager prefixManager,
            VelocityProfileManager profileManager
    ) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.discordManager = discordManager;
        this.prefixManager = prefixManager;
        this.profileManager = profileManager;
    }

    public void setPunishmentManager(VelocityPunishmentManager punishmentManager) {
        this.punishmentManager = punishmentManager;
    }

    public void init() {
        loadConfig();
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("chat.enabled", true);
            this.formatLinks = config.getOrDefault("chat.format-links", true);
            this.format = config.getOrDefault("chat.format", DEFAULT_FORMAT);
        } catch (Exception e) {
            logger.warn("Failed to load chat configuration: {}", e.getMessage());
        }
    }

    public void reload() {
        loadConfig();
    }

    public boolean isEnabled() {
        return enabled;
    }

    @Subscribe(order = PostOrder.LATE)
    public void onPlayerChat(PlayerChatEvent event) {
        if (!enabled || !event.getResult().isAllowed()) {
            return;
        }

        // SignedVelocity ensures backend servers honor this denial without kicking for chat chain sync
        event.setResult(PlayerChatEvent.ChatResult.denied());
        broadcastChat(event.getPlayer(), event.getMessage(), null);
    }

    /**
     * Handles chat sent by a player being held in {@code VelocityReconnectManager} while a backend server restarts.
     * Honors active mutes without touching the severed backend connection.
     */
    public void handleHeldChat(Player player, String rawMessage, String targetServerName) {
        if (!enabled || player == null || rawMessage == null || rawMessage.isBlank()) {
            return;
        }

        VelocityPunishmentManager pm = this.punishmentManager;
        if (pm != null && pm.isActiveEnforcement()) {
            var mute = pm.getActiveMute(player);
            if (mute != null) {
                player.sendMessage(PunishmentMessages.muteLayout(mute));
                return;
            }
        }

        broadcastChat(player, rawMessage, targetServerName);
    }

    public void broadcastChat(Player player, String rawMessage, String serverNameOverride) {
        if (!enabled || player == null || rawMessage == null) {
            return;
        }

        String safeMessage = player.hasPermission("gahvilacore.chat.color")
                ? rawMessage
                : MiniMessage.miniMessage().escapeTags(rawMessage);

        if (formatLinks) {
            safeMessage = ChatLinkUtils.formatLinks(safeMessage);
        }

        String prefixAndName = prefixManager != null ? prefixManager.generatePrefixAndName(player) : player.getUsername();
        String prefix = prefixManager != null ? prefixManager.generatePrefix(player) : "";
        String serverName = (serverNameOverride != null && !serverNameOverride.isBlank())
                ? serverNameOverride
                : player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");

        String formattedMiniMessage = format
                .replace("%gahvilacore_prefixandname%", prefixAndName)
                .replace("<prefix_and_name>", prefixAndName)
                .replace("<prefix>", prefix)
                .replace("<name>", player.getUsername())
                .replace("<server>", serverName)
                .replace("<message>", safeMessage);

        Component chatComponent = toMM(formattedMiniMessage);

        for (Player target : server.getAllPlayers()) {
            target.sendMessage(chatComponent);
        }
        server.getConsoleCommandSource().sendMessage(chatComponent);

        if (discordManager != null && (profileManager == null || profileManager.isDiscordEnabled(player.getUniqueId()))) {
            discordManager.onPlayerChat(player.getUniqueId(), player.getUsername(), rawMessage, formattedMiniMessage);
        }
    }
}
