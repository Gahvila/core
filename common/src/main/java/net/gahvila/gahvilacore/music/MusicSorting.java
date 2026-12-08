package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.i18n.Language;

public enum MusicSorting {
    ALPHABETICAL("Aakkosjärjestys"),
    ARTIST("Artisti"),
    LENGTH("Pituus"),
    DATE_ADDED("Lisäyspäivä");

    private final String displayName;

    MusicSorting(String displayName) {
        this.displayName = displayName;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDisplayName(Language language) {
        if (language != Language.EN) {
            return displayName;
        }
        return switch (this) {
            case ALPHABETICAL -> "Alphabetical";
            case ARTIST -> "Artist";
            case LENGTH -> "Length";
            case DATE_ADDED -> "Date added";
        };
    }
}
