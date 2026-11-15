package net.gahvila.gahvilacore.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.velocity.broadcast.VelocityBroadcastListener;
import net.gahvila.gahvilacore.velocity.chat.VelocityChatManager;
import net.gahvila.gahvilacore.velocity.command.VelocityAdminCommand;
import net.gahvila.gahvilacore.velocity.command.VelocityCommandForwarder;
import net.gahvila.gahvilacore.velocity.command.VelocityPingCommand;
import net.gahvila.gahvilacore.velocity.command.VelocityPrivateMessageCommand;
import net.gahvila.gahvilacore.velocity.discord.VelocityDiscordManager;
import net.gahvila.gahvilacore.velocity.motd.VelocityMotdManager;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicCommand;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicDialogMenu;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicEvents;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicManager;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileManager;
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
                @Dependency(id = "libertybans", optional = true)
        }
)
public class GahvilaCoreVelocity {

    private static GahvilaCoreVelocity instance;

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private PlayerPositionTracker positionTracker;
    private VelocityRegistryFixListener registryFixListener;
    private VelocityMusicManager musicManager;
    private VelocityMusicDialogMenu dialogMenu;
    private VelocityMusicCommand musicCommand;

    // Proxy features
    private VelocityBroadcastListener broadcastListener;
    private VelocityPingCommand pingCommand;
    private VelocityVersionBlocker versionBlocker;
    private VelocityAdminCommand adminCommand;
    private VelocityDiscordManager discordManager;
    private VelocityChatManager chatManager;
    private VelocityPrivateMessageCommand privateMessageCommand;
    private VelocityProfileManager profileManager;
    private VelocitySlashServerManager slashServerManager;
    private VelocityCommandForwarder commandForwarder;
    private VelocityMotdManager motdManager;
    private net.gahvila.gahvilacore.velocity.reconnect.VelocityReconnectManager reconnectManager;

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

        // 2. Initialize and register packet position/yaw tracker and registry fix listener
        this.positionTracker = new PlayerPositionTracker();
        this.positionTracker.register();
        this.registryFixListener = new VelocityRegistryFixListener();
        this.registryFixListener.register();

        // 3. Initialize Profile manager
        this.profileManager = new VelocityProfileManager(this, server, logger);
        this.profileManager.registerChannel();
        this.server.getEventManager().register(this, profileManager);

        // 4. Initialize Velocity music manager & dialogs
        this.musicManager = new VelocityMusicManager(this, server, logger, dataDirectory, positionTracker);
        this.musicManager.registerChannel();
        this.dialogMenu = new VelocityMusicDialogMenu(musicManager);

        // 5. Register commands
        this.musicCommand = new VelocityMusicCommand(this, server, musicManager, dialogMenu);
        this.musicCommand.register();

        // 6. Initialize & register proxy features (Ping, Broadcasts, Version Blocker)
        this.pingCommand = new VelocityPingCommand(server);
        this.pingCommand.register();

        this.adminCommand = new VelocityAdminCommand(this, server);
        this.adminCommand.register();

        this.broadcastListener = new VelocityBroadcastListener(this, server);
        this.server.getEventManager().register(this, broadcastListener);

        this.versionBlocker = new VelocityVersionBlocker(server, logger, dataDirectory);
        this.server.getEventManager().register(this, versionBlocker);

        // 7. Initialize Discord bridge & Cross-server Chat
        this.discordManager = new VelocityDiscordManager(this, server, logger, dataDirectory);
        this.discordManager.init();

        this.chatManager = new VelocityChatManager(server, logger, discordManager);
        this.chatManager.registerChannel();
        this.server.getEventManager().register(this, chatManager);

        this.privateMessageCommand = new VelocityPrivateMessageCommand(this, server, dataDirectory);
        this.privateMessageCommand.register();

        this.slashServerManager = new net.gahvila.gahvilacore.velocity.server.VelocitySlashServerManager(this, server, logger, dataDirectory);
        this.slashServerManager.register();

        this.commandForwarder = new VelocityCommandForwarder(this, server, logger, dataDirectory);
        this.commandForwarder.registerChannel();
        this.server.getEventManager().register(this, commandForwarder);

        this.motdManager = new VelocityMotdManager(this, server, logger, dataDirectory);
        this.motdManager.init();
        this.server.getEventManager().register(this, motdManager);

        // 8. Reconnect holding manager
        this.server.getChannelRegistrar().register(net.gahvila.gahvilacore.velocity.reconnect.VelocityReconnectManager.RECONNECT_CHANNEL);
        this.reconnectManager = new net.gahvila.gahvilacore.velocity.reconnect.VelocityReconnectManager(
                this, server, logger, dataDirectory, positionTracker
        );
        this.reconnectManager.register();
        this.server.getEventManager().register(this, reconnectManager);

        // 7. Register proxy music listeners
        this.server.getEventManager().register(this, new VelocityMusicEvents(this, this.server, musicManager, positionTracker));

        // 7. Load songs and initialize radio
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
        if (musicManager != null) {
            musicManager.stopAll();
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
    }

    public static GahvilaCoreVelocity getInstance() {
        return instance;
    }

    public net.gahvila.gahvilacore.velocity.reconnect.VelocityReconnectManager getReconnectManager() {
        return reconnectManager;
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

    public VelocityProfileManager getProfileManager() {
        return profileManager;
    }

    public net.gahvila.gahvilacore.velocity.server.VelocitySlashServerManager getSlashServerManager() {
        return slashServerManager;
    }

    public VelocityCommandForwarder getCommandForwarder() {
        return commandForwarder;
    }

    public VelocityMotdManager getMotdManager() {
        return motdManager;
    }
}
