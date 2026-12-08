package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.i18n.Language;

import java.util.Locale;

/**
 * Display state for synced GMUS song lyrics (ActionBar HUD). Defaults to {@link #OFF}.
 */
public enum MusicLyricsMode {
    OFF("Pois"),
    ACTION_BAR("Päällä");

    private final String displayName;

    MusicLyricsMode(String displayName) {
        this.displayName = displayName;
    }

    public boolean isEnabled() {
        return this == ACTION_BAR;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDisplayName(Language language) {
        if (language == Language.EN) {
            return this == ACTION_BAR ? "On" : "Off";
        }
        return displayName;
    }

    public MusicLyricsMode next() {
        return this == OFF ? ACTION_BAR : OFF;
    }

    public static MusicLyricsMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return OFF;
        }
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            // Migrate any legacy BOSS_BAR DB records cleanly to ActionBar lyrics
            case "ACTION_BAR", "ACTIONBAR", "BOSS_BAR", "BOSSBAR", "ON", "TRUE" -> ACTION_BAR;
            default -> OFF;
        };
    }
}
