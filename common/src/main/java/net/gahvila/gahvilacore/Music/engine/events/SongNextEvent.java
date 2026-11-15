package net.gahvila.gahvilacore.Music.engine.events;

import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;
import org.jetbrains.annotations.NotNull;

public class SongNextEvent {

    private final SongPlayer songPlayer;

    public SongNextEvent(@NotNull SongPlayer songPlayer) {
        if (songPlayer == null) {
            throw new IllegalArgumentException("SongPlayer cannot be null");
        }
        this.songPlayer = songPlayer;
    }

    @NotNull
    public SongPlayer getSongPlayer() {
        return songPlayer;
    }
}
