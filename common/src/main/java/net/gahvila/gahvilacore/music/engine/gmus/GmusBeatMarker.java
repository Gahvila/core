package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;

/**
 * Beat, downbeat, drop, or section marker on a GMUS v1 timeline.
 */
public record GmusBeatMarker(
        long timeUs,
        float bpm,
        int beatType,
        @NotNull String label
) {
    public static final int TYPE_BEAT = 0;
    public static final int TYPE_DOWNBEAT = 1;
    public static final int TYPE_DROP = 2;
    public static final int TYPE_SECTION = 3;

    public GmusBeatMarker {
        timeUs = Math.max(0L, timeUs);
        bpm = bpm > 0 ? Math.max(20.0f, Math.min(400.0f, bpm)) : 120.0f;
        label = label != null ? label : "";
    }
}
