package net.gahvila.gahvilacore.velocity.music.emitter;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.StaticSound;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.Music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.Music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Emits spatial stereo sounds to a Velocity player using PacketEvents packets.
 * Caches Sound instances and categories to eliminate runtime allocations and regex parsing.
 */
public class VelocityPacketSoundEmitter extends SoundEmitter {

    private static final Map<String, Sound> SOUND_CACHE = new ConcurrentHashMap<>();
    private static final com.github.retrooper.packetevents.protocol.sound.SoundCategory[] CATEGORY_LOOKUP;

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
        return SOUND_CACHE.computeIfAbsent(sound, s -> new StaticSound(new ResourceLocation(s), null));
    }

    public static com.github.retrooper.packetevents.protocol.sound.SoundCategory convertCategory(SoundCategory cat) {
        if (cat == null) return com.github.retrooper.packetevents.protocol.sound.SoundCategory.RECORD;
        return CATEGORY_LOOKUP[cat.ordinal()];
    }

    private final ProxyServer server;
    private final PlayerPositionTracker positionTracker;

    public VelocityPacketSoundEmitter(ProxyServer server, PlayerPositionTracker positionTracker) {
        this.server = server;
        this.positionTracker = positionTracker;
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning) {
        if (listener == null || sound == null || sound.isBlank())
            return;

        Player player = server.getPlayer(listener.uuid()).orElse(null);
        if (player == null || !player.isActive())
            return;

        // Ensure player is connected in PLAY state
        try {
            if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                return;
            }
        } catch (Exception ignored) {
            return;
        }

        boolean isHeldInReconnect = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager() != null
                && net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager().isHolding(player.getUniqueId());

        // Player must be ready (world loaded, movement packet received)
        if (!positionTracker.isReady(player.getUniqueId()) && !isHeldInReconnect) {
            return;
        }

        var currentServerOpt = player.getCurrentServer();
        if (currentServerOpt.isEmpty() && !isHeldInReconnect) {
            return;
        }

        PlayerPositionTracker.TrackedPosition pos = positionTracker.getPosition(listener.uuid());
        if (pos == null && isHeldInReconnect) {
            pos = positionTracker.getRawPosition(listener.uuid());
        }
        if (pos == null && isHeldInReconnect) {
            var rm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager()
                    : null;
            if (rm != null) {
                var session = rm.getActiveSession(listener.uuid());
                if (session != null) {
                    pos = new PlayerPositionTracker.TrackedPosition(
                            session.getFreezeX(), session.getFreezeY(), session.getFreezeZ(),
                            session.getFreezeYaw(), session.getFreezePitch(),
                            session.getTargetServer().getServerInfo().getName(),
                            true, System.currentTimeMillis()
                    );
                }
            }
        }
        if (pos == null || (!pos.ready() && !isHeldInReconnect)) {
            return; // Player is loading, switching servers, or hasn't spawned yet
        }

        if (!isHeldInReconnect && currentServerOpt.isPresent()
                && !pos.serverName().equalsIgnoreCase(currentServerOpt.get().getServerInfo().getName())) {
            return;
        }

        Sound peSound = getCachedSound(sound);
        if (peSound == null) return;

        AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(pos.yaw(), panning);
        Vector3d soundPos = new Vector3d(pos.x() + offset.x(), pos.y() + 1.62 + offset.y(), pos.z() + offset.z());
        com.github.retrooper.packetevents.protocol.sound.SoundCategory peCategory = convertCategory(category);

        WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(
                peSound,
                peCategory,
                soundPos,
                volume,
                pitch,
                ThreadLocalRandom.current().nextLong());

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
        } catch (Exception ignored) {}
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
