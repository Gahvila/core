package net.gahvila.gahvilacore.punish;

import net.gahvila.gahvilacore.database.MariaDbManager;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * MariaDB repository for {@code gc_punishments} and {@code gc_player_ips}.
 */
public class PunishmentRepository {

    public record ResolvedPlayer(UUID uuid, String username) {}

    private static final String SELECT_COLS = """
            SELECT id, type, victim_uuid, victim_name, victim_ip,
                   operator_uuid, operator_name, reason,
                   created_at, expires_at, active,
                   revoked_at, revoked_by_uuid, revoked_by_name, legacy_lb_id
            FROM gc_punishments
            """;

    private final MariaDbManager dbManager;
    private final Logger logger;

    public PunishmentRepository(MariaDbManager dbManager, Logger logger) {
        this.dbManager = dbManager;
        this.logger = logger;
    }

    public boolean isAvailable() {
        return dbManager != null && dbManager.isAvailable();
    }

    /**
     * Loads all currently active BAN and MUTE rows into memory (called once at proxy startup / reload).
     * Automatically marks expired temporary rows inactive in the background.
     */
    public List<PunishmentEntry> loadActivePunishmentsSync() {
        if (!isAvailable()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        List<PunishmentEntry> active = new ArrayList<>();
        List<Long> expiredIds = new ArrayList<>();
        String sql = SELECT_COLS + " WHERE active = 1 AND type IN ('BAN', 'MUTE') ORDER BY id ASC";
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                PunishmentEntry entry = readRow(rs);
                if (entry == null) continue;
                if (entry.isExpiredAt(now)) {
                    expiredIds.add(entry.id());
                } else {
                    active.add(entry);
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load active punishments from MariaDB: {}", e.getMessage(), e);
        }

        if (!expiredIds.isEmpty()) {
            CompletableFuture.runAsync(() -> markExpiredBatch(expiredIds), dbManager.getExecutor());
        }
        return active;
    }

    public CompletableFuture<PunishmentEntry> insertPunishment(
            PunishmentType type,
            UUID victimUuid,
            String victimName,
            String victimIp,
            UUID operatorUuid,
            String operatorName,
            String reason,
            long createdAt,
            long expiresAt,
            boolean active
    ) {
        if (!isAvailable()) {
            return CompletableFuture.completedFuture(new PunishmentEntry(
                    0L, type, victimUuid, safeName(victimName), victimIp,
                    operatorUuid, safeName(operatorName), safeReason(reason),
                    createdAt, expiresAt, active, null, null, null, null
            ));
        }

        return CompletableFuture.supplyAsync(() -> {
            String sql = """
                    INSERT INTO gc_punishments (
                        type, victim_uuid, victim_name, victim_ip,
                        operator_uuid, operator_name, reason,
                        created_at, expires_at, active
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """;
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, type.name());
                setUuid(ps, 2, victimUuid);
                ps.setString(3, safeName(victimName));
                setNullableString(ps, 4, victimIp);
                setUuid(ps, 5, operatorUuid);
                ps.setString(6, safeName(operatorName));
                ps.setString(7, safeReason(reason));
                ps.setLong(8, createdAt);
                ps.setLong(9, expiresAt);
                ps.setInt(10, active ? 1 : 0);
                ps.executeUpdate();

                long generatedId = 0L;
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys.next()) {
                        generatedId = keys.getLong(1);
                    }
                }
                return new PunishmentEntry(
                        generatedId, type, victimUuid, safeName(victimName), victimIp,
                        operatorUuid, safeName(operatorName), safeReason(reason),
                        createdAt, expiresAt, active, null, null, null, null
                );
            } catch (SQLException e) {
                logger.error("Failed to insert {} punishment for {}: {}", type, victimName, e.getMessage(), e);
                return new PunishmentEntry(
                        0L, type, victimUuid, safeName(victimName), victimIp,
                        operatorUuid, safeName(operatorName), safeReason(reason),
                        createdAt, expiresAt, active, null, null, null, null
                );
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Void> revokePunishment(long id, UUID revokedByUuid, String revokedByName, long revokedAt) {
        if (!isAvailable() || id <= 0L) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            String sql = """
                    UPDATE gc_punishments
                    SET active = 0, revoked_at = ?, revoked_by_uuid = ?, revoked_by_name = ?
                    WHERE id = ?
                    """;
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, revokedAt);
                setUuid(ps, 2, revokedByUuid);
                ps.setString(3, safeName(revokedByName));
                ps.setLong(4, id);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.error("Failed to revoke punishment #{}: {}", id, e.getMessage(), e);
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Void> markExpired(long id) {
        if (!isAvailable() || id <= 0L) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.runAsync(() -> {
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement("UPDATE gc_punishments SET active = 0 WHERE id = ? AND active = 1")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.debug("Failed to mark punishment #{} expired: {}", id, e.getMessage());
            }
        }, dbManager.getExecutor());
    }

    private void markExpiredBatch(List<Long> ids) {
        if (!isAvailable() || ids.isEmpty()) return;
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE gc_punishments SET active = 0 WHERE id = ? AND active = 1")) {
            for (Long id : ids) {
                if (id != null && id > 0L) {
                    ps.setLong(1, id);
                    ps.addBatch();
                }
            }
            ps.executeBatch();
        } catch (SQLException e) {
            logger.debug("Failed to batch-expire {} punishments: {}", ids.size(), e.getMessage());
        }
    }

    public CompletableFuture<List<PunishmentEntry>> getHistory(UUID victimUuid) {
        if (!isAvailable() || victimUuid == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return CompletableFuture.supplyAsync(() -> {
            List<PunishmentEntry> list = new ArrayList<>();
            String sql = SELECT_COLS + " WHERE victim_uuid = ? ORDER BY created_at DESC, id DESC";
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, victimUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        PunishmentEntry entry = readRow(rs);
                        if (entry != null) {
                            list.add(entry);
                        }
                    }
                }
            } catch (SQLException e) {
                logger.error("Failed to fetch punishment history for {}: {}", victimUuid, e.getMessage(), e);
            }
            return list;
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Void> recordPlayerIp(UUID uuid, String ip, String username, long nowMs) {
        if (!isAvailable() || uuid == null || ip == null || ip.isBlank()) {
            return CompletableFuture.completedFuture(null);
        }
        String cleanIp = ip.trim();
        String safeUser = safeName(username);
        return CompletableFuture.runAsync(() -> {
            String sql = """
                    INSERT INTO gc_player_ips (uuid, ip, username, first_seen, last_seen)
                    VALUES (?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        username = IF(VALUES(username) <> '', VALUES(username), username),
                        first_seen = LEAST(first_seen, VALUES(first_seen)),
                        last_seen = GREATEST(last_seen, VALUES(last_seen))
                    """;
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, cleanIp);
                ps.setString(3, safeUser);
                ps.setLong(4, nowMs);
                ps.setLong(5, nowMs);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.debug("Failed to record IP for {}: {}", uuid, e.getMessage());
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<List<PlayerIpRecord>> getIpsForPlayer(UUID uuid) {
        if (!isAvailable() || uuid == null) {
            return CompletableFuture.completedFuture(List.of());
        }
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerIpRecord> list = new ArrayList<>();
            String sql = "SELECT uuid, ip, username, first_seen, last_seen FROM gc_player_ips WHERE uuid = ? ORDER BY last_seen DESC";
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new PlayerIpRecord(
                                UUID.fromString(rs.getString(1)),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getLong(4),
                                rs.getLong(5)
                        ));
                    }
                }
            } catch (Exception e) {
                logger.error("Failed to fetch IP records for {}: {}", uuid, e.getMessage(), e);
            }
            return list;
        }, dbManager.getExecutor());
    }

    public CompletableFuture<List<PlayerIpRecord>> getPlayersByIps(Collection<String> ips) {
        if (!isAvailable() || ips == null || ips.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        List<String> ipList = new ArrayList<>(new LinkedHashSet<>(ips));
        return CompletableFuture.supplyAsync(() -> {
            List<PlayerIpRecord> list = new ArrayList<>();
            String placeholders = String.join(",", Collections.nCopies(ipList.size(), "?"));
            String sql = "SELECT uuid, ip, username, first_seen, last_seen FROM gc_player_ips "
                    + "WHERE ip IN (" + placeholders + ") ORDER BY last_seen ASC";
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < ipList.size(); i++) {
                    ps.setString(i + 1, ipList.get(i));
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(new PlayerIpRecord(
                                UUID.fromString(rs.getString(1)),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getLong(4),
                                rs.getLong(5)
                        ));
                    }
                }
            } catch (Exception e) {
                logger.error("Failed to fetch players by IP list: {}", e.getMessage(), e);
            }
            return list;
        }, dbManager.getExecutor());
    }

    /**
     * Resolves an offline player by username across {@code gc_players}, {@code gc_player_ips}, and {@code gc_punishments}.
     */
    public CompletableFuture<Optional<ResolvedPlayer>> findPlayerByUsername(String username) {
        if (!isAvailable() || username == null || username.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String trimmed = username.trim();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                // 1. gc_players
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT uuid, username FROM gc_players WHERE LOWER(username) = LOWER(?) ORDER BY last_seen DESC LIMIT 1")) {
                    ps.setString(1, trimmed);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(new ResolvedPlayer(UUID.fromString(rs.getString(1)), rs.getString(2)));
                        }
                    }
                }
                // 2. gc_player_ips
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT uuid, username FROM gc_player_ips WHERE LOWER(username) = LOWER(?) ORDER BY last_seen DESC LIMIT 1")) {
                    ps.setString(1, trimmed);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(new ResolvedPlayer(UUID.fromString(rs.getString(1)), rs.getString(2)));
                        }
                    }
                }
                // 3. gc_punishments
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT victim_uuid, victim_name FROM gc_punishments WHERE victim_uuid IS NOT NULL AND LOWER(victim_name) = LOWER(?) ORDER BY created_at DESC LIMIT 1")) {
                    ps.setString(1, trimmed);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            return Optional.of(new ResolvedPlayer(UUID.fromString(rs.getString(1)), rs.getString(2)));
                        }
                    }
                }
            } catch (Exception e) {
                logger.error("Failed to resolve username '{}': {}", username, e.getMessage(), e);
            }
            return Optional.empty();
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Optional<String>> findUsernameByUuid(UUID uuid) {
        if (!isAvailable() || uuid == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT username FROM gc_players WHERE uuid = ? AND username <> '' LIMIT 1")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) return Optional.of(rs.getString(1));
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT username FROM gc_player_ips WHERE uuid = ? AND username <> '' ORDER BY last_seen DESC LIMIT 1")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) return Optional.of(rs.getString(1));
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT victim_name FROM gc_punishments WHERE victim_uuid = ? AND victim_name <> '' ORDER BY created_at DESC LIMIT 1")) {
                    ps.setString(1, uuid.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) return Optional.of(rs.getString(1));
                    }
                }
            } catch (Exception e) {
                logger.debug("Failed to resolve UUID {}: {}", uuid, e.getMessage());
            }
            return Optional.empty();
        }, dbManager.getExecutor());
    }

    private static PunishmentEntry readRow(ResultSet rs) throws SQLException {
        PunishmentType type = PunishmentType.fromString(rs.getString(2));
        if (type == null) return null;
        long revokedAtRaw = rs.getLong(12);
        Long revokedAt = rs.wasNull() ? null : revokedAtRaw;
        long legacyIdRaw = rs.getLong(15);
        Long legacyId = rs.wasNull() ? null : legacyIdRaw;
        return new PunishmentEntry(
                rs.getLong(1),
                type,
                parseUuid(rs.getString(3)),
                rs.getString(4),
                rs.getString(5),
                parseUuid(rs.getString(6)),
                rs.getString(7),
                rs.getString(8),
                rs.getLong(9),
                rs.getLong(10),
                rs.getInt(11) != 0,
                revokedAt,
                parseUuid(rs.getString(13)),
                rs.getString(14),
                legacyId
        );
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void setUuid(PreparedStatement ps, int idx, UUID uuid) throws SQLException {
        if (uuid == null) {
            ps.setNull(idx, Types.CHAR);
        } else {
            ps.setString(idx, uuid.toString());
        }
    }

    private static void setNullableString(PreparedStatement ps, int idx, String value) throws SQLException {
        if (value == null || value.isBlank()) {
            ps.setNull(idx, Types.VARCHAR);
        } else {
            ps.setString(idx, value.trim());
        }
    }

    private static String safeName(String name) {
        if (name == null) return "";
        String trimmed = name.trim();
        return trimmed.length() <= 32 ? trimmed : trimmed.substring(0, 32);
    }

    private static String safeReason(String reason) {
        if (reason == null) return "";
        String trimmed = reason.trim();
        return trimmed.length() <= 512 ? trimmed : trimmed.substring(0, 512);
    }
}
