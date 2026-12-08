package net.gahvila.gahvilacore.music.engine.player;

import net.gahvila.gahvilacore.music.engine.model.Song;

import java.util.*;

public class SongQueue {
    private final Deque<Song> priorityQueue = new ArrayDeque<>();
    private final Deque<Song> queue = new ArrayDeque<>();
    private boolean loop = false;

    public SongQueue() {}

    public SongQueue(Song song) {
        queueSong(song);
    }

    public SongQueue(Playlist playlist) {
        queuePlaylist(playlist);
    }

    public synchronized Collection<Song> getQueue() {
        return Collections.unmodifiableCollection(new ArrayList<>(queue));
    }

    public synchronized void queueSong(Song song) {
        if (song != null) {
            queue.add(song);
        }
    }

    public synchronized void queueSongs(Song... songs) {
        if (songs != null) {
            for (Song song : songs) {
                queueSong(song);
            }
        }
    }

    public synchronized void queueSongs(Collection<Song> songs) {
        if (songs != null) {
            for (Song song : songs) {
                queueSong(song);
            }
        }
    }

    public synchronized void queueSongPriority(Song song) {
        if (song != null) {
            priorityQueue.add(song);
        }
    }

    public synchronized void queuePlaylist(Playlist playlist) {
        if (playlist != null && playlist.getSongs() != null) {
            queueSongs(playlist.getSongs());
        }
    }

    public synchronized void queueShuffledPlaylist(Playlist playlist) {
        if (playlist != null && playlist.getShuffledSongs() != null) {
            queueSongs(playlist.getShuffledSongs());
        }
    }

    public synchronized Song peek() {
        if (!priorityQueue.isEmpty()) {
            return priorityQueue.peek();
        }
        return queue.peek();
    }

    public synchronized Song poll() {
        if (!priorityQueue.isEmpty()) {
            return priorityQueue.poll();
        } else {
            Song song = queue.poll();
            if (this.isLooping() && song != null) {
                queue.add(song);
            }
            return song;
        }
    }

    public synchronized void clearQueue() {
        priorityQueue.clear();
        queue.clear();
    }

    public synchronized boolean isLooping() {
        return loop;
    }

    public synchronized boolean isEmpty() {
        return priorityQueue.isEmpty() && queue.isEmpty();
    }

    public synchronized void loop(boolean loop) {
        this.loop = loop;
    }

    public synchronized void shuffle() {
        List<Song> snapshot = new ArrayList<>(queue);
        Collections.shuffle(snapshot);
        queue.clear();
        queue.addAll(snapshot);
    }
}
