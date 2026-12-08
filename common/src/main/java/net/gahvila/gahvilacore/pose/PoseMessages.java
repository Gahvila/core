package net.gahvila.gahvilacore.pose;

import net.gahvila.gahvilacore.i18n.Language;

/**
 * Shared Finnish-first (with English localization) player feedback strings and cardinal direction helpers for
 * packet-based {@code /sit}, {@code /crawl}, and {@code /lay} poses.
 */
public final class PoseMessages {

    public static final String CANNOT_SIT_AIR = "Et voi istua ilmassa.";
    public static final String CANNOT_CRAWL_AIR = "Et voi ryömiä ilmassa.";
    public static final String CANNOT_LAY_AIR = "Et voi maata ilmassa.";
    public static final String UNAVAILABLE = "Tämä ominaisuus ei ole käytettävissä.";

    public static final String ACTIONBAR_SIT_LAY = "<gray>Paina <yellow>Shift</yellow> noustaksesi ylös.</gray>";
    public static final String ACTIONBAR_CRAWL = "<gray>Paina <yellow>Shift</yellow> tai käytä <yellow>/crawl</yellow> noustaksesi ylös.</gray>";

    private PoseMessages() {
    }

    public static String cannotSitAir(Language lang) {
        return lang == Language.EN ? "You cannot sit in mid-air." : CANNOT_SIT_AIR;
    }

    public static String cannotCrawlAir(Language lang) {
        return lang == Language.EN ? "You cannot crawl in mid-air." : CANNOT_CRAWL_AIR;
    }

    public static String cannotLayAir(Language lang) {
        return lang == Language.EN ? "You cannot lie down in mid-air." : CANNOT_LAY_AIR;
    }

    public static String unavailable(Language lang) {
        return lang == Language.EN ? "This feature is not available." : UNAVAILABLE;
    }

    public static String actionbarSitLay(Language lang) {
        return lang == Language.EN
                ? "<gray>Press <yellow>Shift</yellow> to stand up.</gray>"
                : ACTIONBAR_SIT_LAY;
    }

    public static String actionbarCrawl(Language lang) {
        return lang == Language.EN
                ? "<gray>Press <yellow>Shift</yellow> or use <yellow>/crawl</yellow> to stand up.</gray>"
                : ACTIONBAR_CRAWL;
    }

    /**
     * Maps a Minecraft yaw angle in degrees to a cardinal block {@code facing} property
     * ({@code "north"}, {@code "east"}, {@code "south"}, or {@code "west"}).
     */
    public static String cardinalBedFacing(float yawDeg) {
        float norm = ((yawDeg % 360.0f) + 360.0f) % 360.0f;
        if (norm >= 315.0f || norm < 45.0f) {
            return "south";
        }
        if (norm < 135.0f) {
            return "west";
        }
        if (norm < 225.0f) {
            return "north";
        }
        return "east";
    }
}
