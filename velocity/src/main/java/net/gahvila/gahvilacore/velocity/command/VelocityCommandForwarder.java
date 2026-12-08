package net.gahvila.gahvilacore.velocity.command;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class VelocityCommandForwarder {

    public static final MinecraftChannelIdentifier COMMAND_CHANNEL = MinecraftChannelIdentifier.from("gahvila:command");

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private boolean enabled = true;
    private final Set<String> allowedCommands = ConcurrentHashMap.newKeySet();
    private final Map<UUID, RateLimitEntry> rateLimits = new ConcurrentHashMap<>();

    private static class RateLimitEntry {
        long timestamp = System.currentTimeMillis();
        int count = 0;
    }

    public VelocityCommandForwarder(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger, Path dataDirectory) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    public void registerChannel() {
        loadConfig();
        server.getChannelRegistrar().register(COMMAND_CHANNEL);
    }

    public synchronized void loadConfig() {
        Yaml config = new Yaml("config.yml", dataDirectory.toString());
        this.enabled = config.getOrDefault("command-forwarder.enabled", true);

        List<String> list = config.getStringList("command-forwarder.allowed-commands");
        Set<String> newAllowed = new HashSet<>();
        if (list != null && !list.isEmpty()) {
            for (String cmd : list) {
                if (cmd != null && !cmd.isBlank()) {
                    newAllowed.add(cmd.trim().toLowerCase(Locale.ROOT));
                }
            }
        } else {
            // Default safe commands
            newAllowed.addAll(List.of(
                    "music", "server", "servers", "survival", "aula", "hub", "lobby",
                    "profile", "profiili", "lang", "language", "kieli", "prefix", "afk", "playtime", "golikot",
                    "tpatoggle",
                    "discord", "rules", "ping", "msg", "tell", "w", "r", "reply"));
        }

        this.allowedCommands.clear();
        this.allowedCommands.addAll(newAllowed);
    }

    public void reload() {
        loadConfig();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(COMMAND_CHANNEL)) {
            return;
        }

        // Always intercept so payload is not forwarded to the player client
        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!enabled) {
            return;
        }

        // SECURITY CHECK 1: Ensure message originates from an authenticated backend
        // ServerConnection
        if (!(event.getSource() instanceof ServerConnection conn)) {
            logger.warn("Rejected command forward: packet did not originate from a backend ServerConnection.");
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()));
            String action = in.readUTF();

            if (!"dispatch".equals(action)) {
                return;
            }

            UUID playerUuid = UUID.fromString(in.readUTF());
            String commandLine = in.readUTF().trim();

            Player player = conn.getPlayer();

            // SECURITY CHECK 2: Player UUID in payload must match the player on this
            // ServerConnection
            if (!player.getUniqueId().equals(playerUuid)) {
                logger.warn(
                        "Rejected command forward: UUID mismatch. Payload UUID '{}' does not match connection player '{}' ({})",
                        playerUuid, player.getUsername(), player.getUniqueId());
                return;
            }

            // Clean leading slashes
            while (commandLine.startsWith("/")) {
                commandLine = commandLine.substring(1).trim();
            }

            if (commandLine.isEmpty()) {
                return;
            }

            // SECURITY CHECK 3: Length sanity check
            if (commandLine.length() > 256) {
                logger.warn("Rejected command forward from {}: command length exceeds 256 characters.",
                        player.getUsername());
                return;
            }

            // SECURITY CHECK 4: Rate limit (max 5 commands per second per player)
            if (isRateLimited(player.getUniqueId())) {
                logger.warn("Rejected command forward from {}: rate limit exceeded.", player.getUsername());
                return;
            }

            // SECURITY CHECK 5: Command whitelist validation
            String baseCommand = commandLine.split("\\s+")[0].toLowerCase(Locale.ROOT);
            if (!allowedCommands.contains(baseCommand)) {
                logger.warn(
                        "Blocked forwarded command '{}' from server '{}' for player {} (not in command-forwarder.allowed-commands whitelist).",
                        baseCommand, conn.getServerInfo().getName(), player.getUsername());
                return;
            }

            // Execute the command on the proxy on behalf of the player
            final String finalCommand = commandLine;
            server.getCommandManager().executeAsync(player, finalCommand);

        } catch (Exception e) {
            logger.error("Failed to parse command forward packet: {}", e.getMessage(), e);
        }
    }

    private boolean isRateLimited(UUID playerUuid) {
        long now = System.currentTimeMillis();
        RateLimitEntry entry = rateLimits.computeIfAbsent(playerUuid, k -> new RateLimitEntry());
        synchronized (entry) {
            if (now - entry.timestamp > 1000L) {
                entry.timestamp = now;
                entry.count = 1;
                return false;
            } else {
                entry.count++;
                return entry.count > 5;
            }
        }
    }
}
