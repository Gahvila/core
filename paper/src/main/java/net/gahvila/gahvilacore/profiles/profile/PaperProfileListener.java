package net.gahvila.gahvilacore.profiles.profile;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.network.ChannelConstants;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/**
 * Receives profile state sync messages from Velocity (currently TPA toggle state)
 * so backend gameplay commands like /tpa have instant access without blocking,
 * with a shared MariaDB fallback if Velocity sync hasn't arrived yet.
 */
public class PaperProfileListener implements Listener, PluginMessageListener {

    private static final Map<UUID, Boolean> TPA_ENABLED_CACHE = new ConcurrentHashMap<>();
    private static volatile PlayerDataRepository repositoryRef;
    private static volatile MariaDbManager dbManagerRef;

    private final GahvilaCore plugin;

    public PaperProfileListener(GahvilaCore plugin, PlayerDataRepository repository, MariaDbManager dbManager) {
        this.plugin = plugin;
        repositoryRef = repository;
        dbManagerRef = dbManager;
    }

    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, @NotNull byte[] message) {
        if (!ChannelConstants.PROFILE_CHANNEL.equals(channel) || message.length == 0) {
            return;
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String action = in.readUTF();
            if (ChannelConstants.PROFILE_TPA_SYNC_ACTION.equals(action)) {
                long mostSig = in.readLong();
                long leastSig = in.readLong();
                boolean enabled = in.readBoolean();
                UUID uuid = new UUID(mostSig, leastSig);
                TPA_ENABLED_CACHE.put(uuid, enabled);
            } else if (ChannelConstants.PROFILE_LANGUAGE_SYNC_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                String code = in.readUTF();
                GahvilaLang.setCached(uuid, Language.fromCode(code));
            } else if (ChannelConstants.PROFILE_OPEN_PARTICLES_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player target = Bukkit.getPlayer(uuid);
                    if (target != null && target.isOnline()) {
                        plugin.openParticleMenu(target);
                    }
                });
            } else if (ChannelConstants.PROFILE_OPEN_PETS_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player target = Bukkit.getPlayer(uuid);
                    if (target != null && target.isOnline()) {
                        plugin.openPetMenu(target);
                    }
                });
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to handle profile sync message from Velocity: " + e.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerJoin(PlayerJoinEvent event) {
        preloadAsync(event.getPlayer());
    }

    public void preloadAsync(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (TPA_ENABLED_CACHE.containsKey(uuid)) {
            return;
        }
        PlayerDataRepository repo = repositoryRef;
        MariaDbManager db = dbManagerRef;
        if (repo == null || !repo.isAvailable() || db == null) {
            return;
        }
        try {
            db.getExecutor().execute(() -> {
                boolean resolved = repo.loadTpaEnabledSync(uuid, true);
                String langCode = repo.loadLanguageSync(uuid, Language.DEFAULT.code());
                if (player.isOnline()) {
                    TPA_ENABLED_CACHE.putIfAbsent(uuid, resolved);
                    GahvilaLang.setCachedIfAbsent(uuid, Language.fromCode(langCode));
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    public static boolean isTpaEnabled(Player player) {
        if (player == null) {
            return true;
        }
        UUID uuid = player.getUniqueId();
        Boolean cached = TPA_ENABLED_CACHE.get(uuid);
        if (cached != null) {
            return cached;
        }

        PlayerDataRepository repo = repositoryRef;
        boolean resolved = (repo != null && repo.isAvailable()) ? repo.loadTpaEnabledSync(uuid, true) : true;
        TPA_ENABLED_CACHE.put(uuid, resolved);
        return resolved;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        TPA_ENABLED_CACHE.remove(uuid);
        GahvilaLang.clear(uuid);
    }
}
