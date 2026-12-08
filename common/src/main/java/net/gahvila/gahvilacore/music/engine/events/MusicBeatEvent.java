package net.gahvila.gahvilacore.music.engine.events;

import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.music.sync.MusicSpectrumMath;
import org.jetbrains.annotations.Nullable;

/**
 * Event fired by SongPlayer when musical notes or rhythmic downbeats are processed.
 */
public record MusicBeatEvent(
        SongPlayer player,
        Song song,
        long tick,
        float tempo,
        float energy,
        boolean bassKick,
        boolean highAccent,
        float averagePitch,
        float @Nullable [] spectrumBands
) {
    public static final int SPECTRUM_BANDS = MusicSpectrumMath.SPECTRUM_BANDS;

    public MusicBeatEvent(
            SongPlayer player,
            Song song,
            long tick,
            float tempo,
            float energy,
            boolean bassKick,
            boolean highAccent,
            float averagePitch
    ) {
        this(player, song, tick, tempo, energy, bassKick, highAccent, averagePitch, null);
    }
}

