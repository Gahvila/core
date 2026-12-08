package net.gahvila.gahvilacore.music.engine.gmus;

import java.util.Locale;

/**
 * Musical role of a GMUS instrument or track.
 * Used for visualizer bass/treble energy classification, crossfade filtering,
 * and default OpenAL voice-budget priority.
 */
public enum GmusRole {
    MELODY(0, 200),
    HARMONY(1, 120),
    BASS(2, 170),
    DRUM(3, 200),
    VOCAL(4, 230),
    PAD(5, 90),
    SFX(6, 110);

    private final int id;
    private final int defaultPriority;

    GmusRole(int id, int defaultPriority) {
        this.id = id;
        this.defaultPriority = defaultPriority;
    }

    public int id() {
        return id;
    }

    public int defaultPriority() {
        return defaultPriority;
    }

    public static GmusRole fromId(int id) {
        return switch (id) {
            case 0 -> MELODY;
            case 1 -> HARMONY;
            case 2 -> BASS;
            case 3 -> DRUM;
            case 4 -> VOCAL;
            case 5 -> PAD;
            case 6 -> SFX;
            default -> MELODY;
        };
    }

    public static GmusRole fromName(String name) {
        if (name == null || name.isBlank()) {
            return MELODY;
        }
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "melody", "lead" -> MELODY;
            case "harmony", "chord", "chords", "arp" -> HARMONY;
            case "bass", "sub" -> BASS;
            case "drum", "drums", "percussion", "perc" -> DRUM;
            case "vocal", "vocals", "voice", "teto" -> VOCAL;
            case "pad", "strings", "ambient", "reverb" -> PAD;
            case "sfx", "fx", "effect" -> SFX;
            default -> MELODY;
        };
    }
}
