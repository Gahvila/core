package net.gahvila.gahvilacore.currency;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Snapshot of a player's persisted {@code Ⓖolikot} account stored in {@code gc_currency}.
 */
public record CurrencyAccount(
        UUID uuid,
        String username,
        BigDecimal balance,
        long playtimeHoursPaid,
        long initializedAt,
        long updatedAt
) {

    public static CurrencyAccount empty(UUID uuid, String username) {
        return new CurrencyAccount(
                uuid,
                username != null ? username : "",
                GolikotFormat.normalize(BigDecimal.ZERO),
                0L,
                0L,
                0L
        );
    }

    public double balanceDouble() {
        return balance != null ? balance.doubleValue() : 0.0;
    }
}
