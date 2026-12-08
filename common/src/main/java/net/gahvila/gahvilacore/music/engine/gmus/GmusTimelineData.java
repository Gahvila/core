package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

/**
 * Immutable microsecond-precision timeline payload attached to a {@link net.gahvila.gahvilacore.music.engine.model.Song}
 * loaded from a GMUS v1 binary (.gmus) or JSON (.gmus.json) file.
 */
public final class GmusTimelineData {

    private final long durationUs;
    private final float nominalBpm;
    private final float replayGainDb;
    private final float replayGainScalar;
    private final boolean panLawCompensation;
    private final boolean christmas;
    private final boolean has3DAudio;
    private final int timeSigNumerator;
    private final int timeSigDenominator;
    private final long loopStartUs;
    private final long loopEndUs;
    private final long introEndUs;
    private final long outroStartUs;
    private final List<String> tags;
    private final List<GmusInstrument> instruments;
    private final List<GmusTrack> tracks;
    private final List<GmusNoteEvent> notes;
    private final List<GmusBeatMarker> markers;
    private final List<GmusControlEvent> controls;
    private final List<GmusLyricLine> lyrics;

    public GmusTimelineData(
            long durationUs,
            float nominalBpm,
            float replayGainDb,
            boolean panLawCompensation,
            boolean christmas,
            int timeSigNumerator,
            int timeSigDenominator,
            long loopStartUs,
            long loopEndUs,
            long introEndUs,
            long outroStartUs,
            @NotNull List<String> tags,
            @NotNull List<GmusInstrument> instruments,
            @NotNull List<GmusTrack> tracks,
            @NotNull List<GmusNoteEvent> notes,
            @NotNull List<GmusBeatMarker> markers,
            @NotNull List<GmusControlEvent> controls
    ) {
        this(durationUs, nominalBpm, replayGainDb, panLawCompensation, christmas,
                timeSigNumerator, timeSigDenominator, loopStartUs, loopEndUs,
                introEndUs, outroStartUs, tags, instruments, tracks, notes, markers, controls, List.of());
    }

    public GmusTimelineData(
            long durationUs,
            float nominalBpm,
            float replayGainDb,
            boolean panLawCompensation,
            boolean christmas,
            int timeSigNumerator,
            int timeSigDenominator,
            long loopStartUs,
            long loopEndUs,
            long introEndUs,
            long outroStartUs,
            @NotNull List<String> tags,
            @NotNull List<GmusInstrument> instruments,
            @NotNull List<GmusTrack> tracks,
            @NotNull List<GmusNoteEvent> notes,
            @NotNull List<GmusBeatMarker> markers,
            @NotNull List<GmusControlEvent> controls,
            @NotNull List<GmusLyricLine> lyrics
    ) {
        this(durationUs, nominalBpm, replayGainDb, panLawCompensation, christmas, false,
                timeSigNumerator, timeSigDenominator, loopStartUs, loopEndUs,
                introEndUs, outroStartUs, tags, instruments, tracks, notes, markers, controls, lyrics);
    }

    public GmusTimelineData(
            long durationUs,
            float nominalBpm,
            float replayGainDb,
            boolean panLawCompensation,
            boolean christmas,
            boolean has3DAudio,
            int timeSigNumerator,
            int timeSigDenominator,
            long loopStartUs,
            long loopEndUs,
            long introEndUs,
            long outroStartUs,
            @NotNull List<String> tags,
            @NotNull List<GmusInstrument> instruments,
            @NotNull List<GmusTrack> tracks,
            @NotNull List<GmusNoteEvent> notes,
            @NotNull List<GmusBeatMarker> markers,
            @NotNull List<GmusControlEvent> controls,
            @NotNull List<GmusLyricLine> lyrics
    ) {
        this.durationUs = Math.max(0L, durationUs);
        this.nominalBpm = nominalBpm > 0 ? Math.max(20.0f, Math.min(400.0f, nominalBpm)) : 120.0f;
        this.replayGainDb = Math.max(-24.0f, Math.min(12.0f, replayGainDb));
        this.replayGainScalar = Math.abs(this.replayGainDb) < 0.001f
                ? 1.0f
                : (float) Math.pow(10.0, this.replayGainDb / 20.0);
        this.panLawCompensation = panLawCompensation;
        this.christmas = christmas;
        this.timeSigNumerator = Math.max(1, Math.min(32, timeSigNumerator));
        this.timeSigDenominator = Math.max(1, Math.min(32, timeSigDenominator));
        this.loopStartUs = Math.max(0L, loopStartUs);
        this.loopEndUs = Math.max(0L, loopEndUs);
        this.introEndUs = Math.max(0L, introEndUs);
        this.outroStartUs = Math.max(0L, outroStartUs);
        this.tags = List.copyOf(tags);
        this.instruments = List.copyOf(instruments);
        this.tracks = List.copyOf(tracks);
        this.notes = notes.stream()
                .sorted(Comparator.comparingLong(GmusNoteEvent::triggerTimeUs)
                        .thenComparingLong(GmusNoteEvent::nominalTimeUs))
                .toList();
        this.markers = markers.stream()
                .sorted(Comparator.comparingLong(GmusBeatMarker::timeUs))
                .toList();
        this.controls = controls.stream()
                .sorted(Comparator.comparingLong(GmusControlEvent::timeUs))
                .toList();
        this.lyrics = lyrics.stream()
                .sorted(Comparator.comparingLong(GmusLyricLine::timeUs))
                .toList();
        boolean detected3D = has3DAudio;
        if (!detected3D) {
            for (GmusTrack t : this.tracks) {
                if (t.has3DPosition()) {
                    detected3D = true;
                    break;
                }
            }
        }
        if (!detected3D) {
            for (GmusNoteEvent n : this.notes) {
                if (n.has3DPosition()) {
                    detected3D = true;
                    break;
                }
            }
        }
        this.has3DAudio = detected3D;
    }

    public long durationUs() {
        return durationUs;
    }

    public float nominalBpm() {
        return nominalBpm;
    }

    public float replayGainDb() {
        return replayGainDb;
    }

    public float replayGainScalar() {
        return replayGainScalar;
    }

    public boolean panLawCompensation() {
        return panLawCompensation;
    }

    public boolean christmas() {
        return christmas;
    }

    public boolean has3DAudio() {
        return has3DAudio;
    }

    public int timeSigNumerator() {
        return timeSigNumerator;
    }

    public int timeSigDenominator() {
        return timeSigDenominator;
    }

    public long loopStartUs() {
        return loopStartUs;
    }

    public long loopEndUs() {
        return loopEndUs;
    }

    public long effectiveLoopEndUs() {
        return (loopEndUs > loopStartUs && loopEndUs <= durationUs) ? loopEndUs : durationUs;
    }

    public long introEndUs() {
        return introEndUs;
    }

    public long outroStartUs() {
        return outroStartUs;
    }

    public @NotNull List<String> tags() {
        return tags;
    }

    public @NotNull List<GmusInstrument> instruments() {
        return instruments;
    }

    public @Nullable GmusInstrument instrument(int id) {
        return (id >= 0 && id < instruments.size()) ? instruments.get(id) : null;
    }

    public @NotNull List<GmusTrack> tracks() {
        return tracks;
    }

    public @Nullable GmusTrack track(int id) {
        return (id >= 0 && id < tracks.size()) ? tracks.get(id) : null;
    }

    public @NotNull List<GmusNoteEvent> notes() {
        return notes;
    }

    public @NotNull List<GmusBeatMarker> markers() {
        return markers;
    }

    public @NotNull List<GmusControlEvent> controls() {
        return controls;
    }

    public @NotNull List<GmusLyricLine> lyrics() {
        return lyrics;
    }

    public boolean hasLyrics() {
        return !lyrics.isEmpty();
    }

    /**
     * Returns the index of the latest lyric line whose {@code timeUs <= nowUs}, or {@code -1} if before the first line.
     */
    public int findLatestLyricIndexAt(long nowUs) {
        if (lyrics.isEmpty()) {
            return -1;
        }
        int lo = 0;
        int hi = lyrics.size() - 1;
        int best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lyrics.get(mid).timeUs() <= nowUs) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best;
    }

    /**
     * Computes the effective end timestamp (in µs) for {@code lyrics.get(index)}.
     */
    public long getLyricLineEndUs(int index) {
        if (index < 0 || index >= lyrics.size()) {
            return 0L;
        }
        GmusLyricLine line = lyrics.get(index);
        long nextTimeUs = (index + 1 < lyrics.size()) ? lyrics.get(index + 1).timeUs() : 0L;
        return line.effectiveEndUs(nextTimeUs, durationUs);
    }

    public long firstNoteUs() {
        if (introEndUs > 0 && introEndUs < durationUs) {
            return introEndUs;
        }
        return notes.isEmpty() ? 0L : notes.get(0).triggerTimeUs();
    }

    /**
     * Resolves the active musical BPM at the given microsecond timestamp.
     */
    public float getBpmAtUs(long timeUs) {
        if (markers.isEmpty()) {
            return nominalBpm;
        }
        int lo = 0;
        int hi = markers.size() - 1;
        int best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (markers.get(mid).timeUs() <= timeUs) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best >= 0 ? markers.get(best).bpm() : nominalBpm;
    }

    /**
     * Converts musical BPM at {@code ms} into the [10.0, 28.0] visualizer tempo scale
     * expected by Visualisoija and VelocityMusicManager.
     */
    public float getVisualizerTempoAtMs(long ms) {
        float bpm = getBpmAtUs(Math.max(0L, ms) * 1000L);
        return bpmToVisualizerTempo(bpm);
    }

    public static float bpmToVisualizerTempo(float bpm) {
        return Math.max(10.0f, Math.min(28.0f, 10.0f + (bpm - 60.0f) * 0.125f));
    }

    public int findFirstNoteIndexAtOrAfter(long timeUs) {
        int lo = 0;
        int hi = notes.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (notes.get(mid).triggerTimeUs() < timeUs) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    public int findFirstMarkerIndexAtOrAfter(long timeUs) {
        int lo = 0;
        int hi = markers.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (markers.get(mid).timeUs() < timeUs) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    public int findFirstControlIndexAtOrAfter(long timeUs) {
        int lo = 0;
        int hi = controls.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (controls.get(mid).timeUs() < timeUs) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
