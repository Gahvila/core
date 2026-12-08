package net.gahvila.gahvilacore.music.engine.player;

import net.gahvila.gahvilacore.music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.music.engine.audio.VoicePoolAllocator;
import net.gahvila.gahvilacore.music.engine.events.MusicBeatEvent;
import net.gahvila.gahvilacore.music.engine.events.MusicLyricEvent;
import net.gahvila.gahvilacore.music.engine.events.SongEndEvent;
import net.gahvila.gahvilacore.music.engine.events.SongNextEvent;
import net.gahvila.gahvilacore.music.engine.gmus.*;
import net.gahvila.gahvilacore.music.engine.model.CustomInstrument;
import net.gahvila.gahvilacore.music.engine.model.Layer;
import net.gahvila.gahvilacore.music.engine.model.Note;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.engine.scheduler.HighResolutionClock;
import net.gahvila.gahvilacore.music.engine.scheduler.PlaybackContext;
import net.gahvila.gahvilacore.music.sync.MusicSpectrumMath;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Zero-dependency, native Note Block Song player engine targeting Java 25.
 * Decoupled completely from Minecraft's 20 TPS tick loop, providing microsecond
 * precision,
 * seamless crossfade, dynamic tempo support, and 88-key piano extended range
 * handling.
 */
public class SongPlayer {

    private final SoundEmitter soundEmitter;
    private final SongQueue queue;
    private final Map<UUID, AudioListener> listeners = new ConcurrentHashMap<>();
    private final SoundCategory soundCategory;
    private volatile int volume;
    private final boolean transposeNotes;

    private static final int STREAM_MAIN = 0;
    private static final int STREAM_NEXT = 1;
    private static final long TIMELINE_MAX_IDLE_US = 25_000L; // 25ms max heartbeat sleep
    /**
     * Maximum lead-in window (2.0s) to display an upcoming lyric line before
     * singing starts.
     */
    public static final long LYRIC_PRE_CUE_LEAD_US = 2_000_000L;

    /**
     * Visualizer beat look-ahead (75 ms) so beat packets traverse Velocity ->
     * backend tick ->
     * client Display interpolation and visually peak right as the audio hits the
     * player's ears.
     */
    private static final long BEAT_LOOKAHEAD_US = 75_000L;

    private static final class TimelineCursor {
        volatile long anchorNanos = -1L;
        volatile long currentPosUs = 0L;
        int noteIndex = 0;
        int markerIndex = 0;
        int beatNoteIndex = 0;
        int beatMarkerIndex = 0;
        int controlIndex = 0;
        int lastEmittedLyricIndex = Integer.MIN_VALUE;
        int lastEmittedWordIndex = Integer.MIN_VALUE;
        boolean lastEmittedPreCue = false;

        synchronized void seek(@Nullable GmusTimelineData data, long posUs) {
            this.currentPosUs = Math.max(0L, posUs);
            this.anchorNanos = -1L;
            this.lastEmittedLyricIndex = Integer.MIN_VALUE;
            this.lastEmittedWordIndex = Integer.MIN_VALUE;
            this.lastEmittedPreCue = false;
            if (data != null) {
                this.noteIndex = data.findFirstNoteIndexAtOrAfter(this.currentPosUs);
                this.markerIndex = data.findFirstMarkerIndexAtOrAfter(this.currentPosUs);
                this.beatNoteIndex = this.noteIndex;
                this.beatMarkerIndex = this.markerIndex;
                this.controlIndex = data.findFirstControlIndexAtOrAfter(this.currentPosUs);
            } else {
                this.noteIndex = 0;
                this.markerIndex = 0;
                this.beatNoteIndex = 0;
                this.beatMarkerIndex = 0;
                this.controlIndex = 0;
            }
        }

        /**
         * Anchors a freshly started track to an exact wall-clock boundary from the
         * previous track's end
         * while keeping all event cursors at index 0 so t=0 downbeats fire with zero
         * gap and zero drift.
         */
        synchronized void seekGaplessStart(long exactAnchorNanos, long initialPosUs) {
            this.currentPosUs = Math.max(0L, initialPosUs);
            this.anchorNanos = exactAnchorNanos;
            this.noteIndex = 0;
            this.markerIndex = 0;
            this.beatNoteIndex = 0;
            this.beatMarkerIndex = 0;
            this.controlIndex = 0;
            this.lastEmittedLyricIndex = Integer.MIN_VALUE;
            this.lastEmittedWordIndex = Integer.MIN_VALUE;
            this.lastEmittedPreCue = false;
        }

        synchronized void invalidateAnchor() {
            this.anchorNanos = -1L;
        }

        synchronized void copyFrom(TimelineCursor other) {
            synchronized (other) {
                this.anchorNanos = other.anchorNanos;
                this.currentPosUs = other.currentPosUs;
                this.noteIndex = other.noteIndex;
                this.markerIndex = other.markerIndex;
                this.beatNoteIndex = other.beatNoteIndex;
                this.beatMarkerIndex = other.beatMarkerIndex;
                this.controlIndex = other.controlIndex;
                this.lastEmittedLyricIndex = Integer.MIN_VALUE;
                this.lastEmittedWordIndex = Integer.MIN_VALUE;
                this.lastEmittedPreCue = false;
            }
        }
    }

    // Active sounds tracker for NBS: listener UUID -> (layerId -> (soundEvent ->
    // lastPlayedTick))
    private final Map<UUID, Map<Integer, Map<String, Long>>> listenerActiveSounds = new ConcurrentHashMap<>();

    // Initial horizontal yaw captured per listener on playback start / listener add for world-locked 3D stages
    private final Map<UUID, Float> listenerReferenceYaws = new ConcurrentHashMap<>();

    // Per-listener voice pool, choke group, and OpenAL budget manager for GMUS
    private final VoicePoolAllocator voiceAllocator = new VoicePoolAllocator();
    private final TimelineCursor mainTimeline = new TimelineCursor();
    private final TimelineCursor nextTimeline = new TimelineCursor();

    private volatile Song song = null;
    private final AtomicBoolean playing = new AtomicBoolean(false);
    private final AtomicLong songTick = new AtomicLong(0);
    private volatile long songStartTime = -1;
    private volatile boolean endedNaturally = false;

    // Crossfade & gapless album properties
    private volatile boolean crossfadeEnabled = false;
    private volatile boolean albumSequentialMode = false;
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
    private volatile float smoothedVisualizerPitch = 1.0f;

    // NBS / GMUS format in-song looping counter
    private final java.util.concurrent.atomic.AtomicInteger currentSongLoops = new java.util.concurrent.atomic.AtomicInteger(
            0);

    protected SongPlayer(
            SoundEmitter soundEmitter,
            SongQueue queue,
            SoundCategory soundCategory,
            int volume,
            boolean transposeNotes) {
        this.soundEmitter = soundEmitter != null ? soundEmitter : new SoundEmitter() {
            @Override
            public void playSound(AudioListener listener, String sound, SoundCategory category, float volume,
                    float pitch, float panning) {
            }
        };
        this.queue = queue != null ? queue : new SongQueue();
        this.soundCategory = soundCategory != null ? soundCategory : SoundCategory.RECORDS;
        this.volume = volume;
        this.transposeNotes = transposeNotes;

        this.clock = new HighResolutionClock(
                "NBS-Player-" + UUID.randomUUID().toString().substring(0, 8),
                false,
                this::stepMainPlayback);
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
            captureListenerReferenceYaw(listener);
        }
    }

    public void removeListener(UUID uuid) {
        if (uuid != null) {
            listenerReferenceYaws.remove(uuid);
            AudioListener removed = listeners.remove(uuid);
            if (removed != null) {
                voiceAllocator.stopListener(removed, soundEmitter, soundCategory);
                stopTrackedSounds(removed, getCurrentSong(), getTick());
            } else {
                listenerActiveSounds.remove(uuid);
            }
        }
    }

    @Nullable
    public Float getListenerReferenceYaw(@Nullable UUID uuid) {
        return uuid != null ? listenerReferenceYaws.get(uuid) : null;
    }

    private void captureListenerReferenceYaw(@Nullable AudioListener listener) {
        if (listener == null) {
            return;
        }
        try {
            Float yaw = soundEmitter.getListenerYaw(listener);
            if (yaw != null && Float.isFinite(yaw)) {
                listenerReferenceYaws.put(listener.uuid(), yaw);
            }
        } catch (Exception ignored) {
        }
    }

    private void captureAllListenerReferenceYaws() {
        listenerReferenceYaws.clear();
        for (AudioListener listener : listeners.values()) {
            captureListenerReferenceYaw(listener);
        }
    }

    private float resolveReferenceYaw(AudioListener listener) {
        Float cached = listenerReferenceYaws.get(listener.uuid());
        if (cached != null) {
            return cached;
        }
        try {
            Float live = soundEmitter.getListenerYaw(listener);
            if (live != null && Float.isFinite(live)) {
                listenerReferenceYaws.put(listener.uuid(), live);
                return live;
            }
        } catch (Exception ignored) {
        }
        return 0.0f;
    }

    public void setCrossfade(boolean enabled) {
        this.crossfadeEnabled = enabled;
    }

    public boolean isCrossfadeEnabled() {
        return crossfadeEnabled;
    }

    /**
     * Marks this player session as playing an album in track order, enabling true
     * microsecond gapless
     * handoffs between consecutive tracks of the same album even when tracks are
     * unnumbered.
     */
    public void setAlbumSequentialMode(boolean enabled) {
        this.albumSequentialMode = enabled;
    }

    public boolean isAlbumSequentialMode() {
        return albumSequentialMode;
    }

    /**
     * Returns {@code true} when transitioning directly from {@code current} to
     * {@code upcoming}
     * within the same album in consecutive track order, so crossfade is skipped in
     * favor of true gapless playback.
     */
    public static boolean isConsecutiveAlbumTransition(
            @Nullable Song current,
            @Nullable Song upcoming,
            boolean sequentialMode) {
        if (current == null || upcoming == null || current.getMetadata() == null || upcoming.getMetadata() == null) {
            return false;
        }
        String a1 = current.getMetadata().getAlbum().trim();
        String a2 = upcoming.getMetadata().getAlbum().trim();
        if (a1.isEmpty() || !a1.equalsIgnoreCase(a2)) {
            return false;
        }
        int t1 = current.getMetadata().getTrackNumber();
        int t2 = upcoming.getMetadata().getTrackNumber();
        if (t1 > 0 && t2 > 0) {
            return t2 == t1 + 1;
        }
        return sequentialMode && t1 == 0 && t2 == 0;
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
        if (current == null)
            return 0L;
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
        long clamped = Math.max(0, tick);
        this.songTick.set(clamped);
        Song current = this.song;
        if (current != null && current.isTimelineSong()) {
            voiceAllocator.stopStream(STREAM_MAIN, listeners, soundEmitter, soundCategory);
            mainTimeline.seek(current.getTimelineData(), clamped * 1000L);
            fireLyricClear(current);
        }
    }

    /**
     * Seeks the currently playing (or paused) song cleanly to {@code targetSeconds},
     * cutting any active voices/sounds, cancelling an in-progress crossfade, and resyncing
     * timeline/beat/lyric cursors while preserving the current play/pause state.
     *
     * @return {@code true} if a song is loaded and was seeked.
     */
    public boolean seekToSeconds(double targetSeconds) {
        Song current = getCurrentSong();
        if (current == null) {
            return false;
        }

        // If a crossfade is currently active, promote nextSong to main before seeking it
        if (nextSong != null) {
            if (nextSongClock != null) {
                nextSongClock.stop();
                nextSongClock = null;
            }
            this.song = nextSong;
            this.nextSong = null;
            this.nextSongTick.set(0);
            this.crossfadeStartTime = -1;
            this.nextTimeline.seek(null, 0L);
            current = this.song;
            if (current == null) {
                return false;
            }
        }

        double maxSeconds = Math.max(0.0, current.getSongLengthInSeconds() - 0.5);
        double clampedSeconds = Math.max(0.0, Math.min(targetSeconds, maxSeconds));
        long targetTick = current.getTickAtTimeInSeconds(clampedSeconds);
        if (current.getSongLength() > 1 && targetTick >= current.getSongLength()) {
            targetTick = current.getSongLength() - 1;
        }

        // Silence currently ringing audio so notes don't bleed across the jump
        voiceAllocator.stopAll(listeners, soundEmitter, soundCategory);
        if (!soundEmitter.supportsBlanketStop() && !listenerActiveSounds.isEmpty()) {
            long prevTick = this.songTick.get();
            for (AudioListener listener : listeners.values()) {
                stopTrackedSounds(listener, current, prevTick);
            }
        }
        listenerActiveSounds.clear();

        this.endedNaturally = false;
        this.songTick.set(targetTick);
        if (current.isTimelineSong()) {
            long targetUs = Math.round(clampedSeconds * 1_000_000.0);
            mainTimeline.seek(current.getTimelineData(), targetUs);
        } else {
            mainTimeline.seek(null, 0L);
        }
        fireLyricClear(current);
        return true;
    }

    public void play() {
        endedNaturally = false;
        mainTimeline.invalidateAnchor();
        nextTimeline.invalidateAnchor();
        for (AudioListener listener : listeners.values()) {
            if (!listenerReferenceYaws.containsKey(listener.uuid())) {
                captureListenerReferenceYaw(listener);
            }
        }
        if (!playing.getAndSet(true)) {
            clock.start();
        }
    }

    private void ensurePlaying() {
        endedNaturally = false;
        if (!playing.getAndSet(true)) {
            clock.start();
        }
    }

    public void pause() {
        endedNaturally = false;
        playing.set(false);
        clock.stop();
        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
        mainTimeline.invalidateAnchor();
        nextTimeline.invalidateAnchor();
        voiceAllocator.stopAll(listeners, soundEmitter, soundCategory);
        fireLyricClear(getCurrentSong());
        Song current = getCurrentSong();
        long currentTick = getTick();
        for (AudioListener listener : listeners.values()) {
            stopTrackedSounds(listener, current, currentTick);
        }
        listenerActiveSounds.clear();
    }

    public void stop() {
        stop(!endedNaturally);
    }

    public void stop(boolean silenceActiveSounds) {
        endedNaturally = false;
        playing.set(false);
        clock.stop();
        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
        if (silenceActiveSounds) {
            voiceAllocator.stopAll(listeners, soundEmitter, soundCategory);
            Song current = getCurrentSong();
            long currentTick = getTick();
            for (AudioListener listener : listeners.values()) {
                stopTrackedSounds(listener, current, currentTick);
            }
        } else {
            voiceAllocator.clearAll();
        }
        listenerActiveSounds.clear();
        listenerReferenceYaws.clear();
        fireLyricClear(getCurrentSong());
        mainTimeline.seek(null, 0L);
        nextTimeline.seek(null, 0L);
        queue.clearQueue();
        song = null;
        songTick.set(0);
        nextSong = null;
        nextSongTick.set(0);
        crossfadeStartTime = -1;
    }

    public boolean isEndedNaturally() {
        return endedNaturally;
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

    public void clearQueue() {
        queue.clearQueue();
    }

    public void playSong(Song song) {
        playSong(song, 0, true);
    }

    public void playSong(Song song, long tick) {
        playSong(song, tick, true);
    }

    private void playSong(Song song, long tick, boolean silencePrevious) {
        endedNaturally = false;
        if (silencePrevious) {
            voiceAllocator.stopAll(listeners, soundEmitter, soundCategory);
        } else {
            voiceAllocator.clearAll();
        }
        if (silencePrevious && !soundEmitter.supportsBlanketStop() && this.song != null
                && !listenerActiveSounds.isEmpty()) {
            Song previousSong = this.song;
            long previousTick = this.songTick.get();
            for (AudioListener listener : listeners.values()) {
                stopTrackedSounds(listener, previousSong, previousTick);
            }
        }
        long clampedTick = Math.max(0, tick);
        this.song = song;
        this.songTick.set(clampedTick);
        if (song != null && song.isTimelineSong()) {
            this.mainTimeline.seek(song.getTimelineData(), clampedTick * 1000L);
        } else {
            this.mainTimeline.seek(null, 0L);
        }
        this.nextTimeline.seek(null, 0L);
        this.songStartTime = Instant.now().getEpochSecond();
        this.nextSong = null;
        this.nextSongTick.set(0);
        this.crossfadeStartTime = -1;
        this.listenerActiveSounds.clear();
        this.currentSongLoops.set(0);
        captureAllListenerReferenceYaws();
        fireLyricClear(song);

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
        this.endedNaturally = false;
        long clampedTick = Math.max(0, tick);
        this.song = song;
        this.songTick.set(clampedTick);
        if (song != null && song.isTimelineSong()) {
            this.mainTimeline.seek(song.getTimelineData(), clampedTick * 1000L);
        } else {
            this.mainTimeline.seek(null, 0L);
        }
        this.nextTimeline.seek(null, 0L);
        this.nextSong = null;
        this.nextSongTick.set(0);
        this.crossfadeStartTime = -1;
        this.listenerActiveSounds.clear();
        this.listenerReferenceYaws.clear();
        this.voiceAllocator.clearAll();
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
     * Unified deadline-driven playback step executed by HighResolutionClock off the
     * main thread.
     * Dispatches seamlessly between microsecond-precision GMUS timelines and
     * classic tick-based NBS songs.
     */
    private long stepMainPlayback(long previousTargetNano) {
        if (!playing.get()) {
            return Long.MIN_VALUE;
        }

        if (song == null && nextSong == null) {
            Song next = queue.poll();
            if (next != null) {
                playSong(next);
            } else {
                playing.set(false);
                return Long.MIN_VALUE;
            }
        }

        Song current = this.song;
        if (current == null) {
            return System.nanoTime() + 5_000_000L;
        }

        if (current.isTimelineSong()) {
            return stepTimelinePlayback(STREAM_MAIN, current, mainTimeline, songTick, true);
        }

        boolean keepGoing = tickMainPlayback();
        if (!keepGoing) {
            return Long.MIN_VALUE;
        }

        Song after = this.song;
        if (after != null && after.isTimelineSong()) {
            // Transitioned from NBS to a GMUS song; begin GMUS timeline immediately
            return System.nanoTime();
        }

        float tempo = after != null ? after.getTempo(songTick.get()) : 10.0f;
        if (tempo <= 0)
            tempo = 10.0f;
        long nanosPerTick = (long) (1_000_000_000.0 / tempo);
        long now = System.nanoTime();
        long nextTarget = (previousTargetNano == 0L ? now : previousTargetNano) + nanosPerTick;
        if (now >= nextTarget) {
            nextTarget = now + nanosPerTick;
        }
        return nextTarget;
    }

    private long stepTimelinePlayback(
            int streamId,
            Song current,
            TimelineCursor cursor,
            AtomicLong tickCounter,
            boolean isMain) {
        GmusTimelineData data = current.getTimelineData();
        if (data == null) {
            return Long.MIN_VALUE;
        }

        long nowNanos = System.nanoTime();
        long anchorNanos;
        long nowUs;
        synchronized (cursor) {
            if (cursor.anchorNanos == -1L) {
                cursor.anchorNanos = nowNanos - cursor.currentPosUs * 1000L;
            }
            anchorNanos = cursor.anchorNanos;
            nowUs = Math.max(0L, (nowNanos - anchorNanos) / 1000L);
            cursor.currentPosUs = nowUs;
        }
        tickCounter.set(nowUs / 1000L);

        List<GmusControlEvent> controls = data.controls();
        long durationUs = data.durationUs();
        float volumeMultiplier = 0.0f;
        float fadeVol = 1.0f;
        List<GmusBeatMarker> markers = data.markers();
        List<GmusNoteEvent> notes = data.notes();
        boolean hadMarkerBeat = false;
        boolean markerBass = false;
        boolean markerTreble = false;
        float markerEnergy = 0.0f;
        float markerBpm = 0.0f;
        float batchEnergy = 0.0f;
        float batchPitchSum = 0.0f;
        int batchPitchCount = 0;
        int batchAnyNotes = 0;
        boolean batchBass = false;
        boolean batchTreble = false;
        float[] rawBands = null;

        soundEmitter.beginTickBatch();
        try {
            // 1. Drain any due scheduled note-offs first (before triggering new notes at
            // the same instant)
            voiceAllocator.drainDueStops(nowNanos, streamId, listeners, soundEmitter, soundCategory);

            // 2. Process due explicit control events (STOP_ALL / STOP_TRACK /
            // STOP_CHOKE_GROUP)
            while (true) {
                GmusControlEvent ctrl;
                synchronized (cursor) {
                    if (cursor.controlIndex >= controls.size())
                        break;
                    ctrl = controls.get(cursor.controlIndex);
                    if (ctrl.timeUs() > nowUs)
                        break;
                    cursor.controlIndex++;
                }
                switch (ctrl.action()) {
                    case GmusControlEvent.ACTION_STOP_ALL ->
                        voiceAllocator.stopStream(streamId, listeners, soundEmitter, soundCategory);
                    case GmusControlEvent.ACTION_STOP_TRACK ->
                        voiceAllocator.stopTrack(streamId, ctrl.targetId(), listeners, soundEmitter, soundCategory);
                    case GmusControlEvent.ACTION_STOP_CHOKE_GROUP ->
                        voiceAllocator.stopChokeGroup(streamId, ctrl.targetId(), listeners, soundEmitter,
                                soundCategory);
                    default -> {
                    }
                }
            }

            // 3. Crossfade evaluation (skipped for consecutive album tracks so gapless
            // album transitions stay seamless)
            if (isMain && crossfadeEnabled && nextSong == null && !queue.isEmpty() && durationUs > 0
                    && !isConsecutiveAlbumTransition(current, queue.peek(), albumSequentialMode)) {
                long remainingUs = Math.max(0L, durationUs - nowUs);
                long allowedCrossfadeMs;
                if (data.outroStartUs() > 0 && data.outroStartUs() < durationUs) {
                    allowedCrossfadeMs = Math.max(1000L, Math.min(12000L, (durationUs - data.outroStartUs()) / 1000L));
                } else {
                    allowedCrossfadeMs = Math.max(1000L, Math.min(8000L, (durationUs / 1000L) / 4L));
                }
                if (remainingUs <= allowedCrossfadeMs * 1000L) {
                    beginCrossfadeToNext(allowedCrossfadeMs);
                }
            }

            fadeVol = 1.0f;
            if (crossfadeEnabled && nextSong != null && crossfadeStartTime != -1) {
                long elapsed = System.currentTimeMillis() - crossfadeStartTime;
                if (isMain) {
                    fadeVol = Math.max(0.0f, 1.0f - (elapsed / (float) currentCrossfadeMs));
                } else {
                    fadeVol = Math.min(1.0f, elapsed / (float) currentCrossfadeMs);
                }
            }

            float masterVolScalar = (this.volume / 100.0f);
            volumeMultiplier = masterVolScalar * fadeVol;

            // 4. Advance audio-time beat / section markers (BPM tracking only; visualizer
            // uses look-ahead below)
            while (true) {
                GmusBeatMarker marker;
                synchronized (cursor) {
                    if (cursor.markerIndex >= markers.size())
                        break;
                    marker = markers.get(cursor.markerIndex);
                    if (marker.timeUs() > nowUs)
                        break;
                    cursor.markerIndex++;
                }
                smoothedRhythmicBpm = marker.bpm();
            }

            // 5. Process due audio note events
            while (true) {
                GmusNoteEvent note;
                synchronized (cursor) {
                    if (cursor.noteIndex >= notes.size())
                        break;
                    note = notes.get(cursor.noteIndex);
                    if (note.triggerTimeUs() > nowUs)
                        break;
                    cursor.noteIndex++;
                }

                if (listeners.isEmpty() || volumeMultiplier <= 0.0f) {
                    continue;
                }

                GmusTrack track = data.track(note.trackId());
                if (track != null && track.muted()) {
                    continue;
                }
                GmusInstrument inst = data.instrument(note.instrumentId());
                if (inst == null) {
                    continue;
                }

                if (crossfadeEnabled && nextSong != null && fadeVol < 0.5f
                        && (note.skipOnCrossfade() || inst.role() == GmusRole.DRUM)) {
                    continue;
                }

                float trackVol = track != null ? track.volume() : 1.0f;
                float noteGain = (note.velocity() / 100.0f) * trackVol * inst.gainScalar() * data.replayGainScalar();
                float finalVolume = noteGain * volumeMultiplier;
                if (finalVolume <= 0.0001f) {
                    continue;
                }

                SpatialPosition3D effective3D = note.position3D() != null
                        ? note.position3D()
                        : (track != null ? track.position3D() : null);

                int rawPan = (note.pan() != GmusNoteEvent.INHERIT_TRACK_PAN)
                        ? note.pan()
                        : (track != null ? track.pan() : 0);
                float effectivePanning = effective3D != null
                        ? effective3D.toLegacyNbsPanning()
                        : AudioMath.gmusPanToNbsPanning(rawPan);

                int effPriority = (track != null && track.priority() > 0) ? track.priority() : inst.priority();
                if (track != null && track.lowPriority()) {
                    effPriority = Math.min(effPriority, 40);
                }
                int effChokeGroup = (track != null && track.chokeGroup() > 0) ? track.chokeGroup() : inst.chokeGroup();

                long stopAtNanos = (note.durationUs() > 0 && !note.hasNoAutoStop())
                        ? (anchorNanos + note.stopTimeUs() * 1000L)
                        : 0L;

                for (AudioListener listener : listeners.values()) {
                    float listenerVol = finalVolume * listener.getVolume();
                    if (listenerVol <= 0.0001f) {
                        continue;
                    }
                    if (data.panLawCompensation()) {
                        listenerVol = effective3D != null
                                ? AudioMath.compensate3DVolume(listenerVol, effective3D.distance())
                                : AudioMath.compensateStereoPanVolume(listenerVol, effectivePanning);
                    }

                    boolean packActive = !this.transposeNotes && InstrumentsPack.isPackActive(listener.uuid());
                    InstrumentsPack.ResolvedGmusVoice probe = InstrumentsPack.resolveGmusVoice(
                            inst, note.key(), note.pitchCents(), note.velocity(),
                            note.articulation(), -1, listener.uuid(), this.transposeNotes);
                    int effectivePoolSize = (packActive && inst.hasVoicePool()) ? inst.voicePoolSize() : 0;

                    VoicePoolAllocator.AllocationResult alloc = voiceAllocator.prepareNote(
                            listener.uuid(), streamId, effChokeGroup, effPriority,
                            probe.poolBaseKey(), effectivePoolSize, nowNanos);
                    for (String stopSoundId : alloc.soundsToStopFirst()) {
                        try {
                            soundEmitter.stopSound(listener, stopSoundId, soundCategory);
                        } catch (Exception ignored) {
                        }
                    }
                    if (!alloc.admitted()) {
                        continue;
                    }

                    InstrumentsPack.ResolvedGmusVoice voice = alloc.poolSlot() >= 0
                            ? probe.withPoolSlot(alloc.poolSlot())
                            : probe;

                    float referenceYawDeg = 0.0f;
                    if (effective3D != null) {
                        referenceYawDeg = resolveReferenceYaw(listener);
                        soundEmitter.playSound3D(
                                listener,
                                voice.soundEvent(),
                                soundCategory,
                                listenerVol,
                                voice.pitch(),
                                effective3D,
                                referenceYawDeg,
                                note.seed());
                    } else {
                        soundEmitter.playSound(
                                listener,
                                voice.soundEvent(),
                                soundCategory,
                                listenerVol,
                                voice.pitch(),
                                effectivePanning,
                                note.seed());
                    }

                    voiceAllocator.registerVoice(
                            listener.uuid(), streamId, note.trackId(), effChokeGroup, effPriority,
                            voice, alloc.poolSlot(), nowNanos, stopAtNanos, inst,
                            listenerVol, effectivePanning, effective3D, referenceYawDeg, note.hasNoAutoStop());
                }
            }
        } finally {
            soundEmitter.endTickBatch();
        }

        // 5a. Visualizer beat look-ahead (75 ms ahead of audio so bars visually peak
        // right on the beat)
        long beatNowUs = nowUs + BEAT_LOOKAHEAD_US;
        if (musicBeatListener != null && !listeners.isEmpty() && fadeVol > 0.001f) {
            while (true) {
                GmusBeatMarker marker;
                synchronized (cursor) {
                    if (cursor.beatMarkerIndex >= markers.size())
                        break;
                    marker = markers.get(cursor.beatMarkerIndex);
                    if (marker.timeUs() > beatNowUs)
                        break;
                    cursor.beatMarkerIndex++;
                }
                if (marker.beatType() != GmusBeatMarker.TYPE_SECTION) {
                    boolean isDownbeat = marker.beatType() == GmusBeatMarker.TYPE_DOWNBEAT;
                    boolean isDrop = marker.beatType() == GmusBeatMarker.TYPE_DROP;
                    float beatEnergy = Math.min(1.0f, (isDrop ? 1.0f : (isDownbeat ? 0.88f : 0.65f)) * fadeVol);
                    if (rawBands == null) {
                        rawBands = new float[MusicSpectrumMath.SPECTRUM_BANDS];
                    }
                    MusicSpectrumMath.accumulateGmusBeatMarker(rawBands, marker.beatType(), 1.0f);
                    hadMarkerBeat = true;
                    markerBass |= (isDownbeat || isDrop);
                    markerTreble |= isDrop;
                    markerEnergy = Math.max(markerEnergy, beatEnergy);
                    markerBpm = marker.bpm();
                }
            }

            while (true) {
                GmusNoteEvent note;
                synchronized (cursor) {
                    if (cursor.beatNoteIndex >= notes.size())
                        break;
                    note = notes.get(cursor.beatNoteIndex);
                    if (note.triggerTimeUs() > beatNowUs)
                        break;
                    cursor.beatNoteIndex++;
                }
                GmusTrack track = data.track(note.trackId());
                if (track != null && track.muted()) {
                    continue;
                }
                GmusInstrument inst = data.instrument(note.instrumentId());
                if (inst == null) {
                    continue;
                }
                if (crossfadeEnabled && nextSong != null && fadeVol < 0.5f
                        && (note.skipOnCrossfade() || inst.role() == GmusRole.DRUM)) {
                    continue;
                }
                float trackVol = track != null ? track.volume() : 1.0f;
                float visGain = (note.velocity() / 100.0f) * trackVol * inst.gainScalar();
                if (visGain <= 0.0001f) {
                    continue;
                }
                if (rawBands == null) {
                    rawBands = new float[MusicSpectrumMath.SPECTRUM_BANDS];
                }
                int noteFlags = MusicSpectrumMath.accumulateGmusNote(rawBands, note, inst, track, visGain);
                if ((noteFlags & MusicSpectrumMath.FLAG_BASS_KICK) != 0) {
                    batchBass = true;
                }
                if ((noteFlags & MusicSpectrumMath.FLAG_HIGH_ACCENT) != 0) {
                    batchTreble = true;
                }
                batchEnergy += visGain;
                batchAnyNotes++;

                GmusRole role = inst.role();
                if (role != GmusRole.DRUM && role != GmusRole.SFX && !inst.isUnpitched()) {
                    batchPitchSum += (note.key() / 45.0f);
                    batchPitchCount++;
                }
            }
        }

        if (batchPitchCount > 0) {
            float instantPitch = Math.max(0.5f, Math.min(2.0f, batchPitchSum / batchPitchCount));
            smoothedVisualizerPitch = smoothedVisualizerPitch * 0.65f + instantPitch * 0.35f;
        }

        // Emit unified GMUS visualizer beat + 8-band spectrum event (scaled by
        // crossfade fadeVol, not personal volume)
        if (musicBeatListener != null && (hadMarkerBeat || batchAnyNotes > 0) && fadeVol > 0.001f) {
            float noteEnergy = Math.min(1.0f, (batchEnergy / 2.2f) * fadeVol);
            float energy = Math.max(markerEnergy, noteEnergy);
            float avgPitch = batchPitchCount > 0
                    ? Math.max(0.5f, Math.min(2.0f, batchPitchSum / batchPitchCount))
                    : smoothedVisualizerPitch;
            float activeBpm = hadMarkerBeat ? markerBpm : data.getBpmAtUs(beatNowUs);
            float visTempo = GmusTimelineData.bpmToVisualizerTempo(activeBpm);
            float[] spectrum = MusicSpectrumMath.normalizeBands(rawBands, fadeVol);
            try {
                musicBeatListener.accept(new MusicBeatEvent(
                        this, current, beatNowUs / 1000L, visTempo, energy,
                        markerBass || batchBass, markerTreble || batchTreble, avgPitch, spectrum));
            } catch (Exception ignored) {
            }
        }

        // 5b. Process synced lyrics (line-by-line & word-by-word karaoke) for main
        // stream
        long nextLyricTransitionUs = Long.MAX_VALUE;
        if (isMain && data.hasLyrics()) {
            nextLyricTransitionUs = processSyncedLyrics(current, data, cursor, nowUs);
        }

        // 6. Check completion or loop wrap for main stream
        long effectiveEndUs = (isMain && current.getMetadata().isLoop())
                ? data.effectiveLoopEndUs()
                : durationUs;
        if (isMain && nowUs >= effectiveEndUs) {
            if (nextSong != null) {
                promoteNextSongToMain();
                return System.nanoTime();
            } else if (current.getMetadata().isLoop() && shouldLoopSong(current)) {
                long loopStartUs = data.loopStartUs();
                voiceAllocator.stopStream(STREAM_MAIN, listeners, soundEmitter, soundCategory);
                mainTimeline.seek(data, loopStartUs);
                songTick.set(loopStartUs / 1000L);
                return System.nanoTime();
            } else if (!queue.isEmpty() && isConsecutiveAlbumTransition(current, queue.peek(), albumSequentialMode)) {
                Song nextTrack = queue.poll();
                if (nextTrack != null && nextTrack.isTimelineSong() && nextTrack.getTimelineData() != null) {
                    // True microsecond-accurate gapless album handoff:
                    // - Anchor Track N+1 to Track N's exact effectiveEndUs wall-clock boundary (0
                    // drift!)
                    // - Keep active VoicePoolAllocator slots alive so ringing tails cross the
                    // boundary uncut!
                    // - Dispatch Track N+1's t=0 events immediately in this same clock step (0.0 ms
                    // gap!)
                    this.currentSongLoops.set(0);
                    long boundaryNanos = anchorNanos + effectiveEndUs * 1000L;
                    long carryOverUs = Math.max(0L, (nowNanos - boundaryNanos) / 1000L);
                    this.song = nextTrack;
                    this.songTick.set(carryOverUs / 1000L);
                    this.songStartTime = Instant.now().getEpochSecond();
                    this.mainTimeline.seekGaplessStart(boundaryNanos, carryOverUs);
                    fireLyricClear(nextTrack);
                    fireSongNextEvent();
                    if (nextTrack.getTimelineData().durationUs() > 0L) {
                        return stepTimelinePlayback(STREAM_MAIN, nextTrack, mainTimeline, songTick, true);
                    }
                    return System.nanoTime();
                }
                if (nextTrack != null) {
                    this.currentSongLoops.set(0);
                    playSong(nextTrack, 0, false);
                    fireSongNextEvent();
                    return playing.get() ? System.nanoTime() : Long.MIN_VALUE;
                }
            } else {
                this.currentSongLoops.set(0);
                handleSongCompletion();
                return playing.get() ? System.nanoTime() : Long.MIN_VALUE;
            }
        }

        if (!isMain && (nextSong == null || !playing.get())) {
            return Long.MIN_VALUE;
        }

        // 7. Compute exact microsecond wakeup deadline
        long nextWakeUs = nowUs + TIMELINE_MAX_IDLE_US;
        if (effectiveEndUs > nowUs && effectiveEndUs < nextWakeUs) {
            nextWakeUs = effectiveEndUs;
        }
        synchronized (cursor) {
            if (cursor.noteIndex < notes.size()) {
                nextWakeUs = Math.min(nextWakeUs, notes.get(cursor.noteIndex).triggerTimeUs());
            }
            if (cursor.markerIndex < markers.size()) {
                nextWakeUs = Math.min(nextWakeUs, markers.get(cursor.markerIndex).timeUs());
            }
            if (musicBeatListener != null) {
                if (cursor.beatNoteIndex < notes.size()) {
                    nextWakeUs = Math.min(nextWakeUs,
                            Math.max(nowUs, notes.get(cursor.beatNoteIndex).triggerTimeUs() - BEAT_LOOKAHEAD_US));
                }
                if (cursor.beatMarkerIndex < markers.size()) {
                    nextWakeUs = Math.min(nextWakeUs,
                            Math.max(nowUs, markers.get(cursor.beatMarkerIndex).timeUs() - BEAT_LOOKAHEAD_US));
                }
            }
            if (cursor.controlIndex < controls.size()) {
                nextWakeUs = Math.min(nextWakeUs, controls.get(cursor.controlIndex).timeUs());
            }
        }
        if (nextLyricTransitionUs < nextWakeUs) {
            nextWakeUs = nextLyricTransitionUs;
        }
        long nextEventNano = anchorNanos + Math.max(nowUs, nextWakeUs) * 1000L;
        long nextStopNano = voiceAllocator.getNextStopDeadlineNanos(streamId);
        return Math.min(nextEventNano, nextStopNano);
    }

    private void beginCrossfadeToNext(long allowedCrossfadeMs) {
        Song upcoming = queue.poll();
        if (upcoming == null) {
            return;
        }
        this.nextSong = upcoming;
        if (upcoming.isTimelineSong()) {
            long firstUs = upcoming.getTimelineData().firstNoteUs();
            this.nextTimeline.seek(upcoming.getTimelineData(), firstUs);
            this.nextSongTick.set(firstUs / 1000L);
        } else {
            long firstTick = getFirstNoteTick(upcoming);
            this.nextTimeline.seek(null, 0L);
            this.nextSongTick.set(firstTick);
        }
        this.crossfadeStartTime = System.currentTimeMillis();
        this.currentCrossfadeMs = allowedCrossfadeMs;

        fireSongNextEvent();
        startNextSongClock();
    }

    private void promoteNextSongToMain() {
        Song incoming = this.nextSong;
        if (incoming == null) {
            return;
        }
        voiceAllocator.stopStream(STREAM_MAIN, listeners, soundEmitter, soundCategory);
        this.song = incoming;
        this.songTick.set(nextSongTick.get());
        if (incoming.isTimelineSong()) {
            this.mainTimeline.copyFrom(nextTimeline);
            this.voiceAllocator.promoteStream(STREAM_NEXT, STREAM_MAIN);
        } else {
            this.mainTimeline.seek(null, 0L);
        }
        this.nextTimeline.seek(null, 0L);
        this.nextSong = null;
        this.crossfadeStartTime = -1;
        this.currentSongLoops.set(0);
        if (nextSongClock != null) {
            nextSongClock.stop();
            nextSongClock = null;
        }
        fireLyricClear(incoming);
    }

    /**
     * Primary NBS tick playback step executed by HighResolutionClock off the main
     * thread.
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
        if (tempo <= 0)
            tempo = 10.0f;

        // Crossfade trigger calculation
        long remainingMs = (long) ((current.getSongLength() - currentTick) * (1000.0 / tempo));
        long totalSongMs = (long) (current.getSongLength() * (1000.0 / tempo));
        long allowedCrossfade = Math.max(1000, Math.min(8000, totalSongMs / 4));

        if (crossfadeEnabled && nextSong == null && !queue.isEmpty() && remainingMs <= allowedCrossfade
                && !isConsecutiveAlbumTransition(current, queue.peek(), albumSequentialMode)) {
            beginCrossfadeToNext(allowedCrossfade);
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
                promoteNextSongToMain();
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
        if (activeNotes != null && !activeNotes.isEmpty()) {
            // Pass 1: Handle Functional Instruments (Sound Stoppers) FIRST.
            // In Open Note Block Studio, Sound Stoppers immediately cut off ongoing voices.
            // Running stoppers before playing new notes on the same tick ensures that any
            // ongoing
            // past sounds on the targeted layers are cleanly cut off without accidentally
            // killing
            // new notes initiated on this tick. Note: In Open Note Block Studio, locked
            // layers
            // only protect tracks from GUI editing and must never suppress Sound Stoppers
            // or playback.
            boolean trackStoppers = currentSong.hasSoundStoppers();
            soundEmitter.beginTickBatch();
            try {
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
                        float listenerVol = finalVolume * listener.getVolume();
                        if (listenerVol <= 0.0001f) {
                            continue;
                        }
                        InstrumentsPack.ResolvedVoice voice = InstrumentsPack.resolveVoice(note, customInst,
                                listener.uuid(), this.transposeNotes);

                        soundEmitter.playSound(
                                listener,
                                voice.soundEvent(),
                                soundCategory,
                                listenerVol,
                                voice.pitch(),
                                effectivePanning);

                        // Track active voice per layer for Sound Stopper handling
                        if (trackStoppers) {
                            Map<Integer, Map<String, Long>> layerSounds = listenerActiveSounds.computeIfAbsent(
                                    listener.uuid(), u -> new ConcurrentHashMap<>());
                            Map<String, Long> sounds = layerSounds.computeIfAbsent(
                                    layer.id(), l -> new ConcurrentHashMap<>());
                            // Clear any older notes on this layer that started at an earlier tick
                            sounds.entrySet().removeIf(e -> e.getValue() < tick);
                            sounds.put(voice.soundEvent(), tick);
                        }
                    }
                }
            } finally {
                soundEmitter.endTickBatch();
            }
        }

        if (musicBeatListener != null) {
            float nbsTempo = Math.max(1.0f, currentSong.getTempo(tick));
            int lookaheadTicks = Math.max(1, Math.round(nbsTempo * 0.075f));
            long beatTick = tick + lookaheadTicks;
            List<Song.PlayedNote> beatNotes = currentSong.getNotesAt(beatTick);
            if (beatNotes == null || beatNotes.isEmpty()) {
                return;
            }

            float totalVol = 0.0f;
            float totalPitch = 0.0f;
            int noteCount = 0;
            boolean bass = false;
            boolean treble = false;
            float[] rawBands = new float[MusicSpectrumMath.SPECTRUM_BANDS];

            for (int i = 0; i < beatNotes.size(); i++) {
                Song.PlayedNote pn = beatNotes.get(i);
                Note n = pn.note();
                if (n.isCustomInstrument()) {
                    CustomInstrument ci = currentSong.getCustomInstrument(n.instrument());
                    if (ci != null && (ci.isSoundStopper() || ci.isTempoChanger()))
                        continue;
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
                int noteFlags = MusicSpectrumMath.accumulateNbsNote(rawBands, n, vol);
                if ((noteFlags & MusicSpectrumMath.FLAG_BASS_KICK) != 0) {
                    bass = true;
                }
                if ((noteFlags & MusicSpectrumMath.FLAG_HIGH_ACCENT) != 0) {
                    treble = true;
                }
                totalVol += vol;
                totalPitch += (n.getKey() / 45.0f);
                noteCount++;
            }

            if (noteCount > 0 && fadeRatio > 0.001f) {
                // Decouple visualizer reactivity from player's personal volume slider; keep
                // crossfade fadeRatio
                float energy = Math.min(1.0f, (totalVol / 85.0f) * fadeRatio);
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
                        // Long gap or sustained note: gently settle toward ambient resting tempo (80
                        // BPM)
                        smoothedRhythmicBpm = smoothedRhythmicBpm * 0.60f + 80.0f * 0.40f;
                    }
                }
                lastNoteEventTimeMs = now;

                // Convert smoothed musical BPM into normalized tempo in the standard 20-TPS
                // scale:
                // 60 BPM -> 10.0, 120 BPM -> 17.5, 180 BPM -> 25.0
                float effectiveTempo = Math.max(10.0f, Math.min(28.0f, 10.0f + (smoothedRhythmicBpm - 60.0f) * 0.125f));
                float[] spectrum = MusicSpectrumMath.normalizeBands(rawBands, fadeRatio);

                try {
                    musicBeatListener.accept(new MusicBeatEvent(this, currentSong, tick, effectiveTempo, energy, bass,
                            treble, avgPitch, spectrum));
                } catch (Exception ignored) {
                }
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
                if (soundEmitter.supportsBlanketStop()) {
                    if (layerMap != null) {
                        layerMap.clear();
                    }
                    try {
                        soundEmitter.stopSound(listener, null, soundCategory);
                    } catch (Exception ignored) {
                    }
                } else if (layerMap != null && !layerMap.isEmpty()) {
                    stopLayerMapSounds(listener, layerMap, tick, maxSoundDurationTicks);
                }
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
            // In Minecraft protocol, StopSoundPacket stops ALL active voices of a given
            // soundEvent
            // across the client in that category. If an untargeted layer is actively
            // playing the same
            // soundEvent, sending stopSound would instantly choke/kill the untargeted
            // layer's note.
            // Therefore, we only dispatch stopSound if no untargeted layer is actively
            // sounding it.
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
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private void stopTrackedSounds(AudioListener listener, @Nullable Song referenceSong, long referenceTick) {
        if (listener == null) {
            return;
        }
        Map<Integer, Map<String, Long>> layerMap = listenerActiveSounds.remove(listener.uuid());
        if (!soundEmitter.supportsBlanketStop() && layerMap != null && !layerMap.isEmpty()) {
            float tempo = referenceSong != null ? referenceSong.getTempo(referenceTick) : 20.0f;
            long maxSoundDurationTicks = Math.max(20, (long) (3.5f * (tempo > 0 ? tempo : 20.0f)));
            stopLayerMapSounds(listener, layerMap, referenceTick, maxSoundDurationTicks);
        }
        try {
            soundEmitter.stopSound(listener, null, soundCategory);
        } catch (Exception ignored) {
        }
    }

    private void stopLayerMapSounds(
            AudioListener listener,
            Map<Integer, Map<String, Long>> layerMap,
            long tick,
            long maxSoundDurationTicks) {
        Set<String> soundsToStop = new HashSet<>();
        for (Map<String, Long> layerSounds : layerMap.values()) {
            if (layerSounds != null) {
                for (Map.Entry<String, Long> entry : layerSounds.entrySet()) {
                    long age = tick - entry.getValue();
                    if (age >= 0 && age <= maxSoundDurationTicks) {
                        soundsToStop.add(entry.getKey());
                    }
                }
            }
        }
        layerMap.clear();
        for (String soundEvent : soundsToStop) {
            try {
                soundEmitter.stopSound(listener, soundEvent, soundCategory);
            } catch (Exception ignored) {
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
                this::stepNextSongPlayback);
        nextSongClock.start();
    }

    private long stepNextSongPlayback(long previousTargetNano) {
        if (!playing.get() || nextSong == null) {
            return Long.MIN_VALUE;
        }
        Song incoming = this.nextSong;
        if (incoming.isTimelineSong()) {
            return stepTimelinePlayback(STREAM_NEXT, incoming, nextTimeline, nextSongTick, false);
        }
        boolean keepGoing = tickNextSongPlayback();
        if (!keepGoing) {
            return Long.MIN_VALUE;
        }
        float tempo = incoming.getTempo(nextSongTick.get());
        if (tempo <= 0)
            tempo = 10.0f;
        long nanosPerTick = (long) (1_000_000_000.0 / tempo);
        long now = System.nanoTime();
        long nextTarget = (previousTargetNano == 0L ? now : previousTargetNano) + nanosPerTick;
        if (now >= nextTarget) {
            nextTarget = now + nanosPerTick;
        }
        return nextTarget;
    }

    private boolean tickNextSongPlayback() {
        if (!playing.get() || nextSong == null) {
            return false;
        }

        Song incoming = this.nextSong;
        long currentTick = nextSongTick.get();
        float tempo = incoming.getTempo(currentTick);
        if (tempo <= 0)
            tempo = 10.0f;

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
                playSong(next, 0, false);
                fireSongNextEvent();
                return;
            }
        }
        endedNaturally = true;
        playing.set(false);
        clock.stop();
        fireLyricClear(this.song);
        fireSongEndEvent();
    }

    private Consumer<SongNextEvent> songNextListener = null;
    private Consumer<SongEndEvent> songEndListener = null;
    private Consumer<MusicBeatEvent> musicBeatListener = null;
    private Consumer<MusicLyricEvent> musicLyricListener = null;

    public void setSongNextListener(Consumer<SongNextEvent> listener) {
        this.songNextListener = listener;
    }

    public void setSongEndListener(Consumer<SongEndEvent> listener) {
        this.songEndListener = listener;
    }

    public void setMusicBeatListener(Consumer<MusicBeatEvent> listener) {
        this.musicBeatListener = listener;
    }

    public void setMusicLyricListener(Consumer<MusicLyricEvent> listener) {
        this.musicLyricListener = listener;
    }

    /**
     * Returns the live real-time playback position in microseconds for a GMUS
     * timeline song,
     * derived directly from the active high-resolution audio anchor for smooth
     * 20Hz+ UI animation.
     */
    public long getLiveTimelinePositionUs() {
        long anchor = mainTimeline.anchorNanos;
        if (playing.get() && anchor != -1L) {
            return Math.max(0L, (System.nanoTime() - anchor) / 1000L);
        }
        return mainTimeline.currentPosUs;
    }

    private record ResolvedLyricState(
            @Nullable GmusLyricLine line,
            int lyricIndex,
            int activeWordIndex,
            long lineEndUs,
            boolean preCue,
            long nextTransitionUs) {
    }

    /**
     * Resolves the currently active or upcoming pre-cued lyric line at
     * {@code nowUs} along with the
     * exact next microsecond transition boundary. Shared by both the timeline
     * scheduler and live 20Hz snapshots.
     */
    private static ResolvedLyricState resolveLyricState(GmusTimelineData data, long nowUs) {
        List<GmusLyricLine> lyrics = data.lyrics();
        int idx = data.findLatestLyricIndexAt(nowUs);

        // 1. Check if the line at/before nowUs is actively being sung right now
        if (idx >= 0) {
            GmusLyricLine candidate = lyrics.get(idx);
            long endUs = data.getLyricLineEndUs(idx);
            if (!candidate.isClear() && nowUs < endUs) {
                int activeWordIdx = candidate.findActiveWordIndex(nowUs);
                long nextTransitionUs = endUs;
                if (candidate.hasWords() && activeWordIdx + 1 < candidate.words().size()) {
                    long nextWordUs = candidate.timeUs() + candidate.words().get(activeWordIdx + 1).offsetUs();
                    if (nextWordUs > nowUs) {
                        nextTransitionUs = Math.min(nextTransitionUs, nextWordUs);
                    }
                }
                int nextLineIdx = idx + 1;
                if (nextLineIdx < lyrics.size()) {
                    long nextLineUs = lyrics.get(nextLineIdx).timeUs();
                    if (nextLineUs > nowUs) {
                        nextTransitionUs = Math.min(nextTransitionUs, nextLineUs);
                    }
                }
                return new ResolvedLyricState(candidate, idx, activeWordIdx, endUs, false, nextTransitionUs);
            }
        }

        // 2. Otherwise look ahead for the next non-clear lyric line to pre-cue up to
        // LYRIC_PRE_CUE_LEAD_US early
        int nextIdx = Math.max(0, idx + 1);
        while (nextIdx < lyrics.size() && lyrics.get(nextIdx).isClear()) {
            nextIdx++;
        }
        if (nextIdx < lyrics.size()) {
            GmusLyricLine upcoming = lyrics.get(nextIdx);
            long preCueStartUs = Math.max(0L, upcoming.timeUs() - LYRIC_PRE_CUE_LEAD_US);
            if (nowUs >= preCueStartUs) {
                long upcomingEndUs = data.getLyricLineEndUs(nextIdx);
                return new ResolvedLyricState(upcoming, nextIdx, -1, upcomingEndUs, true, upcoming.timeUs());
            }
            return new ResolvedLyricState(null, -1, -1, 0L, false, preCueStartUs);
        }

        return new ResolvedLyricState(null, -1, -1, 0L, false, Long.MAX_VALUE);
    }

    /**
     * Returns the currently active (or pre-cued upcoming) synced lyric event
     * snapshot, or {@code null} if none.
     * Useful for smooth 20Hz gradient/BossBar animation and when a player enables
     * lyrics or joins Radio mid-line.
     */
    @Nullable
    public MusicLyricEvent getActiveLyricSnapshot() {
        Song current = this.song;
        if (!playing.get() || current == null || !current.isTimelineSong() || current.getTimelineData() == null) {
            return null;
        }
        GmusTimelineData data = current.getTimelineData();
        if (!data.hasLyrics()) {
            return null;
        }
        long nowUs = getLiveTimelinePositionUs();
        ResolvedLyricState state = resolveLyricState(data, nowUs);
        if (state.line() == null) {
            return null;
        }
        float progress = computeLyricProgress(state.line(), state.lineEndUs(), nowUs);
        return new MusicLyricEvent(this, current, state.line(), state.activeWordIndex(), progress, nowUs,
                state.lineEndUs());
    }

    private long processSyncedLyrics(Song current, GmusTimelineData data, TimelineCursor cursor, long nowUs) {
        ResolvedLyricState state = resolveLyricState(data, nowUs);

        boolean changed;
        synchronized (cursor) {
            changed = (state.lyricIndex() != cursor.lastEmittedLyricIndex)
                    || (state.activeWordIndex() != cursor.lastEmittedWordIndex)
                    || (state.preCue() != cursor.lastEmittedPreCue);
            if (changed) {
                cursor.lastEmittedLyricIndex = state.lyricIndex();
                cursor.lastEmittedWordIndex = state.activeWordIndex();
                cursor.lastEmittedPreCue = state.preCue();
            }
        }

        if (changed && musicLyricListener != null) {
            float progress = state.line() != null ? computeLyricProgress(state.line(), state.lineEndUs(), nowUs) : 0.0f;
            try {
                musicLyricListener.accept(new MusicLyricEvent(
                        this, current, state.line(), state.activeWordIndex(), progress, nowUs, state.lineEndUs()));
            } catch (Exception ignored) {
            }
        }

        return state.nextTransitionUs();
    }

    private static float computeLyricProgress(GmusLyricLine line, long endUs, long nowUs) {
        long span = Math.max(1L, endUs - line.timeUs());
        return Math.min(1.0f, Math.max(0.0f, (nowUs - line.timeUs()) / (float) span));
    }

    private void fireLyricClear(@Nullable Song refSong) {
        synchronized (mainTimeline) {
            mainTimeline.lastEmittedLyricIndex = -1;
            mainTimeline.lastEmittedWordIndex = -1;
            mainTimeline.lastEmittedPreCue = false;
        }
        if (musicLyricListener != null) {
            try {
                musicLyricListener.accept(new MusicLyricEvent(this, refSong, null, -1, 0.0f, 0L, 0L));
            } catch (Exception ignored) {
            }
        }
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
        if (note.isCustomInstrument())
            return false;
        int inst = note.instrument();
        return inst == 1 || inst == 2 || inst == 3 || inst == 4; // Bass, BD, Snare, Click
    }

    private long getFirstNoteTick(Song s) {
        if (s.isTimelineSong() && s.getTimelineData() != null) {
            return s.getTimelineData().firstNoteUs() / 1000L;
        }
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

        public Builder() {
        }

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
