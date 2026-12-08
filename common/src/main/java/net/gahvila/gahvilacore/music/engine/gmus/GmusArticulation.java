package net.gahvila.gahvilacore.music.engine.gmus;

import java.util.Locale;

/**
 * Per-note articulation mode controlling timbre variant selection and envelope handling.
 */
public enum GmusArticulation {
    NORMAL(0),
    STACCATO(1),
    SUSTAIN(2),
    SOFT(3),
    HARD(4);

    private final int id;

    GmusArticulation(int id) {
        this.id = id;
    }

    public int id() {
        return id;
    }

    public static GmusArticulation fromId(int id) {
        return switch (id) {
            case 0 -> NORMAL;
            case 1 -> STACCATO;
            case 2 -> SUSTAIN;
            case 3 -> SOFT;
            case 4 -> HARD;
            default -> NORMAL;
        };
    }

    public static GmusArticulation fromName(String name) {
        if (name == null || name.isBlank()) {
            return NORMAL;
        }
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "normal", "default" -> NORMAL;
            case "staccato", "short", "muted" -> STACCATO;
            case "sustain", "sus", "legato", "hold" -> SUSTAIN;
            case "soft", "piano", "mellow" -> SOFT;
            case "hard", "forte", "accent", "punch" -> HARD;
            default -> NORMAL;
        };
    }
}
