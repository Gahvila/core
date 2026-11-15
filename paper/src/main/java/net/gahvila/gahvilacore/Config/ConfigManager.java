package net.gahvila.gahvilacore.Config;

import de.leonhard.storage.Yaml;

import static net.gahvila.gahvilacore.GahvilaCore.instance;

public class ConfigManager {

    private static volatile Yaml cachedConfig;

    private static Yaml getConfig() {
        Yaml cfg = cachedConfig;
        if (cfg == null) {
            cfg = new Yaml("config.yml", instance.getDataFolder() + "/");
            cachedConfig = cfg;
        }
        return cfg;
    }

    public static void reload() {
        cachedConfig = new Yaml("config.yml", instance.getDataFolder() + "/");
    }

    // DOWNLOAD SERVER
    public static String getDownloadUsername() {
        return getConfig().getOrDefault("download-server-username", "admin");
    }

    public static String getDownloadPassword() {
        return getConfig().getOrDefault("download-server-password", "1234");
    }

    public static String getDownloadUrl() {
        return getConfig().getOrDefault("download-server-url", "");
    }

    // GAHVILA RESOURCE PACK
    public static String getGahvilaPackUrl() {
        return getConfig().getOrDefault("gahvila-pack-url",
                getConfig().getOrDefault("music-resource-pack-url", ""));
    }

    public static String getMusicResourcePackUrl() {
        return getGahvilaPackUrl();
    }

    public static String getGahvilaPackHash() {
        return getConfig().getOrDefault("gahvila-pack-hash",
                getConfig().getOrDefault("music-resource-pack-hash", ""));
    }

    public static String getMusicResourcePackHash() {
        return getGahvilaPackHash();
    }

    public static String getGahvilaPackPrompt() {
        return getConfig().getOrDefault("gahvila-pack-prompt",
                getConfig().getOrDefault("music-resource-pack-prompt",
                        "Lataa resurssipaketti parasta pelikokemusta varten."));
    }

    public static String getMusicResourcePackPrompt() {
        return getGahvilaPackPrompt();
    }

    public static boolean isGahvilaPackRequired() {
        return getConfig().getOrDefault("gahvila-pack-required",
                getConfig().getOrDefault("music-resource-pack-required", false));
    }

    public static boolean isMusicResourcePackRequired() {
        return isGahvilaPackRequired();
    }

    // DATABASE
    public static String getDatabaseJdbcUrl() {
        return getConfig().getOrDefault("database-jdbc-url", "");
    }

    public static String getDatabaseUsername() {
        return getConfig().getOrDefault("database-username", "");
    }

    public static String getDatabasePassword() {
        return getConfig().getOrDefault("database-password", "");
    }

    public static Integer getDatabasePoolSize() {
        return getConfig().getOrDefault("database-pool-size", 10);
    }

    // MISC
    public static String getServerName() {
        return getConfig().getOrDefault("server-name", "unknown").toLowerCase();
    }

    // SPAWN
    public static Boolean getIfSpawnOnJoin() {
        Yaml data = getConfig();
        return !data.contains("spawn-on-join") || data.getBoolean("spawn-on-join");
    }

    public static Boolean getIfSpawnOnFirstJoin() {
        Yaml data = getConfig();
        return !data.contains("spawn-on-first-join") || data.getBoolean("spawn-on-first-join");
    }
}
