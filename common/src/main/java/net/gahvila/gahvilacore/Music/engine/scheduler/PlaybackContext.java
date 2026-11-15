package net.gahvila.gahvilacore.Music.engine.scheduler;

import net.gahvila.gahvilacore.Music.engine.model.Song;

/**
 * Modern Java 25 ScopedValue context carrying tick state across listeners and voices.
 */
public record PlaybackContext(
        Song song,
        long tick,
        float tempo,
        float masterVolume,
        float crossfadeVolume
) {
    public static final ScopedValue<PlaybackContext> CURRENT = ScopedValue.newInstance();
}
