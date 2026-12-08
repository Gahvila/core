package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.audio.AcousticState;
import net.gahvila.gahvilacore.music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.AcousticControl;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.network.packet.server.SendablePacket;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minestom global sound emitter that plays entity-bound audio for centered notes,
 * head-yaw stereo offset audio for panned notes, and smoothed {@link AcousticState}
 * for non-directional MusicBlocks.
 */
public class MinestomGlobalSoundEmitter extends SoundEmitter implements AcousticControl {

    private final boolean allowBlanketStop;
    private final Map<UUID, AcousticState> listenerStates = new ConcurrentHashMap<>();
    private final MinestomSoundDispatch.BatchSession batchSession = new MinestomSoundDispatch.BatchSession();

    public MinestomGlobalSoundEmitter() {
        this(true);
    }

    public MinestomGlobalSoundEmitter(boolean allowBlanketStop) {
        this.allowBlanketStop = allowBlanketStop;
    }

    @Override
    public void updateAcoustics(UUID uuid, @Nullable SoundLocation targetLoc, float targetVol, float targetPitch) {
        if (uuid == null) return;
        listenerStates.computeIfAbsent(uuid, k -> new AcousticState())
                .updateVolumeAndPitch(targetVol, targetPitch);
    }

    @Override
    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        AcousticState state = listenerStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    @Override
    public @Nullable SoundLocation getSmoothedLocation(UUID uuid) {
        return null;
    }

    @Override
    public void clearListenerState(UUID uuid) {
        if (uuid != null) {
            listenerStates.remove(uuid);
        }
    }

    @Override
    public void clearAllListenerStates() {
        listenerStates.clear();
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
        if (listener == null || sound == null || sound.isBlank() || volume <= 0.0001f) {
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline()) {
            return;
        }

        float effectivePitch = pitch;
        if (!allowBlanketStop) {
            AcousticState state = listenerStates.get(listener.uuid());
            if (state != null) {
                if (state.getVolume() <= 0.0001f) {
                    return;
                }
                effectivePitch *= state.getPitch();
            }
        }

        Sound.Source source = category != null
                ? TetoSpeechOptions.toAdventureSource(category)
                : Sound.Source.NEUTRAL;
        SendablePacket packet;
        if (AudioMath.isCentered(panning)) {
            packet = MinestomSoundDispatch.createEntitySoundPacket(
                    sound, source, snap.entityId(), volume, effectivePitch, seed
            );
        } else {
            Pos pos = snap.pos();
            if (pos == null) {
                return;
            }
            AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(pos.yaw(), panning);
            packet = MinestomSoundDispatch.createPositionalSoundPacket(
                    sound,
                    source,
                    pos.x() + offset.x(),
                    pos.y() + snap.eyeHeight() + offset.y(),
                    pos.z() + offset.z(),
                    volume,
                    effectivePitch,
                    seed
            );
        }
        batchSession.enqueueOrSend(snap.player(), packet);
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
            @Nullable Long seed
    ) {
        if (listener == null || sound == null || sound.isBlank() || volume <= 0.0001f) {
            return;
        }
        if (pos3D == null) {
            playSound(listener, sound, category, volume, pitch, 100.0f, seed);
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline()) {
            return;
        }

        float effectivePitch = pitch;
        if (!allowBlanketStop) {
            AcousticState state = listenerStates.get(listener.uuid());
            if (state != null) {
                if (state.getVolume() <= 0.0001f) {
                    return;
                }
                effectivePitch *= state.getPitch();
            }
        }

        Sound.Source source = category != null
                ? TetoSpeechOptions.toAdventureSource(category)
                : Sound.Source.NEUTRAL;
        SendablePacket packet;
        if (pos3D.distance() < SpatialPosition3D.CENTER_DISTANCE_EPSILON) {
            packet = MinestomSoundDispatch.createEntitySoundPacket(
                    sound, source, snap.entityId(), volume, effectivePitch, seed
            );
        } else {
            Pos pos = snap.pos();
            if (pos == null) {
                return;
            }
            float yawToUse = pos3D.worldLocked() ? referenceYawDeg : pos.yaw();
            AudioMath.StereoOffset offset = AudioMath.compute3DOffset(
                    yawToUse,
                    pos3D.azimuthDeg(),
                    pos3D.elevationDeg(),
                    pos3D.distance()
            );
            packet = MinestomSoundDispatch.createPositionalSoundPacket(
                    sound,
                    source,
                    pos.x() + offset.x(),
                    pos.y() + snap.eyeHeight() + offset.y(),
                    pos.z() + offset.z(),
                    volume,
                    effectivePitch,
                    seed
            );
        }
        batchSession.enqueueOrSend(snap.player(), packet);
    }

    @Override
    public @Nullable Float getListenerYaw(AudioListener listener) {
        if (listener == null) {
            return null;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline() || snap.pos() == null) {
            return null;
        }
        return snap.pos().yaw();
    }

    @Override
    public boolean supportsBlanketStop() {
        return allowBlanketStop;
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        boolean hasNamedSound = sound != null && !sound.isBlank();
        if (!hasNamedSound && !allowBlanketStop) {
            listenerStates.remove(listener.uuid());
            return;
        }
        MinestomSoundDispatch.ListenerSnapshot snap = batchSession.resolveListener(listener.uuid());
        if (!snap.isOnline()) return;

        Sound.Source source = category != null ? TetoSpeechOptions.toAdventureSource(category) : null;
        SendablePacket packet = MinestomSoundDispatch.createStopSoundPacket(hasNamedSound ? sound : null, source);
        batchSession.enqueueOrSend(snap.player(), packet);
    }
}
