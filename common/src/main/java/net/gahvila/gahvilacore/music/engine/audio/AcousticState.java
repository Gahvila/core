package net.gahvila.gahvilacore.music.engine.audio;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Per-listener exponential smoothing state for spatial acoustics (virtual portal location,
 * volume fade-in/decay, and pitch muffling). Shared across Paper and Minestom emitters.
 */
public class AcousticState {

    private static final double SMOOTH_ALPHA = 0.35;
    private static final double DECAY_FACTOR = 0.68;
    private static final float SILENCE_CUTOFF = 0.008f;

    private volatile @Nullable SoundLocation smoothedLocation;
    private volatile float smoothedVolume = 0.0f;
    private volatile float smoothedPitch = 1.0f;
    private volatile boolean initialized = false;

    public synchronized void updateTarget(@Nullable SoundLocation targetLoc, float targetVol, float targetPitch) {
        if (targetLoc == null) {
            return;
        }

        // First-time initialization or world change: adopt directly without fading from an imaginary state
        if (!initialized || smoothedLocation == null || !smoothedLocation.world().equalsIgnoreCase(targetLoc.world())) {
            initialized = true;
            smoothedLocation = targetLoc;
            smoothedVolume = targetVol;
            smoothedPitch = targetPitch;
            return;
        }

        if (targetVol <= 0.0001f) {
            decayVolume();
            return;
        }

        // Transitioning out of silence/isolation: snap to new portal and start gentle ramp
        if (smoothedVolume <= 0.0001f) {
            smoothedLocation = targetLoc;
            smoothedVolume = (float) (targetVol * SMOOTH_ALPHA);
            smoothedPitch = targetPitch;
            return;
        }

        double nx = smoothedLocation.x() + (targetLoc.x() - smoothedLocation.x()) * SMOOTH_ALPHA;
        double ny = smoothedLocation.y() + (targetLoc.y() - smoothedLocation.y()) * SMOOTH_ALPHA;
        double nz = smoothedLocation.z() + (targetLoc.z() - smoothedLocation.z()) * SMOOTH_ALPHA;
        smoothedLocation = new SoundLocation(targetLoc.world(), nx, ny, nz);

        smoothVolumeAndPitch(targetVol, targetPitch, SMOOTH_ALPHA);
    }

    public synchronized void updateVolumeAndPitch(float targetVol, float targetPitch) {
        if (!initialized) {
            initialized = true;
            smoothedVolume = targetVol;
            smoothedPitch = targetPitch;
            return;
        }
        if (targetVol <= 0.0001f) {
            decayVolume();
            return;
        }
        if (smoothedVolume <= 0.0001f) {
            smoothedVolume = (float) (targetVol * SMOOTH_ALPHA);
            smoothedPitch = targetPitch;
            return;
        }
        smoothVolumeAndPitch(targetVol, targetPitch, SMOOTH_ALPHA);
    }

    private void decayVolume() {
        // Silky smooth acoustic decay to silence over ~1.5s (~6 dB/step at 5-tick update cadence)
        smoothedVolume = (float) (smoothedVolume * DECAY_FACTOR);
        if (smoothedVolume <= SILENCE_CUTOFF) {
            smoothedVolume = 0.0f;
        }
    }

    private void smoothVolumeAndPitch(float targetVol, float targetPitch, double alpha) {
        smoothedVolume = (float) (smoothedVolume + (targetVol - smoothedVolume) * alpha);
        smoothedPitch = (float) (smoothedPitch + (targetPitch - smoothedPitch) * alpha);
    }

    public synchronized @Nullable SoundLocation getLocation() {
        return smoothedLocation;
    }

    public synchronized float getVolume() {
        return smoothedVolume;
    }

    public synchronized float getPitch() {
        return smoothedPitch;
    }
}
