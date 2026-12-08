package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.sync.MusicSyncCore;
import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.slf4j.Logger;

import java.util.UUID;

/**
 * Minestom adapter around {@link MusicSyncCore} synchronizing Velocity music state,
 * audio beat envelopes, extended 88-key InstrumentsPack status, and external mute sources.
 */
public class MinestomMusicSyncManager {

    public static final String MUSIC_SYNC_CHANNEL = MusicSyncCore.MUSIC_SYNC_CHANNEL;

    private final MusicSyncCore core;
    private Task tickTask;

    public MinestomMusicSyncManager(Logger logger) {
        this.core = new MusicSyncCore(this::sendPluginMessage, logger);
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerPluginMessageEvent.class, event -> {
            if (MUSIC_SYNC_CHANNEL.equals(event.getIdentifier())) {
                core.handleIncomingMessage(event.getMessage());
            }
        });

        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) {
                return;
            }
            Player player = event.getPlayer();
            MinecraftServer.getSchedulerManager().buildTask(() -> {
                if (player.isOnline()) {
                    queryPackStatus(player);
                }
            }).delay(TaskSchedule.tick(5)).schedule();
        });

        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                core.onPlayerQuit(event.getPlayer().getUuid()));

        // Decay at TICK_END so TICK_START consumers (particles, pets) observe fresh beat flags before reset
        this.tickTask = MinecraftServer.getSchedulerManager().submitTask(() -> {
            tick();
            return TaskSchedule.tick(1);
        }, ExecutionType.TICK_END);

        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            queryPackStatus(player);
        }
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.clearAll();
    }

    private void sendPluginMessage(UUID uuid, byte[] payload) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
        if (player == null || !player.isOnline()) {
            return;
        }
        try {
            player.sendPluginMessage(MUSIC_SYNC_CHANNEL, payload);
            MinestomSoundDispatch.wakeSocketWriter(player);
        } catch (Exception ignored) {
        }
    }

    public void queryPackStatus(Player player) {
        if (player == null || !player.isOnline()) return;
        core.queryPackStatus(player.getUuid());
    }

    public void tick() {
        core.tick(uuid -> {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null && player.isOnline();
        });
    }

    public MusicSyncState getSyncState(UUID uuid) {
        return core.getSyncState(uuid);
    }

    public MusicSyncState getSyncState(Player player) {
        return player != null ? core.getSyncState(player.getUuid()) : core.getSyncState(null);
    }

    public void setExternalMusicMute(UUID uuid, String source, boolean muted) {
        core.setExternalMusicMute(uuid, source, muted);
    }

    public boolean isExternalMusicMuted(UUID uuid) {
        return core.isExternalMusicMuted(uuid);
    }
}
