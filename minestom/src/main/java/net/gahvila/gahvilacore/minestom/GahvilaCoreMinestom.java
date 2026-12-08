package net.gahvila.gahvilacore.minestom;

import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.currency.CurrencyRepository;
import net.gahvila.gahvilacore.currency.GolikotAPI;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.minestom.actionbar.MinestomActionBarManager;
import net.gahvila.gahvilacore.minestom.command.MinestomCommandForwarder;
import net.gahvila.gahvilacore.minestom.currency.MinestomCurrencyManager;
import net.gahvila.gahvilacore.minestom.essentials.MinestomFlyCommand;
import net.gahvila.gahvilacore.minestom.essentials.MinestomGamemodeCommand;
import net.gahvila.gahvilacore.minestom.essentials.MinestomInfoCommands;
import net.gahvila.gahvilacore.minestom.essentials.MinestomSpeedCommand;
import net.gahvila.gahvilacore.minestom.essentials.MinestomTeleportCommands;
import net.gahvila.gahvilacore.minestom.music.MinestomAdminMusicBlockCommand;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicBlockManager;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicBlockPlatform;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicBlockProtectionHook;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicManager;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicSyncManager;
import net.gahvila.gahvilacore.minestom.music.MinestomPlayerMusicBlockCommand;
import net.gahvila.gahvilacore.minestom.music.MinestomPlayerMusicBlockDialogMenu;
import net.gahvila.gahvilacore.minestom.music.MinestomPlayerMusicBlockManager;
import net.gahvila.gahvilacore.minestom.music.MinestomSongPlayer;
import net.gahvila.gahvilacore.minestom.particles.MinestomParticleCommand;
import net.gahvila.gahvilacore.minestom.particles.MinestomParticleDialogMenu;
import net.gahvila.gahvilacore.minestom.particles.MinestomParticleManager;
import net.gahvila.gahvilacore.minestom.pets.MinestomImpostorApi;
import net.gahvila.gahvilacore.minestom.pets.MinestomPetCommand;
import net.gahvila.gahvilacore.minestom.pets.MinestomPetDialogMenu;
import net.gahvila.gahvilacore.minestom.pets.MinestomPetManager;
import net.gahvila.gahvilacore.minestom.pose.MinestomPoseCommands;
import net.gahvila.gahvilacore.minestom.pose.MinestomPoseManager;
import net.gahvila.gahvilacore.minestom.permission.MinestomLuckPermsBridge;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionService;
import net.gahvila.gahvilacore.minestom.permission.PermissionResult;
import net.gahvila.gahvilacore.minestom.profile.MinestomProfileSync;
import net.gahvila.gahvilacore.minestom.reconnect.MinestomReconnectHandler;
import net.gahvila.gahvilacore.minestom.security.MinestomAntiExploit;
import net.gahvila.gahvilacore.minestom.teleport.MinestomSetSpawnCommand;
import net.gahvila.gahvilacore.minestom.teleport.MinestomSpawnCommand;
import net.gahvila.gahvilacore.minestom.teleport.MinestomSpawnHandler;
import net.gahvila.gahvilacore.minestom.teleport.MinestomTeleportManager;
import net.gahvila.gahvilacore.minestom.teto.MinestomTetoSpeech;
import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.event.player.PlayerCommandEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.instance.Instance;
import net.gahvila.gahvilacore.network.ChannelConstants;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Bootstrap entrypoint for GahvilaCore on Minestom {@code 26_3} servers (such as {@code Aula}).
 *
 * <pre>{@code
 * GahvilaCoreMinestom core = GahvilaCoreMinestom.init(Path.of("config/gahvilacore"), config);
 * // Optionally register named worlds for persistent spawn, MusicBlocks, and LuckPerms 'world' context:
 * core.registerWorld("aula", aulaInstance);
 * // On shutdown:
 * core.shutdown();
 * }</pre>
 */
public final class GahvilaCoreMinestom {

    private static final Logger LOGGER = LoggerFactory.getLogger(GahvilaCoreMinestom.class);
    private static volatile @Nullable GahvilaCoreMinestom instance;

    private final Path dataDirectory;
    private final GahvilaCoreConfig config;
    private final EventNode<Event> eventNode;
    private final EventNode<Event> commandNormalizeNode;
    private final MinestomWorldResolver worldResolver;
    private final List<Command> registeredCommands = new ArrayList<>();

    private final MinestomLuckPermsBridge luckPermsBridge;
    private final MinestomPermissionService managedPermissionService;
    private volatile MinestomPermissionProvider permissionProvider;

    private final MariaDbManager mariaDbManager;
    private final PlayerDataRepository playerDataRepository;
    private final CurrencyRepository currencyRepository;

    private final @Nullable MinestomCurrencyManager currencyManager;
    private final MinestomActionBarManager actionBarManager;
    private final @Nullable MinestomMusicSyncManager musicSyncManager;
    private final @Nullable MinestomMusicManager musicManager;
    private final @Nullable MinestomMusicBlockPlatform musicBlockPlatform;
    private final @Nullable MinestomMusicBlockManager musicBlockManager;
    private final @Nullable MinestomPlayerMusicBlockManager playerMusicBlockManager;
    private final @Nullable MinestomPlayerMusicBlockDialogMenu playerMusicBlockDialogMenu;
    private final @Nullable MinestomCommandForwarder commandForwarder;
    private final @Nullable MinestomTetoSpeech tetoSpeech;
    private final @Nullable MinestomReconnectHandler reconnectHandler;
    private final @Nullable MinestomProfileSync profileSync;
    private final @Nullable MinestomTeleportManager teleportManager;
    private final @Nullable MinestomSpawnHandler spawnHandler;
    private final @Nullable MinestomTeleportCommands teleportCommands;
    private final @Nullable MinestomParticleManager particleManager;
    private final @Nullable MinestomParticleDialogMenu particleDialogMenu;
    private final MinestomImpostorApi impostorApi;
    private final @Nullable MinestomPetManager petManager;
    private final @Nullable MinestomPetDialogMenu petDialogMenu;
    private final @Nullable MinestomPoseManager poseManager;
    private final @Nullable MinestomAntiExploit antiExploit;

    private GahvilaCoreMinestom(Path dataDirectory, GahvilaCoreConfig config) {
        this.dataDirectory = dataDirectory != null ? dataDirectory : Path.of("config/gahvilacore");
        this.config = config != null ? config : GahvilaCoreConfig.defaults();
        this.eventNode = EventNode.all("gahvilacore-minestom");
        this.commandNormalizeNode = EventNode.all("gahvilacore-command-normalize").setPriority(-100);
        this.commandNormalizeNode.addListener(PlayerCommandEvent.class, event -> {
            String cmd = event.getCommand();
            if (cmd != null && cmd.startsWith("/")) {
                event.setCommand(cmd.substring(1).trim());
            }
        });
        this.worldResolver = new MinestomWorldResolver();

        this.luckPermsBridge = initLuckPermsBridge(this.dataDirectory, this.config, this.worldResolver, this.eventNode);
        this.managedPermissionService = new MinestomPermissionService(
                this.luckPermsBridge,
                this.config.admins(),
                this.config.opPermissionLevel(),
                this.config.opFallback(),
                this.config.defaultPermissions()
        );
        this.permissionProvider = this.config.customPermissionProvider() != null
                ? this.config.customPermissionProvider()
                : this.managedPermissionService;

        MinestomPermissionProvider dynamicPermissions = createDelegatingPermissionProvider();

        String poolName = "GahvilaCore-Minestom-" + this.config.serverName();
        this.mariaDbManager = new MariaDbManager(this.config.databaseConfig(), LOGGER, poolName);
        this.mariaDbManager.init();
        this.playerDataRepository = new PlayerDataRepository(mariaDbManager, LOGGER);
        this.currencyRepository = new CurrencyRepository(mariaDbManager, LOGGER);

        if (this.config.enableCurrency()) {
            this.currencyManager = new MinestomCurrencyManager(currencyRepository, LOGGER);
            this.currencyManager.init(eventNode);
        } else {
            this.currencyManager = null;
        }

        this.actionBarManager = new MinestomActionBarManager();
        this.actionBarManager.init(eventNode);

        if (this.config.enableMusicSync()) {
            this.musicSyncManager = new MinestomMusicSyncManager(LOGGER);
            this.musicSyncManager.init(eventNode);
        } else {
            this.musicSyncManager = null;
        }

        if (this.config.enableMusicBlocks() || this.config.enablePlayerMusicBlocks()) {
            this.musicManager = new MinestomMusicManager(
                    this.dataDirectory,
                    this.config.downloadServerUrl(),
                    this.config.downloadServerUsername(),
                    this.config.downloadServerPassword(),
                    LOGGER
            );
            this.musicBlockPlatform = new MinestomMusicBlockPlatform(
                    this.musicManager,
                    this.musicSyncManager,
                    this.worldResolver,
                    dynamicPermissions,
                    this.config.musicBlockProtectionHook(),
                    LOGGER
            );
            this.musicBlockPlatform.setActionBarManager(this.actionBarManager);

            if (this.config.enableMusicBlocks()) {
                this.musicBlockManager = new MinestomMusicBlockManager(this.musicBlockPlatform, this.dataDirectory);
                this.musicBlockManager.init(eventNode);
                this.musicManager.setMusicBlockManager(this.musicBlockManager);
                registerCommand(new MinestomAdminMusicBlockCommand(this.musicManager, this.musicBlockManager, dynamicPermissions));
            } else {
                this.musicBlockManager = null;
            }

            if (this.config.enablePlayerMusicBlocks()) {
                this.playerMusicBlockManager = new MinestomPlayerMusicBlockManager(
                        this.musicBlockPlatform,
                        this.musicBlockManager,
                        this.dataDirectory
                );
                this.playerMusicBlockDialogMenu = new MinestomPlayerMusicBlockDialogMenu(
                        this.playerMusicBlockManager,
                        this.musicManager
                );
                this.playerMusicBlockManager.setDialogMenu(this.playerMusicBlockDialogMenu);
                this.playerMusicBlockDialogMenu.init(eventNode);
                this.playerMusicBlockManager.init(eventNode);
                this.musicManager.setPlayerMusicBlockManager(this.playerMusicBlockManager);
                registerCommand(new MinestomPlayerMusicBlockCommand(
                        this.musicManager,
                        this.playerMusicBlockManager,
                        this.playerMusicBlockDialogMenu,
                        dynamicPermissions
                ));
            } else {
                this.playerMusicBlockManager = null;
                this.playerMusicBlockDialogMenu = null;
            }

            this.musicManager.loadSongs(ms ->
                    LOGGER.info("Ladattu musiikit ja musiikkipalikat {} millisekuntissa.", ms));
        } else {
            this.musicManager = null;
            this.musicBlockPlatform = null;
            this.musicBlockManager = null;
            this.playerMusicBlockManager = null;
            this.playerMusicBlockDialogMenu = null;
        }

        if (this.config.enableCommandForwarder()) {
            this.commandForwarder = new MinestomCommandForwarder(LOGGER);
            if (this.config.registerProxyCmdCommand()) {
                this.commandForwarder.registerCommand();
            }
        } else {
            this.commandForwarder = null;
        }

        if (this.config.enableTetoSpeech()) {
            this.tetoSpeech = new MinestomTetoSpeech();
        } else {
            this.tetoSpeech = null;
        }

        if (this.config.enableReconnectHandler()) {
            this.reconnectHandler = new MinestomReconnectHandler();
            this.reconnectHandler.init(eventNode);
        } else {
            this.reconnectHandler = null;
        }

        if (this.config.enableProfileSync()) {
            this.profileSync = new MinestomProfileSync(playerDataRepository, mariaDbManager, LOGGER);
            this.profileSync.init(eventNode);
        } else {
            this.profileSync = null;
        }

        if (this.config.enableSpawn()) {
            this.teleportManager = new MinestomTeleportManager(this.dataDirectory, this.worldResolver);
            this.spawnHandler = new MinestomSpawnHandler(
                    this.teleportManager,
                    this.reconnectHandler,
                    this.config.spawnOnJoin(),
                    this.config.spawnOnFirstJoin(),
                    this.config.firstJoinPredicate()
            );
            this.spawnHandler.init(eventNode);
            registerCommand(new MinestomSpawnCommand(this.teleportManager));
            registerCommand(new MinestomSetSpawnCommand(this.teleportManager, dynamicPermissions));
        } else {
            this.teleportManager = null;
            this.spawnHandler = null;
        }

        if (this.config.enableEssentials()) {
            registerCommand(new MinestomFlyCommand(dynamicPermissions));
            for (Command gmCmd : MinestomGamemodeCommand.createCommands(dynamicPermissions)) {
                registerCommand(gmCmd);
            }
            registerCommand(new MinestomSpeedCommand(dynamicPermissions));
            registerCommand(new MinestomInfoCommands(this::getActiveModuleNames));

            this.teleportCommands = new MinestomTeleportCommands(this.profileSync);
            this.teleportCommands.init(eventNode);
            for (Command tpaCmd : this.teleportCommands.createCommands()) {
                registerCommand(tpaCmd);
            }

            this.poseManager = new MinestomPoseManager();
            this.poseManager.setActionBarManager(this.actionBarManager);
            this.poseManager.init(eventNode);
            for (Command poseCmd : MinestomPoseCommands.createCommands(this.poseManager)) {
                registerCommand(poseCmd);
            }
        } else {
            this.teleportCommands = null;
            this.poseManager = null;
        }

        if (this.config.enableParticles()) {
            this.particleManager = new MinestomParticleManager(
                    this.playerDataRepository,
                    this.mariaDbManager,
                    this.musicSyncManager,
                    dynamicPermissions,
                    this.config.vanishPredicate()
            );
            this.particleDialogMenu = new MinestomParticleDialogMenu(this.particleManager, dynamicPermissions);
            this.particleDialogMenu.init(eventNode);
            this.particleManager.init(eventNode);
            registerCommand(new MinestomParticleCommand(this.particleDialogMenu, this.particleManager, dynamicPermissions));

            if (this.profileSync != null) {
                this.profileSync.setOpenParticlesHandler(this.particleDialogMenu::showMainDialog);
            } else {
                eventNode.addListener(PlayerPluginMessageEvent.class, event -> {
                    if (!ChannelConstants.PROFILE_CHANNEL.equals(event.getIdentifier())) return;
                    byte[] msg = event.getMessage();
                    if (msg == null || msg.length == 0) return;
                    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(msg))) {
                        if (ChannelConstants.PROFILE_OPEN_PARTICLES_ACTION.equals(in.readUTF())) {
                            UUID targetId = new UUID(in.readLong(), in.readLong());
                            Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(targetId);
                            if (target != null && target.isOnline()) {
                                this.particleDialogMenu.showMainDialog(target);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                });
            }
        } else {
            this.particleManager = null;
            this.particleDialogMenu = null;
        }

        this.impostorApi = new MinestomImpostorApi(this);
        if (this.config.enablePets()) {
            this.petManager = new MinestomPetManager(
                    this.dataDirectory,
                    this.impostorApi,
                    this.playerDataRepository,
                    this.mariaDbManager,
                    dynamicPermissions,
                    this.config.vanishPredicate()
            );
            this.petManager.setMusicSyncManager(this.musicSyncManager);
            this.petDialogMenu = new MinestomPetDialogMenu(this.petManager, dynamicPermissions);
            this.petDialogMenu.init(eventNode);
            this.petManager.init(eventNode);
            registerCommand(new MinestomPetCommand(this.petDialogMenu, this.petManager, dynamicPermissions));

            if (this.profileSync != null) {
                this.profileSync.setOpenPetsHandler(this.petDialogMenu::showMainDialog);
            } else {
                eventNode.addListener(PlayerPluginMessageEvent.class, event -> {
                    if (!ChannelConstants.PROFILE_CHANNEL.equals(event.getIdentifier())) return;
                    byte[] msg = event.getMessage();
                    if (msg == null || msg.length == 0) return;
                    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(msg))) {
                        if (ChannelConstants.PROFILE_OPEN_PETS_ACTION.equals(in.readUTF())) {
                            UUID targetId = new UUID(in.readLong(), in.readLong());
                            Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(targetId);
                            if (target != null && target.isOnline()) {
                                this.petDialogMenu.showMainDialog(target);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                });
            }
        } else {
            this.petManager = null;
            this.petDialogMenu = null;
        }

        if (this.config.suppressVanillaChat()) {
            eventNode.addListener(PlayerChatEvent.class, event -> {
                event.getRecipients().clear();
                event.setCancelled(true);
            });
        }

        if (this.config.antiExploitConfig().enabled()) {
            this.antiExploit = new MinestomAntiExploit(
                    this.config.antiExploitConfig(),
                    dynamicPermissions,
                    this.teleportManager,
                    LOGGER
            );
            this.antiExploit.init();
        } else {
            this.antiExploit = null;
        }

        MinecraftServer.getGlobalEventHandler().addChild(commandNormalizeNode);
        MinecraftServer.getGlobalEventHandler().addChild(eventNode);
        if (!Boolean.TRUE.equals(ServerProperties.FASTER_SOCKET_WRITES.get())) {
            LOGGER.warn("Minestom flag 'minestom.new-socket-write-lock' is disabled; MusicBlock playback may exhibit 25ms packet jitter. Set -Dminestom.new-socket-write-lock=true before MinecraftServer.init().");
        }
        LOGGER.info("Initialized GahvilaCoreMinestom (server='{}', db={}, luckPerms={}, modules={}).",
                this.config.serverName(), mariaDbManager.isAvailable(), isLuckPermsAvailable(), getActiveModuleNames());
    }

    private static MinestomLuckPermsBridge initLuckPermsBridge(
            Path dataDirectory,
            GahvilaCoreConfig config,
            MinestomWorldResolver worldResolver,
            EventNode<Event> eventNode
    ) {
        if (!config.enableLuckPerms()) {
            return MinestomLuckPermsBridge.noop();
        }
        if (config.autoBootstrapLuckPerms()) {
            Path lpDir = config.luckPermsDataDirectory() != null
                    ? config.luckPermsDataDirectory()
                    : dataDirectory.resolve("luckperms");
            return MinestomLuckPermsBridge.createOrBootstrap(
                    lpDir,
                    config.serverName(),
                    worldResolver,
                    eventNode,
                    config.registerLuckPermsCommands(),
                    config.refreshClientCommandsOnPermissionChange(),
                    config.extraPermissionSuggestions(),
                    LOGGER,
                    config.externalPluginClassLoader()
            );
        }
        MinestomLuckPermsBridge bridge = MinestomLuckPermsBridge.createAttachOnly(
                worldResolver,
                eventNode,
                config.refreshClientCommandsOnPermissionChange(),
                LOGGER,
                config.externalPluginClassLoader()
        );
        if (!config.extraPermissionSuggestions().isEmpty()) {
            bridge.registerPermissionSuggestions(config.extraPermissionSuggestions());
        }
        return bridge;
    }

    private MinestomPermissionProvider createDelegatingPermissionProvider() {
        return new MinestomPermissionProvider() {
            @Override public boolean isOp(CommandSender sender) { return permissionProvider.isOp(sender); }
            @Override public boolean hasPermission(CommandSender sender, String permission) { return permissionProvider.hasPermission(sender, permission); }
            @Override public PermissionResult checkPermission(CommandSender sender, String permission) { return permissionProvider.checkPermission(sender, permission); }
            @Override public PermissionResult checkPermission(UUID uuid, String permission) { return permissionProvider.checkPermission(uuid, permission); }
            @Override public boolean hasPermission(UUID uuid, String permission) { return permissionProvider.hasPermission(uuid, permission); }
            @Override public boolean hasPermission(UUID uuid, @Nullable String username, String permission) { return permissionProvider.hasPermission(uuid, username, permission); }
            @Override public boolean isPermissionSet(CommandSender sender, String permission) { return permissionProvider.isPermissionSet(sender, permission); }
            @Override public Iterable<String> getEffectiveTruePermissions(Player player) { return permissionProvider.getEffectiveTruePermissions(player); }
            @Override public Iterable<String> getEffectiveTruePermissions(UUID uuid) { return permissionProvider.getEffectiveTruePermissions(uuid); }
            @Override public @Nullable String getPrefix(Player player) { return permissionProvider.getPrefix(player); }
            @Override public @Nullable String getSuffix(Player player) { return permissionProvider.getSuffix(player); }
            @Override public @Nullable String getPrimaryGroup(Player player) { return permissionProvider.getPrimaryGroup(player); }
            @Override public @Nullable String getMetaValue(Player player, String key) { return permissionProvider.getMetaValue(player, key); }
            @Override public boolean isInGroup(Player player, String groupName) { return permissionProvider.isInGroup(player, groupName); }
            @Override public boolean isLuckPermsAvailable() { return permissionProvider.isLuckPermsAvailable(); }
            @Override public PermissionSubject toSubject(@Nullable Player player) { return permissionProvider.toSubject(player); }
        };
    }

    private void registerCommand(Command command) {
        MinecraftServer.getCommandManager().register(command);
        registeredCommands.add(command);
    }

    /**
     * Initializes GahvilaCoreMinestom using {@code <dataDirectory>/config.yml} (or defaults if absent).
     */
    public static synchronized GahvilaCoreMinestom init(Path dataDirectory) {
        return init(dataDirectory, GahvilaCoreConfig.fromDirectory(dataDirectory));
    }

    /**
     * Initializes GahvilaCoreMinestom with an explicit {@link GahvilaCoreConfig}.
     * If a previous instance is active, it is shut down cleanly first.
     */
    public static synchronized GahvilaCoreMinestom init(Path dataDirectory, GahvilaCoreConfig config) {
        if (instance != null) {
            instance.shutdown();
        }
        GahvilaCoreMinestom created = new GahvilaCoreMinestom(dataDirectory, config);
        instance = created;
        return created;
    }

    public static @Nullable GahvilaCoreMinestom getInstance() {
        return instance;
    }

    /**
     * Registers a stable friendly name for a Minestom {@link Instance} (used by persistent spawn points,
     * MusicBlocks, and LuckPerms {@code world} contexts).
     */
    public void registerWorld(String name, Instance instance) {
        worldResolver.registerWorld(name, instance);
        if (instance != null) {
            luckPermsBridge.signalContextUpdateForPlayers(instance.getPlayers());
        }
        if (musicManager != null && musicManager.isLoaded() && musicBlockManager != null) {
            musicBlockManager.loadMusicBlocksForWorld(name);
        }
    }

    public MinestomWorldResolver getWorldResolver() {
        return worldResolver;
    }

    public MinestomLuckPermsBridge getLuckPermsBridge() {
        return luckPermsBridge;
    }

    public MinestomPermissionService getPermissionService() {
        return managedPermissionService;
    }

    public MinestomPermissionProvider getPermissionProvider() {
        return permissionProvider;
    }

    public void setPermissionProvider(@Nullable MinestomPermissionProvider provider) {
        this.permissionProvider = provider != null ? provider : this.managedPermissionService;
        if (this.musicBlockPlatform != null) {
            this.musicBlockPlatform.setPermissionProvider(this.permissionProvider);
        }
        this.managedPermissionService.refreshAllCommands();
    }

    public boolean isLuckPermsAvailable() {
        return permissionProvider.isLuckPermsAvailable() || luckPermsBridge.isAvailable();
    }

    public boolean hasPermission(CommandSender sender, String permission) {
        return permissionProvider.hasPermission(sender, permission);
    }

    public boolean hasPermission(UUID uuid, String permission) {
        return permissionProvider.hasPermission(uuid, permission);
    }

    public boolean hasPermission(UUID uuid, @Nullable String username, String permission) {
        return permissionProvider.hasPermission(uuid, username, permission);
    }

    public PermissionResult checkPermission(CommandSender sender, String permission) {
        return permissionProvider.checkPermission(sender, permission);
    }

    public PermissionResult checkPermission(UUID uuid, String permission) {
        return permissionProvider.checkPermission(uuid, permission);
    }

    public void registerPermissionSuggestions(Iterable<String> permissions) {
        luckPermsBridge.registerPermissionSuggestions(permissions);
    }

    public void setMusicBlockProtectionHook(MinestomMusicBlockProtectionHook hook) {
        if (this.musicBlockPlatform != null) {
            this.musicBlockPlatform.setProtectionHook(hook);
        }
    }

    public List<String> getActiveModuleNames() {
        List<String> names = new ArrayList<>();
        if (isLuckPermsAvailable()) names.add("LuckPerms");
        names.add("ActionBar");
        if (currencyManager != null) names.add("Currency");
        if (musicSyncManager != null) names.add("MusicSync");
        if (musicBlockManager != null) names.add("MusicBlocks");
        if (playerMusicBlockManager != null) names.add("PlayerMusicBlocks");
        if (commandForwarder != null) names.add("CommandForwarder");
        if (tetoSpeech != null) names.add("TetoSpeech");
        if (reconnectHandler != null) names.add("Reconnect");
        if (profileSync != null) names.add("ProfileSync");
        if (teleportManager != null) names.add("Spawn");
        if (teleportCommands != null) names.add("Essentials");
        if (particleManager != null) names.add("Particles");
        if (petManager != null) names.add("Pets");
        if (antiExploit != null) names.add("AntiExploit");
        return names;
    }

    public Path getDataDirectory() { return dataDirectory; }
    public GahvilaCoreConfig getConfig() { return config; }
    public MariaDbManager getMariaDbManager() { return mariaDbManager; }
    public PlayerDataRepository getPlayerDataRepository() { return playerDataRepository; }
    public CurrencyRepository getCurrencyRepository() { return currencyRepository; }
    public @Nullable GolikotAPI getGolikotAPI() { return currencyManager; }
    public MinestomActionBarManager getActionBarManager() { return actionBarManager; }
    public @Nullable MinestomCurrencyManager getCurrencyManager() { return currencyManager; }
    public @Nullable MinestomMusicSyncManager getMusicSyncManager() { return musicSyncManager; }
    public @Nullable MinestomMusicManager getMusicManager() { return musicManager; }
    public @Nullable MinestomMusicBlockManager getMusicBlockManager() { return musicBlockManager; }
    public @Nullable MinestomPlayerMusicBlockManager getPlayerMusicBlockManager() { return playerMusicBlockManager; }
    public @Nullable MinestomPlayerMusicBlockDialogMenu getPlayerMusicBlockDialogMenu() { return playerMusicBlockDialogMenu; }
    public @Nullable MinestomTetoSpeech getTetoSpeech() { return tetoSpeech; }
    public @Nullable MinestomCommandForwarder getCommandForwarder() { return commandForwarder; }
    public @Nullable MinestomReconnectHandler getReconnectHandler() { return reconnectHandler; }
    public @Nullable MinestomProfileSync getProfileSync() { return profileSync; }
    public @Nullable MinestomTeleportManager getTeleportManager() { return teleportManager; }
    public @Nullable MinestomSpawnHandler getSpawnHandler() { return spawnHandler; }
    public @Nullable MinestomTeleportCommands getTeleportCommands() { return teleportCommands; }
    public @Nullable MinestomParticleManager getParticleManager() { return particleManager; }
    public @Nullable MinestomParticleDialogMenu getParticleDialogMenu() { return particleDialogMenu; }
    public MinestomImpostorApi getImpostorApi() { return impostorApi; }
    public @Nullable MinestomPetManager getPetManager() { return petManager; }
    public @Nullable MinestomPetDialogMenu getPetDialogMenu() { return petDialogMenu; }
    public @Nullable MinestomPoseManager getPoseManager() { return poseManager; }
    public @Nullable MinestomAntiExploit getAntiExploit() { return antiExploit; }

    public void setParticleVanishPredicate(@Nullable Predicate<Player> vanishPredicate) {
        if (this.particleManager != null) {
            this.particleManager.setVanishPredicate(vanishPredicate);
        }
    }

    public void setPetVanishPredicate(@Nullable Predicate<Player> vanishPredicate) {
        if (this.petManager != null) {
            this.petManager.setVanishPredicate(vanishPredicate);
        }
    }

    /**
     * Opens the cosmetic particle dialog menu for {@code player}.
     */
    public void openParticleMenu(Player player) {
        if (this.particleDialogMenu != null) {
            this.particleDialogMenu.showMainDialog(player);
        }
    }

    /**
     * Opens the companion pet dialog menu for {@code player}.
     */
    public void openPetMenu(Player player) {
        if (this.petDialogMenu != null) {
            this.petDialogMenu.showMainDialog(player);
        }
    }

    /**
     * Creates a new {@link MinestomSongPlayer.Builder} preconfigured with {@link net.gahvila.gahvilacore.minestom.music.MinestomGlobalSoundEmitter}.
     */
    public MinestomSongPlayer.Builder createSongPlayer() {
        return MinestomSongPlayer.builder();
    }

    /**
     * Opens the global Velocity {@code /music} dialog menu for {@code player}.
     */
    public void openMusicMenu(Player player) {
        dispatchProxyCommand(player, "music");
    }

    /**
     * Forwards a command to the Velocity proxy in {@code player}'s context (e.g. {@code "profile"}, {@code "music"}).
     */
    public boolean dispatchProxyCommand(Player player, String command) {
        return commandForwarder != null && commandForwarder.dispatchProxyCommand(player, command);
    }

    public synchronized void shutdown() {
        try {
            MinecraftServer.getGlobalEventHandler().removeChild(commandNormalizeNode);
            MinecraftServer.getGlobalEventHandler().removeChild(eventNode);
        } catch (Throwable ignored) {
        }
        for (Command cmd : registeredCommands) {
            try {
                MinecraftServer.getCommandManager().unregister(cmd);
            } catch (Throwable ignored) {
            }
        }
        registeredCommands.clear();

        if (antiExploit != null) {
            antiExploit.shutdown();
        }
        if (teleportCommands != null) {
            teleportCommands.shutdown();
        }
        if (poseManager != null) {
            poseManager.shutdown();
        }
        if (petDialogMenu != null) {
            petDialogMenu.shutdown();
        }
        if (petManager != null) {
            petManager.shutdown();
        }
        if (particleDialogMenu != null) {
            particleDialogMenu.shutdown();
        }
        if (particleManager != null) {
            particleManager.shutdown();
        }
        if (playerMusicBlockManager != null) {
            playerMusicBlockManager.shutdown();
        }
        if (musicBlockManager != null) {
            musicBlockManager.shutdown();
        }
        if (tetoSpeech != null) {
            tetoSpeech.shutdown();
        }
        if (musicSyncManager != null) {
            musicSyncManager.shutdown();
        }
        actionBarManager.shutdown();
        if (commandForwarder != null) {
            commandForwarder.unregisterCommand();
        }
        if (reconnectHandler != null) {
            reconnectHandler.shutdown();
        }
        if (profileSync != null) {
            profileSync.shutdown();
        }
        if (currencyManager != null) {
            currencyManager.shutdown();
        }
        managedPermissionService.shutdown();
        worldResolver.clear();
        mariaDbManager.shutdown();
        if (instance == this) {
            instance = null;
        }
    }
}
