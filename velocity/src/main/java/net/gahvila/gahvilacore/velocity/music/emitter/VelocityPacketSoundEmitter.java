package net.gahvila.gahvilacore.velocity.music.emitter;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.StaticSound;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Emits spatial stereo sounds to a Velocity player using PacketEvents packets.
 * Caches Sound instances and categories to eliminate runtime allocations and regex parsing.
 */
public class VelocityPacketSoundEmitter extends SoundEmitter {

    private static final Map<String, Sound> SOUND_CACHE = new ConcurrentHashMap<>();
    private static final com.github.retrooper.packetevents.protocol.sound.SoundCategory[] CATEGORY_LOOKUP;

    private record ListenerSnapshot(
            @Nullable Player player,
            boolean valid,
            @Nullable PlayerPositionTracker.TrackedPosition pos,
            @Nullable Integer entityId,
            double eyeHeight
    ) {
        static final ListenerSnapshot INVALID = new ListenerSnapshot(null, false, null, null, PlayerPositionTracker.STANDING_EYE_HEIGHT);
    }

    private static final class TickBatchCache {
        boolean active;
        final Map<UUID, ListenerSnapshot> snapshots = new HashMap<>(8);
    }

    static {
        SoundCategory[] values = SoundCategory.values();
        CATEGORY_LOOKUP = new com.github.retrooper.packetevents.protocol.sound.SoundCategory[values.length];
        for (SoundCategory cat : values) {
            CATEGORY_LOOKUP[cat.ordinal()] = switch (cat) {
                case MASTER -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.MASTER;
                case MUSIC -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.MUSIC;
                case RECORDS -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.RECORD;
                case WEATHER -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.WEATHER;
                case BLOCKS -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.BLOCK;
                case HOSTILE -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.HOSTILE;
                case NEUTRAL -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.NEUTRAL;
                case PLAYERS -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.PLAYER;
                case AMBIENT -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.AMBIENT;
                case VOICE -> com.github.retrooper.packetevents.protocol.sound.SoundCategory.VOICE;
            };
        }
    }

    public static Sound getCachedSound(String sound) {
        if (sound == null || sound.isBlank()) return null;
        Sound cached = SOUND_CACHE.get(sound);
        if (cached != null) return cached;
        return SOUND_CACHE.computeIfAbsent(sound, s -> new StaticSound(new ResourceLocation(s), null));
    }

    public static com.github.retrooper.packetevents.protocol.sound.SoundCategory convertCategory(SoundCategory cat) {
        if (cat == null) return com.github.retrooper.packetevents.protocol.sound.SoundCategory.RECORD;
        return CATEGORY_LOOKUP[cat.ordinal()];
    }

    private final ProxyServer server;
    private final PlayerPositionTracker positionTracker;
    private final ThreadLocal<TickBatchCache> tickBatch = ThreadLocal.withInitial(TickBatchCache::new);

    public VelocityPacketSoundEmitter(ProxyServer server, PlayerPositionTracker positionTracker) {
        this.server = server;
        this.positionTracker = positionTracker;
    }

    @Override
    public void beginTickBatch() {
        TickBatchCache batch = tickBatch.get();
        batch.snapshots.clear();
        batch.active = true;
    }

    @Override
    public void endTickBatch() {
        TickBatchCache batch = tickBatch.get();
        batch.active = false;
        batch.snapshots.clear();
    }

    private ListenerSnapshot resolveListenerSnapshot(UUID uuid) {
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null || !player.isActive()) {
            return ListenerSnapshot.INVALID;
        }

        // Ensure player is connected in PLAY state
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return ListenerSnapshot.INVALID;
            }
        } catch (Exception ignored) {
            return ListenerSnapshot.INVALID;
        }

        var gcv = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance();
        var rm = gcv != null ? gcv.getReconnectManager() : null;
        boolean isHeldInReconnect = rm != null && rm.isHolding(uuid);

        // Player must be ready (world loaded, movement packet received)
        if (!positionTracker.isReady(uuid) && !isHeldInReconnect) {
            return ListenerSnapshot.INVALID;
        }

        var currentServerOpt = player.getCurrentServer();
        if (currentServerOpt.isEmpty() && !isHeldInReconnect) {
            return ListenerSnapshot.INVALID;
        }

        PlayerPositionTracker.TrackedPosition pos = isHeldInReconnect
                ? positionTracker.getPosition(uuid)
                : positionTracker.getExtrapolatedPosition(uuid, player.getPing());
        if (pos == null && isHeldInReconnect) {
            pos = positionTracker.getRawPosition(uuid);
        }
        if (pos == null && isHeldInReconnect && rm != null) {
            var session = rm.getActiveSession(uuid);
            if (session != null) {
                pos = new PlayerPositionTracker.TrackedPosition(
                        session.getFreezeX(), session.getFreezeY(), session.getFreezeZ(),
                        session.getFreezeYaw(), session.getFreezePitch(),
                        session.getTargetServer().getServerInfo().getName(),
                        true, System.currentTimeMillis()
                );
            }
        }
        if (pos == null || (!pos.ready() && !isHeldInReconnect)) {
            return ListenerSnapshot.INVALID; // Player is loading, switching servers, or hasn't spawned yet
        }

        if (!isHeldInReconnect && currentServerOpt.isPresent()
                && !pos.serverName().equalsIgnoreCase(currentServerOpt.get().getServerInfo().getName())) {
            return ListenerSnapshot.INVALID;
        }

        return new ListenerSnapshot(
                player,
                true,
                pos,
                positionTracker.getEntityId(uuid),
                positionTracker.getEyeHeight(uuid)
        );
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning) {
        playSound(listener, sound, category, volume, pitch, panning, null);
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning,
            @Nullable Long explicitSeed) {
        if (listener == null || sound == null || sound.isBlank())
            return;

        UUID uuid = listener.uuid();
        TickBatchCache batch = tickBatch.get();
        ListenerSnapshot snap;
        if (batch.active) {
            snap = batch.snapshots.get(uuid);
            if (snap == null) {
                snap = resolveListenerSnapshot(uuid);
                batch.snapshots.put(uuid, snap);
            }
        } else {
            snap = resolveListenerSnapshot(uuid);
        }
        if (!snap.valid()) {
            return;
        }

        Sound peSound = getCachedSound(sound);
        if (peSound == null) return;

        Player player = snap.player();
        PlayerPositionTracker.TrackedPosition pos = snap.pos();
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = convertCategory(category);
        long seed = explicitSeed != null ? explicitSeed : ThreadLocalRandom.current().nextLong();

        // For centered notes, bind the sound directly to the player's own entity client-side
        // so it tracks their head every frame with zero RTT or movement lag.
        if (AudioMath.isCentered(panning) && snap.entityId() != null) {
            WrapperPlayServerEntitySoundEffect entityPacket = new WrapperPlayServerEntitySoundEffect(
                    peSound,
                    peCategory,
                    snap.entityId(),
                    volume,
                    pitch,
                    seed
            );
            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, entityPacket);
            } catch (Exception ignored) {}
            return;
        }

        AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(pos.yaw(), panning);
        Vector3d soundPos = new Vector3d(pos.x() + offset.x(), pos.y() + snap.eyeHeight() + offset.y(), pos.z() + offset.z());

        WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                peSound,
                peCategory,
                soundPos,
                volume,
                pitch,
                seed);

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
    }

    @Override
    public void playSound3D(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            @Nullable SpatialPosition3D pos3D,
            float referenceYawDeg,
            @Nullable Long explicitSeed) {
        if (listener == null || sound == null || sound.isBlank())
            return;
        if (pos3D == null) {
            playSound(listener, sound, category, volume, pitch, 100.0f, explicitSeed);
            return;
        }

        UUID uuid = listener.uuid();
        TickBatchCache batch = tickBatch.get();
        ListenerSnapshot snap;
        if (batch.active) {
            snap = batch.snapshots.get(uuid);
            if (snap == null) {
                snap = resolveListenerSnapshot(uuid);
                batch.snapshots.put(uuid, snap);
            }
        } else {
            snap = resolveListenerSnapshot(uuid);
        }
        if (!snap.valid()) {
            return;
        }

        Sound peSound = getCachedSound(sound);
        if (peSound == null) return;

        Player player = snap.player();
        PlayerPositionTracker.TrackedPosition pos = snap.pos();
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = convertCategory(category);
        long seed = explicitSeed != null ? explicitSeed : ThreadLocalRandom.current().nextLong();

        if (pos3D.distance() < SpatialPosition3D.CENTER_DISTANCE_EPSILON && snap.entityId() != null) {
            WrapperPlayServerEntitySoundEffect entityPacket = new WrapperPlayServerEntitySoundEffect(
                    peSound,
                    peCategory,
                    snap.entityId(),
                    volume,
                    pitch,
                    seed
            );
            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, entityPacket);
            } catch (Exception ignored) {}
            return;
        }

        float yawToUse = pos3D.worldLocked() ? referenceYawDeg : pos.yaw();
        AudioMath.StereoOffset offset = AudioMath.compute3DOffset(
                yawToUse,
                pos3D.azimuthDeg(),
                pos3D.elevationDeg(),
                pos3D.distance()
        );
        Vector3d soundPos = new Vector3d(
                pos.x() + offset.x(),
                pos.y() + snap.eyeHeight() + offset.y(),
                pos.z() + offset.z()
        );

        WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                peSound,
                peCategory,
                soundPos,
                volume,
                pitch,
                seed);

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
    }

    @Override
    public @Nullable Float getListenerYaw(AudioListener listener) {
        if (listener == null) return null;
        PlayerPositionTracker.TrackedPosition pos = positionTracker.getPosition(listener.uuid());
        if (pos == null) {
            pos = positionTracker.getRawPosition(listener.uuid());
        }
        return pos != null ? pos.yaw() : null;
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        Player player = server.getPlayer(listener.uuid()).orElse(null);
        if (player == null || !player.isActive()) return;

        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }

        byte flags = 0;
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = null;
        if (category != null) {
            flags |= 0x01;
            peCategory = convertCategory(category);
        }
        boolean hasSound = sound != null && !sound.isBlank();
        if (hasSound) {
            flags |= 0x02;
        }

        WrapperPlayServerStopSound packet = new WrapperPlayServerStopSound(flags, peCategory, hasSound ? sound : null);

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
    }
}
