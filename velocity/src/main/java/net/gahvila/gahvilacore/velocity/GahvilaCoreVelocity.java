package net.gahvila.gahvilacore.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.currency.CurrencyRepository;
import net.gahvila.gahvilacore.currency.GolikotAPI;
import net.gahvila.gahvilacore.database.DatabaseConfig;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.punish.PunishmentRepository;
import net.gahvila.gahvilacore.velocity.actionbar.VelocityActionBarManager;
import net.gahvila.gahvilacore.velocity.afk.VelocityAfkCommand;
import net.gahvila.gahvilacore.velocity.afk.VelocityAfkManager;
import net.gahvila.gahvilacore.velocity.broadcast.VelocityBroadcastListener;
import net.gahvila.gahvilacore.velocity.chat.VelocityChatManager;
import net.gahvila.gahvilacore.velocity.command.VelocityAdminCommand;
import net.gahvila.gahvilacore.velocity.command.VelocityCommandForwarder;
import net.gahvila.gahvilacore.velocity.command.VelocityInfoCommands;
import net.gahvila.gahvilacore.velocity.command.VelocityPingCommand;
import net.gahvila.gahvilacore.velocity.command.VelocityPrivateMessageCommand;
import net.gahvila.gahvilacore.velocity.commandwhitelist.VelocityCommandWhitelistCommand;
import net.gahvila.gahvilacore.velocity.commandwhitelist.VelocityCommandWhitelistManager;
import net.gahvila.gahvilacore.velocity.currency.VelocityCurrencyManager;
import net.gahvila.gahvilacore.velocity.currency.VelocityGolikotCommand;
import net.gahvila.gahvilacore.velocity.currency.VelocityRankShopDialogMenu;
import net.gahvila.gahvilacore.velocity.currency.VelocityRankShopManager;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogClickListener;
import net.gahvila.gahvilacore.velocity.discord.VelocityDiscordManager;
import net.gahvila.gahvilacore.velocity.motd.VelocityMotdManager;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicCommand;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicDialogMenu;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicEvents;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicManager;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicStatsManager;
import net.gahvila.gahvilacore.velocity.placeholder.VelocityTabPlaceholders;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeCommand;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeManager;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixCommand;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixDialogMenu;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixManager;
import net.gahvila.gahvilacore.velocity.profile.VelocityLangCommand;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileCommand;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileDialogMenu;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileManager;
import net.gahvila.gahvilacore.velocity.punish.VelocityPunishmentCommands;
import net.gahvila.gahvilacore.velocity.punish.VelocityPunishmentManager;
import net.gahvila.gahvilacore.velocity.reconnect.VelocityReconnectManager;
import net.gahvila.gahvilacore.velocity.security.VelocityPluginMessageGuard;
import net.gahvila.gahvilacore.velocity.server.VelocitySlashServerManager;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.gahvila.gahvilacore.velocity.version.VelocityVersionBlocker;
import org.slf4j.Logger;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

@Plugin(
        id = "gahvilacore",
        name = "GahvilaCore",
        version = "3.0-SNAPSHOT",
        authors = {"Gahvila"},
        dependencies = {
                @Dependency(id = "packetevents", optional = false),
                @Dependency(id = "luckperms", optional = true),
                @Dependency(id = "tab", optional = true),
                @Dependency(id = "signedvelocity", optional = true)
        }
)
public class GahvilaCoreVelocity {

    private static GahvilaCoreVelocity instance;

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private PlayerPositionTracker positionTracker;
    private VelocityRegistryFixListener registryFixListener;
    private MariaDbManager mariaDbManager;
    private PlayerDataRepository playerDataRepository;
    private CurrencyRepository currencyRepository;
    private PunishmentRepository punishmentRepository;
    private VelocityPlayerDataService playerDataService;
    private VelocityPunishmentManager punishmentManager;
    private VelocityPunishmentCommands punishmentCommands;
    private VelocityCurrencyManager currencyManager;
    private VelocityRankShopManager rankShopManager;
    private VelocityRankShopDialogMenu rankShopDialogMenu;
    private VelocityGolikotCommand golikotCommand;
    private VelocityActionBarManager actionBarManager;
    private VelocityMusicManager musicManager;
    private VelocityMusicStatsManager musicStatsManager;
    private VelocityMusicDialogMenu dialogMenu;
    private VelocityMusicCommand musicCommand;

    // Proxy features
    private VelocityBroadcastListener broadcastListener;
    private VelocityPingCommand pingCommand;
    private VelocityInfoCommands infoCommands;
    private VelocityVersionBlocker versionBlocker;
    private VelocityAdminCommand adminCommand;
    private VelocityDiscordManager discordManager;
    private VelocityChatManager chatManager;
    private VelocityPrivateMessageCommand privateMessageCommand;
    private VelocityPrefixManager prefixManager;
    private VelocityPrefixDialogMenu prefixDialogMenu;
    private VelocityPrefixCommand prefixCommand;
    private VelocityPlaytimeManager playtimeManager;
    private VelocityPlaytimeCommand playtimeCommand;
    private VelocityAfkManager afkManager;
    private VelocityAfkCommand afkCommand;
    private VelocityProfileManager profileManager;
    private VelocityProfileDialogMenu profileDialogMenu;
    private VelocityProfileCommand profileCommand;
    private VelocityLangCommand langCommand;
    private VelocityDialogClickListener dialogClickListener;
    private VelocityTabPlaceholders tabPlaceholders;
    private VelocitySlashServerManager slashServerManager;
    private VelocityCommandForwarder commandForwarder;
    private VelocityCommandWhitelistManager commandWhitelistManager;
    private VelocityCommandWhitelistCommand commandWhitelistCommand;
    private VelocityMotdManager motdManager;
    private VelocityReconnectManager reconnectManager;

    @Inject
    public GahvilaCoreVelocity(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        instance = this;
        logger.info("Initializing GahvilaCore on Velocity...");

        // Fix missing sulfur_cube_hot damage type in PacketEvents registry for 26.3
        try {
            com.github.retrooper.packetevents.protocol.world.damagetype.DamageTypes.define(
                    "minecraft:sulfur_cube_hot", "sulfurCubeHot", 0.1f
            );
        } catch (Throwable t) {
            logger.debug("Failed to define minecraft:sulfur_cube_hot in DamageTypes: {}", t.getMessage());
        }

        // 1. Setup directories and default configuration
        setupFiles();

        // 1b. Register C2S internal plugin-message firewall before channel listeners
        this.server.getEventManager().register(this, new VelocityPluginMessageGuard(logger));

        // 2. Initialize and register packet position/yaw tracker and registry fix listener
        this.positionTracker = new PlayerPositionTracker();
        this.positionTracker.register();
        this.registryFixListener = new VelocityRegistryFixListener();
        this.registryFixListener.register();

        // 3. Initialize shared MariaDB pool, repository, and session data service
        Yaml proxyConfig = new Yaml("config.yml", dataDirectory.toString());
        DatabaseConfig dbConfig = DatabaseConfig.fromYaml(proxyConfig, 10);
        this.mariaDbManager = new MariaDbManager(dbConfig, logger, "GahvilaCore-Velocity");
        this.mariaDbManager.init();
        this.playerDataRepository = new PlayerDataRepository(mariaDbManager, logger);
        this.currencyRepository = new CurrencyRepository(mariaDbManager, logger);
        this.punishmentRepository = new PunishmentRepository(mariaDbManager, logger);
        this.playerDataService = new VelocityPlayerDataService(server, playerDataRepository, logger);
        this.server.getEventManager().register(this, playerDataService);

        this.punishmentManager = new VelocityPunishmentManager(server, logger, dataDirectory, punishmentRepository);
        this.punishmentManager.init();
        this.server.getEventManager().register(this, punishmentManager);
        this.punishmentCommands = new VelocityPunishmentCommands(this, server, punishmentManager);
        this.punishmentCommands.register();

        // 4. Initialize Prefix, Playtime (MariaDB), AFK, Currency (Ⓖolikot), and Profile managers
        this.prefixManager = new VelocityPrefixManager(this, server, playerDataService, logger);
        this.prefixManager.init();
        this.server.getEventManager().register(this, prefixManager);

        this.playtimeManager = new VelocityPlaytimeManager(this, server, logger, playerDataService);
        this.playtimeManager.init();
        this.server.getEventManager().register(this, playtimeManager);

        this.currencyManager = new VelocityCurrencyManager(
                this, server, logger, dataDirectory, currencyRepository, playerDataService, playtimeManager
        );
        this.currencyManager.init();
        this.server.getEventManager().register(this, currencyManager);

        this.rankShopManager = new VelocityRankShopManager(
                server, logger, dataDirectory, currencyManager, prefixManager
        );
        this.rankShopManager.init();
        this.rankShopDialogMenu = new VelocityRankShopDialogMenu(rankShopManager, currencyManager, positionTracker);

        this.afkManager = new VelocityAfkManager(this, server, dataDirectory, positionTracker, playtimeManager);
        this.afkManager.init();
        this.server.getEventManager().register(this, afkManager);

        this.profileManager = new VelocityProfileManager(this, server, playerDataService, logger);
        this.profileManager.setPunishmentManager(punishmentManager);
        this.profileManager.init();
        this.profileManager.registerChannel();
        this.server.getEventManager().register(this, profileManager);

        // 5. Initialize Velocity ActionBar compositor, music manager & dialogs
        this.actionBarManager = new VelocityActionBarManager(this, server);
        this.actionBarManager.init();
        this.server.getEventManager().register(this, actionBarManager);

        this.musicManager = new VelocityMusicManager(this, server, logger, dataDirectory, positionTracker, playerDataService);
        this.musicManager.setActionBarManager(actionBarManager);
        this.musicStatsManager = new VelocityMusicStatsManager(this, server, logger, musicManager, mariaDbManager);
        this.musicStatsManager.init();
        this.musicManager.setStatsManager(musicStatsManager);
        this.musicManager.registerChannel();
        this.dialogMenu = new VelocityMusicDialogMenu(musicManager);
        this.dialogMenu.startHubRefresher(this, server);

        // 5. Initialize Prefix & Profile dialog menus + PacketEvents custom click listener
        this.prefixDialogMenu = new VelocityPrefixDialogMenu(prefixManager);
        this.profileDialogMenu = new VelocityProfileDialogMenu(
                profileManager, prefixManager, playtimeManager, prefixDialogMenu, positionTracker, currencyManager, rankShopManager
        );
        this.dialogClickListener = new VelocityDialogClickListener(
                this, server, profileDialogMenu, prefixDialogMenu, rankShopDialogMenu
        );
        this.dialogClickListener.register();

        // 6. Register commands
        this.musicCommand = new VelocityMusicCommand(this, server, musicManager, dialogMenu);
        this.musicCommand.register();

        this.prefixCommand = new VelocityPrefixCommand(this, server, prefixManager, prefixDialogMenu);
        this.prefixCommand.register();

        this.profileCommand = new VelocityProfileCommand(this, server, profileManager, profileDialogMenu);
        this.profileCommand.register();

        this.langCommand = new VelocityLangCommand(this, server, profileManager, profileDialogMenu);
        this.langCommand.register();

        this.afkCommand = new VelocityAfkCommand(this, server, afkManager);
        this.afkCommand.register();

        this.playtimeCommand = new VelocityPlaytimeCommand(this, server, playtimeManager);
        this.playtimeCommand.register();

        this.golikotCommand = new VelocityGolikotCommand(server, currencyManager, rankShopDialogMenu, playerDataRepository);
        this.golikotCommand.register();

        this.infoCommands = new VelocityInfoCommands(this, server);
        this.infoCommands.register();

        this.pingCommand = new VelocityPingCommand(server);
        this.pingCommand.register();

        this.adminCommand = new VelocityAdminCommand(this, server);
        this.adminCommand.register();

        this.broadcastListener = new VelocityBroadcastListener(this, server);
        this.server.getEventManager().register(this, broadcastListener);

        this.versionBlocker = new VelocityVersionBlocker(server, logger, dataDirectory);
        this.server.getEventManager().register(this, versionBlocker);

        // 7. Initialize Discord bridge & Global Velocity Chat (SignedVelocity)
        this.discordManager = new VelocityDiscordManager(this, server, logger, dataDirectory);
        this.discordManager.init();

        this.chatManager = new VelocityChatManager(server, logger, dataDirectory, discordManager, prefixManager, profileManager);
        this.chatManager.setPunishmentManager(punishmentManager);
        this.chatManager.init();
        this.server.getEventManager().register(this, chatManager);

        this.privateMessageCommand = new VelocityPrivateMessageCommand(this, server, dataDirectory);
        this.privateMessageCommand.register();

        this.slashServerManager = new VelocitySlashServerManager(this, server, logger, dataDirectory);
        this.slashServerManager.register();

        this.commandForwarder = new VelocityCommandForwarder(this, server, logger, dataDirectory);
        this.commandForwarder.registerChannel();
        this.server.getEventManager().register(this, commandForwarder);

        this.commandWhitelistManager = new VelocityCommandWhitelistManager(server, dataDirectory, logger);
        this.server.getEventManager().register(this, commandWhitelistManager);
        this.commandWhitelistCommand = new VelocityCommandWhitelistCommand(this, server, commandWhitelistManager);
        this.commandWhitelistCommand.register();

        this.motdManager = new VelocityMotdManager(this, server, logger, dataDirectory);
        this.motdManager.init();
        this.server.getEventManager().register(this, motdManager);

        // 8. Reconnect holding manager
        this.server.getChannelRegistrar().register(VelocityReconnectManager.RECONNECT_CHANNEL);
        this.reconnectManager = new VelocityReconnectManager(
                this, server, logger, dataDirectory, positionTracker
        );
        this.reconnectManager.register();
        this.server.getEventManager().register(this, reconnectManager);

        // 9. Register proxy music listeners
        this.server.getEventManager().register(this, new VelocityMusicEvents(this, this.server, musicManager, positionTracker));

        // 10. Hook NEZNAMY TAB placeholders if TAB is loaded
        if (this.server.getPluginManager().isLoaded("tab")) {
            this.tabPlaceholders = new VelocityTabPlaceholders(
                    server, logger, prefixManager, afkManager, playtimeManager, currencyManager
            );
            this.tabPlaceholders.init();
            this.prefixManager.setOnPrefixChangeListener(this.tabPlaceholders::refreshPrefix);
            this.afkManager.setOnAfkChangeListener(this.tabPlaceholders::refreshAfk);
            this.currencyManager.setOnBalanceChangeListener(this.tabPlaceholders::refreshGolikot);
        }

        // 11. Load songs and initialize radio
        this.musicManager.loadSongs(time -> {
            logger.info("GahvilaCore loaded songs in {} ms.", time);
        });

        logger.info("GahvilaCore initialized on Velocity successfully!");
    }

    private void setupFiles() {
        try {
            Files.createDirectories(dataDirectory);
            Path songsDir = dataDirectory.resolve("songs");
            Files.createDirectories(songsDir);

            Path configFile = dataDirectory.resolve("config.yml");
            if (!Files.exists(configFile)) {
                try (InputStream in = getClass().getResourceAsStream("/velocity-config.yml")) {
                    if (in != null) {
                        Files.copy(in, configFile);
                        logger.info("Created default config.yml in {}", dataDirectory);
                    }
                }
            }

            Path readme = songsDir.resolve("README.txt");
            if (!Files.exists(readme)) {
                String readmeText = "Place Note Block Studio (.nbs) files in this directory.\n"
                        + "Subdirectories are supported.\n"
                        + "You can also configure 'download-server-url' in plugins/GahvilaCore/config.yml to download songs from an HTTP directory index.\n";
                Files.writeString(readme, readmeText);
            }
        } catch (Exception e) {
            logger.error("Failed to setup data directories: {}", e.getMessage(), e);
        }
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        logger.info("Shutting down GahvilaCore on Velocity...");
        if (dialogClickListener != null) {
            dialogClickListener.unregister();
        }
        if (afkManager != null) {
            afkManager.shutdown();
        }
        if (playtimeManager != null) {
            playtimeManager.shutdown();
        }
        if (currencyManager != null) {
            currencyManager.shutdown();
        }
        if (prefixManager != null) {
            prefixManager.shutdown();
        }
        if (profileManager != null) {
            profileManager.shutdown();
        }
        if (musicStatsManager != null) {
            musicStatsManager.shutdown();
        }
        if (musicManager != null) {
            musicManager.stopAll();
        }
        if (actionBarManager != null) {
            actionBarManager.shutdown();
        }
        if (positionTracker != null) {
            positionTracker.unregister();
        }
        if (registryFixListener != null) {
            registryFixListener.unregister();
        }
        if (discordManager != null) {
            discordManager.shutdown();
        }
        if (reconnectManager != null) {
            reconnectManager.shutdown();
        }
        if (musicCommand != null) {
            musicCommand.unregister();
        }
        if (dialogMenu != null) {
            dialogMenu.shutdown();
        }
        if (mariaDbManager != null) {
            mariaDbManager.shutdown();
        }
    }

    public static GahvilaCoreVelocity getInstance() {
        return instance;
    }

    public MariaDbManager getMariaDbManager() {
        return mariaDbManager;
    }

    public VelocityPlayerDataService getPlayerDataService() {
        return playerDataService;
    }

    public VelocityReconnectManager getReconnectManager() {
        return reconnectManager;
    }

    public VelocityPunishmentManager getPunishmentManager() {
        return punishmentManager;
    }

    public Path getDataDirectory() {
        return dataDirectory;
    }

    public ProxyServer getServer() {
        return server;
    }

    public Logger getLogger() {
        return logger;
    }

    public VelocityMusicManager getMusicManager() {
        return musicManager;
    }

    public VelocityActionBarManager getActionBarManager() {
        return actionBarManager;
    }

    public VelocityBroadcastListener getBroadcastListener() {
        return broadcastListener;
    }

    public VelocityVersionBlocker getVersionBlocker() {
        return versionBlocker;
    }

    public VelocityDiscordManager getDiscordManager() {
        return discordManager;
    }

    public VelocityChatManager getChatManager() {
        return chatManager;
    }

    public VelocityPrivateMessageCommand getPrivateMessageCommand() {
        return privateMessageCommand;
    }

    public VelocityPrefixManager getPrefixManager() {
        return prefixManager;
    }

    public VelocityPlaytimeManager getPlaytimeManager() {
        return playtimeManager;
    }

    public VelocityCurrencyManager getCurrencyManager() {
        return currencyManager;
    }

    public GolikotAPI getGolikotAPI() {
        return currencyManager;
    }

    public VelocityRankShopManager getRankShopManager() {
        return rankShopManager;
    }

    public VelocityRankShopDialogMenu getRankShopDialogMenu() {
        return rankShopDialogMenu;
    }

    public VelocityAfkManager getAfkManager() {
        return afkManager;
    }

    public VelocityProfileManager getProfileManager() {
        return profileManager;
    }

    public VelocityProfileDialogMenu getProfileDialogMenu() {
        return profileDialogMenu;
    }

    public VelocitySlashServerManager getSlashServerManager() {
        return slashServerManager;
    }

    public VelocityCommandForwarder getCommandForwarder() {
        return commandForwarder;
    }

    public VelocityCommandWhitelistManager getCommandWhitelistManager() {
        return commandWhitelistManager;
    }

    public VelocityMotdManager getMotdManager() {
        return motdManager;
    }
}
