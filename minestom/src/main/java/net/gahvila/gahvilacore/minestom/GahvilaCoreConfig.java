package net.gahvila.gahvilacore.minestom;

import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.database.DatabaseConfig;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicBlockProtectionHook;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionService;
import net.gahvila.gahvilacore.minestom.security.MinestomAntiExploitConfig;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

/**
 * Configuration for bootstrapping {@link GahvilaCoreMinestom} on a Minestom server.
 * Can be constructed programmatically via {@link #builder()} or loaded from a standard GahvilaCore {@code config.yml}.
 */
public final class GahvilaCoreConfig {

    private final DatabaseConfig databaseConfig;
    private final String serverName;
    private final String downloadServerUrl;
    private final String downloadServerUsername;
    private final String downloadServerPassword;
    private final boolean spawnOnJoin;
    private final boolean spawnOnFirstJoin;
    private final boolean enableCurrency;
    private final boolean enableMusicSync;
    private final boolean enableMusicBlocks;
    private final boolean enablePlayerMusicBlocks;
    private final boolean enableCommandForwarder;
    private final boolean registerProxyCmdCommand;
    private final boolean enableTetoSpeech;
    private final boolean enableReconnectHandler;
    private final boolean enableProfileSync;
    private final boolean enableEssentials;
    private final boolean enableSpawn;
    private final boolean enableParticles;
    private final boolean enablePets;
    private final boolean suppressVanillaChat;
    private final MinestomAntiExploitConfig antiExploitConfig;

    // Permissions & LuckPerms configuration
    private final boolean enableLuckPerms;
    private final boolean autoBootstrapLuckPerms;
    private final @Nullable Path luckPermsDataDirectory;
    private final boolean registerLuckPermsCommands;
    private final boolean refreshClientCommandsOnPermissionChange;
    private final int opPermissionLevel;
    private final boolean opFallback;
    private final List<String> admins;
    private final List<String> defaultPermissions;
    private final List<String> extraPermissionSuggestions;

    private final @Nullable MinestomPermissionProvider customPermissionProvider;
    private final @Nullable ClassLoader externalPluginClassLoader;
    private final MinestomMusicBlockProtectionHook musicBlockProtectionHook;
    private final @Nullable Predicate<Player> firstJoinPredicate;
    private final @Nullable Predicate<Player> vanishPredicate;

    private GahvilaCoreConfig(Builder builder) {
        this.databaseConfig = builder.databaseConfig != null ? builder.databaseConfig : DatabaseConfig.disabled();
        this.serverName = builder.serverName != null ? builder.serverName : "minestom";
        this.downloadServerUrl = builder.downloadServerUrl != null ? builder.downloadServerUrl : "";
        this.downloadServerUsername = builder.downloadServerUsername != null ? builder.downloadServerUsername : "admin";
        this.downloadServerPassword = builder.downloadServerPassword != null ? builder.downloadServerPassword : "1234";
        this.spawnOnJoin = builder.spawnOnJoin;
        this.spawnOnFirstJoin = builder.spawnOnFirstJoin;
        this.enableCurrency = builder.enableCurrency;
        this.enableMusicSync = builder.enableMusicSync;
        this.enableMusicBlocks = builder.enableMusicBlocks;
        this.enablePlayerMusicBlocks = builder.enablePlayerMusicBlocks;
        this.enableCommandForwarder = builder.enableCommandForwarder;
        this.registerProxyCmdCommand = builder.registerProxyCmdCommand;
        this.enableTetoSpeech = builder.enableTetoSpeech;
        this.enableReconnectHandler = builder.enableReconnectHandler;
        this.enableProfileSync = builder.enableProfileSync;
        this.enableEssentials = builder.enableEssentials;
        this.enableSpawn = builder.enableSpawn;
        this.enableParticles = builder.enableParticles;
        this.enablePets = builder.enablePets;
        this.suppressVanillaChat = builder.suppressVanillaChat;
        this.antiExploitConfig = builder.antiExploitConfig != null
                ? builder.antiExploitConfig
                : MinestomAntiExploitConfig.defaults();

        this.enableLuckPerms = builder.enableLuckPerms;
        this.autoBootstrapLuckPerms = builder.autoBootstrapLuckPerms;
        this.luckPermsDataDirectory = builder.luckPermsDataDirectory;
        this.registerLuckPermsCommands = builder.registerLuckPermsCommands;
        this.refreshClientCommandsOnPermissionChange = builder.refreshClientCommandsOnPermissionChange;
        this.opPermissionLevel = Math.max(1, builder.opPermissionLevel);
        this.opFallback = builder.opFallback;
        this.admins = List.copyOf(builder.admins);
        this.defaultPermissions = List.copyOf(builder.defaultPermissions);
        this.extraPermissionSuggestions = List.copyOf(builder.extraPermissionSuggestions);

        this.customPermissionProvider = builder.permissionProvider;
        this.externalPluginClassLoader = builder.externalPluginClassLoader;
        this.musicBlockProtectionHook = builder.musicBlockProtectionHook != null
                ? builder.musicBlockProtectionHook
                : MinestomMusicBlockProtectionHook.allowAll();
        this.firstJoinPredicate = builder.firstJoinPredicate;
        this.vanishPredicate = builder.vanishPredicate;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static GahvilaCoreConfig defaults() {
        return builder().build();
    }

    /**
     * Loads configuration from {@code <dataDirectory>/config.yml} (compatible with Paper's {@code config.yml} layout).
     * If the file does not exist yet, returns defaults with MariaDB disabled until configured.
     */
    public static GahvilaCoreConfig fromDirectory(Path dataDirectory) {
        if (dataDirectory == null) {
            return defaults();
        }
        Path configFile = dataDirectory.resolve("config.yml");
        if (!Files.exists(configFile)) {
            return defaults();
        }
        Yaml yaml = new Yaml("config.yml", dataDirectory.toString());
        return fromYaml(yaml);
    }

    public static GahvilaCoreConfig fromYaml(Yaml yaml) {
        if (yaml == null) {
            return defaults();
        }
        Builder b = builder()
                .databaseConfig(DatabaseConfig.fromYaml(yaml, 5))
                .serverName(yaml.getOrDefault("server-name", "minestom"))
                .downloadServerUrl(yaml.getOrDefault("download-server-url", ""))
                .downloadServerUsername(yaml.getOrDefault("download-server-username", "admin"))
                .downloadServerPassword(yaml.getOrDefault("download-server-password", "1234"))
                .spawnOnJoin(yaml.getOrDefault("spawn-on-join", true))
                .spawnOnFirstJoin(yaml.getOrDefault("spawn-on-first-join", true))
                .enableCurrency(yaml.getOrDefault("modules.currency", true))
                .enableMusicSync(yaml.getOrDefault("modules.music-sync", true))
                .enableMusicBlocks(yaml.getOrDefault("modules.music-blocks", true))
                .enablePlayerMusicBlocks(yaml.getOrDefault("modules.player-music-blocks", true))
                .enableCommandForwarder(yaml.getOrDefault("modules.command-forwarder", true))
                .registerProxyCmdCommand(yaml.getOrDefault("modules.register-proxycmd", true))
                .enableTetoSpeech(yaml.getOrDefault("modules.teto-speech", true))
                .enableReconnectHandler(yaml.getOrDefault("modules.reconnect-handler", true))
                .enableProfileSync(yaml.getOrDefault("modules.profile-sync", true))
                .enableEssentials(yaml.getOrDefault("modules.essentials", true))
                .enableSpawn(yaml.getOrDefault("modules.spawn", true))
                .enableParticles(yaml.getOrDefault("modules.particles", true))
                .enablePets(yaml.getOrDefault("modules.pets", true))
                .suppressVanillaChat(yaml.getOrDefault("suppress-vanilla-chat", true))
                .antiExploitConfig(MinestomAntiExploitConfig.fromYaml(yaml))
                .enableLuckPerms(yaml.getOrDefault("permissions.luckperms.enabled", true))
                .autoBootstrapLuckPerms(yaml.getOrDefault("permissions.luckperms.auto-bootstrap", false))
                .registerLuckPermsCommands(yaml.getOrDefault("permissions.luckperms.register-commands", true))
                .refreshClientCommandsOnPermissionChange(
                        yaml.getOrDefault("permissions.luckperms.refresh-client-commands", true))
                .opPermissionLevel(yaml.getOrDefault("permissions.op-level",
                        MinestomPermissionService.DEFAULT_OP_PERMISSION_LEVEL))
                .opFallback(yaml.getOrDefault("permissions.op-fallback", true));

        String lpDataDir = yaml.getOrDefault("permissions.luckperms.data-directory", "");
        if (lpDataDir != null && !lpDataDir.isBlank()) {
            b.luckPermsDataDirectory(Path.of(lpDataDir.trim()));
        }
        if (yaml.contains("permissions.admins")) {
            b.admins(yaml.getStringList("permissions.admins"));
        }
        if (yaml.contains("permissions.default-permissions")) {
            b.defaultPermissions(yaml.getStringList("permissions.default-permissions"));
        }
        if (yaml.contains("permissions.luckperms.suggestions")) {
            b.extraPermissionSuggestions(yaml.getStringList("permissions.luckperms.suggestions"));
        }
        return b.build();
    }

    public DatabaseConfig databaseConfig() { return databaseConfig; }
    public String serverName() { return serverName; }
    public String downloadServerUrl() { return downloadServerUrl; }
    public String downloadServerUsername() { return downloadServerUsername; }
    public String downloadServerPassword() { return downloadServerPassword; }
    public boolean spawnOnJoin() { return spawnOnJoin; }
    public boolean spawnOnFirstJoin() { return spawnOnFirstJoin; }
    public boolean enableCurrency() { return enableCurrency; }
    public boolean enableMusicSync() { return enableMusicSync; }
    public boolean enableMusicBlocks() { return enableMusicBlocks; }
    public boolean enablePlayerMusicBlocks() { return enablePlayerMusicBlocks; }
    public boolean enableCommandForwarder() { return enableCommandForwarder; }
    public boolean registerProxyCmdCommand() { return registerProxyCmdCommand; }
    public boolean enableTetoSpeech() { return enableTetoSpeech; }
    public boolean enableReconnectHandler() { return enableReconnectHandler; }
    public boolean enableProfileSync() { return enableProfileSync; }
    public boolean enableEssentials() { return enableEssentials; }
    public boolean enableSpawn() { return enableSpawn; }
    public boolean enableParticles() { return enableParticles; }
    public boolean enablePets() { return enablePets; }
    public boolean suppressVanillaChat() { return suppressVanillaChat; }
    public MinestomAntiExploitConfig antiExploitConfig() { return antiExploitConfig; }

    public boolean enableLuckPerms() { return enableLuckPerms; }
    public boolean autoBootstrapLuckPerms() { return autoBootstrapLuckPerms; }
    public @Nullable Path luckPermsDataDirectory() { return luckPermsDataDirectory; }
    public boolean registerLuckPermsCommands() { return registerLuckPermsCommands; }
    public boolean refreshClientCommandsOnPermissionChange() { return refreshClientCommandsOnPermissionChange; }
    public int opPermissionLevel() { return opPermissionLevel; }
    public boolean opFallback() { return opFallback; }
    public List<String> admins() { return admins; }
    public List<String> defaultPermissions() { return defaultPermissions; }
    public List<String> extraPermissionSuggestions() { return extraPermissionSuggestions; }

    public @Nullable MinestomPermissionProvider customPermissionProvider() {
        return customPermissionProvider;
    }

    public MinestomPermissionProvider permissionProvider() {
        return customPermissionProvider != null
                ? customPermissionProvider
                : MinestomPermissionProvider.defaultProvider();
    }

    public @Nullable ClassLoader externalPluginClassLoader() {
        return externalPluginClassLoader;
    }

    public Builder toBuilder() {
        return builder()
                .databaseConfig(databaseConfig)
                .serverName(serverName)
                .downloadServerUrl(downloadServerUrl)
                .downloadServerUsername(downloadServerUsername)
                .downloadServerPassword(downloadServerPassword)
                .spawnOnJoin(spawnOnJoin)
                .spawnOnFirstJoin(spawnOnFirstJoin)
                .enableCurrency(enableCurrency)
                .enableMusicSync(enableMusicSync)
                .enableMusicBlocks(enableMusicBlocks)
                .enablePlayerMusicBlocks(enablePlayerMusicBlocks)
                .enableCommandForwarder(enableCommandForwarder)
                .registerProxyCmdCommand(registerProxyCmdCommand)
                .enableTetoSpeech(enableTetoSpeech)
                .enableReconnectHandler(enableReconnectHandler)
                .enableProfileSync(enableProfileSync)
                .enableEssentials(enableEssentials)
                .enableSpawn(enableSpawn)
                .enableParticles(enableParticles)
                .enablePets(enablePets)
                .suppressVanillaChat(suppressVanillaChat)
                .antiExploitConfig(antiExploitConfig)
                .enableLuckPerms(enableLuckPerms)
                .autoBootstrapLuckPerms(autoBootstrapLuckPerms)
                .luckPermsDataDirectory(luckPermsDataDirectory)
                .registerLuckPermsCommands(registerLuckPermsCommands)
                .refreshClientCommandsOnPermissionChange(refreshClientCommandsOnPermissionChange)
                .opPermissionLevel(opPermissionLevel)
                .opFallback(opFallback)
                .admins(admins)
                .defaultPermissions(defaultPermissions)
                .extraPermissionSuggestions(extraPermissionSuggestions)
                .permissionProvider(customPermissionProvider)
                .externalPluginClassLoader(externalPluginClassLoader)
                .musicBlockProtectionHook(musicBlockProtectionHook)
                .firstJoinPredicate(firstJoinPredicate)
                .vanishPredicate(vanishPredicate);
    }

    public MinestomMusicBlockProtectionHook musicBlockProtectionHook() { return musicBlockProtectionHook; }
    public @Nullable Predicate<Player> firstJoinPredicate() { return firstJoinPredicate; }
    public @Nullable Predicate<Player> vanishPredicate() { return vanishPredicate; }

    public static final class Builder {
        private DatabaseConfig databaseConfig = DatabaseConfig.disabled();
        private String serverName = "minestom";
        private String downloadServerUrl = "";
        private String downloadServerUsername = "admin";
        private String downloadServerPassword = "1234";
        private boolean spawnOnJoin = true;
        private boolean spawnOnFirstJoin = true;
        private boolean enableCurrency = true;
        private boolean enableMusicSync = true;
        private boolean enableMusicBlocks = true;
        private boolean enablePlayerMusicBlocks = true;
        private boolean enableCommandForwarder = true;
        private boolean registerProxyCmdCommand = true;
        private boolean enableTetoSpeech = true;
        private boolean enableReconnectHandler = true;
        private boolean enableProfileSync = true;
        private boolean enableEssentials = true;
        private boolean enableSpawn = true;
        private boolean enableParticles = true;
        private boolean enablePets = true;
        private boolean suppressVanillaChat = true;
        private MinestomAntiExploitConfig antiExploitConfig = MinestomAntiExploitConfig.defaults();

        private boolean enableLuckPerms = true;
        private boolean autoBootstrapLuckPerms = false;
        private @Nullable Path luckPermsDataDirectory = null;
        private boolean registerLuckPermsCommands = true;
        private boolean refreshClientCommandsOnPermissionChange = true;
        private int opPermissionLevel = MinestomPermissionService.DEFAULT_OP_PERMISSION_LEVEL;
        private boolean opFallback = true;
        private List<String> admins = new ArrayList<>();
        private List<String> defaultPermissions = new ArrayList<>();
        private List<String> extraPermissionSuggestions = new ArrayList<>();

        private @Nullable MinestomPermissionProvider permissionProvider = null;
        private @Nullable ClassLoader externalPluginClassLoader = null;
        private MinestomMusicBlockProtectionHook musicBlockProtectionHook = MinestomMusicBlockProtectionHook.allowAll();
        private @Nullable Predicate<Player> firstJoinPredicate = null;
        private @Nullable Predicate<Player> vanishPredicate = null;

        private Builder() {}

        public Builder databaseConfig(DatabaseConfig databaseConfig) { this.databaseConfig = databaseConfig; return this; }
        public Builder serverName(String serverName) { this.serverName = serverName; return this; }
        public Builder downloadServerUrl(String url) { this.downloadServerUrl = url; return this; }
        public Builder downloadServerUsername(String username) { this.downloadServerUsername = username; return this; }
        public Builder downloadServerPassword(String password) { this.downloadServerPassword = password; return this; }
        public Builder spawnOnJoin(boolean spawnOnJoin) { this.spawnOnJoin = spawnOnJoin; return this; }
        public Builder spawnOnFirstJoin(boolean spawnOnFirstJoin) { this.spawnOnFirstJoin = spawnOnFirstJoin; return this; }
        public Builder enableCurrency(boolean enableCurrency) { this.enableCurrency = enableCurrency; return this; }
        public Builder enableMusicSync(boolean enableMusicSync) { this.enableMusicSync = enableMusicSync; return this; }
        public Builder enableMusicBlocks(boolean enableMusicBlocks) { this.enableMusicBlocks = enableMusicBlocks; return this; }
        public Builder enablePlayerMusicBlocks(boolean enablePlayerMusicBlocks) { this.enablePlayerMusicBlocks = enablePlayerMusicBlocks; return this; }
        public Builder enableCommandForwarder(boolean enableCommandForwarder) { this.enableCommandForwarder = enableCommandForwarder; return this; }
        public Builder registerProxyCmdCommand(boolean registerProxyCmdCommand) { this.registerProxyCmdCommand = registerProxyCmdCommand; return this; }
        public Builder enableTetoSpeech(boolean enableTetoSpeech) { this.enableTetoSpeech = enableTetoSpeech; return this; }
        public Builder enableReconnectHandler(boolean enableReconnectHandler) { this.enableReconnectHandler = enableReconnectHandler; return this; }
        public Builder enableProfileSync(boolean enableProfileSync) { this.enableProfileSync = enableProfileSync; return this; }
        public Builder enableEssentials(boolean enableEssentials) { this.enableEssentials = enableEssentials; return this; }
        public Builder enableSpawn(boolean enableSpawn) { this.enableSpawn = enableSpawn; return this; }
        public Builder enableParticles(boolean enableParticles) { this.enableParticles = enableParticles; return this; }
        public Builder enablePets(boolean enablePets) { this.enablePets = enablePets; return this; }
        public Builder suppressVanillaChat(boolean suppressVanillaChat) { this.suppressVanillaChat = suppressVanillaChat; return this; }
        public Builder antiExploitConfig(MinestomAntiExploitConfig antiExploitConfig) { this.antiExploitConfig = antiExploitConfig; return this; }

        public Builder enableLuckPerms(boolean enableLuckPerms) { this.enableLuckPerms = enableLuckPerms; return this; }
        public Builder autoBootstrapLuckPerms(boolean autoBootstrapLuckPerms) { this.autoBootstrapLuckPerms = autoBootstrapLuckPerms; return this; }
        public Builder luckPermsDataDirectory(@Nullable Path luckPermsDataDirectory) { this.luckPermsDataDirectory = luckPermsDataDirectory; return this; }
        public Builder registerLuckPermsCommands(boolean registerLuckPermsCommands) { this.registerLuckPermsCommands = registerLuckPermsCommands; return this; }
        public Builder refreshClientCommandsOnPermissionChange(boolean refresh) { this.refreshClientCommandsOnPermissionChange = refresh; return this; }
        public Builder opPermissionLevel(int opPermissionLevel) { this.opPermissionLevel = opPermissionLevel; return this; }
        public Builder opFallback(boolean opFallback) { this.opFallback = opFallback; return this; }

        public Builder admins(@Nullable Collection<String> admins) {
            this.admins = admins != null ? new ArrayList<>(admins) : new ArrayList<>();
            return this;
        }

        public Builder defaultPermissions(@Nullable Collection<String> defaultPermissions) {
            this.defaultPermissions = defaultPermissions != null ? new ArrayList<>(defaultPermissions) : new ArrayList<>();
            return this;
        }

        public Builder extraPermissionSuggestions(@Nullable Collection<String> suggestions) {
            this.extraPermissionSuggestions = suggestions != null ? new ArrayList<>(suggestions) : new ArrayList<>();
            return this;
        }

        public Builder permissionProvider(@Nullable MinestomPermissionProvider permissionProvider) { this.permissionProvider = permissionProvider; return this; }
        public Builder externalPluginClassLoader(@Nullable ClassLoader externalPluginClassLoader) { this.externalPluginClassLoader = externalPluginClassLoader; return this; }
        public Builder musicBlockProtectionHook(MinestomMusicBlockProtectionHook hook) { this.musicBlockProtectionHook = hook; return this; }
        public Builder firstJoinPredicate(@Nullable Predicate<Player> firstJoinPredicate) { this.firstJoinPredicate = firstJoinPredicate; return this; }
        public Builder vanishPredicate(@Nullable Predicate<Player> vanishPredicate) { this.vanishPredicate = vanishPredicate; return this; }

        public GahvilaCoreConfig build() {
            return new GahvilaCoreConfig(this);
        }
    }
}
