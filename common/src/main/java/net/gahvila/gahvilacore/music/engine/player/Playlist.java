package net.gahvila.gahvilacore.music.engine.player;

import net.gahvila.gahvilacore.music.engine.model.Song;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class Playlist {
    private final List<Song> songs;

    public Playlist(Song... songs) {
        this.songs = Arrays.asList(songs);
    }

    public Playlist(List<Song> songs) {
        this.songs = Collections.unmodifiableList(new ArrayList<>(songs));
    }

    public List<Song> getSongs() {
        return songs;
    }

    public List<Song> getShuffledSongs() {
        List<Song> shuffled = new ArrayList<>(songs);
        Collections.shuffle(shuffled);
        return shuffled;
    }
}
