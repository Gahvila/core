package net.gahvila.gahvilacore.music.engine.player.emitter;

import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import org.jetbrains.annotations.Nullable;

/**
 * Base abstract class for audio dispatch strategies.
 */
public abstract class SoundEmitter {

    public abstract void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    );

    /**
     * Plays a sound with an optional deterministic random seed (for consistent multi-variant SFX selection).
     * Subclasses may override to propagate {@code seed} to the underlying packet/Adventure API.
     */
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning,
            @Nullable Long seed
    ) {
        playSound(listener, sound, category, volume, pitch, panning);
    }

    /**
     * Plays a 3D positioned sound relative to the listener's eye position (head-locked or world-locked).
     * Default implementation projects {@code pos3D} onto legacy 1D stereo panning via {@code sin(azimuth)}
     * so world-scoped emitters (e.g., MusicBlocks) continue working unchanged.
     */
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
        float panning = pos3D != null ? pos3D.toLegacyNbsPanning() : 100.0f;
        playSound(listener, sound, category, volume, pitch, panning, seed);
    }

    /**
     * Queries the listener's current horizontal head yaw in degrees (Minecraft convention),
     * or {@code null} if unavailable. Used by {@code SongPlayer} to anchor world-locked 3D stages.
     */
    @Nullable
    public Float getListenerYaw(AudioListener listener) {
        return null;
    }

    public void stopSound(
            AudioListener listener,
            String sound,
            SoundCategory category
    ) {
    }

    public void stopAllSounds(AudioListener listener) {
        stopSound(listener, null, null);
    }

    /**
     * Whether {@code stopSound(listener, null, category)} stops the full category on the client.
     * World-scoped emitters (e.g., MusicBlocks) return {@code false} so they do not silence
     * unrelated audio sources in the same SoundCategory.
     */
    public boolean supportsBlanketStop() {
        return true;
    }

    /** Called once before dispatching a chord/tick batch of notes. */
    public void beginTickBatch() {}

    /** Called after dispatching a chord/tick batch of notes to clear transient caches. */
    public void endTickBatch() {}
}
