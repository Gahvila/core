package net.gahvila.gahvilacore.minestom.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Root configuration for the standalone GahvilaCore Minestom server ({@code server.json}).
 */
public final class GahvilaServerConfig {

    private static final Logger LOGGER = LoggerFactory.getLogger(GahvilaServerConfig.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public String serverName = "minestom";
    public String host = "0.0.0.0";
    public int port = 25565;

    /**
     * Proxy forwarding mode: "NONE", "VELOCITY", or "BUNGEECORD".
     */
    public String proxyMode = "VELOCITY";
    public String velocitySecret = "";
    public boolean onlineMode = false;

    /**
     * Server chunk &amp; entity view distance and runtime network/tick tuning (applied before MinecraftServer.init).
     */
    public int chunkViewDistance = 12;
    public int entityViewDistance = 12;
    public int entitySynchronizationTicks = 400;
    public long keepAliveKickMs = 30_000L;
    public int dispatcherThreads = 0;
    /**
     * Packet compression threshold (0 disables compression; recommended when behind Velocity on localhost/LAN).
     */
    public int compressionThreshold = 0;
    /**
     * TCP socket send buffer size in bytes (1 MiB default prevents stalls on initial chunk/board bursts).
     */
    public int socketSendBufferSize = 1_048_576;
    /**
     * Multiplier for Minestom's adaptive chunk batch queue after the client's first batch ack.
     */
    public float chunkQueueMultiplier = 2.0f;

    /**
     * Host directories &amp; shared subsystems.
     */
    public String pluginsFolder = "plugins";
    public String configFolder = "config";
    public String gahvilaCoreFolder = "config/gahvilacore";
    public boolean enableLuckPerms = true;
    public String luckPermsFolder = "config/luckperms";
    public String whitelistFile = "whitelist.json";
    public boolean fallbackVoidWorld = true;

    /**
     * Admin player usernames or UUID strings granted operator/admin fallback permissions.
     */
    public List<String> admins = new ArrayList<>();

    /**
     * MiniMessage feedback templates for command errors (supports optional {command} placeholder).
     */
    public String unknownCommandMessage = "<red>Tuntematon komento.</red>";
    public String noPermissionMessage = "<red>Sinulla ei ole oikeuksia tähän komentoon.</red>";
    public String invalidSyntaxMessage = "<red>Virheellinen komennon syntaksi.</red>";

    public LoggingConfig logging = new LoggingConfig();

    public static final class LoggingConfig {
        public String level = "INFO";
        public boolean logJoinsAndQuits = true;
        public boolean logPlayerIps = true;
        public boolean logCommands = true;
        public boolean logConsoleCommands = true;
        public boolean logChat = true;
        public boolean logServerTransfers = true;
        public boolean logLagWarnings = true;
        public long lagWarningThresholdMs = 100L;
        public int statusLogIntervalSeconds = 0;
    }

    public static GahvilaServerConfig loadOrCreate(Path path) {
        try {
            if (Files.exists(path)) {
                String json = Files.readString(path, StandardCharsets.UTF_8);
                GahvilaServerConfig loaded = GSON.fromJson(json, GahvilaServerConfig.class);
                if (loaded != null) {
                    sanitize(loaded);
                    return loaded;
                }
            }
            GahvilaServerConfig defaults = new GahvilaServerConfig();
            if (path.getParent() != null) {
                Files.createDirectories(path.getParent());
            }
            Files.writeString(path, GSON.toJson(defaults), StandardCharsets.UTF_8);
            return defaults;
        } catch (IOException ex) {
            LOGGER.error("Failed to load or write {}: {}", path, ex.getMessage());
            return new GahvilaServerConfig();
        }
    }

    private static void sanitize(GahvilaServerConfig c) {
        if (c.serverName == null || c.serverName.isBlank()) {
            c.serverName = "minestom";
        }
        if (c.host == null || c.host.isBlank()) {
            c.host = "0.0.0.0";
        }
        if (c.port <= 0 || c.port > 65535) {
            c.port = 25565;
        }
        if (c.proxyMode == null || c.proxyMode.isBlank()) {
            c.proxyMode = "VELOCITY";
        }
        if (c.velocitySecret == null) {
            c.velocitySecret = "";
        }
        if (c.admins == null) {
            c.admins = new ArrayList<>();
        }
        if (c.pluginsFolder == null || c.pluginsFolder.isBlank()) {
            c.pluginsFolder = "plugins";
        }
        if (c.configFolder == null || c.configFolder.isBlank()) {
            c.configFolder = "config";
        }
        if (c.gahvilaCoreFolder == null || c.gahvilaCoreFolder.isBlank()) {
            c.gahvilaCoreFolder = "config/gahvilacore";
        }
        if (c.luckPermsFolder == null || c.luckPermsFolder.isBlank()) {
            c.luckPermsFolder = "config/luckperms";
        }
        if (c.whitelistFile == null || c.whitelistFile.isBlank()) {
            c.whitelistFile = "whitelist.json";
        }
        if (c.chunkViewDistance < 2 || c.chunkViewDistance > 32) {
            c.chunkViewDistance = 12;
        }
        if (c.entityViewDistance < 2 || c.entityViewDistance > 32) {
            c.entityViewDistance = 12;
        }
        if (c.entitySynchronizationTicks < 20) {
            c.entitySynchronizationTicks = 400;
        }
        if (c.keepAliveKickMs < 10_000L) {
            c.keepAliveKickMs = 30_000L;
        }
        if (c.dispatcherThreads < 0) {
            c.dispatcherThreads = 0;
        }
        if (c.compressionThreshold < 0) {
            c.compressionThreshold = 0;
        }
        if (c.socketSendBufferSize < 65_536) {
            c.socketSendBufferSize = 1_048_576;
        }
        if (!Float.isFinite(c.chunkQueueMultiplier) || c.chunkQueueMultiplier <= 0.0f) {
            c.chunkQueueMultiplier = 2.0f;
        }
        if (c.unknownCommandMessage == null || c.unknownCommandMessage.isBlank()) {
            c.unknownCommandMessage = "<red>Tuntematon komento.</red>";
        }
        if (c.noPermissionMessage == null || c.noPermissionMessage.isBlank()) {
            c.noPermissionMessage = "<red>Sinulla ei ole oikeuksia tähän komentoon.</red>";
        }
        if (c.invalidSyntaxMessage == null || c.invalidSyntaxMessage.isBlank()) {
            c.invalidSyntaxMessage = "<red>Virheellinen komennon syntaksi.</red>";
        }
        if (c.logging == null) {
            c.logging = new LoggingConfig();
        }
        if (c.logging.level == null || c.logging.level.isBlank()) {
            c.logging.level = "INFO";
        }
        if (c.logging.lagWarningThresholdMs < 50L) {
            c.logging.lagWarningThresholdMs = 100L;
        }
        if (c.logging.statusLogIntervalSeconds < 0) {
            c.logging.statusLogIntervalSeconds = 0;
        }
    }
}
