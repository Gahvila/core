package net.gahvila.gahvilacore.currency;

import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Public API for GahvilaCore's global {@code Ⓖolikot} currency, available on both Paper and Velocity.
 *
 * <p>External plugins can obtain the active implementation via {@link #get()} / {@link #getOptional()},
 * or on Paper via Bukkit's {@code ServicesManager} ({@code getServer().getServicesManager().load(GolikotAPI.class)}).
 *
 * <p>All database operations are asynchronous ({@link CompletableFuture}) and backed by atomic MariaDB transactions,
 * with real-time proxy/backend cache synchronization.
 */
public interface GolikotAPI {

    final class Holder {
        private static volatile GolikotAPI instance;

        private Holder() {}
    }

    /**
     * Returns the active {@link GolikotAPI} provider, or {@code null} if GahvilaCore has not initialized it yet.
     */
    @Nullable
    static GolikotAPI get() {
        return Holder.instance;
    }

    /**
     * Returns the active {@link GolikotAPI} provider wrapped in an {@link Optional}.
     */
    static Optional<GolikotAPI> getOptional() {
        return Optional.ofNullable(Holder.instance);
    }

    /**
     * Internal registration hook called by GahvilaCore on startup/shutdown.
     */
    static void setInstance(@Nullable GolikotAPI api) {
        Holder.instance = api;
    }

    // -------------------------------------------------------------------------
    // Balance reads
    // -------------------------------------------------------------------------

    /**
     * Fast, non-blocking cached balance lookup for online players (defaults to {@code 0.00} if not cached).
     */
    BigDecimal getCachedBalance(UUID uuid);

    /**
     * Convenience {@code double} view of {@link #getCachedBalance(UUID)}.
     */
    default double getCachedBalanceDouble(UUID uuid) {
        return getCachedBalance(uuid).doubleValue();
    }

    /**
     * Fetches the authoritative balance for an online or offline player from MariaDB.
     */
    CompletableFuture<BigDecimal> getBalance(UUID uuid);

    /**
     * Checks whether the player currently has at least {@code amount} {@code Ⓖolikot}.
     */
    default CompletableFuture<Boolean> has(UUID uuid, BigDecimal amount) {
        if (uuid == null || amount == null || amount.signum() < 0) {
            return CompletableFuture.completedFuture(false);
        }
        BigDecimal required = GolikotFormat.normalize(amount);
        return getBalance(uuid).thenApply(bal -> bal.compareTo(required) >= 0);
    }

    /**
     * Checks whether the player currently has at least {@code amount} {@code Ⓖolikot}.
     */
    default CompletableFuture<Boolean> has(UUID uuid, double amount) {
        return has(uuid, GolikotFormat.of(amount));
    }

    // -------------------------------------------------------------------------
    // Balance mutations
    // -------------------------------------------------------------------------

    /**
     * Atomically adds a positive amount of {@code Ⓖolikot} to the player's balance.
     */
    CompletableFuture<CurrencyResult> add(UUID uuid, BigDecimal amount, @Nullable String reason);

    default CompletableFuture<CurrencyResult> add(UUID uuid, double amount, @Nullable String reason) {
        return add(uuid, GolikotFormat.of(amount), reason);
    }

    default CompletableFuture<CurrencyResult> add(UUID uuid, double amount) {
        return add(uuid, GolikotFormat.of(amount), null);
    }

    /**
     * Atomically withdraws a positive amount of {@code Ⓖolikot} if the player has sufficient funds.
     * Fails with {@code error = "INSUFFICIENT_FUNDS"} without modifying the balance if funds are insufficient.
     */
    CompletableFuture<CurrencyResult> withdraw(UUID uuid, BigDecimal amount, @Nullable String reason);

    default CompletableFuture<CurrencyResult> withdraw(UUID uuid, double amount, @Nullable String reason) {
        return withdraw(uuid, GolikotFormat.of(amount), reason);
    }

    default CompletableFuture<CurrencyResult> withdraw(UUID uuid, double amount) {
        return withdraw(uuid, GolikotFormat.of(amount), null);
    }

    /**
     * Atomically sets a player's exact {@code Ⓖolikot} balance (must be {@code >= 0}).
     */
    CompletableFuture<CurrencyResult> set(UUID uuid, BigDecimal amount, @Nullable String reason);

    default CompletableFuture<CurrencyResult> set(UUID uuid, double amount, @Nullable String reason) {
        return set(uuid, GolikotFormat.of(amount), reason);
    }

    /**
     * Resets a player's {@code Ⓖolikot} balance to {@code 0}.
     */
    default CompletableFuture<CurrencyResult> reset(UUID uuid, @Nullable String reason) {
        return set(uuid, BigDecimal.ZERO, reason != null ? reason : "reset");
    }

    // -------------------------------------------------------------------------
    // Formatting & extension hooks
    // -------------------------------------------------------------------------

    default String getStylizedName() {
        return GolikotFormat.STYLIZED_NAME_MM;
    }

    default String formatAmount(BigDecimal amount) {
        return GolikotFormat.formatPlain(amount);
    }

    default String formatAmountMiniMessage(BigDecimal amount) {
        return GolikotFormat.formatMiniMessage(amount);
    }

    /**
     * Registers a listener notified whenever a currency mutation succeeds through this runtime instance.
     */
    void registerTransactionListener(Consumer<CurrencyTransactionEvent> listener);

    /**
     * Unregisters a previously registered transaction listener.
     */
    void unregisterTransactionListener(Consumer<CurrencyTransactionEvent> listener);
}
