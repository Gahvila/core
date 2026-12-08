package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.music.engine.gmus.GmusInstrument;
import net.gahvila.gahvilacore.music.engine.gmus.GmusNoteEvent;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTimelineData;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTrack;
import net.gahvila.gahvilacore.music.engine.model.Layer;
import net.gahvila.gahvilacore.music.engine.model.Note;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.sync.MusicSpectrumMath;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Computes compact SoundCloud-style song amplitude waveforms (0..7) and live mini-EQ
 * frequency levels (0..7) for both {@code .gmus} and {@code .nbs} songs.
 */
public final class MusicWaveformAnalyzer {

    public static final int MAX_LEVEL = 7;

    private static final Map<Integer, Map<Song, byte[]>> WAVEFORM_CACHES = new ConcurrentHashMap<>();

    private MusicWaveformAnalyzer() {
    }

    /**
     * Returns a cached {@code segments}-length array of waveform bar levels in {@code [0, 7]}
     * representing the song's loudness contour from start to end.
     */
    public static byte[] getWaveform(@Nullable Song song, int segments) {
        if (segments <= 0) {
            return new byte[0];
        }
        if (song == null) {
            return new byte[segments];
        }
        Map<Song, byte[]> cache = WAVEFORM_CACHES.computeIfAbsent(
                segments, k -> Collections.synchronizedMap(new WeakHashMap<>()));
        byte[] cached = cache.get(song);
        if (cached != null) {
            return cached;
        }
        byte[] computed = computeWaveform(song, segments);
        cache.put(song, computed);
        return computed;
    }

    private static byte[] computeWaveform(Song song, int segments) {
        float[] buckets = new float[segments];
        if (song.isTimelineSong() && song.getTimelineData() != null) {
            GmusTimelineData data = song.getTimelineData();
            long durationUs = Math.max(1L, data.durationUs());
            double bucketUs = (double) durationUs / segments;
            for (GmusNoteEvent note : data.notes()) {
                float w = Math.max(0.05f, note.velocity() / 100.0f);
                if (note.isAccent()) {
                    w *= 1.25f;
                }
                int idx = (int) Math.min(segments - 1, Math.max(0, (note.triggerTimeUs() * (long) segments) / durationUs));
                buckets[idx] += w;
                // Slightly bleed sustained notes into the next bucket if they span across bucket boundaries
                if (note.durationUs() > bucketUs * 0.75 && idx + 1 < segments) {
                    buckets[idx + 1] += w * 0.35f;
                }
            }
        } else {
            long totalTicks = Math.max(1L, song.getSongLength());
            for (Layer layer : song.getLayers()) {
                float layerVol = Math.max(0.0f, layer.getVolume() / 100.0f);
                if (layerVol <= 0.001f) continue;
                for (Map.Entry<Long, Note> entry : layer.getNotes().entrySet()) {
                    long tick = entry.getKey();
                    if (tick < 0) continue;
                    Note note = entry.getValue();
                    float noteVol = Math.max(0.05f, note.getVolume() / 100.0f);
                    int idx = (int) Math.min(segments - 1, (tick * (long) segments) / totalTicks);
                    buckets[idx] += layerVol * noteVol;
                }
            }
        }

        // Gentle 3-tap smoothing so transitions read like an audio envelope
        float[] smoothed = new float[segments];
        for (int i = 0; i < segments; i++) {
            float prev = i > 0 ? buckets[i - 1] : buckets[i];
            float next = i + 1 < segments ? buckets[i + 1] : buckets[i];
            smoothed[i] = prev * 0.16f + buckets[i] * 0.68f + next * 0.16f;
        }

        // Normalize against the 95th percentile so a single huge hit doesn't flatten the rest
        float[] sorted = Arrays.copyOf(smoothed, segments);
        Arrays.sort(sorted);
        float p95 = sorted[Math.min(segments - 1, (int) (segments * 0.95))];
        float maxVal = sorted[segments - 1];
        float ceiling = Math.max(p95, maxVal * 0.65f);
        if (ceiling <= 0.0001f) {
            byte[] flat = new byte[segments];
            Arrays.fill(flat, (byte) 1);
            return flat;
        }

        byte[] result = new byte[segments];
        for (int i = 0; i < segments; i++) {
            float norm = Math.max(0.0f, Math.min(1.0f, smoothed[i] / ceiling));
            // Perceptual sqrt curve gives lively height variation across quiet & loud sections
            float shaped = (float) Math.sqrt(norm);
            int level = Math.round(shaped * MAX_LEVEL);
            result[i] = (byte) Math.max(0, Math.min(MAX_LEVEL, level));
        }
        return result;
    }

    /**
     * Samples live musical spectrum energy around {@code currentTick} into {@code barCount}
     * quantized LED equalizer bar levels in {@code [0, 7]}.
     */
    public static int[] sampleLiveEqLevels(@Nullable Song song, long currentTick, int barCount) {
        int[] out = new int[Math.max(0, barCount)];
        if (song == null || barCount <= 0) {
            return out;
        }

        float[] rawBands = new float[MusicSpectrumMath.SPECTRUM_BANDS];
        if (song.isTimelineSong() && song.getTimelineData() != null) {
            GmusTimelineData data = song.getTimelineData();
            long nowUs = Math.max(0L, currentTick) * 1000L;
            long windowStartUs = Math.max(0L, nowUs - 340_000L);
            long windowEndUs = nowUs + 60_000L;

            List<GmusNoteEvent> notes = data.notes();
            int startIdx = data.findFirstNoteIndexAtOrAfter(windowStartUs);
            for (int i = startIdx; i < notes.size(); i++) {
                GmusNoteEvent note = notes.get(i);
                long t = note.triggerTimeUs();
                if (t > windowEndUs) break;
                GmusInstrument inst = data.instrument(note.instrumentId());
                if (inst == null) continue;
                GmusTrack track = data.track(note.trackId());

                // Exponential recency weight so just-triggered notes punch harder
                float ageSec = Math.max(0.0f, (nowUs - t) / 1_000_000.0f);
                float decay = (float) Math.exp(-ageSec * 4.5);
                float gain = Math.max(0.05f, note.velocity() / 100.0f) * decay;
                MusicSpectrumMath.accumulateGmusNote(rawBands, note, inst, track, gain);
            }
        } else {
            long startTick = Math.max(0L, currentTick - 4L);
            long endTick = currentTick + 1L;
            for (long t = startTick; t <= endTick; t++) {
                List<Song.PlayedNote> played = song.getNotesAt(t);
                if (played == null || played.isEmpty()) continue;
                float ageTicks = Math.max(0.0f, currentTick - t);
                float decay = (float) Math.exp(-ageTicks * 0.45);
                for (Song.PlayedNote pn : played) {
                    float effVol = (pn.layer().getVolume() / 100.0f) * pn.note().getVolume() * decay;
                    MusicSpectrumMath.accumulateNbsNote(rawBands, pn.note(), effVol);
                }
            }
        }

        float[] norm = MusicSpectrumMath.normalizeBands(rawBands, 0.85f);
        // Map 8 musical bands cleanly into barCount bars (typically 6)
        for (int b = 0; b < barCount; b++) {
            float pos = barCount == 1 ? 3.5f : (b * (float) (MusicSpectrumMath.SPECTRUM_BANDS - 1)) / (barCount - 1);
            int lo = (int) Math.floor(pos);
            int hi = Math.min(MusicSpectrumMath.SPECTRUM_BANDS - 1, lo + 1);
            float frac = pos - lo;
            float val = norm[lo] * (1.0f - frac) + norm[hi] * frac;
            out[b] = Math.max(0, Math.min(MAX_LEVEL, Math.round(val * MAX_LEVEL)));
        }
        return out;
    }
}
