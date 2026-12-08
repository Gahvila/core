package net.gahvila.gahvilacore.currency;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Formatting and styling utilities for the global {@code Ⓖolikot} currency.
 *
 * <ul>
 *   <li>Stylized name: {@code <gradient:#96613d:#d2a56d>Ⓖolikot</gradient>}</li>
 *   <li>Number form: {@code <yellow>67</yellow><color:#96613d>Ⓖ</color>}</li>
 *   <li>Numbers are always yellow; non-stylized text is always white.</li>
 * </ul>
 */
public final class GolikotFormat {

    public static final String SYMBOL = "Ⓖ";
    public static final String SYMBOL_HEX = "#96613d";
    public static final String GRADIENT_END_HEX = "#d2a56d";
    public static final String STYLIZED_NAME_MM = "<gradient:#96613d:#d2a56d>Ⓖolikot</gradient>";
    public static final String STYLIZED_NAME_PLAIN = "Ⓖolikot";
    public static final String SYMBOL_MM = "<color:#96613d>Ⓖ</color>";
    public static final String SYMBOL_LEGACY = "§x§9§6§6§1§3§dⒼ";
    public static final int SCALE = 2;

    private GolikotFormat() {}

    /**
     * Normalizes an amount to 2 decimal places using {@link RoundingMode#HALF_UP}.
     * Returns {@code 0.00} for null values.
     */
    public static BigDecimal normalize(BigDecimal value) {
        if (value == null) {
            return BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
        }
        return value.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Converts a double into a normalized {@link BigDecimal} (scale 2, {@link RoundingMode#HALF_UP}).
     */
    public static BigDecimal of(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Currency amount must be finite");
        }
        return BigDecimal.valueOf(value).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Parses a user-supplied decimal string (accepting both {@code .} and {@code ,} decimal separators).
     */
    public static BigDecimal parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Empty amount");
        }
        String cleaned = raw.trim().replace(',', '.');
        return normalize(new BigDecimal(cleaned));
    }

    /**
     * Formats an amount without unnecessary trailing zeroes (e.g. {@code 67.00 -> "67"}, {@code 54.50 -> "54.5"}, {@code 12.25 -> "12.25"}).
     */
    public static String formatNumber(BigDecimal amount) {
        BigDecimal normalized = normalize(amount);
        if (normalized.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        BigDecimal stripped = normalized.stripTrailingZeros();
        if (stripped.scale() < 0) {
            stripped = stripped.setScale(0, RoundingMode.UNNECESSARY);
        }
        return stripped.toPlainString();
    }

    /**
     * Formats an amount with always 2 decimal places (e.g. {@code "67.00"}, {@code "54.50"}).
     */
    public static String formatFixed(BigDecimal amount) {
        return String.format(Locale.US, "%.2f", normalize(amount));
    }

    /**
     * Formats an amount in plain text with the symbol (e.g. {@code "67Ⓖ"}).
     */
    public static String formatPlain(BigDecimal amount) {
        return formatNumber(amount) + SYMBOL;
    }

    /**
     * Formats an amount in MiniMessage with yellow number and {@code #96613d} symbol:
     * {@code <yellow>67</yellow><color:#96613d>Ⓖ</color>}.
     */
    public static String formatMiniMessage(BigDecimal amount) {
        return "<yellow>" + formatNumber(amount) + "</yellow>" + SYMBOL_MM;
    }

    /**
     * Formats a signed delta amount in MiniMessage (e.g. {@code <yellow>+1.5</yellow><color:#96613d>Ⓖ</color>}).
     */
    public static String formatSignedDeltaMiniMessage(BigDecimal delta) {
        BigDecimal normalized = normalize(delta);
        String sign = normalized.signum() > 0 ? "+" : "";
        return "<yellow>" + sign + formatNumber(normalized) + "</yellow>" + SYMBOL_MM;
    }

    /**
     * Formats an amount using legacy section color codes ({@code §e67§x§9§6§6§1§3§dⒼ})
     * for scoreboards/plugins that do not parse MiniMessage tags.
     */
    public static String formatLegacy(BigDecimal amount) {
        return "§e" + formatNumber(amount) + SYMBOL_LEGACY;
    }

    /**
     * Wraps a currency message in white text (no chat prefix).
     */
    public static String message(String whiteBodyMiniMessage) {
        return "<white>" + whiteBodyMiniMessage + "</white>";
    }
}
