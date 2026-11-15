package net.gahvila.gahvilacore.velocity.music.emitter;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.Music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.Music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;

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
    private static final double MAX_DISTANCE = 32.0;

    private final Map<UUID, Long> lastParticleTimes = new ConcurrentHashMap<>();

    public VelocitySpeakerSoundEmitter(ProxyServer server, PlayerPositionTracker positionTracker, UUID speakerUuid) {
        this.server = server;
        this.positionTracker = positionTracker;
        this.speakerUuid = speakerUuid;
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

        // If the listener is the speaker player: stereo offset relative to their own head
        if (listener.uuid().equals(speakerUuid)) {
            spawnNoteParticle(listenerPlayer, speakerPos);
            AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(speakerPos.yaw(), panning);
            Vector3d soundPos = new Vector3d(speakerPos.x() + offset.x(), speakerPos.y() + 1.62 + offset.y(), speakerPos.z() + offset.z());
            sendPacket(listenerPlayer, sound, category, soundPos, volume, pitch);
            return;
        }

        // Other listeners: must be ready and on the same backend server
        PlayerPositionTracker.TrackedPosition listenerPos = positionTracker.getPosition(listener.uuid());
        if (listenerPos == null || !listenerPos.ready() || !speakerPos.serverName().equalsIgnoreCase(listenerPos.serverName())) {
            return;
        }

        double dx = listenerPos.x() - speakerPos.x();
        double dy = listenerPos.y() - speakerPos.y();
        double dz = listenerPos.z() - speakerPos.z();
        double distSq = dx * dx + dy * dy + dz * dz;

        if (distSq > MAX_DISTANCE * MAX_DISTANCE) {
            return;
        }

        // Spawn note particles for nearby listeners on the same server
        spawnNoteParticle(listenerPlayer, speakerPos);

        double dist = Math.sqrt(distSq);
        float effectiveVol = (float) Math.max(0.0, volume * (1.0 - (dist / MAX_DISTANCE)));
        if (effectiveVol <= 0.01f) return;

        Vector3d soundPos = new Vector3d(speakerPos.x(), speakerPos.y() + 1.62, speakerPos.z());
        sendPacket(listenerPlayer, sound, category, soundPos, effectiveVol, pitch);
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

    private void sendPacket(Player player, String sound, SoundCategory category, Vector3d soundPos, float volume, float pitch) {
        if (sound == null || sound.isBlank() || !player.isActive()) return;
        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(player.getUniqueId());
        if (player.getCurrentServer().isEmpty() && !isHeldInReconnect) return;

        Sound peSound = VelocityPacketSoundEmitter.getCachedSound(sound);
        if (peSound == null) return;
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = VelocityPacketSoundEmitter.convertCategory(category);

        WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                peSound,
                peCategory,
                soundPos,
                volume,
                pitch,
                ThreadLocalRandom.current().nextLong()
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
