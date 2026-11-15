package net.gahvila.gahvilacore.Profiles.Profile;

import de.leonhard.storage.Json;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.CachedMetaData;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.MetaNode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class ProfileSettingsManager {

    public static final String PROFILE_CHANNEL = "gahvila:profile";

    public static final String META_DISCORD = "profile_discord_enabled";
    public static final String META_TPA = "profile_tpa_enabled";
    public static final String META_SPEAKER = "profile_speaker_enabled";
    public static final String META_GAHVILA_PACK = "profile_gahvila_pack_enabled";

    private final GahvilaCore plugin;
    private volatile Json playerData;
    private final Map<UUID, SettingsCache> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<List<PunishmentRecord>>> pendingPunishmentRequests = new ConcurrentHashMap<>();

    private Json getPlayerData() {
        Json data = this.playerData;
        if (data == null) {
            data = new Json("playerdata.json", plugin.getDataFolder() + "/data/");
            this.playerData = data;
        }
        return data;
    }

    public static class SettingsCache {
        public Boolean discordEnabled;
        public Boolean tpaEnabled;
        public Boolean speakerEnabled;
        public Boolean gahvilaPackEnabled;
    }

    public ProfileSettingsManager(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    public void invalidateCache(UUID uuid) {
        cache.remove(uuid);
    }

    private SettingsCache getCache(Player player) {
        return cache.computeIfAbsent(player.getUniqueId(), k -> new SettingsCache());
    }

    // --- Discord Setting ---
    public boolean isDiscordEnabled(Player player) {
        SettingsCache sc = getCache(player);
        if (sc.discordEnabled != null) return sc.discordEnabled;

        boolean val = getMetaBoolean(player, META_DISCORD, true);
        sc.discordEnabled = val;
        return val;
    }

    public void setDiscordEnabled(Player player, boolean enabled) {
        getCache(player).discordEnabled = enabled;
        setMeta(player, META_DISCORD, String.valueOf(enabled));
        syncSettingsToVelocity(player);
    }

    public boolean toggleDiscordEnabled(Player player) {
        boolean newVal = !isDiscordEnabled(player);
        setDiscordEnabled(player, newVal);
        return newVal;
    }

    // --- TPA Setting ---
    public boolean isTpaEnabled(Player player) {
        SettingsCache sc = getCache(player);
        if (sc.tpaEnabled != null) return sc.tpaEnabled;

        // Check LuckPerms meta first, then fallback to playerdata.json if needed
        String metaVal = getMetaValue(player, META_TPA);
        boolean val;
        if (metaVal != null) {
            val = Boolean.parseBoolean(metaVal);
        } else {
            // Check legacy playerdata.json tpaDisabled
            String key = player.getUniqueId() + ".tpaDisabled";
            boolean tpaDisabled = getPlayerData().contains(key) && getPlayerData().getBoolean(key);
            val = !tpaDisabled;
        }

        sc.tpaEnabled = val;
        return val;
    }

    public void setTpaEnabled(Player player, boolean enabled) {
        getCache(player).tpaEnabled = enabled;
        setMeta(player, META_TPA, String.valueOf(enabled));

        // Also update playerdata.json for backwards compatibility with TeleportCommands
        try {
            getPlayerData().set(player.getUniqueId() + ".tpaDisabled", !enabled);
        } catch (Exception ignored) {}
    }

    public boolean toggleTpaEnabled(Player player) {
        boolean newVal = !isTpaEnabled(player);
        setTpaEnabled(player, newVal);
        return newVal;
    }

    // --- Speaker Setting ---
    public boolean isSpeakerEnabled(Player player) {
        SettingsCache sc = getCache(player);
        if (sc.speakerEnabled != null) return sc.speakerEnabled;

        boolean val = getMetaBoolean(player, META_SPEAKER, true);
        sc.speakerEnabled = val;
        return val;
    }

    public void setSpeakerEnabled(Player player, boolean enabled) {
        getCache(player).speakerEnabled = enabled;
        setMeta(player, META_SPEAKER, String.valueOf(enabled));
        syncSettingsToVelocity(player);
    }

    public boolean toggleSpeakerEnabled(Player player) {
        boolean newVal = !isSpeakerEnabled(player);
        setSpeakerEnabled(player, newVal);
        return newVal;
    }

    // --- Gahvila Pack Setting ---
    public boolean hasGahvilaPackSetting(Player player) {
        SettingsCache sc = getCache(player);
        if (sc.gahvilaPackEnabled != null) return true;
        return getMetaValue(player, META_GAHVILA_PACK) != null;
    }

    public boolean isGahvilaPackEnabled(Player player) {
        SettingsCache sc = getCache(player);
        if (sc.gahvilaPackEnabled != null) return sc.gahvilaPackEnabled;

        String metaVal = getMetaValue(player, META_GAHVILA_PACK);
        if (metaVal == null) {
            return false;
        }
        boolean val = Boolean.parseBoolean(metaVal);
        sc.gahvilaPackEnabled = val;
        return val;
    }

    public void setGahvilaPackEnabled(Player player, boolean enabled) {
        getCache(player).gahvilaPackEnabled = enabled;
        setMeta(player, META_GAHVILA_PACK, String.valueOf(enabled));
        syncSettingsToVelocity(player);
    }

    public boolean toggleGahvilaPackEnabled(Player player) {
        boolean newVal = !isGahvilaPackEnabled(player);
        setGahvilaPackEnabled(player, newVal);
        return newVal;
    }

    // --- Sync to Velocity ---
    public void syncSettingsToVelocity(Player player) {
        if (player == null || !player.isOnline()) return;

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF("settings_update");
            out.writeUTF(player.getUniqueId().toString());
            out.writeBoolean(isDiscordEnabled(player));
            out.writeBoolean(isSpeakerEnabled(player));
            out.writeBoolean(isGahvilaPackEnabled(player));
            out.writeBoolean(hasGahvilaPackSetting(player));

            player.sendPluginMessage(plugin, PROFILE_CHANNEL, baos.toByteArray());
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to sync profile settings to Velocity: " + e.getMessage());
        }
    }

    // --- Punishments Request to Velocity ---
    public CompletableFuture<List<PunishmentRecord>> fetchPunishments(Player player) {
        CompletableFuture<List<PunishmentRecord>> future = new CompletableFuture<>();
        if (player == null || !player.isOnline()) {
            future.complete(Collections.emptyList());
            return future;
        }

        String requestId = UUID.randomUUID().toString();
        pendingPunishmentRequests.put(requestId, future);

        // Send request plugin message
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF("request_punishments");
            out.writeUTF(requestId);
            out.writeUTF(player.getUniqueId().toString());

            player.sendPluginMessage(plugin, PROFILE_CHANNEL, baos.toByteArray());
        } catch (Exception e) {
            pendingPunishmentRequests.remove(requestId);
            future.complete(Collections.emptyList());
            return future;
        }

        // Timeout fallback in 3.5 seconds (70 ticks)
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            CompletableFuture<List<PunishmentRecord>> pending = pendingPunishmentRequests.remove(requestId);
            if (pending != null && !pending.isDone()) {
                plugin.getLogger().warning("Punishment request " + requestId + " timed out after 3.5s");
                pending.complete(Collections.emptyList());
            }
        }, 70L);

        return future;
    }

    public void handlePunishmentsResponse(String requestId, List<PunishmentRecord> records) {
        CompletableFuture<List<PunishmentRecord>> future = pendingPunishmentRequests.remove(requestId);
        if (future != null) {
            future.complete(records != null ? records : Collections.emptyList());
        }
    }

    // --- LuckPerms Helpers ---
    private String getMetaValue(Player player, String key) {
        try {
            LuckPerms api = LuckPermsProvider.get();
            CachedMetaData metaData = api.getPlayerAdapter(Player.class).getMetaData(player);
            return metaData.getMetaValue(key);
        } catch (Throwable t) {
            return null;
        }
    }

    private boolean getMetaBoolean(Player player, String key, boolean defaultValue) {
        String val = getMetaValue(player, key);
        if (val == null) return defaultValue;
        return Boolean.parseBoolean(val);
    }

    private void setMeta(Player player, String key, String value) {
        try {
            LuckPerms api = LuckPermsProvider.get();
            User user = api.getPlayerAdapter(Player.class).getUser(player);
            MetaNode node = MetaNode.builder(key, value).build();
            user.data().clear(NodeType.META.predicate(mn -> mn.getMetaKey().equals(key)));
            user.data().add(node);
            api.getUserManager().saveUser(user);
        } catch (Throwable t) {
            plugin.getLogger().warning("Failed to save LuckPerms meta for " + player.getName() + ": " + t.getMessage());
        }
    }
}

