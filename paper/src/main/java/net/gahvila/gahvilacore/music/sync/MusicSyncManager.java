package net.gahvila.gahvilacore.music.sync;

import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.UUID;

/**
 * Paper adapter around {@link MusicSyncCore} for synchronized music playback metadata,
 * beat envelopes, extended 88-key InstrumentsPack status, and external mute sources.
 */
public class MusicSyncManager implements PluginMessageListener, Listener {

    public static final String MUSIC_SYNC_CHANNEL = MusicSyncCore.MUSIC_SYNC_CHANNEL;

    private final GahvilaCore plugin;
    private final MusicSyncCore core;

    public MusicSyncManager(GahvilaCore plugin) {
        this.plugin = plugin;
        this.core = new MusicSyncCore(this::sendPluginMessage, plugin.getSLF4JLogger());
    }

    private void sendPluginMessage(UUID uuid, byte[] payload) {
        Player player = Bukkit.getPlayer(uuid);
        if (player == null || !player.isOnline()) return;
        try {
            player.sendPluginMessage(plugin, MUSIC_SYNC_CHANNEL, payload);
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!MUSIC_SYNC_CHANNEL.equals(channel)) {
            return;
        }
        core.handleIncomingMessage(message);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                queryPackStatus(player);
            }
        }, 5L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        core.onPlayerQuit(event.getPlayer().getUniqueId());
    }

    public void queryPackStatus(Player player) {
        if (player == null || !player.isOnline()) return;
        core.queryPackStatus(player.getUniqueId());
    }

    public void tick() {
        core.tick(uuid -> {
            Player player = Bukkit.getPlayer(uuid);
            return player != null && player.isOnline();
        });
    }

    public MusicSyncState getSyncState(UUID uuid) {
        return core.getSyncState(uuid);
    }

    public MusicSyncState getSyncState(Player player) {
        return player != null ? core.getSyncState(player.getUniqueId()) : core.getSyncState(null);
    }

    public void setExternalMusicMute(UUID uuid, String source, boolean muted) {
        core.setExternalMusicMute(uuid, source, muted);
    }

    public boolean isExternalMusicMuted(UUID uuid) {
        return core.isExternalMusicMuted(uuid);
    }
}
