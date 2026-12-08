package net.gahvila.gahvilacore.punish;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Duration parser and Finnish LibertyBans-parity duration/date formatter.
 */
public final class DurationParser {

    public static final long PERMANENT = -1L;

    private static final long SECOND_MS = 1_000L;
    private static final long MINUTE_MS = 60L * SECOND_MS;
    private static final long HOUR_MS = 60L * MINUTE_MS;
    private static final long DAY_MS = 24L * HOUR_MS;
    private static final long WEEK_MS = 7L * DAY_MS;
    private static final long MONTH_MS = 30L * DAY_MS;
    private static final long YEAR_MS = 365L * DAY_MS;

    private static final Set<String> PERMANENT_TOKENS = Set.of("perm", "permanent", "permanently");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("(\\d+)(mo|months?|mons?|y|yrs?|years?|w|wks?|weeks?|d|days?|h|hrs?|hours?|m|mins?|minutes?|s|secs?|seconds?)", Pattern.CASE_INSENSITIVE);
    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());

    private DurationParser() {}

    /**
     * Parses a duration argument (e.g. {@code 30m}, {@code 7d}, {@code 1w2d}, {@code 1mo}, {@code perm}).
     *
     * @return duration in milliseconds (&gt; 0), {@link #PERMANENT} (-1) for permanent tokens, or {@code null} if not a duration.
     */
    public static Long parseMillis(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (PERMANENT_TOKENS.contains(trimmed)) {
            return PERMANENT;
        }

        Matcher matcher = TOKEN_PATTERN.matcher(trimmed);
        long totalMs = 0L;
        int matchedEnd = 0;
        boolean foundAny = false;

        while (matcher.find()) {
            if (matcher.start() != matchedEnd) {
                return null;
            }
            matchedEnd = matcher.end();
            foundAny = true;

            long amount;
            try {
                amount = Long.parseLong(matcher.group(1));
            } catch (NumberFormatException e) {
                return null;
            }
            if (amount <= 0L) {
                return null;
            }

            String unit = matcher.group(2).toLowerCase(Locale.ROOT);
            long mult = switch (unit) {
                case "s", "sec", "secs", "second", "seconds" -> SECOND_MS;
                case "m", "min", "mins", "minute", "minutes" -> MINUTE_MS;
                case "h", "hr", "hrs", "hour", "hours" -> HOUR_MS;
                case "d", "day", "days" -> DAY_MS;
                case "w", "wk", "wks", "week", "weeks" -> WEEK_MS;
                case "mo", "mon", "mons", "month", "months" -> MONTH_MS;
                case "y", "yr", "yrs", "year", "years" -> YEAR_MS;
                default -> 0L;
            };
            if (mult == 0L) {
                return null;
            }
            try {
                totalMs = Math.addExact(totalMs, Math.multiplyExact(amount, mult));
            } catch (ArithmeticException overflow) {
                return null;
            }
        }

        if (!foundAny || matchedEnd != trimmed.length() || totalMs <= 0L) {
            return null;
        }
        return totalMs;
    }

    /**
     * Formats a duration in milliseconds matching the LibertyBans Finnish genitive fragments:
     * {@code "%VALUE% vuoden"}, {@code "%VALUE% kuukauden"}, {@code "%VALUE% viikon"},
     * {@code "%VALUE% päivän"}, {@code "%VALUE% tunnin"}, {@code "%VALUE% minuutin"},
     * and fallback {@code "%VALUE% sekuntin"} when under 1 minute.
     */
    public static String formatDuration(long durationMs, String permanentDisplay) {
        if (durationMs < 0L) {
            return permanentDisplay;
        }
        long remaining = durationMs;

        long years = remaining / YEAR_MS;
        remaining %= YEAR_MS;
        long months = remaining / MONTH_MS;
        remaining %= MONTH_MS;
        long weeks = remaining / WEEK_MS;
        remaining %= WEEK_MS;
        long days = remaining / DAY_MS;
        remaining %= DAY_MS;
        long hours = remaining / HOUR_MS;
        remaining %= HOUR_MS;
        long minutes = remaining / MINUTE_MS;
        remaining %= MINUTE_MS;
        long seconds = remaining / SECOND_MS;

        List<String> parts = new ArrayList<>();
        if (years > 0) parts.add(years + " vuoden");
        if (months > 0) parts.add(months + " kuukauden");
        if (weeks > 0) parts.add(weeks + " viikon");
        if (days > 0) parts.add(days + " päivän");
        if (hours > 0) parts.add(hours + " tunnin");
        if (minutes > 0) parts.add(minutes + " minuutin");

        if (parts.isEmpty()) {
            long sec = Math.max(1L, seconds);
            return sec + " sekuntin";
        }
        return joinFinnish(parts);
    }

    public static String formatDate(long epochMs) {
        if (epochMs <= 0L) {
            return "-";
        }
        return DATE_FORMATTER.format(Instant.ofEpochMilli(epochMs));
    }

    private static String joinFinnish(List<String> parts) {
        if (parts.size() == 1) {
            return parts.get(0);
        }
        if (parts.size() == 2) {
            return parts.get(0) + " ja " + parts.get(1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) {
                if (i == parts.size() - 1) {
                    sb.append(", ja ");
                } else {
                    sb.append(", ");
                }
            }
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
