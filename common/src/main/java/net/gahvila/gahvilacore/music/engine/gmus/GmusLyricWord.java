package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;

/**
 * Single word or syllable cue inside a {@link GmusLyricLine} for optional karaoke highlighting.
 *
 * @param offsetUs   Microsecond offset from the parent line's {@code timeUs}
 * @param durationUs Optional duration of this word in microseconds ({@code 0} = until next word)
 * @param text       Word/syllable text slice (UTF-8, including any trailing whitespace)
 */
public record GmusLyricWord(
        long offsetUs,
        long durationUs,
        @NotNull String text
) {
    public GmusLyricWord {
        offsetUs = Math.max(0L, offsetUs);
        durationUs = Math.max(0L, durationUs);
        text = text != null ? text : "";
    }
}
