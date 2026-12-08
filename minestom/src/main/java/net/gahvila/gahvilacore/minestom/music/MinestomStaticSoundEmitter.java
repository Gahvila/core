package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.audio.AcousticState;
import net.gahvila.gahvilacore.music.engine.audio.SpatialPlaybackMath;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.AcousticControl;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.SendablePacket;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minestom spatial sound emitter anchored to a fixed 3D coordinate with full {@link AcousticState}
 * smoothing (virtual portal locations, fade-in/decay, pitch muffling) and shared {@link SpatialPlaybackMath}.
 */
public class MinestomStaticSoundEmitter extends SoundEmitter implements AcousticControl {

    private final SoundLocation location;
    private final int maxRange;
    private final @Nullable MinestomWorldResolver worldResolver;
    private final Map<UUID, AcousticState> listenerAcousticStates = new ConcurrentHashMap<>();
    private final MinestomSoundDispatch.BatchSession batchSession = new MinestomSoundDispatch.BatchSession();

    public MinestomStaticSoundEmitter(SoundLocation location) {
        this(location, 16, null);
    }

    public MinestomStaticSoundEmitter(SoundLocation location, int maxRange) {
        this(location, maxRange, null);
    }

    public MinestomStaticSoundEmitter(SoundLocation location, int maxRange, @Nullable MinestomWorldResolver worldResolver) {
        this.location = location;
        this.maxRange = Math.max(1, maxRange);
        this.worldResolver = worldResolver;
    }

    public MinestomStaticSoundEmitter(@Nullable Instance instance, double x, double y, double z) {
        this(instance, x, y, z, 16);
    }

    public MinestomStaticSoundEmitter(@Nullable Instance instance, double x, double y, double z, int maxRange) {
        this(new SoundLocation(instance != null ? instance.getUuid().toString() : "", x, y, z), maxRange, null);
    }

    public MinestomStaticSoundEmitter(@Nullable Instance instance, Point point, int maxRange) {
        this(instance, point.x(), point.y(), point.z(), maxRange);
    }

    public SoundLocation getLocation() {
        return location;
    }

    public int getMaxRange() {
        return maxRange;
    }

    @Override
    public void updateAcoustics(UUID uuid, @Nullable SoundLocation targetLoc, float targetVol, float targetPitch) {
        if (uuid == null || targetLoc == null) return;
        listenerAcousticStates.computeIfAbsent(uuid, k -> new AcousticState())
                .updateTarget(targetLoc, targetVol, targetPitch);
    }

    @Override
    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    @Override
    public @Nullable SoundLocation getSmoothedLocation(UUID uuid) {
        if (uuid == null) return null;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getLocation() : null;
    }

    @Override
    public void clearListenerState(UUID uuid) {
        if (uuid != null) {
            listenerAcousticStates.remove(uuid);
        }
    }

    @Override
    public void clearAllListenerStates() {
        listenerAcousticStates.clear();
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
    public void beginTickBatch() {
        batchSession.begin();
    }

    @Override
    public void endTickBatch() {
        batchSession.end();
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning,
            @Nullable Long seed
    ) {
        if (listener == null || location == null || sound == null || sound.isBlank() || volume <= 0.0001f) {
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        Instance instance = snap.instance();
        if (!snap.isOnline() || instance == null || snap.pos() == null) {
            return;
        }

        AcousticState state = listenerAcousticStates.get(listener.uuid());
        if (state != null && state.getVolume() <= 0.0001f) {
            return;
        }

        SoundLocation origin = (state != null && state.getLocation() != null) ? state.getLocation() : location;
        if (!matchesWorld(instance, origin.world())) {
            return;
        }

        Pos pos = snap.pos();
        double eyeX = pos.x();
        double eyeY = pos.y() + snap.eyeHeight();
        double eyeZ = pos.z();

        float effectiveTargetVol = volume;
        if (state == null && worldResolver == null) {
            // Standalone emitter usage outside MusicBlocks: apply linear distance attenuation directly
            double dx = origin.x() - eyeX;
            double dy = origin.y() - eyeY;
            double dz = origin.z() - eyeZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist > maxRange) {
                return;
            }
            effectiveTargetVol = (float) (volume * Math.max(0.0, 1.0 - (dist / (double) maxRange)));
        }

        float effectivePitch = pitch * (state != null ? state.getPitch() : 1.0f);
        SpatialPlaybackMath.PlaybackSpec spec = SpatialPlaybackMath.resolvePlayback(
                eyeX, eyeY, eyeZ,
                origin.x(), origin.y(), origin.z(),
                effectiveTargetVol
        );
        if (spec.packetVolume() <= 0.00005f) {
            return;
        }

        Sound.Source source = category != null
                ? TetoSpeechOptions.toAdventureSource(category)
                : Sound.Source.NEUTRAL;
        SendablePacket packet = MinestomSoundDispatch.createPositionalSoundPacket(
                sound, source, spec.x(), spec.y(), spec.z(), spec.packetVolume(), effectivePitch, seed
        );
        batchSession.enqueueOrSend(snap.player(), packet);
    }

    @Override
    public boolean supportsBlanketStop() {
        return false;
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) {
            return;
        }
        if (sound == null || sound.isBlank()) {
            listenerAcousticStates.remove(listener.uuid());
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline()) {
            return;
        }
        Sound.Source source = category != null ? TetoSpeechOptions.toAdventureSource(category) : null;
        SendablePacket packet = MinestomSoundDispatch.createStopSoundPacket(sound, source);
        batchSession.enqueueOrSend(snap.player(), packet);
    }

    private boolean matchesWorld(Instance instance, String worldKey) {
        if (worldResolver != null) {
            return worldResolver.matches(instance, worldKey);
        }
        if (worldKey == null || worldKey.isBlank()) {
            return true;
        }
        return instance.getUuid().toString().equalsIgnoreCase(worldKey)
                || instance.getDimensionName().equalsIgnoreCase(worldKey);
    }
}
