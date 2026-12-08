package net.gahvila.gahvilacore.currency;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Event fired to registered {@link GolikotAPI} listeners whenever a player's {@code Ⓖolikot} balance changes.
 */
public record CurrencyTransactionEvent(
        UUID uuid,
        String username,
        BigDecimal previousBalance,
        BigDecimal newBalance,
        BigDecimal delta,
        String reason,
        long timestampMs
) {}
