package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;

/**
 * Instrument definition in a GMUS v1 song palette.
 */
public record GmusInstrument(
        int id,
        @NotNull String name,
        @NotNull String soundId,
        @NotNull String fallbackSoundId,
        int baseKey,
        int tuningCents,
        int flags,
        @NotNull GmusRole role,
        int voicePoolSize,
        int attackOffsetMs,
        float gainDb,
        int priority,
        int chokeGroup,
        int softVelThreshold,
        int hardVelThreshold
) {
    /** Standard 5-band Instruments.zip octave suffixes (_-2, _-1, "", _1, _2). */
    public static final int FLAG_EXTENDED_OCTAVES = 1 << 0;
    /** Extended 11-zone half-octave calibrated suffixes (.m36 .. .p0 .. .p36). */
    public static final int FLAG_HALF_OCTAVE_ZONES = 1 << 1;
    /** Supports .soft and .hard velocity-timbre sound variants. */
    public static final int FLAG_VELOCITY_LAYERS = 1 << 2;
    /** Supports zero-byte .v0..v(N-1) voice-pool aliases in sounds.json for collision-free StopSound. */
    public static final int FLAG_VOICE_POOL = 1 << 3;
    /** Plays a soft release tail (<soundId>.rel) when a gated note ends. */
    public static final int FLAG_RELEASE_SAMPLE = 1 << 4;
    /** Unpitched percussion / SFX (no octave folding or multi-zone pitch switching). */
    public static final int FLAG_UNPITCHED = 1 << 5;
    /** Has a companion <soundId>_sus sustained variant used when articulation == SUSTAIN. */
    public static final int FLAG_HAS_SUSTAIN_VARIANT = 1 << 6;
    /** Has baked crisp <soundId>.stac staccato variants used when articulation == STACCATO. */
    public static final int FLAG_HAS_STACCATO_VARIANT = 1 << 7;

    public GmusInstrument {
        name = name != null ? name : ("Instrument " + id);
        soundId = (soundId != null && !soundId.isBlank()) ? soundId.trim() : "minecraft:block.note_block.harp";
        fallbackSoundId = fallbackSoundId != null ? fallbackSoundId.trim() : "";
        baseKey = Math.max(0, Math.min(127, baseKey));
        tuningCents = Math.max(-2400, Math.min(2400, tuningCents));
        role = role != null ? role : GmusRole.MELODY;
        voicePoolSize = Math.max(0, Math.min(16, voicePoolSize));
        attackOffsetMs = Math.max(-250, Math.min(250, attackOffsetMs));
        gainDb = Math.max(-24.0f, Math.min(12.0f, gainDb));
        priority = Math.max(0, Math.min(255, priority));
        chokeGroup = Math.max(0, Math.min(255, chokeGroup));
        softVelThreshold = Math.max(0, Math.min(127, softVelThreshold));
        hardVelThreshold = Math.max(0, Math.min(127, hardVelThreshold));
    }

    public boolean hasExtendedOctaves() {
        return (flags & FLAG_EXTENDED_OCTAVES) != 0;
    }

    public boolean hasHalfOctaveZones() {
        return (flags & FLAG_HALF_OCTAVE_ZONES) != 0;
    }

    public boolean hasVelocityLayers() {
        return (flags & FLAG_VELOCITY_LAYERS) != 0;
    }

    public boolean hasVoicePool() {
        return (flags & FLAG_VOICE_POOL) != 0 && voicePoolSize > 0;
    }

    public boolean hasReleaseSample() {
        return (flags & FLAG_RELEASE_SAMPLE) != 0;
    }

    public boolean isUnpitched() {
        return (flags & FLAG_UNPITCHED) != 0;
    }

    public boolean hasSustainVariant() {
        return (flags & FLAG_HAS_SUSTAIN_VARIANT) != 0;
    }

    public boolean hasStaccatoVariant() {
        return (flags & FLAG_HAS_STACCATO_VARIANT) != 0;
    }

    public float gainScalar() {
        if (Math.abs(gainDb) < 0.001f) {
            return 1.0f;
        }
        return (float) Math.pow(10.0, gainDb / 20.0);
    }
}
