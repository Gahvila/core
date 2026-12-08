package net.gahvila.gahvilacore.util;

import net.gahvila.gahvilacore.i18n.Language;

public final class PlaytimeFormatter {

    private PlaytimeFormatter() {}

    public static String formatDuration(long seconds) {
        return formatDuration(seconds, Language.FI);
    }

    public static String formatDuration(long seconds, Language language) {
        Language lang = language != null ? language : Language.FI;
        boolean en = lang == Language.EN;

        if (seconds <= 0) {
            return en ? "0 seconds" : "0 sekuntia";
        }
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long remainingSeconds = seconds % 60;

        StringBuilder result = new StringBuilder();

        if (hours > 0) {
            if (en) {
                result.append(hours).append(hours == 1 ? " hour" : " hours");
            } else {
                result.append(hours).append(" tunti").append(hours > 1 ? "a" : "");
            }
        }

        if (minutes > 0) {
            if (!result.isEmpty()) {
                result.append(", ");
            }
            if (en) {
                result.append(minutes).append(minutes == 1 ? " minute" : " minutes");
            } else {
                result.append(minutes).append(" minuutti").append(minutes > 1 ? "a" : "");
            }
        }

        if (remainingSeconds > 0) {
            if (!result.isEmpty()) {
                result.append(", ");
            }
            if (en) {
                result.append(remainingSeconds).append(remainingSeconds == 1 ? " second" : " seconds");
            } else {
                result.append(remainingSeconds).append(" sekunti").append(remainingSeconds > 1 ? "a" : "");
            }
        }

        if (!result.isEmpty()) {
            int lastComma = result.lastIndexOf(",");
            if (lastComma != -1) {
                result.replace(lastComma, lastComma + 1, en ? " and" : " ja");
            }
        } else {
            return en ? "0 seconds" : "0 sekuntia";
        }

        return result.toString();
    }

    public static String formatDurationShort(long seconds) {
        return formatDurationShort(seconds, Language.FI);
    }

    public static String formatDurationShort(long seconds, Language language) {
        Language lang = language != null ? language : Language.FI;
        boolean en = lang == Language.EN;
        if (seconds < 0) {
            seconds = 0;
        }
        long days = seconds / 86400;
        long hours = seconds / 3600;
        long minutes = seconds / 60;

        if (days > 0) {
            return days + (en ? "d" : "pv");
        } else if (hours > 0) {
            return hours + (en ? "h" : "t");
        } else if (minutes > 0) {
            return minutes + "m";
        } else {
            return seconds + "s";
        }
    }
}
