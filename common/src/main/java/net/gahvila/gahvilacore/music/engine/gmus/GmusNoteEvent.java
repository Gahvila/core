package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Microsecond-accurate note event in a GMUS v1 timeline.
 *
 * @param triggerTimeUs Actual dispatch timestamp in microseconds (nominalTimeUs - instrument.attackOffsetMs * 1000, clamped >= 0)
 * @param nominalTimeUs Musical score timestamp in microseconds
 * @param durationUs    Note gate duration in microseconds (0 = one-shot natural decay; > 0 = auto-stop at nominalTimeUs + durationUs)
 * @param trackId       Index into GmusTimelineData.tracks()
 * @param instrumentId  Index into GmusTimelineData.instruments()
 * @param key           NBS pitch key (0..127, where 45 = F#4 = MIDI 66; midi = key + 21)
 * @param pitchCents    Fine pitch offset in cents (-32768..+32767)
 * @param velocity      MIDI-range velocity (0..127; 100 = 0 dB unity, 127 = +2.1 dB accent)
 * @param pan           Stereo pan (-100 left .. 0 center .. +100 right), or INHERIT_TRACK_PAN (127)
 * @param articulation  Articulation mode (NORMAL, STACCATO, SUSTAIN, SOFT, HARD)
 * @param flags         Bitmask of note flags
 * @param seed          Optional deterministic sound-variant seed (null = random)
 * @param position3D    Optional per-note 3D spatial position (overrides track default when non-null)
 */
public record GmusNoteEvent(
        long triggerTimeUs,
        long nominalTimeUs,
        long durationUs,
        int trackId,
        int instrumentId,
        int key,
        int pitchCents,
        int velocity,
        int pan,
        @NotNull GmusArticulation articulation,
        int flags,
        @Nullable Long seed,
        @Nullable SpatialPosition3D position3D
) {
    public static final int INHERIT_TRACK_PAN = 127;

    public static final int FLAG_HAS_EXPLICIT_SEED = 1 << 0;
    public static final int FLAG_NO_AUTO_STOP = 1 << 1;
    public static final int FLAG_ACCENT = 1 << 2;
    public static final int FLAG_SKIP_ON_CROSSFADE = 1 << 3;
    public static final int FLAG_HAS_3D_POSITION = 1 << 4;
    public static final int FLAG_3D_WORLD_LOCKED = 1 << 5;

    public GmusNoteEvent(
            long triggerTimeUs,
            long nominalTimeUs,
            long durationUs,
            int trackId,
            int instrumentId,
            int key,
            int pitchCents,
            int velocity,
            int pan,
            @NotNull GmusArticulation articulation,
            int flags,
            @Nullable Long seed
    ) {
        this(triggerTimeUs, nominalTimeUs, durationUs, trackId, instrumentId, key, pitchCents,
                velocity, pan, articulation, flags, seed, null);
    }

    public GmusNoteEvent {
        triggerTimeUs = Math.max(0L, triggerTimeUs);
        nominalTimeUs = Math.max(0L, nominalTimeUs);
        durationUs = Math.max(0L, durationUs);
        key = Math.max(0, Math.min(127, key));
        velocity = Math.max(0, Math.min(127, velocity));
        if (pan != INHERIT_TRACK_PAN) {
            pan = Math.max(-100, Math.min(100, pan));
        }
        articulation = articulation != null ? articulation : GmusArticulation.NORMAL;
        if (position3D != null) {
            flags |= FLAG_HAS_3D_POSITION;
            if (position3D.worldLocked()) {
                flags |= FLAG_3D_WORLD_LOCKED;
            } else {
                flags &= ~FLAG_3D_WORLD_LOCKED;
            }
        } else {
            flags &= ~(FLAG_HAS_3D_POSITION | FLAG_3D_WORLD_LOCKED);
        }
    }

    public boolean hasNoAutoStop() {
        return (flags & FLAG_NO_AUTO_STOP) != 0;
    }

    public boolean isAccent() {
        return (flags & FLAG_ACCENT) != 0;
    }

    public boolean skipOnCrossfade() {
        return (flags & FLAG_SKIP_ON_CROSSFADE) != 0;
    }

    public boolean has3DPosition() {
        return position3D != null;
    }

    public boolean is3DWorldLocked() {
        return position3D != null && position3D.worldLocked();
    }

    public long stopTimeUs() {
        return durationUs > 0 ? nominalTimeUs + durationUs : 0L;
    }
}
