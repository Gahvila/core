package net.gahvila.gahvilacore.currency;

import net.gahvila.gahvilacore.database.MariaDbManager;
import org.slf4j.Logger;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Atomic MariaDB repository for {@code gc_currency} and {@code gc_currency_transactions}.
 * Uses row-level locks ({@code SELECT ... FOR UPDATE}) so concurrent updates from Velocity
 * playtime rewards and Paper minigame/shop plugins never race or lose coins.
 */
public class CurrencyRepository {

    public record InitLoadResult(
            CurrencyAccount account,
            boolean initializedNow,
            BigDecimal awardedCoins,
            long awardedHours
    ) {}

    private static final BigDecimal ZERO = GolikotFormat.normalize(BigDecimal.ZERO);

    private final MariaDbManager dbManager;
    private final Logger logger;

    public CurrencyRepository(MariaDbManager dbManager, Logger logger) {
        this.dbManager = dbManager;
        this.logger = logger;
    }

    public boolean isAvailable() {
        return dbManager != null && dbManager.isAvailable();
    }

    /**
     * Loads the player's currency account, initializing it on first access with retroactive playtime conversion,
     * and awarding any newly completed full hours of playtime since {@code playtime_hours_paid}.
     */
    public CompletableFuture<InitLoadResult> initializeOrSyncPlaytime(
            UUID uuid,
            String username,
            long knownTotalPlaytimeSeconds,
            BigDecimal coinsPerHour
    ) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(new InitLoadResult(
                    CurrencyAccount.empty(uuid, username), false, ZERO, 0L));
        }

        BigDecimal safeRate = coinsPerHour != null && coinsPerHour.signum() > 0
                ? coinsPerHour
                : ZERO;
        String safeName = sanitizeUsername(username);
        long now = System.currentTimeMillis();

        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                // Fast lock-free read path for returning players whose username hasn't changed and who
                // have no newly completed full hours to pay out (avoids FOR UPDATE lock & tx commit).
                CurrencyAccount fastExisting = selectReadOnly(conn, uuid);
                if (fastExisting != null) {
                    long paidHours = Math.max(0L, fastExisting.playtimeHoursPaid());
                    long knownHours = Math.max(0L, knownTotalPlaytimeSeconds) / 3600L;
                    boolean needsRename = !safeName.isEmpty() && !safeName.equals(fastExisting.username());
                    if (!needsRename && knownHours <= paidHours) {
                        return new InitLoadResult(fastExisting, false, ZERO, 0L);
                    }
                }

                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    CurrencyAccount existing = selectForUpdate(conn, uuid);
                    long dbPlaytimeSeconds = queryTotalPlaytimeSeconds(conn, uuid);
                    long effectiveSeconds = Math.max(Math.max(0L, knownTotalPlaytimeSeconds), dbPlaytimeSeconds);
                    long totalHours = effectiveSeconds / 3600L;

                    if (existing == null) {
                        BigDecimal initialCoins = safeRate.signum() > 0 && totalHours > 0
                                ? GolikotFormat.normalize(safeRate.multiply(BigDecimal.valueOf(totalHours)))
                                : ZERO;

                        insertAccount(conn, uuid, safeName, initialCoins, totalHours, now, now);
                        if (initialCoins.signum() > 0) {
                            insertTransaction(conn, uuid, initialCoins, initialCoins,
                                    "playtime_init (" + totalHours + "h)", now);
                        }
                        conn.commit();
                        CurrencyAccount created = new CurrencyAccount(uuid, safeName, initialCoins, totalHours, now, now);
                        return new InitLoadResult(created, true, initialCoins, totalHours);
                    }

                    long paidHours = Math.max(0L, existing.playtimeHoursPaid());
                    String effectiveName = !safeName.isEmpty() ? safeName : existing.username();
                    if (totalHours > paidHours) {
                        long owedHours = totalHours - paidHours;
                        BigDecimal award = safeRate.signum() > 0
                                ? GolikotFormat.normalize(safeRate.multiply(BigDecimal.valueOf(owedHours)))
                                : ZERO;
                        BigDecimal newBalance = GolikotFormat.normalize(existing.balance().add(award));
                        updateAccount(conn, uuid, effectiveName, newBalance, totalHours, now);
                        if (award.signum() > 0) {
                            insertTransaction(conn, uuid, award, newBalance,
                                    "playtime_hourly (+" + owedHours + "h)", now);
                        }
                        conn.commit();
                        CurrencyAccount updated = new CurrencyAccount(
                                uuid, effectiveName, newBalance, totalHours, existing.initializedAt(), now);
                        return new InitLoadResult(updated, false, award, owedHours);
                    }

                    if (!safeName.isEmpty() && !safeName.equals(existing.username())) {
                        updateUsernameOnly(conn, uuid, safeName, now);
                        conn.commit();
                        CurrencyAccount renamed = new CurrencyAccount(
                                uuid, safeName, existing.balance(), existing.playtimeHoursPaid(),
                                existing.initializedAt(), now);
                        return new InitLoadResult(renamed, false, ZERO, 0L);
                    }

                    conn.commit();
                    return new InitLoadResult(existing, false, ZERO, 0L);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to initialize/sync currency for {}: {}", uuid, e.getMessage(), e);
                return new InitLoadResult(CurrencyAccount.empty(uuid, safeName), false, ZERO, 0L);
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<CurrencyAccount> loadAccount(UUID uuid, String fallbackUsername) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(CurrencyAccount.empty(uuid, fallbackUsername));
        }
        String safeName = sanitizeUsername(fallbackUsername);
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement("""
                         SELECT username, balance, playtime_hours_paid, initialized_at, updated_at
                         FROM gc_currency
                         WHERE uuid = ?
                         """)) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return mapRow(uuid, rs);
                    }
                }
            } catch (SQLException e) {
                logger.error("Failed to load currency account for {}: {}", uuid, e.getMessage(), e);
            }
            return CurrencyAccount.empty(uuid, safeName);
        }, dbManager.getExecutor());
    }

    public CompletableFuture<BigDecimal> getBalance(UUID uuid) {
        return loadAccount(uuid, "").thenApply(CurrencyAccount::balance);
    }

    public CompletableFuture<CurrencyResult> add(UUID uuid, String username, BigDecimal rawAmount, String reason) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_UUID"));
        }
        if (rawAmount == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_AMOUNT"));
        }
        BigDecimal amount = GolikotFormat.normalize(rawAmount);
        if (amount.signum() <= 0) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "AMOUNT_MUST_BE_POSITIVE"));
        }
        if (!isAvailable()) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "DATABASE_UNAVAILABLE"));
        }

        String safeName = sanitizeUsername(username);
        String safeReason = sanitizeReason(reason, "add");
        long now = System.currentTimeMillis();

        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    CurrencyAccount existing = ensureAccountLocked(conn, uuid, safeName, now);
                    BigDecimal previous = existing.balance();
                    BigDecimal next = GolikotFormat.normalize(previous.add(amount));
                    String effectiveName = !safeName.isEmpty() ? safeName : existing.username();

                    updateAccount(conn, uuid, effectiveName, next, existing.playtimeHoursPaid(), now);
                    insertTransaction(conn, uuid, amount, next, safeReason, now);
                    conn.commit();
                    return CurrencyResult.ok(previous, next, amount, safeReason);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to add {} coins for {}: {}", amount, uuid, e.getMessage(), e);
                return CurrencyResult.fail(ZERO, safeReason, "DATABASE_ERROR");
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<CurrencyResult> withdraw(UUID uuid, String username, BigDecimal rawAmount, String reason) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_UUID"));
        }
        if (rawAmount == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_AMOUNT"));
        }
        BigDecimal amount = GolikotFormat.normalize(rawAmount);
        if (amount.signum() <= 0) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "AMOUNT_MUST_BE_POSITIVE"));
        }
        if (!isAvailable()) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "DATABASE_UNAVAILABLE"));
        }

        String safeName = sanitizeUsername(username);
        String safeReason = sanitizeReason(reason, "withdraw");
        long now = System.currentTimeMillis();

        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    CurrencyAccount existing = ensureAccountLocked(conn, uuid, safeName, now);
                    BigDecimal previous = existing.balance();
                    if (previous.compareTo(amount) < 0) {
                        conn.commit();
                        return CurrencyResult.fail(previous, safeReason, "INSUFFICIENT_FUNDS");
                    }

                    BigDecimal next = GolikotFormat.normalize(previous.subtract(amount));
                    String effectiveName = !safeName.isEmpty() ? safeName : existing.username();
                    updateAccount(conn, uuid, effectiveName, next, existing.playtimeHoursPaid(), now);
                    insertTransaction(conn, uuid, amount.negate(), next, safeReason, now);
                    conn.commit();
                    return CurrencyResult.ok(previous, next, amount.negate(), safeReason);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to withdraw {} coins for {}: {}", amount, uuid, e.getMessage(), e);
                return CurrencyResult.fail(ZERO, safeReason, "DATABASE_ERROR");
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<CurrencyResult> set(UUID uuid, String username, BigDecimal rawAmount, String reason) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_UUID"));
        }
        if (rawAmount == null) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "INVALID_AMOUNT"));
        }
        BigDecimal target = GolikotFormat.normalize(rawAmount);
        if (target.signum() < 0) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "NEGATIVE_BALANCE_NOT_ALLOWED"));
        }
        if (!isAvailable()) {
            return CompletableFuture.completedFuture(CurrencyResult.fail(ZERO, reason, "DATABASE_UNAVAILABLE"));
        }

        String safeName = sanitizeUsername(username);
        String safeReason = sanitizeReason(reason, "set");
        long now = System.currentTimeMillis();

        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    CurrencyAccount existing = ensureAccountLocked(conn, uuid, safeName, now);
                    BigDecimal previous = existing.balance();
                    BigDecimal delta = GolikotFormat.normalize(target.subtract(previous));
                    String effectiveName = !safeName.isEmpty() ? safeName : existing.username();

                    updateAccount(conn, uuid, effectiveName, target, existing.playtimeHoursPaid(), now);
                    if (delta.signum() != 0) {
                        insertTransaction(conn, uuid, delta, target, safeReason, now);
                    }
                    conn.commit();
                    return CurrencyResult.ok(previous, target, delta, safeReason);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to set balance to {} for {}: {}", target, uuid, e.getMessage(), e);
                return CurrencyResult.fail(ZERO, safeReason, "DATABASE_ERROR");
            }
        }, dbManager.getExecutor());
    }

    // -------------------------------------------------------------------------
    // Internal SQL helpers (must be called inside active transaction)
    // -------------------------------------------------------------------------

    private CurrencyAccount ensureAccountLocked(Connection conn, UUID uuid, String safeName, long now) throws SQLException {
        CurrencyAccount existing = selectForUpdate(conn, uuid);
        if (existing != null) {
            return existing;
        }
        // Leave playtime_hours_paid = 0 so Velocity's playtime payout automatically credits
        // any owed playtime hours on top of external/admin mutations without losing or double-paying.
        insertAccount(conn, uuid, safeName, ZERO, 0L, now, now);
        return new CurrencyAccount(uuid, safeName, ZERO, 0L, now, now);
    }

    private CurrencyAccount selectReadOnly(Connection conn, UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT username, balance, playtime_hours_paid, initialized_at, updated_at
                FROM gc_currency
                WHERE uuid = ?
                """)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(uuid, rs);
                }
            }
        }
        return null;
    }

    private CurrencyAccount selectForUpdate(Connection conn, UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT username, balance, playtime_hours_paid, initialized_at, updated_at
                FROM gc_currency
                WHERE uuid = ?
                FOR UPDATE
                """)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(uuid, rs);
                }
            }
        }
        return null;
    }

    private long queryTotalPlaytimeSeconds(Connection conn, UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(SUM(playtime_seconds), 0) FROM gc_playtime WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Math.max(0L, rs.getLong(1));
                }
            }
        }
        return 0L;
    }

    private void insertAccount(
            Connection conn,
            UUID uuid,
            String username,
            BigDecimal balance,
            long playtimeHoursPaid,
            long initializedAt,
            long updatedAt
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO gc_currency (uuid, username, balance, playtime_hours_paid, initialized_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            ps.setString(1, uuid.toString());
            ps.setString(2, username);
            ps.setBigDecimal(3, GolikotFormat.normalize(balance));
            ps.setLong(4, Math.max(0L, playtimeHoursPaid));
            ps.setLong(5, initializedAt);
            ps.setLong(6, updatedAt);
            ps.executeUpdate();
        }
    }

    private void updateAccount(
            Connection conn,
            UUID uuid,
            String username,
            BigDecimal balance,
            long playtimeHoursPaid,
            long updatedAt
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE gc_currency
                SET username = ?, balance = ?, playtime_hours_paid = ?, updated_at = ?
                WHERE uuid = ?
                """)) {
            ps.setString(1, username);
            ps.setBigDecimal(2, GolikotFormat.normalize(balance));
            ps.setLong(3, Math.max(0L, playtimeHoursPaid));
            ps.setLong(4, updatedAt);
            ps.setString(5, uuid.toString());
            ps.executeUpdate();
        }
    }

    private void updateUsernameOnly(Connection conn, UUID uuid, String username, long updatedAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                UPDATE gc_currency
                SET username = ?, updated_at = ?
                WHERE uuid = ?
                """)) {
            ps.setString(1, username);
            ps.setLong(2, updatedAt);
            ps.setString(3, uuid.toString());
            ps.executeUpdate();
        }
    }

    private void insertTransaction(
            Connection conn,
            UUID uuid,
            BigDecimal delta,
            BigDecimal balanceAfter,
            String reason,
            long createdAt
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO gc_currency_transactions (uuid, delta, balance_after, reason, created_at)
                VALUES (?, ?, ?, ?, ?)
                """)) {
            ps.setString(1, uuid.toString());
            ps.setBigDecimal(2, GolikotFormat.normalize(delta));
            ps.setBigDecimal(3, GolikotFormat.normalize(balanceAfter));
            ps.setString(4, reason);
            ps.setLong(5, createdAt);
            ps.executeUpdate();
        }
    }

    private static CurrencyAccount mapRow(UUID uuid, ResultSet rs) throws SQLException {
        String name = rs.getString(1);
        BigDecimal bal = rs.getBigDecimal(2);
        long hoursPaid = rs.getLong(3);
        long initAt = rs.getLong(4);
        long updatedAt = rs.getLong(5);
        return new CurrencyAccount(
                uuid,
                name != null ? name : "",
                GolikotFormat.normalize(bal),
                Math.max(0L, hoursPaid),
                initAt,
                updatedAt
        );
    }

    private static String sanitizeUsername(String username) {
        if (username == null) return "";
        String trimmed = username.trim();
        return trimmed.length() <= 16 ? trimmed : trimmed.substring(0, 16);
    }

    private static String sanitizeReason(String reason, String fallback) {
        String raw = (reason != null && !reason.isBlank()) ? reason.trim() : fallback;
        return raw.length() <= 128 ? raw : raw.substring(0, 128);
    }
}
