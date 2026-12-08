package net.gahvila.gahvilacore.music.engine.player.emitter;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Capability interface for emitters supporting per-listener smoothed acoustic state
 * (virtual portal position, smooth fade-in/decay volume, and pitch muffling).
 */
public interface AcousticControl {

    void updateAcoustics(UUID uuid, @Nullable SoundLocation targetLoc, float targetVol, float targetPitch);

    float getSmoothedVolume(UUID uuid);

    @Nullable SoundLocation getSmoothedLocation(UUID uuid);

    void clearListenerState(UUID uuid);

    void clearAllListenerStates();
}
