package net.gahvila.gahvilacore.velocity.music.emitter;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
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

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Emits speaker audio on Velocity:
 * - Speaker player hears 3D stereo relative to their own head.
 * - Other players on the same backend server hear 3D spatialized audio with distance falloff.
 * - Emits colorful musical note particles floating above the speaker player's head.
 */
public class VelocitySpeakerSoundEmitter extends SoundEmitter {

    private final ProxyServer server;
    private final PlayerPositionTracker positionTracker;
    private final UUID speakerUuid;
    /** Exact Minecraft OpenAL audible radius for sound packets with {@code volume <= 1.0f}. */
    public static final double MAX_DISTANCE = 16.0;
    /** Small hysteresis margin before forcibly detaching a listener who stepped past {@link #MAX_DISTANCE}. */
    public static final double EXIT_DISTANCE = 16.5;
    /** Lyrics hide slightly before audio hits complete OpenAL silence so lyrics never appear without sound. */
    public static final double LYRIC_DISTANCE = 15.0;

    private final Map<UUID, Long> lastParticleTimes = new ConcurrentHashMap<>();

    public VelocitySpeakerSoundEmitter(ProxyServer server, PlayerPositionTracker positionTracker, UUID speakerUuid) {
        this.server = server;
        this.positionTracker = positionTracker;
        this.speakerUuid = speakerUuid;
    }

    public UUID getSpeakerUuid() {
        return speakerUuid;
    }

    /**
     * Checks whether a listener player is within audible speaker range ({@value #MAX_DISTANCE} blocks,
     * same backend server and same world/dimension) and has speaker hearing enabled.
     */
    public boolean isListenerInRange(UUID listenerUuid) {
        return isListenerWithin(listenerUuid, MAX_DISTANCE);
    }

    /**
     * Hysteresis-padded range check used to keep an already-attached listener from flickering
     * right on the 16-block boundary.
     */
    public boolean isListenerWithinExitRange(UUID listenerUuid) {
        return isListenerWithin(listenerUuid, EXIT_DISTANCE);
    }

    /**
     * Strict lyric range check ({@value #LYRIC_DISTANCE} blocks) so lyrics never appear when
     * OpenAL has already faded the speaker audio out.
     */
    public boolean isListenerInLyricRange(UUID listenerUuid) {
        return isListenerWithin(listenerUuid, LYRIC_DISTANCE);
    }

    private boolean isListenerWithin(UUID listenerUuid, double maxDist) {
        if (listenerUuid == null) return false;
        if (listenerUuid.equals(speakerUuid)) return true;

        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        if (pm != null && !pm.isSpeakerEnabled(listenerUuid)) {
            return false;
        }

        PlayerPositionTracker.TrackedPosition speakerPos = positionTracker.getPosition(speakerUuid);
        PlayerPositionTracker.TrackedPosition listenerPos = positionTracker.getPosition(listenerUuid);
        if (speakerPos == null || !speakerPos.ready() || listenerPos == null || !listenerPos.ready()) {
            return false;
        }
        if (!speakerPos.serverName().equalsIgnoreCase(listenerPos.serverName())) {
            return false;
        }
        if (!positionTracker.isSameWorld(speakerUuid, listenerUuid)) {
            return false;
        }
        double dx = listenerPos.x() - speakerPos.x();
        double dy = listenerPos.y() - speakerPos.y();
        double dz = listenerPos.z() - speakerPos.z();
        return (dx * dx + dy * dy + dz * dz) <= (maxDist * maxDist);
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    ) {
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
            @Nullable Long explicitSeed
    ) {
        if (listener == null) return;
        Player listenerPlayer = server.getPlayer(listener.uuid()).orElse(null);
        if (listenerPlayer == null || !listenerPlayer.isActive()) return;

        // Check if listener has speaker hearing disabled in profile settings
        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        if (pm != null && !pm.isSpeakerEnabled(listenerPlayer.getUniqueId()) && !listenerPlayer.getUniqueId().equals(speakerUuid)) {
            return;
        }

        // Ensure listener connection is in PLAY state
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(listenerPlayer) != ConnectionState.PLAY) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }

        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(listenerPlayer.getUniqueId());

        // Listener must be ready (world loaded, movement packet received)
        if (!positionTracker.isReady(listenerPlayer.getUniqueId()) && !isHeldInReconnect) {
            return;
        }

        var listenerServerOpt = listenerPlayer.getCurrentServer();
        if (listenerServerOpt.isEmpty() && !isHeldInReconnect) {
            return;
        }
        String listenerServer = listenerServerOpt.map(s -> s.getServerInfo().getName()).orElse("");

        // Speaker must also be ready
        PlayerPositionTracker.TrackedPosition speakerPos = positionTracker.getPosition(speakerUuid);
        if (speakerPos == null && isHeldInReconnect) {
            speakerPos = positionTracker.getRawPosition(speakerUuid);
        }
        if (speakerPos == null && isHeldInReconnect) {
            var rm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager()
                    : null;
            if (rm != null) {
                var session = rm.getActiveSession(speakerUuid);
                if (session != null) {
                    speakerPos = new PlayerPositionTracker.TrackedPosition(
                            session.getFreezeX(), session.getFreezeY(), session.getFreezeZ(),
                            session.getFreezeYaw(), session.getFreezePitch(),
                            session.getTargetServer().getServerInfo().getName(),
                            true, System.currentTimeMillis()
                    );
                }
            }
        }
        if (speakerPos == null || (!speakerPos.ready() && !isHeldInReconnect)) {
            return;
        }

        // Speaker and listener MUST be on the exact same backend server
        if (!isHeldInReconnect && !speakerPos.serverName().equalsIgnoreCase(listenerServer)) {
            return;
        }

        // If the listener is the speaker player: bind centered notes to their entity,
        // and use extrapolated stereo offset relative to their own head for panned notes.
        if (listener.uuid().equals(speakerUuid)) {
            spawnNoteParticle(listenerPlayer, speakerPos);
            if (AudioMath.isCentered(panning)) {
                Integer entityId = positionTracker.getEntityId(speakerUuid);
                if (entityId != null) {
                    sendEntityPacket(listenerPlayer, sound, category, entityId, volume, pitch, explicitSeed);
                    return;
                }
            }
            PlayerPositionTracker.TrackedPosition selfPos = isHeldInReconnect
                    ? speakerPos
                    : positionTracker.getExtrapolatedPosition(speakerUuid, listenerPlayer.getPing());
            if (selfPos == null) {
                selfPos = speakerPos;
            }
            AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(selfPos.yaw(), panning);
            double eyeHeight = positionTracker.getEyeHeight(speakerUuid);
            Vector3d soundPos = new Vector3d(selfPos.x() + offset.x(), selfPos.y() + eyeHeight + offset.y(), selfPos.z() + offset.z());
            sendPacket(listenerPlayer, sound, category, soundPos, volume, pitch, explicitSeed);
            return;
        }

        // Other listeners: must be ready, on the same backend server, and in the same world/dimension
        PlayerPositionTracker.TrackedPosition listenerPos = positionTracker.getPosition(listener.uuid());
        if (listenerPos == null
                || !listenerPos.ready()
                || !speakerPos.serverName().equalsIgnoreCase(listenerPos.serverName())
                || !positionTracker.isSameWorld(speakerUuid, listener.uuid())) {
            return;
        }

        double dx = listenerPos.x() - speakerPos.x();
        double dy = listenerPos.y() - speakerPos.y();
        double dz = listenerPos.z() - speakerPos.z();
        double distSq = dx * dx + dy * dy + dz * dz;

        if (distSq > MAX_DISTANCE * MAX_DISTANCE) {
            return;
        }

        // Spawn note particles for nearby listeners on the same server & world
        spawnNoteParticle(listenerPlayer, speakerPos);

        // Clamp <= 1.0f so Minecraft's OpenAL attenuation radius stays strictly 16.0 blocks,
        // letting OpenAL perform natural smooth 3D rolloff without harsh double-attenuation.
        double dist = Math.sqrt(distSq);
        float effectiveVol = (float) Math.min(1.0, Math.max(0.0, volume * (1.0 - 0.25 * (dist / MAX_DISTANCE))));
        if (effectiveVol <= 0.01f) return;

        double speakerEyeHeight = positionTracker.getEyeHeight(speakerUuid);
        Vector3d soundPos = new Vector3d(speakerPos.x(), speakerPos.y() + speakerEyeHeight, speakerPos.z());
        sendPacket(listenerPlayer, sound, category, soundPos, effectiveVol, pitch, explicitSeed);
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
            @Nullable Long explicitSeed
    ) {
        if (listener == null) return;
        if (pos3D == null || !listener.uuid().equals(speakerUuid)) {
            float panning = pos3D != null ? pos3D.toLegacyNbsPanning() : 100.0f;
            playSound(listener, sound, category, volume, pitch, panning, explicitSeed);
            return;
        }

        Player listenerPlayer = server.getPlayer(listener.uuid()).orElse(null);
        if (listenerPlayer == null || !listenerPlayer.isActive()) return;

        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(listenerPlayer) != ConnectionState.PLAY) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }

        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(listenerPlayer.getUniqueId());

        if (!positionTracker.isReady(listenerPlayer.getUniqueId()) && !isHeldInReconnect) {
            return;
        }
        if (listenerPlayer.getCurrentServer().isEmpty() && !isHeldInReconnect) {
            return;
        }

        PlayerPositionTracker.TrackedPosition speakerPos = positionTracker.getPosition(speakerUuid);
        if (speakerPos == null && isHeldInReconnect) {
            speakerPos = positionTracker.getRawPosition(speakerUuid);
        }
        if (speakerPos == null || (!speakerPos.ready() && !isHeldInReconnect)) {
            return;
        }

        spawnNoteParticle(listenerPlayer, speakerPos);
        if (pos3D.distance() < SpatialPosition3D.CENTER_DISTANCE_EPSILON) {
            Integer entityId = positionTracker.getEntityId(speakerUuid);
            if (entityId != null) {
                sendEntityPacket(listenerPlayer, sound, category, entityId, volume, pitch, explicitSeed);
                return;
            }
        }
        PlayerPositionTracker.TrackedPosition selfPos = isHeldInReconnect
                ? speakerPos
                : positionTracker.getExtrapolatedPosition(speakerUuid, listenerPlayer.getPing());
        if (selfPos == null) {
            selfPos = speakerPos;
        }
        float yawToUse = pos3D.worldLocked() ? referenceYawDeg : selfPos.yaw();
        AudioMath.StereoOffset offset = AudioMath.compute3DOffset(
                yawToUse,
                pos3D.azimuthDeg(),
                pos3D.elevationDeg(),
                pos3D.distance()
        );
        double eyeHeight = positionTracker.getEyeHeight(speakerUuid);
        Vector3d soundPos = new Vector3d(
                selfPos.x() + offset.x(),
                selfPos.y() + eyeHeight + offset.y(),
                selfPos.z() + offset.z()
        );
        sendPacket(listenerPlayer, sound, category, soundPos, volume, pitch, explicitSeed);
    }

    @Override
    public @Nullable Float getListenerYaw(AudioListener listener) {
        if (listener == null || !listener.uuid().equals(speakerUuid)) return null;
        PlayerPositionTracker.TrackedPosition pos = positionTracker.getPosition(speakerUuid);
        if (pos == null) {
            pos = positionTracker.getRawPosition(speakerUuid);
        }
        return pos != null ? pos.yaw() : null;
    }

    private void spawnNoteParticle(Player listenerPlayer, PlayerPositionTracker.TrackedPosition speakerPos) {
        if (!listenerPlayer.isActive()) return;
        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(listenerPlayer.getUniqueId());
        if (listenerPlayer.getCurrentServer().isEmpty() && !isHeldInReconnect) return;
        long now = System.currentTimeMillis();
        Long last = lastParticleTimes.get(listenerPlayer.getUniqueId());
        if (last != null && now - last < 150) {
            return;
        }
        lastParticleTimes.put(listenerPlayer.getUniqueId(), now);

        ThreadLocalRandom random = ThreadLocalRandom.current();
        int count = random.nextInt(1, 3);
        for (int i = 0; i < count; i++) {
            double px = speakerPos.x() + (random.nextDouble() - 0.5) * 1.0;
            double py = speakerPos.y() + 1.3 + random.nextDouble() * 0.8;
            double pz = speakerPos.z() + (random.nextDouble() - 0.5) * 1.0;

            Vector3d particlePos = new Vector3d(px, py, pz);
            Vector3f colorOffset = new Vector3f(random.nextFloat(), 0f, 0f);

            WrapperPlayServerParticle particlePacket = new WrapperPlayServerParticle(
                    new Particle<>(ParticleTypes.NOTE),
                    true,
                    particlePos,
                    colorOffset,
                    1.0f,
                    0,
                    true
            );

            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(listenerPlayer, particlePacket);
            } catch (Exception ignored) {}
        }
    }

    private void sendEntityPacket(Player player, String sound, SoundCategory category, int entityId, float volume, float pitch, @Nullable Long explicitSeed) {
        if (sound == null || sound.isBlank() || !player.isActive()) return;
        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(player.getUniqueId());
        if (player.getCurrentServer().isEmpty() && !isHeldInReconnect) return;

        Sound peSound = VelocityPacketSoundEmitter.getCachedSound(sound);
        if (peSound == null) return;
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = VelocityPacketSoundEmitter.convertCategory(category);
        long seed = explicitSeed != null ? explicitSeed : ThreadLocalRandom.current().nextLong();

        WrapperPlayServerEntitySoundEffect packet = new WrapperPlayServerEntitySoundEffect(
                peSound,
                peCategory,
                entityId,
                volume,
                pitch,
                seed
        );
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
    }

    private void sendPacket(Player player, String sound, SoundCategory category, Vector3d soundPos, float volume, float pitch, @Nullable Long explicitSeed) {
        if (sound == null || sound.isBlank() || !player.isActive()) return;
        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(player.getUniqueId());
        if (player.getCurrentServer().isEmpty() && !isHeldInReconnect) return;

        Sound peSound = VelocityPacketSoundEmitter.getCachedSound(sound);
        if (peSound == null) return;
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = VelocityPacketSoundEmitter.convertCategory(category);
        long seed = explicitSeed != null ? explicitSeed : ThreadLocalRandom.current().nextLong();

        WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                peSound,
                peCategory,
                soundPos,
                volume,
                pitch,
                seed
        );
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        Player listenerPlayer = server.getPlayer(listener.uuid()).orElse(null);
        if (listenerPlayer == null || !listenerPlayer.isActive()) return;

        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(listenerPlayer) != ConnectionState.PLAY) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }

        byte flags = 0;
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = null;
        if (category != null) {
            flags |= 0x01;
            peCategory = VelocityPacketSoundEmitter.convertCategory(category);
        }
        boolean hasSound = sound != null && !sound.isBlank();
        if (hasSound) {
            flags |= 0x02;
        }

        WrapperPlayServerStopSound packet = new WrapperPlayServerStopSound(flags, peCategory, hasSound ? sound : null);

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(listenerPlayer, packet);
        } catch (Exception ignored) {}
    }
}
