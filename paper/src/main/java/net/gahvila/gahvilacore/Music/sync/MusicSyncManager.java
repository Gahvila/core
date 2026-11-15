package net.gahvila.gahvilacore.Music.sync;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages synchronized music playback metadata, audio beat analysis, and extended
 * 88-key piano resource pack activation state received from Velocity.
 * Provides real-time energy envelopes, tempo sync, rhythmic beat triggers to particle cosmetic systems,
 * and enables extended octave ranges on MusicBlocks.
 */
public class MusicSyncManager implements PluginMessageListener, Listener {

    public static final String MUSIC_SYNC_CHANNEL = "gahvila:music_sync";
    private static final MusicSyncState IDLE_STATE = new MusicSyncState();

    private final GahvilaCore plugin;
    private final Map<UUID, MusicSyncState> states = new ConcurrentHashMap<>();

    public MusicSyncManager(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!MUSIC_SYNC_CHANNEL.equals(channel) || message == null || message.length == 0) {
            return;
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String type = in.readUTF();
            long mostSig = in.readLong();
            long leastSig = in.readLong();
            UUID uuid = new UUID(mostSig, leastSig);

            if ("pack_status".equals(type)) {
                boolean active = in.readBoolean();
                InstrumentsPack.setPackActive(uuid, active);
                plugin.getLogger().info("Synced InstrumentsPack active=" + active + " for " + uuid + " from proxy.");
                return;
            }

            MusicSyncState state = states.computeIfAbsent(uuid, k -> new MusicSyncState());
            state.touch();

            if ("state".equals(type)) {
                boolean playing = in.readBoolean();
                float tempo = in.readFloat();
                String title = in.readUTF();
                state.setPlaying(playing);
                state.setTempo(tempo > 0.0f ? Math.max(10.0f, Math.min(28.0f, tempo)) : 18.0f);
                state.setSongTitle(title);
                if (!playing) {
                    state.setEnergy(0.0f);
                    state.setBassKick(false);
                    state.setHighAccent(false);
                }
            } else if ("beat".equals(type)) {
                float tempo = in.readFloat();
                float energy = in.readFloat();
                boolean bass = in.readBoolean();
                boolean treble = in.readBoolean();
                float pitch = in.readFloat();

                state.setPlaying(true);
                state.setTempo(tempo > 0.0f ? Math.max(10.0f, Math.min(28.0f, tempo)) : 18.0f);
                // Pulse envelope: jump to beat energy if higher than decayed residue
                state.setEnergy(Math.max(state.getEnergy(), energy));
                if (bass) {
                    state.setBassKick(true);
                }
                if (treble) {
                    state.setHighAccent(true);
                }
                state.setAvgPitch(pitch);
            }
        } catch (IOException ignored) {}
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
        UUID uuid = event.getPlayer().getUniqueId();
        InstrumentsPack.setPackActive(uuid, false);
        states.remove(uuid);
    }

    public void queryPackStatus(Player player) {
        if (player == null || !player.isOnline()) return;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF("query_pack_status");
            out.writeLong(player.getUniqueId().getMostSignificantBits());
            out.writeLong(player.getUniqueId().getLeastSignificantBits());
            player.sendPluginMessage(plugin, MUSIC_SYNC_CHANNEL, baos.toByteArray());
        } catch (Exception ignored) {}
    }

    /**
     * Ticked every Paper server tick (20 TPS) to decay energy envelopes and clear one-shot flags.
     */
    public void tick() {
        if (states.isEmpty()) return;

        long now = System.currentTimeMillis();
        states.entrySet().removeIf(entry -> {
            UUID uuid = entry.getKey();
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) {
                return true;
            }
            // Remove state if no messages received for 60 seconds
            return (now - entry.getValue().getLastUpdateMillis() > 60_000);
        });

        for (MusicSyncState state : states.values()) {
            if (state.isPlaying()) {
                // Musical sustain & decay envelope:
                // Gentle decay (0.91x per tick) preserves natural resonance through sustained notes and gaps
                float currentEnergy = state.getEnergy();
                if (currentEnergy > 0.005f) {
                    state.setEnergy(currentEnergy * 0.91f);
                } else {
                    state.setEnergy(0.0f);
                }

                // If a gap or rest between notes lasts longer than 700ms, smoothly relax tempo towards resting pace (14 TPS)
                long timeSinceLastBeat = now - state.getLastUpdateMillis();
                if (timeSinceLastBeat > 700) {
                    state.setTempo(state.getTempo() * 0.95f + 14.0f * 0.05f);
                }
            } else {
                state.setEnergy(0.0f);
            }
            // Reset one-shot beat flags after each tick
            state.setBassKick(false);
            state.setHighAccent(false);
        }
    }

    public MusicSyncState getSyncState(UUID uuid) {
        if (uuid == null) return IDLE_STATE;
        MusicSyncState state = states.get(uuid);
        return state != null ? state : IDLE_STATE;
    }

    public MusicSyncState getSyncState(Player player) {
        return player != null ? getSyncState(player.getUniqueId()) : IDLE_STATE;
    }
}

