package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;

/**
 * Synced lyric line on a GMUS v1 timeline, supporting both simple line-by-line display
 * and optional word-by-word karaoke highlighting via {@link #words()}.
 */
public record GmusLyricLine(
        long timeUs,
        long durationUs,
        int flags,
        @NotNull String speaker,
        @NotNull String text,
        @NotNull String translation,
        @NotNull List<GmusLyricWord> words
) {
    /** Explicitly clears the active lyric display at {@code timeUs} (e.g. instrumental break). */
    public static final int FLAG_CLEAR = 1 << 0;
    /** Marks a chorus / emphasized line for brighter accent styling. */
    public static final int FLAG_CHORUS = 1 << 1;
    /** Indicates word-by-word karaoke cues are present in {@link #words()}. */
    public static final int FLAG_HAS_WORDS = 1 << 2;

    public static final long DEFAULT_LINE_HOLD_US = 5_000_000L; // 5s fallback when last line has durationUs == 0

    public GmusLyricLine {
        timeUs = Math.max(0L, timeUs);
        durationUs = Math.max(0L, durationUs);
        speaker = speaker != null ? speaker.trim() : "";
        translation = translation != null ? translation.trim() : "";
        words = words != null
                ? words.stream().sorted(Comparator.comparingLong(GmusLyricWord::offsetUs)).toList()
                : List.of();
        if (!words.isEmpty()) {
            flags |= FLAG_HAS_WORDS;
        }
        if ((text == null || text.isEmpty()) && !words.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (GmusLyricWord w : words) {
                sb.append(w.text());
            }
            text = sb.toString();
        } else {
            text = text != null ? text : "";
        }
    }

    public boolean isClear() {
        return (flags & FLAG_CLEAR) != 0 || (text.isBlank() && words.isEmpty());
    }

    public boolean isChorus() {
        return (flags & FLAG_CHORUS) != 0;
    }

    public boolean hasWords() {
        return !words.isEmpty();
    }

    /**
     * Computes the effective end timestamp of this line in microseconds.
     */
    public long effectiveEndUs(long nextLineTimeUs, long songDurationUs) {
        if (isClear()) {
            return timeUs;
        }
        long end;
        if (durationUs > 0) {
            end = timeUs + durationUs;
        } else if (!words.isEmpty()) {
            GmusLyricWord last = words.get(words.size() - 1);
            if (last.durationUs() > 0) {
                end = timeUs + last.offsetUs() + last.durationUs();
            } else if (nextLineTimeUs > timeUs) {
                end = nextLineTimeUs;
            } else {
                end = timeUs + last.offsetUs() + 1_500_000L;
            }
        } else if (nextLineTimeUs > timeUs) {
            end = nextLineTimeUs;
        } else {
            end = timeUs + DEFAULT_LINE_HOLD_US;
        }
        if (nextLineTimeUs > timeUs) {
            end = Math.min(end, nextLineTimeUs);
        }
        if (songDurationUs > 0) {
            end = Math.min(end, songDurationUs);
        }
        return Math.max(timeUs, end);
    }

    /**
     * Finds the active karaoke word index at {@code nowUs}, or {@code -1} if this line is line-by-line only
     * or {@code nowUs} is before the first word's {@code offsetUs}.
     */
    public int findActiveWordIndex(long nowUs) {
        if (words.isEmpty()) {
            return -1;
        }
        long relUs = nowUs - timeUs;
        if (relUs < 0) {
            return -1;
        }
        int lo = 0;
        int hi = words.size() - 1;
        int best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (words.get(mid).offsetUs() <= relUs) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    /**
     * Absolute start timestamp in microseconds for the word at {@code wordIndex}.
     */
    public long wordStartUs(int wordIndex) {
        return timeUs + words.get(wordIndex).offsetUs();
    }

    /**
     * Effective end timestamp in microseconds for the word at {@code wordIndex},
     * clamped cleanly by the following word start or {@code lineEndUs}.
     */
    public long wordEndUs(int wordIndex, long lineEndUs) {
        long start = wordStartUs(wordIndex);
        long nextStart = (wordIndex + 1 < words.size()) ? wordStartUs(wordIndex + 1) : lineEndUs;
        GmusLyricWord w = words.get(wordIndex);
        if (w.durationUs() > 0) {
            long explicitEnd = start + w.durationUs();
            long bounded = nextStart > start ? Math.min(explicitEnd, nextStart) : explicitEnd;
            return Math.max(start + 1L, bounded);
        }
        return Math.max(start + 1L, nextStart);
    }
}
