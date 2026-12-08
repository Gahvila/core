package net.gahvila.gahvilacore.database;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared HikariCP connection pool and schema bootstrapper for MariaDB.
 */
public class MariaDbManager {

    private final DatabaseConfig config;
    private final Logger logger;
    private final String poolName;
    private final ExecutorService executor;
    private volatile HikariDataSource dataSource;
    private volatile boolean available;

    public MariaDbManager(DatabaseConfig config, Logger logger, String poolName) {
        this.config = config != null ? config : DatabaseConfig.disabled();
        this.logger = logger;
        this.poolName = (poolName != null && !poolName.isBlank()) ? poolName : "GahvilaCore-MariaDB";

        int threads = Math.max(2, Math.min(6, this.config.maximumPoolSize()));
        AtomicInteger threadCounter = new AtomicInteger(1);
        this.executor = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, this.poolName + "-" + threadCounter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Initializes the HikariCP pool and creates required tables if missing.
     * Never throws if the database is disabled or temporarily unreachable; logs cleanly instead.
     *
     * @return {@code true} if the MariaDB pool connected and initialized its schema cleanly
     */
    public boolean init() {
        if (!config.enabled()) {
            logger.warn("MariaDB persistence is disabled in config ({}). Using default in-memory values only.", poolName);
            this.available = false;
            return false;
        }

        preloadLifecycleClasses();

        HikariDataSource created = null;
        try {
            HikariConfig hikari = new HikariConfig();
            hikari.setPoolName(poolName);
            // Reference Driver.class directly so ShadowJar relocates both class reference and SPI files consistently.
            hikari.setDriverClassName(org.mariadb.jdbc.Driver.class.getName());
            hikari.setJdbcUrl("jdbc:mariadb://" + config.host() + ":" + config.port() + "/" + config.database());
            hikari.setUsername(config.username());
            hikari.setPassword(config.password());

            int maxPool = Math.max(1, config.maximumPoolSize());
            int minIdle = Math.min(maxPool, Math.max(0, config.minimumIdle()));
            hikari.setMaximumPoolSize(maxPool);
            hikari.setMinimumIdle(minIdle);
            hikari.setConnectionTimeout(Math.max(1000L, config.connectionTimeoutMs()));
            hikari.setMaxLifetime(1_800_000L);
            hikari.setKeepaliveTime(300_000L);

            hikari.addDataSourceProperty("cachePrepStmts", "true");
            hikari.addDataSourceProperty("prepStmtCacheSize", "250");
            hikari.addDataSourceProperty("useServerPrepStmts", "true");
            hikari.addDataSourceProperty("rewriteBatchedStatements", "true");
            hikari.addDataSourceProperty("tcpKeepAlive", "true");
            hikari.addDataSourceProperty("sslMode", config.useSsl() ? "trust" : "disable");

            created = new HikariDataSource(hikari);
            try (Connection conn = created.getConnection()) {
                createSchema(conn);
            }

            this.dataSource = created;
            this.available = true;
            logger.info("Connected to MariaDB at {}:{}/{} (pool='{}', maxPool={})",
                    config.host(), config.port(), config.database(), poolName, maxPool);
            return true;
        } catch (Exception e) {
            this.available = false;
            if (created != null) {
                try {
                    created.close();
                } catch (Exception ignored) {
                }
            }
            logger.error("Failed to connect to MariaDB at {}:{}/{} (pool='{}'): {}. "
                            + "Player data will not be persisted until MariaDB configuration is valid and reachable.",
                    config.host(), config.port(), config.database(), poolName, e.getMessage(), e);
            return false;
        }
    }

    private void createSchema(Connection conn) throws SQLException {
        try (Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_players (
                        uuid CHAR(36) NOT NULL PRIMARY KEY,
                        username VARCHAR(16) NOT NULL DEFAULT '',
                        prefix VARCHAR(64) NULL,
                        prefix_type VARCHAR(32) NULL,
                        prefix_gradient VARCHAR(64) NULL,
                        prefix_single VARCHAR(64) NULL,
                        discord_enabled TINYINT(1) NULL,
                        tpa_enabled TINYINT(1) NULL,
                        profile_speaker_enabled TINYINT(1) NULL,
                        pack_configured TINYINT(1) NULL,
                        pack_enabled TINYINT(1) NULL,
                        music_volume INT NULL,
                        music_radio TINYINT(1) NULL,
                        music_speaker TINYINT(1) NULL,
                        music_auto TINYINT(1) NULL,
                        music_crossfade TINYINT(1) NULL,
                        music_sorting VARCHAR(32) NULL,
                        music_lyrics VARCHAR(16) NULL,
                        particle VARCHAR(64) NULL,
                        pet VARCHAR(64) NULL,
                        language VARCHAR(8) NULL,
                        first_seen BIGINT NOT NULL DEFAULT 0,
                        last_seen BIGINT NOT NULL DEFAULT 0,
                        INDEX idx_gc_players_username (username)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            ensureColumnExists(conn, "gc_players", "music_lyrics", "VARCHAR(16) NULL AFTER music_sorting");
            ensureColumnExists(conn, "gc_players", "pet", "VARCHAR(64) NULL AFTER particle");
            ensureColumnExists(conn, "gc_players", "language", "VARCHAR(8) NULL AFTER pet");

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_playtime (
                        uuid CHAR(36) NOT NULL,
                        server_name VARCHAR(64) NOT NULL,
                        playtime_seconds BIGINT NOT NULL DEFAULT 0,
                        last_seen BIGINT NOT NULL DEFAULT 0,
                        PRIMARY KEY (uuid, server_name),
                        INDEX idx_gc_playtime_server (server_name, playtime_seconds DESC)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_migrations (
                        migration_key VARCHAR(64) NOT NULL PRIMARY KEY,
                        completed_at BIGINT NOT NULL,
                        details VARCHAR(255) NOT NULL DEFAULT ''
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_currency (
                        uuid CHAR(36) NOT NULL PRIMARY KEY,
                        username VARCHAR(16) NOT NULL DEFAULT '',
                        balance DECIMAL(18, 2) NOT NULL DEFAULT 0.00,
                        playtime_hours_paid BIGINT NOT NULL DEFAULT 0,
                        initialized_at BIGINT NOT NULL DEFAULT 0,
                        updated_at BIGINT NOT NULL DEFAULT 0,
                        INDEX idx_gc_currency_username (username)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_currency_transactions (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        uuid CHAR(36) NOT NULL,
                        delta DECIMAL(18, 2) NOT NULL,
                        balance_after DECIMAL(18, 2) NOT NULL,
                        reason VARCHAR(128) NOT NULL DEFAULT '',
                        created_at BIGINT NOT NULL,
                        INDEX idx_gc_currency_tx_uuid (uuid, created_at DESC)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_music_stats (
                        uuid CHAR(36) NOT NULL PRIMARY KEY,
                        username VARCHAR(16) NOT NULL DEFAULT '',
                        total_seconds BIGINT NOT NULL DEFAULT 0,
                        personal_seconds BIGINT NOT NULL DEFAULT 0,
                        radio_seconds BIGINT NOT NULL DEFAULT 0,
                        speaker_host_seconds BIGINT NOT NULL DEFAULT 0,
                        speaker_listener_seconds BIGINT NOT NULL DEFAULT 0,
                        total_plays BIGINT NOT NULL DEFAULT 0,
                        current_streak INT NOT NULL DEFAULT 0,
                        best_streak INT NOT NULL DEFAULT 0,
                        last_listen_day INT NOT NULL DEFAULT 0,
                        visualizer_unlocked TINYINT(1) NOT NULL DEFAULT 0,
                        updated_at BIGINT NOT NULL DEFAULT 0,
                        INDEX idx_gc_music_stats_total (total_seconds DESC),
                        INDEX idx_gc_music_stats_username (username)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_music_song_stats (
                        uuid CHAR(36) NOT NULL,
                        song_key VARCHAR(191) NOT NULL,
                        song_title VARCHAR(191) NOT NULL DEFAULT '',
                        song_author VARCHAR(191) NOT NULL DEFAULT '',
                        song_album VARCHAR(191) NOT NULL DEFAULT '',
                        play_count BIGINT NOT NULL DEFAULT 0,
                        listen_seconds BIGINT NOT NULL DEFAULT 0,
                        last_played BIGINT NOT NULL DEFAULT 0,
                        PRIMARY KEY (uuid, song_key),
                        INDEX idx_gc_music_song_key (song_key),
                        INDEX idx_gc_music_song_player_plays (uuid, play_count DESC, listen_seconds DESC)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_music_likes (
                        uuid CHAR(36) NOT NULL,
                        song_key VARCHAR(191) NOT NULL,
                        liked_at BIGINT NOT NULL DEFAULT 0,
                        PRIMARY KEY (uuid, song_key),
                        INDEX idx_gc_music_likes_recent (uuid, liked_at DESC)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_punishments (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        type VARCHAR(16) NOT NULL,
                        victim_uuid CHAR(36) NULL,
                        victim_name VARCHAR(32) NOT NULL DEFAULT '',
                        victim_ip VARCHAR(45) NULL,
                        operator_uuid CHAR(36) NULL,
                        operator_name VARCHAR(32) NOT NULL DEFAULT 'Turret defense',
                        reason VARCHAR(512) NOT NULL DEFAULT '',
                        created_at BIGINT NOT NULL,
                        expires_at BIGINT NOT NULL DEFAULT -1,
                        active TINYINT(1) NOT NULL DEFAULT 1,
                        revoked_at BIGINT NULL,
                        revoked_by_uuid CHAR(36) NULL,
                        revoked_by_name VARCHAR(32) NULL,
                        legacy_lb_id BIGINT NULL,
                        UNIQUE KEY uq_gc_punishments_lb_id (legacy_lb_id),
                        INDEX idx_gc_punishments_active (active, type),
                        INDEX idx_gc_punishments_victim_uuid (victim_uuid, created_at DESC),
                        INDEX idx_gc_punishments_victim_ip (victim_ip, created_at DESC),
                        INDEX idx_gc_punishments_victim_name (victim_name)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS gc_player_ips (
                        uuid CHAR(36) NOT NULL,
                        ip VARCHAR(45) NOT NULL,
                        username VARCHAR(32) NOT NULL DEFAULT '',
                        first_seen BIGINT NOT NULL,
                        last_seen BIGINT NOT NULL,
                        PRIMARY KEY (uuid, ip),
                        INDEX idx_gc_player_ips_ip (ip),
                        INDEX idx_gc_player_ips_username (username)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
                    """);
        }
    }

    private void ensureColumnExists(Connection conn, String tableName, String columnName, String columnDefinition) throws SQLException {
        boolean exists = false;
        try (var ps = conn.prepareStatement(
                "SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ? LIMIT 1")) {
            ps.setString(1, tableName);
            ps.setString(2, columnName);
            try (var rs = ps.executeQuery()) {
                exists = rs.next();
            }
        }
        if (!exists) {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + columnDefinition);
                logger.info("Added missing column '{}.{}' to MariaDB schema.", tableName, columnName);
            }
        }
    }

    public boolean isAvailable() {
        return available && dataSource != null && !dataSource.isClosed();
    }

    public DatabaseConfig getConfig() {
        return config;
    }

    public Connection getConnection() throws SQLException {
        if (!isAvailable()) {
            throw new SQLException("MariaDB connection pool is unavailable");
        }
        return dataSource.getConnection();
    }

    public ExecutorService getExecutor() {
        return executor;
    }

    public void shutdown() {
        this.available = false;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        HikariDataSource ds = this.dataSource;
        this.dataSource = null;
        if (ds != null && !ds.isClosed()) {
            try {
                ds.close();
            } catch (Throwable t) {
                logger.warn("Error closing MariaDB pool '{}': {}", poolName, t.getMessage());
            }
        }
    }

    /**
     * Eagerly loads and initializes MariaDB packet classes used later during connection keepalive,
     * reset, eviction, or shutdown so replacing the plugin JAR on disk while running cannot fail
     * with {@code NoClassDefFoundError} when old connections are closed.
     */
    private void preloadLifecycleClasses() {
        Class<?>[] lifecycleClasses = {
                org.mariadb.jdbc.message.client.QuitPacket.class,
                org.mariadb.jdbc.message.client.PingPacket.class,
                org.mariadb.jdbc.message.client.ResetPacket.class,
                org.mariadb.jdbc.message.client.ClosePreparePacket.class,
                org.mariadb.jdbc.message.client.BulkExecutePacket.class,
                org.mariadb.jdbc.message.client.QueryWithParametersRewritePacket.class
        };
        ClassLoader cl = MariaDbManager.class.getClassLoader();
        for (Class<?> cls : lifecycleClasses) {
            try {
                Class.forName(cls.getName(), true, cl);
            } catch (Throwable t) {
                logger.debug("Could not preload MariaDB lifecycle class {}: {}", cls.getName(), t.getMessage());
            }
        }
    }
}
