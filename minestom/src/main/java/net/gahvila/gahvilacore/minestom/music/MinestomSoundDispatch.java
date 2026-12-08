package net.gahvila.gahvilacore.minestom.music;

import net.kyori.adventure.key.InvalidKeyException;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.EntitySoundEffectPacket;
import net.minestom.server.network.packet.server.play.SoundEffectPacket;
import net.minestom.server.network.packet.server.play.StopSoundPacket;
import net.minestom.server.network.player.PlayerSocketConnection;
import net.minestom.server.sound.SoundEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.LockSupport;

/**
 * Shared low-overhead Minestom sound packet builder, sound-key cache, per-tick batch accumulator,
 * and {@link PlayerSocketConnection} writer wakeup utility.
 * <p>
 * Batching all stop + note packets from a playback step via {@link Player#sendPackets} followed by
 * an unconditional {@link LockSupport#unpark(Thread)} on {@link PlayerSocketConnection#writeThread()}
 * eliminates Minestom's {@code FASTER_SOCKET_WRITES} lost-wakeup race between {@code writeSignaled.set(false)}
 * and {@code LockSupport.park(this)} and cuts per-note packet allocations.
 */
final class MinestomSoundDispatch {

    private static final Logger LOGGER = LoggerFactory.getLogger(MinestomSoundDispatch.class);
    private static final int MAX_CACHE_SIZE = 4096;
    private static final int MAX_INVALID_LOGS = 128;

    private static final ConcurrentHashMap<String, SoundEvent> SOUND_EVENT_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, String> SOUND_KEY_STRING_CACHE = new ConcurrentHashMap<>();
    private static final Set<String> INVALID_KEYS_LOGGED = ConcurrentHashMap.newKeySet();

    private MinestomSoundDispatch() {}

    static @Nullable Key parseKey(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            return Key.key(trimmed);
        } catch (InvalidKeyException ignored) {
            try {
                return Key.key(trimmed.toLowerCase(Locale.ROOT));
            } catch (InvalidKeyException ex) {
                if (INVALID_KEYS_LOGGED.size() < MAX_INVALID_LOGS && INVALID_KEYS_LOGGED.add(trimmed)) {
                    LOGGER.warn("Ignoring invalid Minestom sound key '{}': {}", trimmed, ex.getMessage());
                }
                return null;
            }
        }
    }

    static @Nullable SoundEvent resolveSoundEvent(@Nullable String sound) {
        if (sound == null) {
            return null;
        }
        String trimmed = sound.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        SoundEvent cached = SOUND_EVENT_CACHE.get(trimmed);
        if (cached != null) {
            return cached;
        }
        Key key = parseKey(trimmed);
        if (key == null) {
            return null;
        }
        SoundEvent builtIn = SoundEvent.fromKey(key);
        SoundEvent resolved = builtIn != null ? builtIn : SoundEvent.of(key, null);
        if (SOUND_EVENT_CACHE.size() < MAX_CACHE_SIZE) {
            SOUND_EVENT_CACHE.putIfAbsent(trimmed, resolved);
        }
        if (SOUND_KEY_STRING_CACHE.size() < MAX_CACHE_SIZE) {
            SOUND_KEY_STRING_CACHE.putIfAbsent(trimmed, key.asString());
        }
        return resolved;
    }

    static @Nullable String normalizeSoundKey(@Nullable String sound) {
        if (sound == null) {
            return null;
        }
        String trimmed = sound.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String cached = SOUND_KEY_STRING_CACHE.get(trimmed);
        if (cached != null) {
            return cached;
        }
        Key key = parseKey(trimmed);
        if (key == null) {
            return null;
        }
        String normalized = key.asString();
        if (SOUND_KEY_STRING_CACHE.size() < MAX_CACHE_SIZE) {
            SOUND_KEY_STRING_CACHE.putIfAbsent(trimmed, normalized);
        }
        return normalized;
    }

    static @Nullable SendablePacket createPositionalSoundPacket(
            String sound,
            @Nullable Sound.Source source,
            double x,
            double y,
            double z,
            float volume,
            float pitch,
            @Nullable Long seed
    ) {
        SoundEvent event = resolveSoundEvent(sound);
        if (event == null) {
            return null;
        }
        Sound.Source safeSource = source != null ? source : Sound.Source.NEUTRAL;
        long effectiveSeed = seed != null ? seed : ThreadLocalRandom.current().nextLong();
        return new SoundEffectPacket(event, safeSource, new Vec(x, y, z), volume, pitch, effectiveSeed);
    }

    static @Nullable SendablePacket createEntitySoundPacket(
            String sound,
            @Nullable Sound.Source source,
            int entityId,
            float volume,
            float pitch,
            @Nullable Long seed
    ) {
        SoundEvent event = resolveSoundEvent(sound);
        if (event == null) {
            return null;
        }
        Sound.Source safeSource = source != null ? source : Sound.Source.NEUTRAL;
        long effectiveSeed = seed != null ? seed : ThreadLocalRandom.current().nextLong();
        return new EntitySoundEffectPacket(event, safeSource, entityId, volume, pitch, effectiveSeed);
    }

    static @Nullable SendablePacket createStopSoundPacket(@Nullable String sound, @Nullable Sound.Source source) {
        if (sound != null && !sound.isBlank()) {
            String keyStr = normalizeSoundKey(sound);
            if (keyStr == null) {
                return null;
            }
            byte flags = (byte) (source != null ? 3 : 2);
            return new StopSoundPacket(flags, source, keyStr);
        }
        if (source != null) {
            return new StopSoundPacket((byte) 1, source, null);
        }
        return new StopSoundPacket((byte) 0, null, null);
    }

    /**
     * Unconditionally unparks the player's socket writer thread if backed by {@link PlayerSocketConnection}.
     * Avoids Minestom's lost-wakeup window when {@code writeSignaled} is still {@code true} during draining.
     */
    static void wakeSocketWriter(@Nullable Player player) {
        if (player == null) {
            return;
        }
        if (player.getPlayerConnection() instanceof PlayerSocketConnection socketConn) {
            Thread writeThread = socketConn.writeThread();
            if (writeThread != null) {
                LockSupport.unpark(writeThread);
            }
        }
    }

    static void sendAndWake(Player player, SendablePacket packet) {
        player.sendPacket(packet);
        wakeSocketWriter(player);
    }

    static void sendAndWake(Player player, List<SendablePacket> packets) {
        if (packets.isEmpty()) {
            return;
        }
        if (packets.size() == 1) {
            player.sendPacket(packets.get(0));
        } else {
            player.sendPackets(packets);
        }
        wakeSocketWriter(player);
    }

    record ListenerSnapshot(
            @Nullable Player player,
            @Nullable Instance instance,
            @Nullable Pos pos,
            double eyeHeight,
            int entityId
    ) {
        static final ListenerSnapshot OFFLINE = new ListenerSnapshot(null, null, null, 0.0, 0);

        boolean isOnline() {
            return player != null;
        }
    }

    private static final class BatchContext {
        int depth = 0;
        final Map<UUID, ListenerSnapshot> snapshots = new HashMap<>();
        final Map<UUID, Player> batchPlayers = new HashMap<>();
        final Map<UUID, List<SendablePacket>> batchPackets = new HashMap<>();

        void clear() {
            snapshots.clear();
            batchPlayers.clear();
            batchPackets.clear();
        }
    }

    /**
     * Per-thread batch accumulator that caches online listener state and groups all stop + sound
     * packets within a {@code beginTickBatch() ... endTickBatch()} frame into a single
     * {@link Player#sendPackets} + {@link #wakeSocketWriter(Player)} per listener.
     */
    static final class BatchSession {

        private final ThreadLocal<BatchContext> local = ThreadLocal.withInitial(BatchContext::new);

        void begin() {
            local.get().depth++;
        }

        ListenerSnapshot resolveListener(@Nullable UUID uuid) {
            if (uuid == null) {
                return ListenerSnapshot.OFFLINE;
            }
            BatchContext ctx = local.get();
            if (ctx.depth > 0) {
                return ctx.snapshots.computeIfAbsent(uuid, BatchSession::captureSnapshot);
            }
            return captureSnapshot(uuid);
        }

        private static ListenerSnapshot captureSnapshot(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (player == null || !player.isOnline()) {
                return ListenerSnapshot.OFFLINE;
            }
            return new ListenerSnapshot(
                    player,
                    player.getInstance(),
                    player.getPosition(),
                    player.getEyeHeight(),
                    player.getEntityId()
            );
        }

        void enqueueOrSend(Player player, @Nullable SendablePacket packet) {
            if (player == null || packet == null) {
                return;
            }
            BatchContext ctx = local.get();
            if (ctx.depth > 0) {
                UUID id = player.getUuid();
                ctx.batchPlayers.putIfAbsent(id, player);
                ctx.batchPackets.computeIfAbsent(id, k -> new ArrayList<>(8)).add(packet);
            } else {
                sendAndWake(player, packet);
            }
        }

        void end() {
            BatchContext ctx = local.get();
            if (ctx.depth <= 0) {
                ctx.depth = 0;
                ctx.clear();
                return;
            }
            ctx.depth--;
            if (ctx.depth > 0) {
                return;
            }
            try {
                if (!ctx.batchPackets.isEmpty()) {
                    for (Map.Entry<UUID, List<SendablePacket>> entry : ctx.batchPackets.entrySet()) {
                        Player player = ctx.batchPlayers.get(entry.getKey());
                        if (player != null && player.isOnline()) {
                            try {
                                sendAndWake(player, entry.getValue());
                            } catch (Throwable t) {
                                LOGGER.debug("Failed to flush batched audio packets for {}: {}",
                                        player.getUsername(), t.toString());
                            }
                        }
                    }
                }
            } finally {
                ctx.clear();
            }
        }
    }
}
