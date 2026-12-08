package net.gahvila.gahvilacore.music.engine.events;

import net.gahvila.gahvilacore.music.engine.gmus.GmusLyricLine;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import org.jetbrains.annotations.Nullable;

/**
 * Fired by {@link SongPlayer} whenever the active synced lyric line or active karaoke word changes,
 * or with {@code line == null} when lyrics should be cleared (instrumental break, pause, stop, song end).
 */
public record MusicLyricEvent(
        SongPlayer player,
        @Nullable Song song,
        @Nullable GmusLyricLine line,
        int activeWordIndex,
        float lineProgress,
        long positionUs,
        long lineEndUs
) {
    public MusicLyricEvent(
            SongPlayer player,
            @Nullable Song song,
            @Nullable GmusLyricLine line,
            int activeWordIndex,
            float lineProgress
    ) {
        this(player, song, line, activeWordIndex, lineProgress, line != null ? line.timeUs() : 0L,
                line != null ? (line.timeUs() + line.durationUs()) : 0L);
    }

    public boolean isClear() {
        return line == null || line.isClear();
    }

    /**
     * Returns {@code true} when this line is being previewed shortly before its scheduled start time
     * so listeners can read the upcoming lyrics before singing begins.
     */
    public boolean isPreCue() {
        return line != null && !line.isClear() && positionUs < line.timeUs();
    }
}
