package net.gahvila.gahvilacore.minestom.server.whitelist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.GahvilaCorePermissions;
import net.gahvila.gahvilacore.minestom.permission.PermissionResult;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.AsyncPlayerPreLoginEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * JSON-backed server whitelist ({@code whitelist.json}) with UUID + username matching,
 * automatic UUID backfill on join, admin/LuckPerms bypass, optional online enforcement,
 * and MiniMessage kick screen.
 */
public final class WhitelistManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(WhitelistManager.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String DEFAULT_KICK_MESSAGE = "<red>Et ole palvelimen sallittujen listalla (whitelist)!</red>";

    private final Path whitelistFile;
    private final GahvilaCoreMinestom core;

    private WhitelistConfig config = new WhitelistConfig();

    public WhitelistManager(Path whitelistFile, GahvilaCoreMinestom core) {
        this.whitelistFile = whitelistFile;
        this.core = core;
    }

    public Path getWhitelistFile() {
        return whitelistFile;
    }

    public synchronized void load() {
        try {
            if (whitelistFile.getParent() != null) {
                Files.createDirectories(whitelistFile.getParent());
            }
            if (Files.notExists(whitelistFile)) {
                this.config = new WhitelistConfig();
                save();
                LOGGER.info("[Whitelist] Created default {} (enabled={}).", whitelistFile, config.enabled);
            } else {
                String json = Files.readString(whitelistFile, StandardCharsets.UTF_8);
                WhitelistConfig loaded = GSON.fromJson(json, WhitelistConfig.class);
                this.config = loaded != null ? loaded : new WhitelistConfig();
                if (this.config.entries == null) {
                    this.config.entries = new ArrayList<>();
                }
                if (this.config.kickMessage == null || this.config.kickMessage.isBlank()) {
                    this.config.kickMessage = DEFAULT_KICK_MESSAGE;
                }
                LOGGER.info("[Whitelist] Loaded {} (enabled={}, entries={}).",
                        whitelistFile, config.enabled, config.entries.size());
            }
        } catch (IOException ex) {
            LOGGER.error("[Whitelist] Failed loading {}: {}", whitelistFile, ex.getMessage());
            this.config = new WhitelistConfig();
        }
    }

    public synchronized void save() {
        try {
            if (whitelistFile.getParent() != null) {
                Files.createDirectories(whitelistFile.getParent());
            }
            Files.writeString(whitelistFile, GSON.toJson(config), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            LOGGER.error("[Whitelist] Failed saving {}: {}", whitelistFile, ex.getMessage());
        }
    }

    public void register(GlobalEventHandler events) {
        // Priority 100 ensures LuckPerms's priority 0 pre-login listener finishes loading User data first.
        EventNode<Event> whitelistNode = EventNode.all("gahvila-whitelist").setPriority(100);
        whitelistNode.addListener(AsyncPlayerPreLoginEvent.class, event -> {
            if (!event.getConnection().isOnline()) {
                return;
            }
            UUID uuid = event.getGameProfile().uuid();
            String username = event.getGameProfile().name();
            if (!checkAndBackfillOnJoin(uuid, username)) {
                LOGGER.info("[Whitelist] Denied connection from {} ({})", username, uuid);
                event.getConnection().kick(getKickMessageComponent());
                core.getPermissionService().cleanupPreLoginUser(uuid);
            }
        });
        events.addChild(whitelistNode);
    }

    public synchronized boolean isEnabled() {
        return config.enabled;
    }

    public synchronized boolean isEnforceOnEnable() {
        return config.enforceOnEnable;
    }

    public synchronized boolean isAllowAdmins() {
        return config.allowAdmins;
    }

    public synchronized String getKickMessageRaw() {
        return config.kickMessage;
    }

    public synchronized Component getKickMessageComponent() {
        return toMM(config.kickMessage != null && !config.kickMessage.isBlank()
                ? config.kickMessage
                : DEFAULT_KICK_MESSAGE);
    }

    public synchronized List<WhitelistEntry> getEntries() {
        List<WhitelistEntry> copy = new ArrayList<>(config.entries.size());
        for (WhitelistEntry e : config.entries) {
            copy.add(new WhitelistEntry(e.name, e.uuid));
        }
        return Collections.unmodifiableList(copy);
    }

    public synchronized int setEnabled(boolean enabled) {
        config.enabled = enabled;
        save();
        if (enabled && config.enforceOnEnable) {
            return kickDisallowedOnlinePlayers();
        }
        return 0;
    }

    public synchronized void setEnforceOnEnable(boolean enforce) {
        config.enforceOnEnable = enforce;
        save();
    }

    public synchronized void setKickMessage(String miniMessage) {
        config.kickMessage = (miniMessage == null || miniMessage.isBlank())
                ? DEFAULT_KICK_MESSAGE
                : miniMessage.trim();
        save();
    }

    public synchronized boolean add(String nameOrUuid) {
        if (nameOrUuid == null || nameOrUuid.isBlank()) {
            return false;
        }
        String input = nameOrUuid.trim();
        UUID parsedUuid = tryParseUuid(input);

        Player online = null;
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if ((parsedUuid != null && p.getUuid().equals(parsedUuid))
                    || p.getUsername().equalsIgnoreCase(input)) {
                online = p;
                break;
            }
        }

        String targetName = online != null ? online.getUsername() : (parsedUuid == null ? input : null);
        String targetUuid = online != null ? online.getUuid().toString() : (parsedUuid != null ? parsedUuid.toString() : null);

        for (WhitelistEntry existing : config.entries) {
            boolean uuidMatch = targetUuid != null && existing.uuid != null
                    && existing.uuid.equalsIgnoreCase(targetUuid);
            boolean nameMatch = targetName != null && existing.name != null
                    && existing.name.equalsIgnoreCase(targetName);
            if (uuidMatch || nameMatch) {
                boolean updated = false;
                if (existing.uuid == null && targetUuid != null) {
                    existing.uuid = targetUuid;
                    updated = true;
                }
                if (targetName != null && (existing.name == null || !existing.name.equals(targetName))) {
                    existing.name = targetName;
                    updated = true;
                }
                if (updated) {
                    save();
                }
                return updated;
            }
        }

        config.entries.add(new WhitelistEntry(targetName, targetUuid));
        save();
        return true;
    }

    public synchronized boolean remove(String nameOrUuid) {
        if (nameOrUuid == null || nameOrUuid.isBlank()) {
            return false;
        }
        String input = nameOrUuid.trim();
        UUID parsedUuid = tryParseUuid(input);

        boolean removed = config.entries.removeIf(e ->
                (parsedUuid != null && e.uuid != null && e.uuid.equalsIgnoreCase(parsedUuid.toString()))
                        || (e.name != null && e.name.equalsIgnoreCase(input))
                        || (e.uuid != null && e.uuid.equalsIgnoreCase(input))
        );
        if (removed) {
            save();
            if (config.enabled && config.enforceOnEnable) {
                kickDisallowedOnlinePlayers();
            }
        }
        return removed;
    }

    private boolean hasBypass(UUID uuid, @Nullable String username) {
        if (config.allowAdmins) {
            return core.hasPermission(uuid, username, GahvilaCorePermissions.WHITELIST_BYPASS)
                    || core.hasPermission(uuid, username, GahvilaCorePermissions.COMMAND_ADMIN)
                    || core.hasPermission(uuid, username, GahvilaCorePermissions.SERVER_ADMIN);
        }
        return core.checkPermission(uuid, GahvilaCorePermissions.WHITELIST_BYPASS) == PermissionResult.TRUE;
    }

    private boolean hasBypass(Player player) {
        if (config.allowAdmins) {
            return core.hasPermission(player, GahvilaCorePermissions.WHITELIST_BYPASS)
                    || core.hasPermission(player, GahvilaCorePermissions.COMMAND_ADMIN)
                    || core.hasPermission(player, GahvilaCorePermissions.SERVER_ADMIN);
        }
        return core.checkPermission(player, GahvilaCorePermissions.WHITELIST_BYPASS) == PermissionResult.TRUE;
    }

    public synchronized boolean isAllowed(UUID uuid, String username) {
        if (!config.enabled) {
            return true;
        }
        if (hasBypass(uuid, username)) {
            return true;
        }
        String uuidStr = uuid != null ? uuid.toString() : null;
        for (WhitelistEntry entry : config.entries) {
            if (uuidStr != null && entry.uuid != null && entry.uuid.equalsIgnoreCase(uuidStr)) {
                return true;
            }
            if (username != null && entry.name != null && entry.name.equalsIgnoreCase(username)) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean isAllowed(Player player) {
        if (!config.enabled) {
            return true;
        }
        if (hasBypass(player)) {
            return true;
        }
        return isAllowed(player.getUuid(), player.getUsername());
    }

    private synchronized boolean checkAndBackfillOnJoin(UUID uuid, String username) {
        if (!config.enabled) {
            return true;
        }
        if (hasBypass(uuid, username)) {
            return true;
        }
        String uuidStr = uuid != null ? uuid.toString() : null;
        for (WhitelistEntry entry : config.entries) {
            if (uuidStr != null && entry.uuid != null && entry.uuid.equalsIgnoreCase(uuidStr)) {
                if (username != null && (entry.name == null || !entry.name.equals(username))) {
                    entry.name = username;
                    save();
                }
                return true;
            }
            if (username != null && entry.name != null && entry.name.equalsIgnoreCase(username)) {
                if (uuidStr != null && (entry.uuid == null || !entry.uuid.equalsIgnoreCase(uuidStr))) {
                    entry.uuid = uuidStr;
                    entry.name = username;
                    save();
                }
                return true;
            }
        }
        return false;
    }

    public synchronized int kickDisallowedOnlinePlayers() {
        if (!config.enabled) {
            return 0;
        }
        Component kickMsg = getKickMessageComponent();
        int kicked = 0;
        for (Player player : new ArrayList<>(MinecraftServer.getConnectionManager().getOnlinePlayers())) {
            if (!isAllowed(player)) {
                player.kick(kickMsg);
                kicked++;
            }
        }
        return kicked;
    }

    private static @Nullable UUID tryParseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static final class WhitelistConfig {
        public boolean enabled = false;
        public boolean enforceOnEnable = false;
        public boolean allowAdmins = true;
        public String kickMessage = DEFAULT_KICK_MESSAGE;
        public List<WhitelistEntry> entries = new ArrayList<>();
    }

    public static final class WhitelistEntry {
        public @Nullable String name;
        public @Nullable String uuid;

        public WhitelistEntry() {
        }

        public WhitelistEntry(@Nullable String name, @Nullable String uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }
}
