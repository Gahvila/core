package net.gahvila.gahvilacore;

import net.gahvila.gahvilacore.config.ConfigManager;
import net.gahvila.gahvilacore.actionbar.PaperActionBarManager;
import net.gahvila.gahvilacore.chat.PaperChatSuppressor;
import net.gahvila.gahvilacore.command.PaperCommandForwarder;
import net.gahvila.gahvilacore.commandwhitelist.PaperCommandWhitelistCommand;
import net.gahvila.gahvilacore.commandwhitelist.PaperCommandWhitelistManager;
import net.gahvila.gahvilacore.core.CoreCommand;
import net.gahvila.gahvilacore.currency.CurrencyRepository;
import net.gahvila.gahvilacore.currency.GolikotAPI;
import net.gahvila.gahvilacore.currency.PaperCurrencyManager;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.essentials.commands.*;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockCommand;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockManager;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockCommand;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockDialogMenu;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockManager;
import net.gahvila.gahvilacore.music.sync.MusicSyncManager;
import net.gahvila.gahvilacore.music.teto.TetoSpeechAPI;
import net.gahvila.gahvilacore.music.teto.TetoSpeechManager;
import net.gahvila.gahvilacore.placeholder.Placeholders;
import net.gahvila.gahvilacore.profiles.particles.backend.ParticleListener;
import net.gahvila.gahvilacore.profiles.particles.backend.ParticleManager;
import net.gahvila.gahvilacore.profiles.particles.frontend.dialogmenu.ParticleMainDialog;
import net.gahvila.gahvilacore.profiles.particles.frontend.dialogmenu.ParticleTypeDialog;
import net.gahvila.gahvilacore.profiles.particles.frontend.ParticleCommand;
import net.gahvila.gahvilacore.profiles.profile.PaperProfileListener;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.gahvila.gahvilacore.pets.PaperPetCommand;
import net.gahvila.gahvilacore.pets.PaperPetListener;
import net.gahvila.gahvilacore.pets.PaperPetMainDialog;
import net.gahvila.gahvilacore.pets.PaperPetManager;
import net.gahvila.gahvilacore.pets.PaperPetTypeDialog;
import net.gahvila.gahvilacore.pose.PaperPoseCommands;
import net.gahvila.gahvilacore.pose.PaperPoseListener;
import net.gahvila.gahvilacore.pose.PaperPoseManager;
import net.gahvila.gahvilacore.reconnect.PaperReconnectListener;
import net.gahvila.gahvilacore.teleport.spawn.SpawnCommand;
import net.gahvila.gahvilacore.teleport.spawn.SpawnTeleport;
import net.gahvila.gahvilacore.teleport.TeleportManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

public final class GahvilaCore extends JavaPlugin {
    public static GahvilaCore instance;
    private MariaDbManager mariaDbManager;
    private PlayerDataRepository playerDataRepository;
    private CurrencyRepository currencyRepository;
    private PaperCurrencyManager currencyManager;
    private PaperActionBarManager actionBarManager;
    private ParticleManager particleManager;
    private ParticleMainDialog particleMainDialog;
    private ParticleTypeDialog particleTypeDialog;
    private PaperPetManager petManager;
    private PaperPetMainDialog petMainDialog;
    private PaperPetTypeDialog petTypeDialog;
    private PaperPoseManager poseManager;
    private PluginManager pluginManager;
    private TeleportManager teleportManager;
    private MusicManager musicManager;
    private MusicBlockManager musicBlockManager;
    private PlayerMusicBlockManager playerMusicBlockManager;
    private PlayerMusicBlockDialogMenu playerMusicBlockDialogMenu;
    private PaperCommandForwarder commandForwarder;
    private PaperCommandWhitelistManager commandWhitelistManager;
    private MusicSyncManager musicSyncManager;
    private TetoSpeechManager tetoSpeechManager;

    public GahvilaCore() {
        instance = this;
    }

    @Override
    public void onLoad() {
        instance = this;
    }

    @Override
    public void onEnable() {
        this.saveDefaultConfig();

        // Fix missing sulfur_cube_hot damage type in PacketEvents registry for 26.3
        try {
            com.github.retrooper.packetevents.protocol.world.damagetype.DamageTypes.define(
                    "minecraft:sulfur_cube_hot", "sulfurCubeHot", 0.1f
            );
        } catch (Throwable ignored) {
        }

        instance = this;
        pluginManager = Bukkit.getPluginManager();

        mariaDbManager = new MariaDbManager(ConfigManager.getDatabaseConfig(), getSLF4JLogger(), "GahvilaCore-Paper");
        mariaDbManager.init();
        playerDataRepository = new PlayerDataRepository(mariaDbManager, getSLF4JLogger());
        currencyRepository = new CurrencyRepository(mariaDbManager, getSLF4JLogger());
        currencyManager = new PaperCurrencyManager(this, currencyRepository);
        currencyManager.init();
        getServer().getMessenger().registerIncomingPluginChannel(this, ChannelConstants.CURRENCY_CHANNEL, currencyManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ChannelConstants.CURRENCY_CHANNEL);
        registerListeners(currencyManager);
        getServer().getServicesManager().register(
                GolikotAPI.class,
                currencyManager,
                this,
                ServicePriority.Normal
        );

        teleportManager = new TeleportManager();

        musicManager = new MusicManager();
        actionBarManager = new PaperActionBarManager(this);
        actionBarManager.start();
        getServer().getMessenger().registerIncomingPluginChannel(this, ChannelConstants.ACTIONBAR_CHANNEL, actionBarManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ChannelConstants.ACTIONBAR_CHANNEL);
        registerListeners(actionBarManager);

        musicBlockManager = new MusicBlockManager(this, musicManager);
        musicBlockManager.getPlatform().setActionBarManager(actionBarManager);
        musicManager.setMusicBlockManager(musicBlockManager);

        playerMusicBlockManager = new PlayerMusicBlockManager(this, musicManager, musicBlockManager);
        playerMusicBlockDialogMenu = new PlayerMusicBlockDialogMenu(playerMusicBlockManager, musicManager);
        playerMusicBlockManager.setDialogMenu(playerMusicBlockDialogMenu);
        musicManager.setPlayerMusicBlockManager(playerMusicBlockManager);

        musicManager.loadSongs(executionTime -> {
            this.getLogger().info("Ladattu musiikit ja musiikkipalikat " + executionTime + " millisekuntissa.");
        });

        // spawn
        Bukkit.getPluginManager().registerEvents(new SpawnTeleport(teleportManager), this);

        // particles
        particleManager = new ParticleManager(this, playerDataRepository, mariaDbManager);
        particleMainDialog = new ParticleMainDialog(particleManager);
        particleTypeDialog = new ParticleTypeDialog(particleManager);
        particleManager.startTask(this);
        registerListeners(new ParticleListener(this, particleManager));

        // pets
        petManager = new PaperPetManager(this, playerDataRepository, mariaDbManager);
        petMainDialog = new PaperPetMainDialog(petManager);
        petTypeDialog = new PaperPetTypeDialog(petManager);
        petManager.startTask(this);
        registerListeners(new PaperPetListener(petManager));

        // poses (packet-based /sit, /crawl, /lay)
        poseManager = new PaperPoseManager(this);
        poseManager.setActionBarManager(actionBarManager);
        poseManager.start();
        registerListeners(new PaperPoseListener(poseManager));

        // placeholder (registered after particleManager and currencyManager are initialized)
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new Placeholders(this, particleManager, currencyManager).register();
        }

        // profile TPA sync receiver (Velocity -> Paper) with MariaDB fallback
        PaperProfileListener profileListener = new PaperProfileListener(this, playerDataRepository, mariaDbManager);
        getServer().getMessenger().registerIncomingPluginChannel(this, ChannelConstants.PROFILE_CHANNEL, profileListener);
        registerListeners(profileListener);

        // proxy command forwarder
        commandForwarder = new PaperCommandForwarder(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, PaperCommandForwarder.COMMAND_CHANNEL);
        commandForwarder.registerCommands();

        // command whitelist & subcommand blacklist
        commandWhitelistManager = new PaperCommandWhitelistManager(this);
        commandWhitelistManager.init();
        registerListeners(commandWhitelistManager);
        new PaperCommandWhitelistCommand(this, commandWhitelistManager).registerCommands();

        // music sync
        this.musicSyncManager = new MusicSyncManager(this);
        getServer().getMessenger().registerIncomingPluginChannel(this, MusicSyncManager.MUSIC_SYNC_CHANNEL, musicSyncManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, MusicSyncManager.MUSIC_SYNC_CHANNEL);
        registerListeners(musicSyncManager);

        // reconnect holding bypass listener
        PaperReconnectListener reconnectListener = new PaperReconnectListener();
        getServer().getMessenger().registerIncomingPluginChannel(this, ChannelConstants.RECONNECT_CHANNEL, reconnectListener);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ChannelConstants.RECONNECT_CHANNEL);
        registerListeners(reconnectListener);

        // suppress leaked vanilla backend chat (Velocity owns global chat)
        registerListeners(new PaperChatSuppressor());

        for (Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            musicSyncManager.queryPackStatus(onlinePlayer);
            particleManager.loadPlayer(onlinePlayer);
            petManager.loadPlayer(onlinePlayer);
            profileListener.preloadAsync(onlinePlayer);
        }

        tetoSpeechManager = new TetoSpeechManager(this);
        getServer().getServicesManager().register(
                TetoSpeechAPI.class,
                tetoSpeechManager,
                this,
                ServicePriority.Normal
        );

        registerCommands();
    }

    @Override
    public void onDisable() {
        if (particleManager != null) {
            particleManager.stopTask();
        }
        if (petManager != null) {
            petManager.stopTask();
        }
        if (poseManager != null) {
            poseManager.stop();
        }
        if (actionBarManager != null) {
            actionBarManager.stop();
        }
        if (musicBlockManager != null) {
            musicBlockManager.shutdown();
        }
        if (playerMusicBlockManager != null) {
            playerMusicBlockManager.shutdown();
        }
        if (tetoSpeechManager != null) {
            try {
                getServer().getServicesManager().unregister(
                        TetoSpeechAPI.class,
                        tetoSpeechManager
                );
            } catch (Throwable ignored) {
            }
            tetoSpeechManager.shutdown();
        }
        if (commandWhitelistManager != null) {
            commandWhitelistManager.shutdown();
        }
        if (currencyManager != null) {
            try {
                getServer().getServicesManager().unregister(GolikotAPI.class, currencyManager);
            } catch (Throwable ignored) {
            }
            currencyManager.shutdown();
        }
        if (mariaDbManager != null) {
            mariaDbManager.shutdown();
        }
    }

    private void registerListeners(Listener... listeners) {
        for (Listener listener : listeners) {
            pluginManager.registerEvents(listener, this);
        }
    }

    private void registerCommands() {
        CoreCommand coreCommand = new CoreCommand(teleportManager, tetoSpeechManager);
        coreCommand.registerCommands(this);

        FlyCommand flyCommand = new FlyCommand();
        flyCommand.registerCommands(this);

        GamemodeCommand gamemodeCommand = new GamemodeCommand();
        gamemodeCommand.registerCommands(this);

        InfoCommands infoCommands = new InfoCommands();
        infoCommands.registerCommands(this);

        SpeedCommand speedCommand = new SpeedCommand();
        speedCommand.registerCommands(this);

        MusicBlockCommand musicBlockCommand = new MusicBlockCommand(musicManager, musicBlockManager);
        musicBlockCommand.registerCommands(this);

        PlayerMusicBlockCommand playerMusicBlockCommand = new PlayerMusicBlockCommand(
                musicManager, playerMusicBlockManager, playerMusicBlockDialogMenu);
        playerMusicBlockCommand.registerCommands(this);

        SpawnCommand spawnCommand = new SpawnCommand(teleportManager);
        spawnCommand.registerCommands(this);

        ParticleCommand particleCommand = new ParticleCommand(particleMainDialog, particleTypeDialog, particleManager);
        particleCommand.registerCommands(this);

        PaperPetCommand petCommand = new PaperPetCommand(petMainDialog, petTypeDialog, petManager);
        petCommand.registerCommands(this);

        TeleportCommands teleportCommands = new TeleportCommands();
        teleportCommands.registerCommands(this);

        PaperPoseCommands poseCommands = new PaperPoseCommands(poseManager);
        poseCommands.registerCommands(this);
    }

    public ParticleManager getParticleManager() {
        return particleManager;
    }

    public void openParticleMenu(Player player) {
        if (particleMainDialog != null && player != null && player.isOnline()) {
            particleMainDialog.show(player);
        }
    }

    public PaperPetManager getPetManager() {
        return petManager;
    }

    public void openPetMenu(Player player) {
        if (petMainDialog != null && player != null && player.isOnline()) {
            petMainDialog.show(player);
        }
    }

    public static GahvilaCore getInstance() {
        if (instance == null) {
            try {
                instance = JavaPlugin.getPlugin(GahvilaCore.class);
            } catch (Throwable ignored) {
            }
        }
        return instance;
    }

    public PaperCommandForwarder getCommandForwarder() {
        return commandForwarder;
    }

    public PaperCommandWhitelistManager getCommandWhitelistManager() {
        return commandWhitelistManager;
    }

    public boolean dispatchProxyCommand(Player player, String command) {
        return commandForwarder != null && commandForwarder.dispatchProxyCommand(player, command);
    }

    public MusicSyncManager getMusicSyncManager() {
        return musicSyncManager;
    }

    public PlayerMusicBlockManager getPlayerMusicBlockManager() {
        return playerMusicBlockManager;
    }

    public TetoSpeechAPI getTetoSpeechAPI() {
        return tetoSpeechManager;
    }

    public TetoSpeechManager getTetoSpeechManager() {
        return tetoSpeechManager;
    }

    public GolikotAPI getGolikotAPI() {
        return currencyManager;
    }

    public PaperCurrencyManager getCurrencyManager() {
        return currencyManager;
    }

    public PaperActionBarManager getActionBarManager() {
        return actionBarManager;
    }

    public void openMusicMenu(Player player) {
        dispatchProxyCommand(player, "music");
    }
}
