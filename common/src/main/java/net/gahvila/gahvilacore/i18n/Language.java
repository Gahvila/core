package net.gahvila.gahvilacore.i18n;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Supported player-facing languages across GahvilaCore (Velocity, Paper, Minestom, and sub-plugins).
 * Finnish ({@link #FI}) is always the primary default language.
 */
public enum Language {

    FI("fi", "Suomi", "Suomi", "Finnish"),
    EN("en", "English", "Englanti", "English");

    public static final Language DEFAULT = FI;

    private final String code;
    private final String nativeName;
    private final String nameInFinnish;
    private final String nameInEnglish;

    Language(String code, String nativeName, String nameInFinnish, String nameInEnglish) {
        this.code = code;
        this.nativeName = nativeName;
        this.nameInFinnish = nameInFinnish;
        this.nameInEnglish = nameInEnglish;
    }

    /** Canonical persisted code stored in MariaDB ({@code "fi"} or {@code "en"}). */
    public String code() {
        return code;
    }

    /** Language name written in the language itself ({@code "Suomi"} or {@code "English"}). */
    public String nativeName() {
        return nativeName;
    }

    /** Localized name of this language when displayed to a viewer using {@code viewerLang}. */
    public String displayName(@Nullable Language viewerLang) {
        return (viewerLang == EN) ? nameInEnglish : nameInFinnish;
    }

    /** Cycles to the next supported language ({@code FI -> EN -> FI}). */
    public Language next() {
        return this == FI ? EN : FI;
    }

    /** Inline picker returning {@code fi} for Finnish or {@code en} for English. */
    public String pick(String fi, String en) {
        return this == EN ? en : fi;
    }

    /**
     * Resolves a persisted language code (e.g. {@code "fi"}, {@code "en"}) with {@link #DEFAULT} fallback.
     */
    public static Language fromCode(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.equals("en") || norm.startsWith("en_") || norm.startsWith("en-")) {
            return EN;
        }
        return FI;
    }

    /**
     * Parses player command input (e.g. {@code fi}, {@code suomi}, {@code en}, {@code english}).
     * Returns {@code null} if unrecognized.
     */
    public static @Nullable Language parseUserInput(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "fi", "fin", "suomi", "finnish" -> FI;
            case "en", "eng", "englanti", "english" -> EN;
            default -> null;
        };
    }
}
