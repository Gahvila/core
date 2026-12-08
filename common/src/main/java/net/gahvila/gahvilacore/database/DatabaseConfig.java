package net.gahvila.gahvilacore.database;

import de.leonhard.storage.Yaml;

/**
 * Immutable MariaDB / HikariCP configuration shared by Velocity and Paper.
 */
public record DatabaseConfig(
        boolean enabled,
        String host,
        int port,
        String database,
        String username,
        String password,
        int maximumPoolSize,
        int minimumIdle,
        long connectionTimeoutMs,
        boolean useSsl
) {

    public static DatabaseConfig disabled() {
        return new DatabaseConfig(false, "127.0.0.1", 3306, "gahvilacore", "gahvilacore", "", 4, 1, 5000L, false);
    }

    public static DatabaseConfig fromYaml(Yaml yaml, int defaultMaxPool) {
        if (yaml == null) {
            return disabled();
        }
        boolean enabled = !yaml.contains("database.enabled") || yaml.getBoolean("database.enabled");
        String host = readString(yaml, "database.host", "127.0.0.1");
        int port = yaml.contains("database.port") ? yaml.getInt("database.port") : 3306;
        String database = readString(yaml, "database.database", "gahvilacore");
        String username = readString(yaml, "database.username", "gahvilacore");
        String password = yaml.contains("database.password") ? yaml.getString("database.password") : "";
        int maxPool = yaml.contains("database.pool.maximum-pool-size")
                ? yaml.getInt("database.pool.maximum-pool-size")
                : defaultMaxPool;
        int minIdle = yaml.contains("database.pool.minimum-idle")
                ? yaml.getInt("database.pool.minimum-idle")
                : Math.min(2, maxPool);
        long timeoutMs = yaml.contains("database.pool.connection-timeout-ms")
                ? yaml.getLong("database.pool.connection-timeout-ms")
                : 5000L;
        boolean useSsl = yaml.contains("database.use-ssl") && yaml.getBoolean("database.use-ssl");

        return new DatabaseConfig(
                enabled,
                host,
                port > 0 ? port : 3306,
                database,
                username,
                password != null ? password : "",
                Math.max(1, maxPool),
                Math.max(0, minIdle),
                Math.max(1000L, timeoutMs),
                useSsl
        );
    }

    private static String readString(Yaml yaml, String key, String fallback) {
        if (!yaml.contains(key)) {
            return fallback;
        }
        String value = yaml.getString(key);
        return (value != null && !value.isBlank()) ? value.trim() : fallback;
    }
}
