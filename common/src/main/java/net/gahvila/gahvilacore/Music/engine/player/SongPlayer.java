package net.gahvila.gahvilacore.Music.engine.player;

import net.gahvila.gahvilacore.Music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.Music.engine.events.MusicBeatEvent;
import net.gahvila.gahvilacore.Music.engine.events.SongEndEvent;
import net.gahvila.gahvilacore.Music.engine.events.SongNextEvent;
import net.gahvila.gahvilacore.Music.engine.model.CustomInstrument;
import net.gahvila.gahvilacore.Music.engine.model.Layer;
import net.gahvila.gahvilacore.Music.engine.model.Note;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.Music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.Music.engine.scheduler.HighResolutionClock;
import net.gahvila.gahvilacore.Music.engine.scheduler.PlaybackContext;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Zero-dependency, native Note Block Song player engine targeting Java 25.
 * Decoupled completely from Minecraft's 20 TPS tick loop, providing microsecond precision,
 * seamless crossfade, dynamic tempo support, and 88-key piano extended range handling.
 */
public class SongPlayer {

    private final SoundEmitter soundEmitter;
    private final SongQueue queue;
    private final Map<UUID, AudioListener> listeners = new ConcurrentHashMap<>();
    private final SoundCategory soundCategory;
    private volatile int volume;
    private final boolean transposeNotes;

    // Active sounds tracker: listener UUID -> (layerId -> (soundEvent -> lastPlayedTick))
    private final Map<UUID, Map<Integer, Map<String, Long>>> listenerActiveSounds = new ConcurrentHashMap<>();

    private volatile Song song = null;
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private final AtomicLong songTick = new AtomicLong(0);
    private volatile long songStartTime = -1;

    // Crossfade properties
    private volatile boolean crossfadeEnabled = false;
    private volatile Song nextSong = null;
    private final AtomicLong nextSongTick = new AtomicLong(0);
    private volatile long crossfadeStartTime = -1;
    private volatile long currentCrossfadeMs = 8000;
    private HighResolutionClock nextSongClock = null;

    // High resolution off-thread audio clock
    private final HighResolutionClock clock;

    // Real-time musical rhythm & tempo tracking
    private volatile long lastNoteEventTimeMs = 0;
    private volatile float smoothedRhythmicBpm = 120.0f;

    // NBS format in-song looping counter
    private final java.util.concurrent.atomic.AtomicInteger currentSongLoops = new java.util.concurrent.atomic.AtomicInteger(0);


    protected SongPlayer(
            SoundEmitter soundEmitter,
            SongQueue queue,
            SoundCategory soundCategory,
            int volume,
            boolean transposeNotes
    ) {
        this.soundEmitter = soundEmitter != null ? soundEmitter : new SoundEmitter() {
            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume, float pitch, float panning) {}
        };
        this.queue = queue != null ? queue : new SongQueue();
        this.soundCategory = soundCategory != null ? soundCategory : SoundCategory.RECORDS;
        this.volume = volume;
        this.transposeNotes = transposeNotes;

        this.clock = new HighResolutionClock(
                "NBS-Player-" + UUID.randomUUID().toString().substring(0, 8),
                () -> {
                    Song current = this.song;
                    return current != null ? current.getTempo(songTick.get()) : 10.0f;
                },
                this::tickMainPlayback
        );
    }

    public SongQueue getQueue() {
        return queue;
    }

    public Map<UUID, AudioListener> getListeners() {
        return listeners;
    }

    public void addListener(AudioListener listener) {
        if (listener != null) {
            listeners.put(listener.uuid(), listener);
        }
    }

    public void removeListener(UUID uuid) {
        if (uuid != null) {
            AudioListener removed = listeners.remove(uuid);
            listenerActiveSounds.remove(uuid);
            if (removed != null) {
                soundEmitter.stopSound(removed, null, soundCategory);
            }
        }
    }

    public void setCrossfade(boolean enabled) {
        this.crossfadeEnabled = enabled;
    }

    public boolean isCrossfadeEnabled() {
        return crossfadeEnabled;
    }

    public void setVolume(int volume) {
        this.volume = volume;
    }

    public int getVolume() {
        return volume;
    }

    @Nullable
    public Song getCurrentSong() {
        return nextSong != null ? nextSong : song;
    }

    public long getSongPlaytime() {
        Song current = getCurrentSong();
        if (current == null) return 0L;
        return (long) current.getTimeInSecondsAtTick(getTick());
    }

    public long getSongDuration() {
        Song current = getCurrentSong();
        return current != null ? (long) current.getSongLengthInSeconds() : 0L;
    }

    public boolean isPlaying() {
        return playing.get();
    }

    public SoundEmitter getSoundEmitter() {
        return soundEmitter;
    }

    public long getTick() {
        return nextSong != null ? nextSongTick.get() : songTick.get();
    }

    public void setTick(long tick) {
        this.songTick.set(Math.max(0, tick));
    }

    public void play() {
        if (!playing.getAndSet(true)) {
            clock.start();
        }
    }

    private void ensurePlaying() {
        if (!playing.getAndSet(true)) {
            clock.start();
        }
    }

    public void pause() {
        playing.set(false);
        clock.stop();
        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
        for (AudioListener listener : listeners.values()) {
            soundEmitter.stopSound(listener, null, soundCategory);
        }
        listenerActiveSounds.clear();
    }

    public void stop() {
        playing.set(false);
        clock.stop();
        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
        for (AudioListener listener : listeners.values()) {
            soundEmitter.stopSound(listener, null, soundCategory);
        }
        listenerActiveSounds.clear();
        queue.clearQueue();
        song = null;
        songTick.set(0);
        nextSong = null;
        nextSongTick.set(0);
        crossfadeStartTime = -1;
    }

    public void skip() {
        if (nextSong != null) {
            playSong(nextSong);
        } else {
            playSong(queue.poll());
        }
    }

    public void loopQueue(boolean loop) {
        queue.loop(loop);
    }

    public void shuffleQueue() {
        queue.shuffle();
    }

    public void playSong(Song song) {
        playSong(song, 0);
    }

    public void playSong(Song song, long tick) {
        this.song = song;
        this.songTick.set(tick);
        this.songStartTime = Instant.now().getEpochSecond();
        this.nextSong = null;
        this.nextSongTick.set(0);
        this.crossfadeStartTime = -1;
        this.listenerActiveSounds.clear();
        this.currentSongLoops.set(0);

        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }

        ensurePlaying();
    }

    /**
     * Loads a song and tick position without starting playback.
     * Useful when restoring a paused MusicBlock state.
     */
    public void prepareSong(Song song, long tick) {
        this.song = song;
        this.songTick.set(Math.max(0, tick));
        this.nextSong = null;
        this.nextSongTick.set(0);
        this.crossfadeStartTime = -1;
        this.listenerActiveSounds.clear();
        this.currentSongLoops.set(0);

        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
    }

    /**
     * Adds songs to the queue without automatically starting playback.
     */
    public void queueSongsPrepared(Collection<Song> songs) {
        if (songs != null) {
            queue.queueSongs(songs);
        }
    }

    public void queueSong(Song song) {
        if (song != null) {
            queue.queueSong(song);
            ensurePlaying();
        }
    }

    public void queueSongs(Collection<Song> songs) {
        if (songs != null) {
            queue.queueSongs(songs);
            ensurePlaying();
        }
    }

    public void queueSongPriority(Song song) {
        if (song != null) {
            queue.queueSongPriority(song);
            ensurePlaying();
        }
    }

    /**
     * Primary playback step executed by HighResolutionClock off the main thread.
     */
    private boolean tickMainPlayback() {
        if (!playing.get()) {
            return false;
        }

        if (song == null && nextSong == null) {
            Song next = queue.poll();
            if (next != null) {
                playSong(next);
            } else {
                playing.set(false);
                return false;
            }
        }

        Song current = this.song;
        if (current == null) {
            return true;
        }

        long currentTick = songTick.get();
        float tempo = current.getTempo(currentTick);
        if (tempo <= 0) tempo = 10.0f;

        // Crossfade trigger calculation
        long remainingMs = (long) ((current.getSongLength() - currentTick) * (1000.0 / tempo));
        long totalSongMs = (long) (current.getSongLength() * (1000.0 / tempo));
        long allowedCrossfade = Math.max(1000, Math.min(8000, totalSongMs / 4));

        if (crossfadeEnabled && nextSong == null && !queue.isEmpty() && remainingMs <= allowedCrossfade) {
            nextSong = queue.poll();
            if (nextSong != null) {
                long firstTick = getFirstNoteTick(nextSong);
                nextSongTick.set(firstTick);
                crossfadeStartTime = System.currentTimeMillis();
                currentCrossfadeMs = allowedCrossfade;

                // Fire SongNextEvent on server thread
                fireSongNextEvent();

                // Start crossfading clock for incoming song
                startNextSongClock();
            }
        }

        // Calculate fade-out ratio if crossfade active
        float calculatedFadeOut = 1.0f;
        if (crossfadeEnabled && nextSong != null && crossfadeStartTime != -1) {
            long elapsed = System.currentTimeMillis() - crossfadeStartTime;
            calculatedFadeOut = Math.max(0.0f, 1.0f - (elapsed / (float) currentCrossfadeMs));
        }
        final float fadeOutVol = calculatedFadeOut;

        // ScopedValue context execution across note stream
        float masterVolScalar = (this.volume / 100.0f);
        PlaybackContext ctx = new PlaybackContext(current, currentTick, tempo, masterVolScalar, fadeOutVol);

        ScopedValue.where(PlaybackContext.CURRENT, ctx).run(() -> {
            processSongTick(current, currentTick, masterVolScalar * fadeOutVol, fadeOutVol);
        });

        long nextTick = songTick.incrementAndGet();

        // Check for song completion
        if (nextTick >= current.getSongLength()) {
            if (nextSong != null) {
                this.song = nextSong;
                this.songTick.set(nextSongTick.get());
                this.nextSong = null;
                this.crossfadeStartTime = -1;
                this.currentSongLoops.set(0);
                if (nextSongClock != null) {
                    nextSongClock.stop();
                    nextSongClock = null;
                }
            } else if (current.getMetadata().isLoop() && shouldLoopSong(current)) {
                // In-song looping (NBS format native loop support)
                long loopStart = Math.max(0, (long) current.getMetadata().getLoopStartTick());
                this.songTick.set(loopStart);
                this.listenerActiveSounds.clear();
            } else {
                this.currentSongLoops.set(0);
                handleSongCompletion();
            }
        }

        return playing.get();
    }

    private boolean shouldLoopSong(Song current) {
        if (!current.getMetadata().isLoop()) {
            return false;
        }
        int maxLoops = current.getMetadata().getLoopMaxCount() & 0xFF;
        if (maxLoops == 0) {
            return true; // 0 = continuous/infinite looping
        }
        int loops = currentSongLoops.incrementAndGet();
        return loops < maxLoops;
    }

    private void processSongTick(Song currentSong, long tick, float volumeMultiplier, float fadeRatio) {
        if (listeners.isEmpty() || volumeMultiplier <= 0.0f) {
            return;
        }

        List<Song.PlayedNote> activeNotes = currentSong.getNotesAt(tick);
        if (activeNotes == null || activeNotes.isEmpty()) {
            return;
        }

        // Pass 1: Handle Functional Instruments (Sound Stoppers) FIRST.
        // In Open Note Block Studio, Sound Stoppers immediately cut off ongoing voices.
        // Running stoppers before playing new notes on the same tick ensures that any ongoing
        // past sounds on the targeted layers are cleanly cut off without accidentally killing
        // new notes initiated on this tick. Note: In Open Note Block Studio, locked layers
        // only protect tracks from GUI editing and must never suppress Sound Stoppers or playback.
        for (int i = 0; i < activeNotes.size(); i++) {
            Song.PlayedNote pn = activeNotes.get(i);
            Note note = pn.note();
            if (note.isCustomInstrument()) {
                CustomInstrument customInst = currentSong.getCustomInstrument(note.instrument());
                if (customInst != null && customInst.isSoundStopper()) {
                    handleSoundStopper(currentSong, tick, note);
                }
            }
        }

        // Pass 2: Dispatch audio notes
        for (int i = 0; i < activeNotes.size(); i++) {
            Song.PlayedNote pn = activeNotes.get(i);
            Note note = pn.note();

            CustomInstrument customInst = note.isCustomInstrument()
                    ? currentSong.getCustomInstrument(note.instrument())
                    : null;

            if (customInst != null && (customInst.isSoundStopper() || customInst.isTempoChanger())) {
                continue; // Sound stoppers handled in Pass 1; tempo changers handled by clock
            }

            // Crossfade drum filter when faded below 50%
            if (crossfadeEnabled && nextSong != null && fadeRatio < 0.5f && isDrumInstrument(note)) {
                continue;
            }

            Layer layer = pn.layer();

            // Compute volume
            float noteEffectiveVol = AudioMath.calculateEffectiveVolume(layer.volume(), note.volume());
            float finalVolume = noteEffectiveVol * volumeMultiplier;
            if (finalVolume <= 0.0001f) {
                continue;
            }

            // Compute panning
            float effectivePanning = AudioMath.calculateEffectivePanning(layer.panning(), note.panning());

            // Dispatch audio packets to each active listener
            for (AudioListener listener : listeners.values()) {
                InstrumentsPack.ResolvedVoice voice = InstrumentsPack.resolveVoice(note, customInst, listener.uuid(), this.transposeNotes);
                float listenerVol = finalVolume * listener.getVolume();
                if (listenerVol <= 0.0001f) {
                    continue;
                }

                soundEmitter.playSound(
                        listener,
                        voice.soundEvent(),
                        soundCategory,
                        listenerVol,
                        voice.pitch(),
                        effectivePanning
                );

                // Track active voice per layer for Sound Stopper handling
                Map<Integer, Map<String, Long>> layerSounds = listenerActiveSounds.computeIfAbsent(
                        listener.uuid(), u -> new ConcurrentHashMap<>()
                );
                Map<String, Long> sounds = layerSounds.computeIfAbsent(
                        layer.id(), l -> new ConcurrentHashMap<>()
                );
                // Clear any older notes on this layer that started at an earlier tick
                sounds.entrySet().removeIf(e -> e.getValue() < tick);
                sounds.put(voice.soundEvent(), tick);
            }
        }

        if (musicBeatListener != null) {
            float totalVol = 0.0f;
            float totalPitch = 0.0f;
            int noteCount = 0;
            boolean bass = false;
            boolean treble = false;

            for (int i = 0; i < activeNotes.size(); i++) {
                Song.PlayedNote pn = activeNotes.get(i);
                Note n = pn.note();
                if (n.isCustomInstrument()) {
                    CustomInstrument ci = currentSong.getCustomInstrument(n.instrument());
                    if (ci != null && (ci.isSoundStopper() || ci.isTempoChanger())) continue;
                }
                int inst = n.instrument();
                if (!n.isCustomInstrument()) {
                    if (inst == 1 || inst == 2 || inst == 12 || inst == 19) {
                        bass = true;
                    }
                    if (inst == 3 || inst == 4 || inst == 7 || inst == 8 || inst == 11) {
                        treble = true;
                    }
                }
                float vol = AudioMath.calculateEffectiveVolume(pn.layer().volume(), n.volume());
                totalVol += vol;
                totalPitch += (n.getKey() / 45.0f);
                noteCount++;
            }

            if (noteCount > 0) {
                float energy = Math.min(1.0f, (totalVol / 100.0f) * volumeMultiplier);
                float avgPitch = totalPitch / noteCount;

                // Track true inter-onset musical tempo based on actual note hits in real time
                long now = System.currentTimeMillis();
                if (lastNoteEventTimeMs > 0) {
                    long deltaMs = now - lastNoteEventTimeMs;
                    if (deltaMs >= 75 && deltaMs <= 2500) {
                        float instantBpm = 60000.0f / deltaMs;
                        // Clamp instant BPM to standard musical range
                        instantBpm = Math.max(50.0f, Math.min(240.0f, instantBpm));
                        smoothedRhythmicBpm = smoothedRhythmicBpm * 0.70f + instantBpm * 0.30f;
                    } else if (deltaMs > 2500) {
                        // Long gap or sustained note: gently settle toward ambient resting tempo (80 BPM)
                        smoothedRhythmicBpm = smoothedRhythmicBpm * 0.60f + 80.0f * 0.40f;
                    }
                }
                lastNoteEventTimeMs = now;

                // Convert smoothed musical BPM into normalized tempo in the standard 20-TPS scale:
                // 60 BPM -> 10.0, 120 BPM -> 17.5, 180 BPM -> 25.0
                float effectiveTempo = Math.max(10.0f, Math.min(28.0f, 10.0f + (smoothedRhythmicBpm - 60.0f) * 0.125f));

                try {
                    musicBeatListener.accept(new MusicBeatEvent(this, currentSong, tick, effectiveTempo, energy, bass, treble, avgPitch));
                } catch (Exception ignored) {}
            }
        }
    }

    private void handleSoundStopper(Song currentSong, long tick, Note note) {
        // Open Note Block Studio Sound Stopper decoding:
        // In OpenNBS:
        // start_layer = max(0, floor(pitch)) (1-based layer; 0 means stop all layers)
        // end_layer = panning_velocity_to_short(pan, vel)
        // where:
        // pan_byte = (pan + 156) % 256
        // vel_byte = (vel + 156) % 256
        // end_layer = pan_byte + vel_byte * 256
        int startLayer = Math.max(0, (int) note.getPitch());
        if (startLayer == 0 && note.getKey() > 0 && note.getKey() != 45) {
            startLayer = note.getKey();
        }

        int panByte = ((note.getPanning() & 0xFF) + 156) % 256;
        int velByte = (((int) note.getVolume() & 0xFF) + 156) % 256;
        int endLayer = panByte + (velByte * 256);

        if (endLayer < startLayer && startLayer > 0) {
            endLayer = startLayer;
        }

        boolean stopAll = (startLayer == 0);

        int startLayerId;
        int endLayerId;
        if (stopAll) {
            startLayerId = 0;
            endLayerId = Integer.MAX_VALUE;
        } else {
            startLayerId = startLayer - 1;
            endLayerId = Math.max(startLayerId, endLayer - 1);
        }

        float tempo = currentSong.getTempo(tick);
        long maxSoundDurationTicks = Math.max(20, (long) (3.5f * (tempo > 0 ? tempo : 20.0f)));

        for (AudioListener listener : listeners.values()) {
            Map<Integer, Map<String, Long>> layerMap = listenerActiveSounds.get(listener.uuid());

            if (stopAll) {
                if (layerMap != null) {
                    layerMap.clear();
                }
                try {
                    soundEmitter.stopSound(listener, null, soundCategory);
                } catch (Exception ignored) {}
                continue;
            }

            if (layerMap == null || layerMap.isEmpty()) {
                continue;
            }

            // Collect active sounds playing on the targeted layers
            Set<String> soundsToStop = new HashSet<>();
            for (int lId = startLayerId; lId <= endLayerId; lId++) {
                Map<String, Long> targetSounds = layerMap.remove(lId);
                if (targetSounds != null && !targetSounds.isEmpty()) {
                    for (Map.Entry<String, Long> entry : targetSounds.entrySet()) {
                        if ((tick - entry.getValue()) <= maxSoundDurationTicks) {
                            soundsToStop.add(entry.getKey());
                        }
                    }
                }
            }

            if (soundsToStop.isEmpty()) {
                continue;
            }

            // Collateral Damage Protection:
            // In Minecraft protocol, StopSoundPacket stops ALL active voices of a given soundEvent
            // across the client in that category. If an untargeted layer is actively playing the same
            // soundEvent, sending stopSound would instantly choke/kill the untargeted layer's note.
            // Therefore, we only dispatch stopSound if no untargeted layer is actively sounding it.
            for (String soundEvent : soundsToStop) {
                boolean untargetedLayerPlaying = false;

                for (Map.Entry<Integer, Map<String, Long>> otherEntry : layerMap.entrySet()) {
                    int otherLayerId = otherEntry.getKey();
                    if (otherLayerId >= startLayerId && otherLayerId <= endLayerId) {
                        continue;
                    }

                    Map<String, Long> otherSounds = otherEntry.getValue();
                    if (otherSounds != null) {
                        Long soundStartTick = otherSounds.get(soundEvent);
                        if (soundStartTick != null) {
                            if ((tick - soundStartTick) <= maxSoundDurationTicks) {
                                untargetedLayerPlaying = true;
                                break;
                            } else {
                                // Natural audio decay expired; prune stale entry
                                otherSounds.remove(soundEvent);
                            }
                        }
                    }
                }

                if (!untargetedLayerPlaying) {
                    try {
                        soundEmitter.stopSound(listener, soundEvent, soundCategory);
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private void startNextSongClock() {
        if (nextSongClock != null) {
            nextSongClock.stop();
        }

        nextSongClock = new HighResolutionClock(
                "NBS-Crossfade-" + UUID.randomUUID().toString().substring(0, 8),
                true,
                () -> {
                    Song incoming = this.nextSong;
                    return incoming != null ? incoming.getTempo(nextSongTick.get()) : 10.0f;
                },
                this::tickNextSongPlayback
        );
        nextSongClock.start();
    }

    private boolean tickNextSongPlayback() {
        if (!playing.get() || nextSong == null) {
            return false;
        }

        Song incoming = this.nextSong;
        long currentTick = nextSongTick.get();
        float tempo = incoming.getTempo(currentTick);
        if (tempo <= 0) tempo = 10.0f;

        float calculatedFadeIn = 1.0f;
        if (crossfadeStartTime != -1) {
            long elapsed = System.currentTimeMillis() - crossfadeStartTime;
            calculatedFadeIn = Math.min(1.0f, elapsed / (float) currentCrossfadeMs);
        }
        final float fadeInVol = calculatedFadeIn;

        float masterVolScalar = (this.volume / 100.0f);
        PlaybackContext ctx = new PlaybackContext(incoming, currentTick, tempo, masterVolScalar, fadeInVol);

        ScopedValue.where(PlaybackContext.CURRENT, ctx).run(() -> {
            processSongTick(incoming, currentTick, masterVolScalar * fadeInVol, fadeInVol);
        });

        nextSongTick.incrementAndGet();
        return playing.get() && nextSong != null;
    }

    private void handleSongCompletion() {
        if (!queue.isEmpty()) {
            Song next = queue.poll();
            if (next != null) {
                playSong(next);
                fireSongNextEvent();
                return;
            }
        }
        playing.set(false);
        clock.stop();
        fireSongEndEvent();
    }

    private Consumer<SongNextEvent> songNextListener = null;
    private Consumer<SongEndEvent> songEndListener = null;
    private Consumer<MusicBeatEvent> musicBeatListener = null;

    public void setSongNextListener(Consumer<SongNextEvent> listener) {
        this.songNextListener = listener;
    }

    public void setSongEndListener(Consumer<SongEndEvent> listener) {
        this.songEndListener = listener;
    }

    public void setMusicBeatListener(Consumer<MusicBeatEvent> listener) {
        this.musicBeatListener = listener;
    }

    private void fireSongNextEvent() {
        if (songNextListener != null) {
            songNextListener.accept(new SongNextEvent(this));
        }
    }

    private void fireSongEndEvent() {
        if (songEndListener != null) {
            songEndListener.accept(new SongEndEvent(this));
        }
    }

    private boolean isDrumInstrument(Note note) {
        if (note.isCustomInstrument()) return false;
        int inst = note.instrument();
        return inst == 1 || inst == 2 || inst == 3 || inst == 4; // Bass, BD, Snare, Click
    }

    private long getFirstNoteTick(Song s) {
        long firstTick = -1;
        for (Layer layer : s.getLayers()) {
            for (Map.Entry<Long, Note> entry : layer.getNotes().entrySet()) {
                if (firstTick == -1 || entry.getKey() < firstTick) {
                    firstTick = entry.getKey();
                }
            }
        }
        return firstTick == -1 ? 0 : firstTick;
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
            this.queue = queue;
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

        public SongPlayer build() {
            return new SongPlayer(soundEmitter, queue, soundCategory, volume, transposeNotes);
        }
    }
}
