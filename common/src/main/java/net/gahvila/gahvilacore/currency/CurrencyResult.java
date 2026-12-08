package net.gahvila.gahvilacore.currency;

import java.math.BigDecimal;

/**
 * Outcome of a {@link GolikotAPI} balance mutation.
 */
public record CurrencyResult(
        boolean success,
        BigDecimal previousBalance,
        BigDecimal newBalance,
        BigDecimal delta,
        String reason,
        String error
) {

    public static CurrencyResult ok(BigDecimal previousBalance, BigDecimal newBalance, BigDecimal delta, String reason) {
        return new CurrencyResult(
                true,
                GolikotFormat.normalize(previousBalance),
                GolikotFormat.normalize(newBalance),
                GolikotFormat.normalize(delta),
                reason != null ? reason : "",
                null
        );
    }

    public static CurrencyResult fail(BigDecimal currentBalance, String reason, String error) {
        BigDecimal normalized = GolikotFormat.normalize(currentBalance);
        return new CurrencyResult(
                false,
                normalized,
                normalized,
                GolikotFormat.normalize(BigDecimal.ZERO),
                reason != null ? reason : "",
                error != null ? error : "UNKNOWN_ERROR"
        );
    }

    public double previousBalanceDouble() {
        return previousBalance.doubleValue();
    }

    public double newBalanceDouble() {
        return newBalance.doubleValue();
    }

    public double deltaDouble() {
        return delta.doubleValue();
    }
}
