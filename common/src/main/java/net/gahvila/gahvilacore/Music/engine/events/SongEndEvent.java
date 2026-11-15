package net.gahvila.gahvilacore.Music.engine.events;

import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;
import org.jetbrains.annotations.NotNull;

public class SongEndEvent {

    private final SongPlayer songPlayer;

    public SongEndEvent(@NotNull SongPlayer songPlayer) {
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
