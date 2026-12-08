package net.gahvila.gahvilacore.music.sync;

import net.gahvila.gahvilacore.music.engine.gmus.GmusArticulation;
import net.gahvila.gahvilacore.music.engine.gmus.GmusBeatMarker;
import net.gahvila.gahvilacore.music.engine.gmus.GmusInstrument;
import net.gahvila.gahvilacore.music.engine.gmus.GmusNoteEvent;
import net.gahvila.gahvilacore.music.engine.gmus.GmusRole;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTrack;
import net.gahvila.gahvilacore.music.engine.model.Note;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Shared 8-band musical spectrum analyzer for both GMUS v1 timelines and legacy NBS songs.
 * <p>
 * Band layout (low to high frequency / musical register):
 * <ul>
 *   <li>0: Sub-bass &amp; kick drums</li>
 *   <li>1: Bass &amp; low toms</li>
 *   <li>2: Low-mid warmth, pads &amp; snare body</li>
 *   <li>3: Mid-range chords &amp; accompaniment</li>
 *   <li>4: Upper-mid lead &amp; vocal fundamentals</li>
 *   <li>5: Presence, high melody &amp; vocal formants</li>
 *   <li>6: Brilliance, snare snap &amp; claps</li>
 *   <li>7: Air, hi-hats, cymbals, bells &amp; accents</li>
 * </ul>
 */
public final class MusicSpectrumMath {

    public static final int SPECTRUM_BANDS = 8;

    private MusicSpectrumMath() {}

    /**
     * Result flags from accumulating a single note into an 8-band buffer.
     */
    public static final int FLAG_BASS_KICK = 1 << 0;
    public static final int FLAG_HIGH_ACCENT = 1 << 1;

    /**
     * Accumulates a GMUS v1 note event into {@code rawBands} (length {@value #SPECTRUM_BANDS}),
     * taking into account concert pitch, fine tuning, velocity/gain, articulation, flags,
     * and {@link GmusRole} / unpitched percussion classification.
     *
     * @return bitmask of {@link #FLAG_BASS_KICK} and/or {@link #FLAG_HIGH_ACCENT}
     */
    public static int accumulateGmusNote(
            float[] rawBands,
            GmusNoteEvent note,
            GmusInstrument inst,
            @Nullable GmusTrack track,
            float noteGain
    ) {
        if (rawBands == null || rawBands.length < SPECTRUM_BANDS || noteGain <= 0.0001f) {
            return 0;
        }

        GmusRole role = resolveEffectiveRole(inst, track);
        float weight = noteGain;
        if (note.isAccent()) {
            weight *= 1.25f;
        }
        GmusArticulation art = note.articulation();
        if (art == GmusArticulation.HARD) {
            weight *= 1.18f;
        } else if (art == GmusArticulation.SOFT) {
            weight *= 0.78f;
        }

        int flags = 0;

        if (role == GmusRole.DRUM || inst.isUnpitched()) {
            flags |= accumulateGmusPercussion(rawBands, note, inst, weight);
            if (note.isAccent()) {
                rawBands[7] += weight * 0.25f;
                flags |= FLAG_HIGH_ACCENT;
            }
            return flags;
        }

        // Concert pitch in NBS key space (45 = F#4 = MIDI 66; midi = key + 21)
        float effectiveKey = note.key() + (note.pitchCents() + inst.tuningCents()) / 100.0f;

        switch (role) {
            case BASS -> {
                float pos = clamp((effectiveKey - 14.0f) / 8.5f, 0.0f, 3.0f);
                addBandSplatted(rawBands, pos, weight * 1.00f);
                // Light upper harmonic presence without smearing mid bands
                addBandSplatted(rawBands, Math.min(4.0f, pos + 1.2f), weight * 0.10f);
                if (effectiveKey <= 34.0f && weight >= 0.55f) {
                    flags |= FLAG_BASS_KICK;
                }
            }
            case PAD, HARMONY -> {
                float pos = clamp((effectiveKey - 15.0f) / 8.8f, 0.6f, 6.2f);
                // Keep pads softer and tightly localized so leads and percussion stay punchy
                addBandSplatted(rawBands, pos, weight * 0.62f);
            }
            case VOCAL -> {
                float pos = clamp((effectiveKey - 15.0f) / 8.5f, 2.2f, 6.4f);
                addBandSplatted(rawBands, pos, weight * 1.0f);
                addBandSplatted(rawBands, Math.min(6.8f, pos + 1.4f), weight * 0.08f);
                if (note.isAccent() || weight >= 0.85f) {
                    flags |= FLAG_HIGH_ACCENT;
                }
            }
            case SFX -> {
                float pos = clamp((effectiveKey - 15.0f) / 8.5f, 0.0f, 7.0f);
                addBandSplatted(rawBands, pos, weight * 0.90f);
                rawBands[7] += weight * 0.18f;
                if (note.isAccent()) {
                    flags |= FLAG_HIGH_ACCENT;
                }
            }
            default -> { // MELODY
                float pos = clamp((effectiveKey - 15.0f) / 8.5f, 1.0f, 7.0f);
                addBandSplatted(rawBands, pos, weight * 0.95f);
                addBandSplatted(rawBands, Math.min(7.0f, pos + 1.4f), weight * 0.07f);
                if (note.isAccent() || (effectiveKey >= 66.0f && weight >= 0.78f)) {
                    flags |= FLAG_HIGH_ACCENT;
                }
            }
        }

        if (note.isAccent()) {
            rawBands[7] += weight * 0.20f;
            flags |= FLAG_HIGH_ACCENT;
        }
        return flags;
    }

    /**
     * Applies a GMUS explicit beat/downbeat/drop marker impulse to {@code rawBands}.
     */
    public static void accumulateGmusBeatMarker(float[] rawBands, int beatType, float volumeMultiplier) {
        if (rawBands == null || rawBands.length < SPECTRUM_BANDS || volumeMultiplier <= 0.0001f) {
            return;
        }
        if (beatType == GmusBeatMarker.TYPE_DROP) {
            rawBands[0] += 1.05f * volumeMultiplier;
            rawBands[1] += 0.75f * volumeMultiplier;
            rawBands[2] += 0.45f * volumeMultiplier;
            rawBands[6] += 0.50f * volumeMultiplier;
            rawBands[7] += 0.65f * volumeMultiplier;
        } else if (beatType == GmusBeatMarker.TYPE_DOWNBEAT) {
            rawBands[0] += 0.70f * volumeMultiplier;
            rawBands[1] += 0.40f * volumeMultiplier;
        } else if (beatType == GmusBeatMarker.TYPE_BEAT) {
            rawBands[0] += 0.30f * volumeMultiplier;
            rawBands[1] += 0.20f * volumeMultiplier;
        }
    }

    /**
     * Accumulates a legacy NBS note into {@code rawBands}, accounting for vanilla note-block
     * instrument octave offsets (Bass = -24 st, Guitar = -12 st, Flute = +12 st, Bell/Chime/Xylophone = +24 st).
     *
     * @return bitmask of {@link #FLAG_BASS_KICK} and/or {@link #FLAG_HIGH_ACCENT}
     */
    public static int accumulateNbsNote(float[] rawBands, Note note, float effectiveVol) {
        if (rawBands == null || rawBands.length < SPECTRUM_BANDS || effectiveVol <= 0.0001f) {
            return 0;
        }

        // Normalize NBS effective volume (roughly 0..100 -> 0..1)
        float weight = clamp(effectiveVol / 100.0f, 0.05f, 1.4f);
        int flags = 0;

        if (!note.isCustomInstrument()) {
            int inst = note.instrument();
            if (inst == 2) { // BASEDRUM
                rawBands[0] += weight * 1.20f;
                rawBands[1] += weight * 0.30f;
                return FLAG_BASS_KICK;
            }
            if (inst == 3) { // SNARE
                rawBands[2] += weight * 0.42f;
                rawBands[5] += weight * 0.15f;
                rawBands[6] += weight * 0.92f;
                return weight >= 0.48f ? FLAG_HIGH_ACCENT : 0;
            }
            if (inst == 4) { // HAT / CLICK
                rawBands[6] += weight * 0.20f;
                rawBands[7] += weight * 1.05f;
                return FLAG_HIGH_ACCENT;
            }

            float octaveShift = switch (inst) {
                case 1, 12 -> -24.0f; // Double Bass, Didgeridoo (-2 octaves)
                case 5 -> -12.0f;     // Guitar (-1 octave)
                case 6, 11 -> 12.0f;  // Flute, Cow Bell (+1 octave)
                case 7, 8, 9 -> 24.0f; // Bell, Chime, Xylophone (+2 octaves)
                default -> 0.0f;      // Harp, Iron Xylophone, Bit, Banjo, Pling
            };

            float effectiveKey = note.getKey() + (note.pitch() / 100.0f) + octaveShift;
            float pos = clamp((effectiveKey - 15.0f) / 8.5f, 0.0f, 7.0f);
            addBandSplatted(rawBands, pos, weight * 0.95f);
            if (inst == 1 || inst == 12) {
                addBandSplatted(rawBands, Math.min(3.5f, pos + 1.2f), weight * 0.25f);
                flags |= FLAG_BASS_KICK;
            } else if (inst == 7 || inst == 8 || inst == 11) {
                rawBands[7] += weight * 0.25f;
                flags |= FLAG_HIGH_ACCENT;
            }
            return flags;
        }

        // Custom NBS instrument
        float effectiveKey = note.getKey() + (note.pitch() / 100.0f);
        float pos = clamp((effectiveKey - 15.0f) / 8.5f, 0.0f, 7.0f);
        addBandSplatted(rawBands, pos, weight * 0.95f);
        return 0;
    }

    /**
     * Softly compresses accumulated raw band energies into {@code [0.0f, 1.0f]} using a smooth
     * saturation curve so quiet passages stay expressive while loud chords never flatline all bars at 1.0.
     */
    public static float[] normalizeBands(float[] rawBands, float volumeMultiplier) {
        float[] out = new float[SPECTRUM_BANDS];
        if (rawBands == null || volumeMultiplier <= 0.0001f) {
            return out;
        }
        for (int i = 0; i < SPECTRUM_BANDS; i++) {
            float scaled = Math.max(0.0f, rawBands[i]) * volumeMultiplier;
            // Gentler saturation knee preserves wide dynamic range between soft notes and loud hits
            float norm = scaled <= 0.0001f ? 0.0f : (float) (1.0 - Math.exp(-scaled * 1.08));
            out[i] = clamp(norm, 0.0f, 1.0f);
        }
        return out;
    }

    /**
     * Synthesizes a smooth fallback 8-band spectrum when an older proxy packet omits the 8-byte band payload.
     */
    public static void synthesizeFallbackBands(
            float[] dest,
            float energy,
            float avgPitch,
            boolean bass,
            boolean treble
    ) {
        if (dest == null || dest.length < SPECTRUM_BANDS) return;
        float clampedEnergy = clamp(energy, 0.0f, 1.0f);
        float center = clamp((avgPitch - 0.55f) / 1.15f, 0.0f, 1.0f) * (SPECTRUM_BANDS - 1);
        for (int i = 0; i < SPECTRUM_BANDS; i++) {
            float dist = Math.abs(i - center);
            float bell = (float) Math.exp(-(dist * dist) / 4.5);
            float val = clampedEnergy * (0.28f + 0.72f * bell);
            if (bass && i <= 1) {
                val = Math.max(val, i == 0 ? 0.92f : 0.68f);
            }
            if (treble && i >= 6) {
                val = Math.max(val, i == 7 ? 0.88f : 0.64f);
            }
            dest[i] = clamp(val, 0.0f, 1.0f);
        }
    }

    private static GmusRole resolveEffectiveRole(GmusInstrument inst, @Nullable GmusTrack track) {
        GmusRole instRole = inst.role();
        if (instRole != GmusRole.MELODY || track == null) {
            return instRole;
        }
        return track.role();
    }

    private static int accumulateGmusPercussion(
            float[] rawBands,
            GmusNoteEvent note,
            GmusInstrument inst,
            float weight
    ) {
        String id = inst.soundId().toLowerCase(Locale.ROOT);
        String name = inst.name().toLowerCase(Locale.ROOT);

        if (matchesAny(id, name, "kick", "basedrum", "bassdrum", "bass_drum", ".bd", "_bd", "sub")) {
            rawBands[0] += weight * 1.25f;
            rawBands[1] += weight * 0.30f;
            return FLAG_BASS_KICK;
        }
        if (matchesAny(id, name, "snare", "clap", "rim", ".sd", "_sd")) {
            rawBands[2] += weight * 0.42f;
            rawBands[5] += weight * 0.15f;
            rawBands[6] += weight * 0.95f;
            return weight >= 0.50f ? FLAG_HIGH_ACCENT : 0;
        }
        if (matchesAny(id, name, "hat", "hh", "cymbal", "crash", "ride", "shaker", "tamb", "chime", "bell", "click", "tick")) {
            rawBands[6] += weight * 0.22f;
            rawBands[7] += weight * 1.10f;
            return FLAG_HIGH_ACCENT;
        }
        if (matchesAny(id, name, "tom")) {
            float pos = clamp((note.key() - 28.0f) / 10.0f, 1.0f, 3.5f);
            addBandSplatted(rawBands, pos, weight * 0.95f);
            return note.key() <= 38 ? FLAG_BASS_KICK : 0;
        }

        // Generic percussion fallback by key register
        if (note.key() <= 40) {
            rawBands[0] += weight * 1.15f;
            rawBands[1] += weight * 0.50f;
            return FLAG_BASS_KICK;
        } else if (note.key() <= 52) {
            rawBands[2] += weight * 0.55f;
            rawBands[6] += weight * 0.80f;
            return 0;
        } else {
            rawBands[6] += weight * 0.45f;
            rawBands[7] += weight * 1.00f;
            return FLAG_HIGH_ACCENT;
        }
    }

    private static boolean matchesAny(String a, String b, String... tokens) {
        for (String token : tokens) {
            if (a.contains(token) || b.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static void addBandSplatted(float[] rawBands, float pos, float amount) {
        float clamped = clamp(pos, 0.0f, SPECTRUM_BANDS - 1);
        int lo = (int) Math.floor(clamped);
        int hi = Math.min(SPECTRUM_BANDS - 1, lo + 1);
        float frac = clamped - lo;
        rawBands[lo] += amount * (1.0f - frac);
        if (hi != lo) {
            rawBands[hi] += amount * frac;
        }
    }

    private static void addBandWide(float[] rawBands, float pos, float amount) {
        float clamped = clamp(pos, 0.0f, SPECTRUM_BANDS - 1);
        int center = Math.round(clamped);
        rawBands[center] += amount * 0.65f;
        if (center > 0) {
            rawBands[center - 1] += amount * 0.25f;
        }
        if (center + 1 < SPECTRUM_BANDS) {
            rawBands[center + 1] += amount * 0.25f;
        }
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
