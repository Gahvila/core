package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.Playlist;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.music.engine.player.SongQueue;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.minestom.server.entity.Player;

/**
 * Minestom-native {@link SongPlayer} subclass with a fluent {@link Builder} defaulting to
 * {@link MinestomGlobalSoundEmitter} and convenience {@link Player} listener helpers.
 */
public class MinestomSongPlayer extends SongPlayer {

    protected MinestomSongPlayer(
            SoundEmitter soundEmitter,
            SongQueue queue,
            SoundCategory soundCategory,
            int volume,
            boolean transposeNotes
    ) {
        super(soundEmitter, queue, soundCategory, volume, transposeNotes);
    }

    public static Builder builder() {
        return new Builder();
    }

    public void addListener(Player player) {
        if (player == null) return;
        addListener(new AudioListener(player.getEntityId(), player.getUuid()));
    }

    public void removeListener(Player player) {
        if (player == null) return;
        removeListener(player.getUuid());
    }

    public static class Builder {
        private SoundEmitter soundEmitter = null;
        private SongQueue queue = new SongQueue();
        private SoundCategory soundCategory = SoundCategory.RECORDS;
        private int volume = 100;
        private boolean isStrict = false;
        private boolean transposeNotes = false;

        public Builder() {}

        public Builder soundEmitter(SoundEmitter soundEmitter) {
            this.soundEmitter = soundEmitter;
            return this;
        }

        public Builder setQueue(SongQueue queue) {
            this.queue = queue != null ? queue : new SongQueue();
            return this;
        }

        public Builder queue(Song song) {
            this.queue.queueSong(song);
            return this;
        }

        public Builder queue(Playlist playlist) {
            this.queue.queuePlaylist(playlist);
            return this;
        }

        public Builder soundCategory(SoundCategory soundCategory) {
            this.soundCategory = soundCategory;
            return this;
        }

        public Builder volume(int volume) {
            this.volume = volume;
            return this;
        }

        public Builder isStrict(boolean strict) {
            this.isStrict = strict;
            return this;
        }

        public Builder transposeNotes(boolean transposeNotes) {
            this.transposeNotes = transposeNotes;
            return this;
        }

        public MinestomSongPlayer build() {
            SoundEmitter emitter = this.soundEmitter != null ? this.soundEmitter : new MinestomGlobalSoundEmitter();
            return new MinestomSongPlayer(emitter, queue, soundCategory, volume, transposeNotes);
        }
    }
}
