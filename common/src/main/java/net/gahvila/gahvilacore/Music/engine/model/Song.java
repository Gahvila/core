package net.gahvila.gahvilacore.Music.engine.model;

import net.gahvila.gahvilacore.Music.engine.decoder.NbsDecoder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * Modern Java 25 Song data structure representing an Open Note Block Studio song.
 */
public final class Song {
    public static final float DEFAULT_TEMPO = 10.0f;
    public static final long INITIAL_TEMPO_TICK = -1;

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
    private final boolean constantTempo;
    private final boolean unlisted;
    private final Map<Long, List<PlayedNote>> notesByTick;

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
        String desc = this.metadata.getDescription();
        this.unlisted = desc != null && desc.toLowerCase(Locale.ROOT).contains("unlisted");
        this.songLengthInSeconds = calculateTotalDurationInSeconds();

        Map<Long, List<PlayedNote>> byTick = new HashMap<>();
        for (Layer layer : this.layers) {
            for (Map.Entry<Long, Note> entry : layer.getNotes().entrySet()) {
                byTick.computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
                        .add(new PlayedNote(layer, entry.getValue()));
            }
        }
        this.notesByTick = Map.copyOf(byTick);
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

    @Nullable
    public List<PlayedNote> getNotesAt(long tick) {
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
        if (constantTempo) {
            return initialTempo;
        }
        if (tick < INITIAL_TEMPO_TICK) {
            tick = INITIAL_TEMPO_TICK;
        }
        if (tempoChanges.isEmpty()) {
            return initialTempo > 0 ? initialTempo : DEFAULT_TEMPO;
        }
        Map.Entry<Long, Float> entry = tempoChanges.floorEntry(tick);
        if (entry != null && entry.getValue() > 0) {
            return entry.getValue();
        }
        return initialTempo > 0 ? initialTempo : DEFAULT_TEMPO;
    }

    /**
     * Calculates the timestamp in seconds from the beginning of the song to the given tick.
     */
    public double getTimeInSecondsAtTick(long tick) {
        if (tick <= 0 || songLength == 0) return 0.0;
        if (tick >= songLength) return songLengthInSeconds;
        return calculateTimeInSecondsAtTick(tick);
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
        return NbsDecoder.decode(file);
    }

    @NotNull
    public static Song fromStream(@NotNull InputStream stream) {
        return NbsDecoder.decode(stream);
    }

    @NotNull
    public static Song fromBytes(@NotNull byte[] bytes) {
        return NbsDecoder.decode(bytes);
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
