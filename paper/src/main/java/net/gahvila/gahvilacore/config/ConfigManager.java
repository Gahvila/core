package net.gahvila.gahvilacore.config;

import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.database.DatabaseConfig;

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

    // CHAT
    public static boolean isSuppressVanillaChat() {
        Yaml data = getConfig();
        return !data.contains("suppress-vanilla-chat") || data.getBoolean("suppress-vanilla-chat");
    }

    // DATABASE
    public static DatabaseConfig getDatabaseConfig() {
        return DatabaseConfig.fromYaml(getConfig(), 5);
    }
}
