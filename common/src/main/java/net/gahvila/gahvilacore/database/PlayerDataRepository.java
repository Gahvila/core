package net.gahvila.gahvilacore.database;

import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Shared MariaDB repository for all player settings, cosmetics, playtime, and migration flags.
 * Uses targeted single-column upserts so Velocity and Paper never overwrite each other's columns.
 */
public class PlayerDataRepository {

    public record LoadedFullPlayerData(PlayerDataRecord record, Map<String, Long> perServerPlaytime) {}

    public record PlaytimeEntry(UUID uuid, String serverName, long playtimeSeconds, long lastSeenMs) {}

    public record PlayerMetaUpdate(UUID uuid, String username, long firstSeenMs, long lastSeenMs) {}

    private static final String SELECT_PLAYER_COLUMNS = """
            SELECT username, prefix, prefix_type, prefix_gradient, prefix_single,
                   discord_enabled, tpa_enabled, profile_speaker_enabled,
                   pack_configured, pack_enabled,
                   music_volume, music_radio, music_speaker, music_auto, music_crossfade, music_sorting, music_lyrics,
                   particle, pet, language, first_seen, last_seen
            FROM gc_players
            WHERE uuid = ?
            """;

    private final MariaDbManager dbManager;
    private final Logger logger;

    public PlayerDataRepository(MariaDbManager dbManager, Logger logger) {
        this.dbManager = dbManager;
        this.logger = logger;
    }

    public boolean isAvailable() {
        return dbManager != null && dbManager.isAvailable();
    }

    /**
     * Loads the player's {@code gc_players} and {@code gc_playtime} rows using a lightweight
     * auto-commit read-only query (no write transaction, row locks, or InnoDB fsync on the login hot path).
     * Call {@link #touchPlayerIdentityAsync(UUID, String, long)} off the critical path once login succeeds.
     */
    public CompletableFuture<LoadedFullPlayerData> loadPlayerReadOnly(UUID uuid, String username) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(new LoadedFullPlayerData(
                    PlayerDataRecord.empty(uuid, username), Map.of()));
        }

        long now = System.currentTimeMillis();
        String safeName = sanitizeUsername(username);
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                PlayerDataRecord record = readPlayerRecord(conn, uuid, safeName).withLoginIdentity(safeName, now);
                Map<String, Long> perServer = readPerServerPlaytime(conn, uuid);
                return new LoadedFullPlayerData(record, perServer);
            } catch (SQLException e) {
                logger.error("Failed to load player data for {} from MariaDB: {}", uuid, e.getMessage(), e);
                return new LoadedFullPlayerData(PlayerDataRecord.empty(uuid, safeName).withLoginIdentity(safeName, now), Map.of());
            }
        }, dbManager.getExecutor());
    }

    /**
     * Asynchronously upserts {@code username}, {@code first_seen}, and {@code last_seen} in {@code gc_players}
     * using a single auto-commit statement, intended to run off the login critical path.
     */
    public CompletableFuture<Void> touchPlayerIdentityAsync(UUID uuid, String username, long nowMs) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(null);
        }

        String safeName = sanitizeUsername(username);
        return CompletableFuture.runAsync(() -> {
            String sql = """
                    INSERT INTO gc_players (uuid, username, first_seen, last_seen)
                    VALUES (?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        username = IF(VALUES(username) <> '', VALUES(username), username),
                        last_seen = GREATEST(last_seen, VALUES(last_seen))
                    """;
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, safeName);
                ps.setLong(3, nowMs);
                ps.setLong(4, nowMs);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.error("Failed to update login metadata for {} in MariaDB: {}", uuid, e.getMessage(), e);
            }
        }, dbManager.getExecutor());
    }

    /**
     * Upserts the player's identity timestamps and loads their full {@code gc_players} + {@code gc_playtime} row.
     */
    public CompletableFuture<LoadedFullPlayerData> loadOrCreatePlayer(UUID uuid, String username) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(new LoadedFullPlayerData(
                    PlayerDataRecord.empty(uuid, username), Map.of()));
        }

        long now = System.currentTimeMillis();
        String safeName = sanitizeUsername(username);
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    try (PreparedStatement metaUpsert = conn.prepareStatement("""
                            INSERT INTO gc_players (uuid, username, first_seen, last_seen)
                            VALUES (?, ?, ?, ?)
                            ON DUPLICATE KEY UPDATE
                                username = IF(VALUES(username) <> '', VALUES(username), username),
                                last_seen = GREATEST(last_seen, VALUES(last_seen))
                            """)) {
                        metaUpsert.setString(1, uuid.toString());
                        metaUpsert.setString(2, safeName);
                        metaUpsert.setLong(3, now);
                        metaUpsert.setLong(4, now);
                        metaUpsert.executeUpdate();
                    }

                    PlayerDataRecord record = readPlayerRecord(conn, uuid, safeName);
                    Map<String, Long> perServer = readPerServerPlaytime(conn, uuid);
                    conn.commit();
                    return new LoadedFullPlayerData(record, perServer);
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to load player data for {} from MariaDB: {}", uuid, e.getMessage(), e);
                return new LoadedFullPlayerData(PlayerDataRecord.empty(uuid, safeName), Map.of());
            }
        }, dbManager.getExecutor());
    }

    // -------------------------------------------------------------------------
    // Prefix setters
    // -------------------------------------------------------------------------

    public CompletableFuture<Void> updatePrefix(UUID uuid, String username, String prefix) {
        return upsertSingleColumn(uuid, username, "prefix", prefix, Types.VARCHAR);
    }

    public CompletableFuture<Void> updatePrefixType(UUID uuid, String username, String prefixType) {
        return upsertSingleColumn(uuid, username, "prefix_type", prefixType, Types.VARCHAR);
    }

    public CompletableFuture<Void> updatePrefixGradient(UUID uuid, String username, String gradient) {
        return upsertSingleColumn(uuid, username, "prefix_gradient", gradient, Types.VARCHAR);
    }

    public CompletableFuture<Void> updatePrefixSingle(UUID uuid, String username, String single) {
        return upsertSingleColumn(uuid, username, "prefix_single", single, Types.VARCHAR);
    }

    // -------------------------------------------------------------------------
    // Profile & Pack setters
    // -------------------------------------------------------------------------

    public CompletableFuture<Void> updateDiscordEnabled(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "discord_enabled", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateTpaEnabled(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "tpa_enabled", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateProfileSpeakerEnabled(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "profile_speaker_enabled", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updatePackPreferences(UUID uuid, String username, boolean configured, boolean enabled) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = System.currentTimeMillis();
        String safeName = sanitizeUsername(username);
        return CompletableFuture.runAsync(() -> {
            String sql = """
                    INSERT INTO gc_players (uuid, username, pack_configured, pack_enabled, first_seen, last_seen)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        username = IF(VALUES(username) <> '', VALUES(username), username),
                        pack_configured = VALUES(pack_configured),
                        pack_enabled = VALUES(pack_enabled),
                        last_seen = GREATEST(last_seen, VALUES(last_seen))
                    """;
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, safeName);
                ps.setInt(3, configured ? 1 : 0);
                ps.setInt(4, enabled ? 1 : 0);
                ps.setLong(5, now);
                ps.setLong(6, now);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.error("Failed to update pack preferences for {}: {}", uuid, e.getMessage(), e);
            }
        }, dbManager.getExecutor());
    }

    // -------------------------------------------------------------------------
    // Music preference setters
    // -------------------------------------------------------------------------

    public CompletableFuture<Void> updateMusicVolume(UUID uuid, String username, int volume) {
        return upsertSingleColumn(uuid, username, "music_volume", volume, Types.INTEGER);
    }

    public CompletableFuture<Void> updateMusicRadio(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "music_radio", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateMusicSpeaker(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "music_speaker", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateMusicAuto(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "music_auto", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateMusicCrossfade(UUID uuid, String username, boolean enabled) {
        return upsertSingleColumn(uuid, username, "music_crossfade", enabled ? 1 : 0, Types.TINYINT);
    }

    public CompletableFuture<Void> updateMusicSorting(UUID uuid, String username, String sorting) {
        return upsertSingleColumn(uuid, username, "music_sorting", sorting, Types.VARCHAR);
    }

    public CompletableFuture<Void> updateMusicLyrics(UUID uuid, String username, String lyricsMode) {
        return upsertSingleColumn(uuid, username, "music_lyrics", lyricsMode, Types.VARCHAR);
    }

    // -------------------------------------------------------------------------
    // Paper cosmetic & profile fallbacks
    // -------------------------------------------------------------------------

    public CompletableFuture<Void> updateParticle(UUID uuid, String username, String particle) {
        return upsertSingleColumn(uuid, username, "particle", particle, Types.VARCHAR);
    }

    public CompletableFuture<Void> updatePet(UUID uuid, String username, String pet) {
        return upsertSingleColumn(uuid, username, "pet", pet, Types.VARCHAR);
    }

    public CompletableFuture<Void> updateLanguage(UUID uuid, String username, String language) {
        return upsertSingleColumn(uuid, username, "language", language, Types.VARCHAR);
    }

    public String loadLanguageSync(UUID uuid, String defaultValue) {
        if (uuid == null || !isAvailable()) {
            return defaultValue;
        }
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT language FROM gc_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String raw = rs.getString(1);
                    if (raw != null && !raw.isBlank()) {
                        return raw;
                    }
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load language for {}: {}", uuid, e.getMessage(), e);
        }
        return defaultValue;
    }

    public String loadPetSync(UUID uuid) {
        if (uuid == null || !isAvailable()) {
            return null;
        }
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT pet FROM gc_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load pet for {}: {}", uuid, e.getMessage(), e);
        }
        return null;
    }

    public String loadParticleSync(UUID uuid) {
        if (uuid == null || !isAvailable()) {
            return null;
        }
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT particle FROM gc_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString(1);
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load particle for {}: {}", uuid, e.getMessage(), e);
        }
        return null;
    }

    public record ProfilePrefs(boolean tpaEnabled, String language) {}

    public ProfilePrefs loadProfilePrefsSync(UUID uuid, boolean defaultTpa, String defaultLanguage) {
        if (uuid == null || !isAvailable()) {
            return new ProfilePrefs(defaultTpa, defaultLanguage);
        }
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT tpa_enabled, language FROM gc_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int rawTpa = rs.getInt(1);
                    boolean tpa = rs.wasNull() ? defaultTpa : (rawTpa != 0);
                    String rawLang = rs.getString(2);
                    String lang = (rawLang != null && !rawLang.isBlank()) ? rawLang : defaultLanguage;
                    return new ProfilePrefs(tpa, lang);
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load profile prefs for {}: {}", uuid, e.getMessage(), e);
        }
        return new ProfilePrefs(defaultTpa, defaultLanguage);
    }

    public boolean loadTpaEnabledSync(UUID uuid, boolean defaultValue) {
        if (uuid == null || !isAvailable()) {
            return defaultValue;
        }
        try (Connection conn = dbManager.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT tpa_enabled FROM gc_players WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    int raw = rs.getInt(1);
                    if (!rs.wasNull()) {
                        return raw != 0;
                    }
                }
            }
        } catch (SQLException e) {
            logger.error("Failed to load tpa_enabled for {}: {}", uuid, e.getMessage(), e);
        }
        return defaultValue;
    }

    // -------------------------------------------------------------------------
    // Playtime queries and batch persistence
    // -------------------------------------------------------------------------

    public CompletableFuture<Void> savePlaytimeBatch(List<PlaytimeEntry> entries, List<PlayerMetaUpdate> metaUpdates) {
        if (!isAvailable()) {
            return CompletableFuture.completedFuture(null);
        }
        if ((entries == null || entries.isEmpty()) && (metaUpdates == null || metaUpdates.isEmpty())) {
            return CompletableFuture.completedFuture(null);
        }

        List<PlaytimeEntry> entrySnapshot = entries != null ? new ArrayList<>(entries) : List.of();
        List<PlayerMetaUpdate> metaSnapshot = metaUpdates != null ? new ArrayList<>(metaUpdates) : List.of();

        return CompletableFuture.runAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                boolean prevAuto = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try {
                    if (!metaSnapshot.isEmpty()) {
                        try (PreparedStatement ps = conn.prepareStatement("""
                                INSERT INTO gc_players (uuid, username, first_seen, last_seen)
                                VALUES (?, ?, ?, ?)
                                ON DUPLICATE KEY UPDATE
                                    username = IF(VALUES(username) <> '', VALUES(username), username),
                                    last_seen = GREATEST(last_seen, VALUES(last_seen))
                                """)) {
                            for (PlayerMetaUpdate m : metaSnapshot) {
                                ps.setString(1, m.uuid().toString());
                                ps.setString(2, sanitizeUsername(m.username()));
                                ps.setLong(3, m.firstSeenMs());
                                ps.setLong(4, m.lastSeenMs());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }

                    if (!entrySnapshot.isEmpty()) {
                        try (PreparedStatement ps = conn.prepareStatement("""
                                INSERT INTO gc_playtime (uuid, server_name, playtime_seconds, last_seen)
                                VALUES (?, ?, ?, ?)
                                ON DUPLICATE KEY UPDATE
                                    playtime_seconds = VALUES(playtime_seconds),
                                    last_seen = GREATEST(last_seen, VALUES(last_seen))
                                """)) {
                            for (PlaytimeEntry entry : entrySnapshot) {
                                ps.setString(1, entry.uuid().toString());
                                ps.setString(2, entry.serverName());
                                ps.setLong(3, Math.max(0L, entry.playtimeSeconds()));
                                ps.setLong(4, entry.lastSeenMs());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }

                    conn.commit();
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAuto);
                }
            } catch (SQLException e) {
                logger.error("Failed to save playtime batch to MariaDB: {}", e.getMessage(), e);
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Optional<UUID>> findUuidByUsername(String username) {
        if (username == null || username.isBlank() || !isAvailable()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String trimmed = username.trim();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement("""
                         SELECT uuid FROM gc_players
                         WHERE LOWER(username) = LOWER(?)
                         ORDER BY last_seen DESC
                         LIMIT 1
                         """)) {
                ps.setString(1, trimmed);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(UUID.fromString(rs.getString(1)));
                    }
                }
            } catch (Exception e) {
                logger.error("Failed to lookup UUID by username '{}': {}", username, e.getMessage(), e);
            }
            return Optional.empty();
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Map<String, Long>> getAllServerPlaytime(UUID uuid) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(Map.of());
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                return readPerServerPlaytime(conn, uuid);
            } catch (SQLException e) {
                logger.error("Failed to read all server playtime for {}: {}", uuid, e.getMessage(), e);
                return Map.of();
            }
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Long> getServerPlaytime(UUID uuid, String serverName) {
        if (uuid == null || serverName == null || !isAvailable()) {
            return CompletableFuture.completedFuture(0L);
        }
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT playtime_seconds FROM gc_playtime WHERE uuid = ? AND server_name = ?")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, serverName);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Math.max(0L, rs.getLong(1));
                    }
                }
            } catch (SQLException e) {
                logger.error("Failed to read server playtime for {} on {}: {}", uuid, serverName, e.getMessage(), e);
            }
            return 0L;
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Void> setExactServerPlaytime(UUID uuid, String serverName, long seconds, String username) {
        long now = System.currentTimeMillis();
        long clamped = Math.max(0L, seconds);
        return savePlaytimeBatch(
                List.of(new PlaytimeEntry(uuid, serverName, clamped, now)),
                List.of(new PlayerMetaUpdate(uuid, sanitizeUsername(username), now, now))
        );
    }

    // -------------------------------------------------------------------------
    // Internal helpers
    // -------------------------------------------------------------------------

    private CompletableFuture<Void> upsertSingleColumn(UUID uuid, String username, String column, Object value, int sqlType) {
        if (uuid == null || !isAvailable()) {
            return CompletableFuture.completedFuture(null);
        }
        long now = System.currentTimeMillis();
        String safeName = sanitizeUsername(username);
        return CompletableFuture.runAsync(() -> {
            String sql = "INSERT INTO gc_players (uuid, username, " + column + ", first_seen, last_seen) "
                    + "VALUES (?, ?, ?, ?, ?) "
                    + "ON DUPLICATE KEY UPDATE "
                    + "username = IF(VALUES(username) <> '', VALUES(username), username), "
                    + column + " = VALUES(" + column + "), "
                    + "last_seen = GREATEST(last_seen, VALUES(last_seen))";
            try (Connection conn = dbManager.getConnection();
                 PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, uuid.toString());
                ps.setString(2, safeName);
                if (value == null) {
                    ps.setNull(3, sqlType);
                } else {
                    ps.setObject(3, value, sqlType);
                }
                ps.setLong(4, now);
                ps.setLong(5, now);
                ps.executeUpdate();
            } catch (SQLException e) {
                logger.error("Failed to update column '{}' for {}: {}", column, uuid, e.getMessage(), e);
            }
        }, dbManager.getExecutor());
    }

    private PlayerDataRecord readPlayerRecord(Connection conn, UUID uuid, String fallbackUsername) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_PLAYER_COLUMNS)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return PlayerDataRecord.empty(uuid, fallbackUsername);
                }
                String storedName = rs.getString(1);
                String name = (storedName != null && !storedName.isBlank()) ? storedName : fallbackUsername;
                return new PlayerDataRecord(
                        uuid,
                        name,
                        rs.getString(2),
                        rs.getString(3),
                        rs.getString(4),
                        rs.getString(5),
                        readNullableBoolean(rs, 6),
                        readNullableBoolean(rs, 7),
                        readNullableBoolean(rs, 8),
                        readNullableBoolean(rs, 9),
                        readNullableBoolean(rs, 10),
                        readNullableInteger(rs, 11),
                        readNullableBoolean(rs, 12),
                        readNullableBoolean(rs, 13),
                        readNullableBoolean(rs, 14),
                        readNullableBoolean(rs, 15),
                        rs.getString(16),
                        rs.getString(17),
                        rs.getString(18),
                        rs.getString(19),
                        rs.getString(20),
                        rs.getLong(21),
                        rs.getLong(22)
                );
            }
        }
    }

    private Map<String, Long> readPerServerPlaytime(Connection conn, UUID uuid) throws SQLException {
        Map<String, Long> perServer = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT server_name, playtime_seconds FROM gc_playtime WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    perServer.put(rs.getString(1), Math.max(0L, rs.getLong(2)));
                }
            }
        }
        return perServer;
    }

    private static String sanitizeUsername(String username) {
        if (username == null) return "";
        String trimmed = username.trim();
        return trimmed.length() <= 16 ? trimmed : trimmed.substring(0, 16);
    }

    private static Boolean readNullableBoolean(ResultSet rs, int index) throws SQLException {
        int val = rs.getInt(index);
        return rs.wasNull() ? null : (val != 0);
    }

    private static Integer readNullableInteger(ResultSet rs, int index) throws SQLException {
        int val = rs.getInt(index);
        return rs.wasNull() ? null : val;
    }
}
