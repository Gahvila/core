package net.gahvila.gahvilacore.music.engine.model;

import net.gahvila.gahvilacore.music.engine.decoder.SongFormatDecoder;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTimelineData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Modern Java 25 Song data structure representing either an Open Note Block Studio (.nbs) song
 * or a microsecond-accurate Gahvila Music Format (.gmus) timeline song.
 */
public final class Song {
    public static final float DEFAULT_TEMPO = 10.0f;
    public static final long INITIAL_TEMPO_TICK = -1;

    private static final float[] EMPTY_FLOAT_ARRAY = new float[0];
    private static final long[] EMPTY_LONG_ARRAY = new long[0];
    private static final long MAX_FLAT_NOTE_ARRAY_TICKS = 200_000L;

    public record PlayedNote(Layer layer, Note note) {}

    private final SongMetadata metadata;
    private final long songLength;
    private final double songLengthInSeconds;
    private final float initialTempo;
    private final boolean isStereo;
    private final int nonCustomInstrumentsCount;
    private final List<Layer> layers;
    private final List<CustomInstrument> customInstruments;
    private final TreeMap<Long, Float> tempoChanges;
    private final long[] tempoChangeTicks;
    private final float[] tempoChangeValues;
    private final boolean constantTempo;
    private final boolean hasSoundStoppers;
    private final boolean unlisted;
    private final boolean christmas;
    private final Map<Long, List<PlayedNote>> notesByTick;
    private final @Nullable List<PlayedNote>[] notesByTickArray;
    private final @Nullable GmusTimelineData timelineData;

    @SuppressWarnings("unchecked")
    public Song(
            @NotNull SongMetadata metadata,
            long songLength,
            float initialTempo,
            boolean isStereo,
            int nonCustomInstrumentsCount,
            @NotNull List<Layer> layers,
            @NotNull List<CustomInstrument> customInstruments,
            @NotNull Map<Long, Float> tempoChanges
    ) {
        this.metadata = Objects.requireNonNull(metadata, "metadata cannot be null");
        this.songLength = Math.max(0, songLength);
        this.initialTempo = initialTempo > 0 ? initialTempo : DEFAULT_TEMPO;
        this.isStereo = isStereo;
        this.nonCustomInstrumentsCount = nonCustomInstrumentsCount;
        this.layers = List.copyOf(layers);
        this.customInstruments = List.copyOf(customInstruments);
        this.tempoChanges = new TreeMap<>(tempoChanges);
        if (!this.tempoChanges.containsKey(INITIAL_TEMPO_TICK)) {
            this.tempoChanges.put(INITIAL_TEMPO_TICK, this.initialTempo);
        }
        boolean singleTempo = true;
        for (float t : this.tempoChanges.values()) {
            float effective = t > 0 ? t : DEFAULT_TEMPO;
            if (Float.compare(effective, this.initialTempo) != 0) {
                singleTempo = false;
                break;
            }
        }
        this.constantTempo = singleTempo;
        if (singleTempo || this.tempoChanges.isEmpty()) {
            this.tempoChangeTicks = EMPTY_LONG_ARRAY;
            this.tempoChangeValues = EMPTY_FLOAT_ARRAY;
        } else {
            int n = this.tempoChanges.size();
            this.tempoChangeTicks = new long[n];
            this.tempoChangeValues = new float[n];
            int idx = 0;
            for (Map.Entry<Long, Float> e : this.tempoChanges.entrySet()) {
                this.tempoChangeTicks[idx] = e.getKey();
                float val = e.getValue() != null ? e.getValue() : 0.0f;
                this.tempoChangeValues[idx] = val > 0 ? val : (this.initialTempo > 0 ? this.initialTempo : DEFAULT_TEMPO);
                idx++;
            }
        }
        boolean stoppers = false;
        for (CustomInstrument ci : this.customInstruments) {
            if (ci != null && ci.isSoundStopper()) {
                stoppers = true;
                break;
            }
        }
        this.hasSoundStoppers = stoppers;
        String desc = this.metadata.getDescription();
        String lowerDesc = desc != null ? desc.toLowerCase(Locale.ROOT) : "";
        this.unlisted = lowerDesc.contains("unlisted");
        this.christmas = lowerDesc.contains("christmas");
        this.timelineData = null;
        this.songLengthInSeconds = calculateTotalDurationInSeconds();

        Map<Long, List<PlayedNote>> byTick = new HashMap<>();
        long minTick = Long.MAX_VALUE;
        long maxTick = Long.MIN_VALUE;
        for (Layer layer : this.layers) {
            for (Map.Entry<Long, Note> entry : layer.getNotes().entrySet()) {
                long t = entry.getKey();
                if (t < minTick) minTick = t;
                if (t > maxTick) maxTick = t;
                byTick.computeIfAbsent(t, k -> new ArrayList<>())
                        .add(new PlayedNote(layer, entry.getValue()));
            }
        }
        if (byTick.isEmpty()) {
            this.notesByTick = Map.of();
            this.notesByTickArray = (List<PlayedNote>[]) new List[0];
        } else if (minTick >= 0 && maxTick <= MAX_FLAT_NOTE_ARRAY_TICKS) {
            int arrLen = (int) Math.max(this.songLength, maxTick) + 1;
            List<PlayedNote>[] arr = (List<PlayedNote>[]) new List[arrLen];
            for (Map.Entry<Long, List<PlayedNote>> entry : byTick.entrySet()) {
                arr[(int) entry.getKey().longValue()] = List.copyOf(entry.getValue());
            }
            this.notesByTickArray = arr;
            this.notesByTick = Map.of();
        } else {
            this.notesByTickArray = null;
            this.notesByTick = Map.copyOf(byTick);
        }
    }

    private Song(
            @NotNull SongMetadata metadata,
            boolean isStereo,
            boolean headerUnlisted,
            @NotNull GmusTimelineData timelineData
    ) {
        this.metadata = Objects.requireNonNull(metadata, "metadata cannot be null");
        this.timelineData = Objects.requireNonNull(timelineData, "timelineData cannot be null");
        long durationUs = timelineData.durationUs();
        // Expose songLength in milliseconds (1000 ticks/sec) so existing progress bars,
        // seek/resume persistence, and tick comparisons work seamlessly.
        this.songLength = durationUs > 0 ? Math.max(1L, (durationUs + 999L) / 1000L) : 0L;
        this.songLengthInSeconds = durationUs / 1_000_000.0;
        this.initialTempo = GmusTimelineData.bpmToVisualizerTempo(timelineData.nominalBpm());
        this.isStereo = isStereo;
        this.nonCustomInstrumentsCount = 20;
        this.layers = List.of();
        this.customInstruments = List.of();
        this.tempoChanges = new TreeMap<>();
        this.tempoChanges.put(INITIAL_TEMPO_TICK, this.initialTempo);
        this.tempoChangeTicks = EMPTY_LONG_ARRAY;
        this.tempoChangeValues = EMPTY_FLOAT_ARRAY;
        this.constantTempo = true;
        this.hasSoundStoppers = false;
        String desc = this.metadata.getDescription();
        String lowerDesc = desc != null ? desc.toLowerCase(Locale.ROOT) : "";
        this.unlisted = headerUnlisted || lowerDesc.contains("unlisted");
        this.christmas = timelineData.christmas() || lowerDesc.contains("christmas");
        this.notesByTick = Map.of();
        this.notesByTickArray = null;
    }

    @NotNull
    public static Song fromTimeline(
            @NotNull SongMetadata metadata,
            boolean isStereo,
            boolean unlisted,
            @NotNull GmusTimelineData timelineData
    ) {
        return new Song(metadata, isStereo, unlisted, timelineData);
    }

    public boolean isTimelineSong() {
        return timelineData != null;
    }

    @Nullable
    public GmusTimelineData getTimelineData() {
        return timelineData;
    }

    public boolean isChristmas() {
        return christmas;
    }

    @NotNull
    public SongMetadata getMetadata() {
        return metadata;
    }

    public long getSongLength() {
        return songLength;
    }

    public double getSongLengthInSeconds() {
        return songLengthInSeconds;
    }

    public float getInitialTempo() {
        return initialTempo;
    }

    public boolean isStereo() {
        return isStereo;
    }

    public boolean has3DAudio() {
        return timelineData != null && timelineData.has3DAudio();
    }

    public boolean isUnlisted() {
        return unlisted;
    }

    public int getNonCustomInstrumentsCount() {
        return nonCustomInstrumentsCount;
    }

    @NotNull
    public List<Layer> getLayers() {
        return layers;
    }

    public boolean hasSoundStoppers() {
        return hasSoundStoppers;
    }

    @Nullable
    public List<PlayedNote> getNotesAt(long tick) {
        if (notesByTickArray != null) {
            if (tick < 0 || tick >= notesByTickArray.length) {
                return null;
            }
            return notesByTickArray[(int) tick];
        }
        return notesByTick.get(tick);
    }

    @Nullable
    public Layer getLayer(int index) {
        if (index >= 0 && index < layers.size()) {
            return layers.get(index);
        }
        return null;
    }

    public int getLayersCount() {
        return layers.size();
    }

    @NotNull
    public List<CustomInstrument> getCustomInstruments() {
        return customInstruments;
    }

    @Nullable
    public CustomInstrument getCustomInstrument(int index) {
        if (index >= 0 && index < customInstruments.size()) {
            return customInstruments.get(index);
        }
        return null;
    }

    public int getCustomInstrumentsCount() {
        return customInstruments.size();
    }

    @NotNull
    public Map<Long, Float> getTempoChanges() {
        return Collections.unmodifiableMap(tempoChanges);
    }

    /**
     * Resolves the song tempo in ticks per second active at the given tick.
     * Takes dynamic in-song tempo changes into account.
     */
    public float getTempo(long tick) {
        if (timelineData != null) {
            return timelineData.getVisualizerTempoAtMs(tick);
        }
        if (constantTempo) {
            return initialTempo;
        }
        if (tick < INITIAL_TEMPO_TICK) {
            tick = INITIAL_TEMPO_TICK;
        }
        if (tempoChangeTicks.length == 0) {
            return initialTempo > 0 ? initialTempo : DEFAULT_TEMPO;
        }
        int idx = Arrays.binarySearch(tempoChangeTicks, tick);
        if (idx < 0) {
            idx = (-idx - 1) - 1;
        }
        if (idx >= 0) {
            return tempoChangeValues[idx];
        }
        return initialTempo > 0 ? initialTempo : DEFAULT_TEMPO;
    }

    /**
     * Calculates the timestamp in seconds from the beginning of the song to the given tick.
     */
    public double getTimeInSecondsAtTick(long tick) {
        if (tick <= 0 || songLength == 0) return 0.0;
        if (tick >= songLength) return songLengthInSeconds;
        if (timelineData != null) {
            return Math.min(songLengthInSeconds, tick / 1000.0);
        }
        return calculateTimeInSecondsAtTick(tick);
    }

    /**
     * Converts a timestamp in seconds from the start of the song to the corresponding song tick
     * (milliseconds for GMUS timeline songs, tempo-adjusted ticks for NBS songs).
     */
    public long getTickAtTimeInSeconds(double targetSeconds) {
        if (targetSeconds <= 0.0 || songLength <= 0) {
            return 0L;
        }
        if (targetSeconds >= songLengthInSeconds) {
            return songLength;
        }
        if (timelineData != null) {
            return Math.min(songLength, Math.max(0L, Math.round(targetSeconds * 1000.0)));
        }
        if (constantTempo) {
            return Math.min(songLength, Math.max(0L, Math.round(targetSeconds * initialTempo)));
        }

        double elapsedSeconds = 0.0;
        long prevTick = 0L;
        float currentTempo = getTempo(0);

        for (Map.Entry<Long, Float> entry : tempoChanges.entrySet()) {
            long changeTick = Math.max(0L, entry.getKey());
            if (changeTick > prevTick) {
                double segSeconds = (changeTick - prevTick) / (double) currentTempo;
                if (elapsedSeconds + segSeconds >= targetSeconds) {
                    long tick = prevTick + Math.round((targetSeconds - elapsedSeconds) * currentTempo);
                    return Math.min(songLength, Math.max(0L, tick));
                }
                elapsedSeconds += segSeconds;
                prevTick = changeTick;
            }
            currentTempo = entry.getValue() > 0 ? entry.getValue() : DEFAULT_TEMPO;
        }

        long tick = prevTick + Math.round((targetSeconds - elapsedSeconds) * currentTempo);
        return Math.min(songLength, Math.max(0L, tick));
    }

    private double calculateTimeInSecondsAtTick(long tick) {
        if (constantTempo) {
            return tick / (double) initialTempo;
        }
        double elapsedSeconds = 0.0;
        long prevTick = 0;
        float currentTempo = getTempo(0);

        for (Map.Entry<Long, Float> entry : tempoChanges.entrySet()) {
            long changeTick = Math.max(0, entry.getKey());
            if (changeTick > tick) break;

            if (changeTick > prevTick) {
                elapsedSeconds += (changeTick - prevTick) / (double) currentTempo;
                prevTick = changeTick;
            }
            currentTempo = entry.getValue() > 0 ? entry.getValue() : DEFAULT_TEMPO;
        }

        if (tick > prevTick) {
            elapsedSeconds += (tick - prevTick) / (double) currentTempo;
        }

        return elapsedSeconds;
    }

    private double calculateTotalDurationInSeconds() {
        if (songLength <= 0) return 0.0;
        return calculateTimeInSecondsAtTick(songLength);
    }

    // Static loader helpers
    @NotNull
    public static Song fromFile(@NotNull File file) throws IOException {
        return SongFormatDecoder.decode(file);
    }

    @NotNull
    public static Song fromStream(@NotNull InputStream stream) {
        return SongFormatDecoder.decode(stream);
    }

    @NotNull
    public static Song fromBytes(@NotNull byte[] bytes) {
        return SongFormatDecoder.decode(bytes);
    }

    @NotNull
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private SongMetadata metadata = new SongMetadata();
        private long songLength = 0;
        private float initialTempo = DEFAULT_TEMPO;
        private boolean isStereo = false;
        private int nonCustomInstrumentsCount = 16;
        private final List<Layer> layers = new ArrayList<>();
        private final List<CustomInstrument> customInstruments = new ArrayList<>();
        private final TreeMap<Long, Float> tempoChanges = new TreeMap<>();

        public Builder metadata(SongMetadata metadata) {
            this.metadata = metadata;
            return this;
        }

        public Builder songLength(long songLength) {
            this.songLength = songLength;
            return this;
        }

        public Builder initialTempo(float initialTempo) {
            this.initialTempo = initialTempo;
            this.tempoChanges.put(INITIAL_TEMPO_TICK, initialTempo);
            return this;
        }

        public Builder isStereo(boolean isStereo) {
            this.isStereo = isStereo;
            return this;
        }

        public Builder nonCustomInstrumentsCount(int count) {
            this.nonCustomInstrumentsCount = count;
            return this;
        }

        public Builder addLayer(Layer layer) {
            if (layer != null) {
                this.layers.add(layer);
            }
            return this;
        }

        public Builder addCustomInstrument(CustomInstrument instrument) {
            if (instrument != null) {
                this.customInstruments.add(instrument);
            }
            return this;
        }

        public Builder tempoChange(long tick, float tempo) {
            if (tempo > 0) {
                this.tempoChanges.put(tick, tempo);
            }
            return this;
        }

        public Song build() {
            return new Song(
                    metadata != null ? metadata : new SongMetadata(),
                    songLength,
                    initialTempo,
                    isStereo,
                    nonCustomInstrumentsCount,
                    layers,
                    customInstruments,
                    tempoChanges
            );
        }
    }
}
