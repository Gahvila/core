package net.gahvila.gahvilacore;

import net.gahvila.gahvilacore.AFK.AfkCommand;
import net.gahvila.gahvilacore.AFK.AfkEvents;
import net.gahvila.gahvilacore.AFK.AfkManager;
import net.gahvila.gahvilacore.command.PaperCommandForwarder;
import net.gahvila.gahvilacore.Core.CoreCommand;
import net.gahvila.gahvilacore.Essentials.Commands.*;
import net.gahvila.gahvilacore.Music.MusicBlocks.MusicBlockCommand;
import net.gahvila.gahvilacore.Music.MusicBlocks.MusicBlockManager;
import net.gahvila.gahvilacore.Music.MusicManager;
import net.gahvila.gahvilacore.Music.PlayerMusicBlocks.PlayerMusicBlockCommand;
import net.gahvila.gahvilacore.Music.PlayerMusicBlocks.PlayerMusicBlockDialogMenu;
import net.gahvila.gahvilacore.Music.PlayerMusicBlocks.PlayerMusicBlockManager;
import net.gahvila.gahvilacore.Placeholder.Placeholders;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeCommand;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeListener;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeManager;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleListener;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleManager;
import net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleMainDialog;
import net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleTypeDialog;
import net.gahvila.gahvilacore.Profiles.Particles.Frontend.ParticleCommand;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileCosmeticsDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileDataDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileMainDialog;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.ProfileSettingsDialog;
import net.gahvila.gahvilacore.Profiles.Profile.PaperProfileListener;
import net.gahvila.gahvilacore.Profiles.Profile.ProfileCommand;
import net.gahvila.gahvilacore.Profiles.Profile.ProfileSettingsManager;
import net.gahvila.gahvilacore.Profiles.Prefix.Backend.PrefixManager;
import net.gahvila.gahvilacore.Profiles.Prefix.Frontend.DialogMenu.PrefixColorDialog;
import net.gahvila.gahvilacore.Profiles.Prefix.Frontend.DialogMenu.PrefixMainDialog;
import net.gahvila.gahvilacore.Profiles.Prefix.Frontend.DialogMenu.PrefixTypeDialog;
import net.gahvila.gahvilacore.Profiles.Prefix.Frontend.PrefixCommand;
import net.gahvila.gahvilacore.Teleport.Spawn.SpawnCommand;
import net.gahvila.gahvilacore.Teleport.Spawn.SpawnTeleport;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;
import net.gahvila.gahvilacore.Teleport.TeleportManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Optional;

public final class GahvilaCore extends JavaPlugin {
    public static GahvilaCore instance;
    private PrefixManager prefixManager;
    private PrefixTypeDialog prefixTypeDialog;
    private PrefixMainDialog prefixMainDialog;
    private PrefixColorDialog prefixColorDialog;
    private ParticleManager particleManager;
    private ParticleMainDialog particleMainDialog;
    private ParticleTypeDialog particleTypeDialog;
    private PlaytimeManager playtimeManager;
    private AfkManager afkManager;
    private PluginManager pluginManager;
    private TeleportManager teleportManager;
    private MusicManager musicManager;
    private MusicBlockManager musicBlockManager;
    private PlayerMusicBlockManager playerMusicBlockManager;
    private PlayerMusicBlockDialogMenu playerMusicBlockDialogMenu;
    private ProfileSettingsManager profileSettingsManager;
    private ProfileMainDialog profileMainDialog;
    private ProfileSettingsDialog profileSettingsDialog;
    private ProfileCosmeticsDialog profileCosmeticsDialog;
    private ProfileDataDialog profileDataDialog;
    private PaperCommandForwarder commandForwarder;
    private net.gahvila.gahvilacore.Music.sync.MusicSyncManager musicSyncManager;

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
        prefixManager = new PrefixManager();
        prefixTypeDialog = new PrefixTypeDialog(prefixManager);
        prefixMainDialog = new PrefixMainDialog(prefixManager);
        prefixColorDialog = new PrefixColorDialog(prefixManager);
        afkManager = new AfkManager();
        playtimeManager = new PlaytimeManager(Optional.of(afkManager));
        teleportManager = new TeleportManager();

        //afk
        registerListeners(new AfkEvents(afkManager));
        afkManager.startAfkScheduler();

        musicManager = new MusicManager();
        musicBlockManager = new MusicBlockManager(this, musicManager);
        musicManager.setMusicBlockManager(musicBlockManager);

        playerMusicBlockManager = new PlayerMusicBlockManager(this, musicManager, musicBlockManager);
        playerMusicBlockDialogMenu = new PlayerMusicBlockDialogMenu(playerMusicBlockManager, musicManager);
        playerMusicBlockManager.setDialogMenu(playerMusicBlockDialogMenu);
        musicManager.setPlayerMusicBlockManager(playerMusicBlockManager);

        musicManager.loadSongs(executionTime -> {
            this.getLogger().info("Ladattu musiikit ja musiikkipalikat " + executionTime + " millisekuntissa.");
        });

        //playtime
        playtimeManager = new PlaytimeManager(Optional.of(afkManager));
        registerListeners(new PlaytimeListener(playtimeManager));
        playtimeManager.startScheduledSaveTask();

        //spawn
        Bukkit.getPluginManager().registerEvents(new SpawnTeleport(teleportManager), this);

        //placeholder
        if(Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            new Placeholders(this, prefixManager, afkManager, playtimeManager, particleManager).register();
        }

        //chat
        getServer().getMessenger().registerOutgoingPluginChannel(this, net.gahvila.gahvilacore.chat.PaperChatListener.CHAT_CHANNEL);
        registerListeners(new net.gahvila.gahvilacore.chat.PaperChatListener(this));

        //particles
        particleManager = new ParticleManager(this);
        particleMainDialog = new ParticleMainDialog(particleManager);
        particleTypeDialog = new ParticleTypeDialog(particleManager);

        //profile
        profileSettingsManager = new ProfileSettingsManager(this);
        profileMainDialog = new ProfileMainDialog(this, prefixManager);
        profileSettingsDialog = new ProfileSettingsDialog(profileSettingsManager);
        profileCosmeticsDialog = new ProfileCosmeticsDialog(prefixManager, prefixMainDialog);
        profileDataDialog = new ProfileDataDialog(this, profileSettingsManager, playtimeManager);

        profileMainDialog.setDialogs(profileSettingsDialog, profileCosmeticsDialog, profileDataDialog);
        profileSettingsDialog.setMainDialog(profileMainDialog);
        profileCosmeticsDialog.setMainDialog(profileMainDialog);
        profileCosmeticsDialog.setParticleMainDialog(particleMainDialog);
        profileDataDialog.setMainDialog(profileMainDialog);

        particleManager.startTask(this);
        registerListeners(new ParticleListener(this, particleManager));

        PaperProfileListener profileListener = new PaperProfileListener(this, profileSettingsManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ProfileSettingsManager.PROFILE_CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, ProfileSettingsManager.PROFILE_CHANNEL, profileListener);
        registerListeners(profileListener);

        // proxy command forwarder
        commandForwarder = new PaperCommandForwarder(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, PaperCommandForwarder.COMMAND_CHANNEL);
        commandForwarder.registerCommands();

        // music sync
        this.musicSyncManager = new net.gahvila.gahvilacore.Music.sync.MusicSyncManager(this);
        getServer().getMessenger().registerIncomingPluginChannel(this, net.gahvila.gahvilacore.Music.sync.MusicSyncManager.MUSIC_SYNC_CHANNEL, musicSyncManager);
        getServer().getMessenger().registerOutgoingPluginChannel(this, net.gahvila.gahvilacore.Music.sync.MusicSyncManager.MUSIC_SYNC_CHANNEL);
        registerListeners(musicSyncManager);

        // reconnect holding bypass listener
        net.gahvila.gahvilacore.reconnect.PaperReconnectListener reconnectListener = new net.gahvila.gahvilacore.reconnect.PaperReconnectListener();
        getServer().getMessenger().registerIncomingPluginChannel(this, net.gahvila.gahvilacore.network.ChannelConstants.RECONNECT_CHANNEL, reconnectListener);
        getServer().getMessenger().registerOutgoingPluginChannel(this, net.gahvila.gahvilacore.network.ChannelConstants.RECONNECT_CHANNEL);
        registerListeners(reconnectListener);

        for (org.bukkit.entity.Player onlinePlayer : Bukkit.getOnlinePlayers()) {
            musicSyncManager.queryPackStatus(onlinePlayer);
        }

        registerCommands();
    }

    @Override
    public void onDisable() {
        if (particleManager != null) {
            particleManager.stopTask();
        }
        if (musicBlockManager != null) {
            musicBlockManager.stopAll();
        }
        if (playerMusicBlockManager != null) {
            playerMusicBlockManager.shutdown();
        }
    }

    private void registerListeners(Listener...listeners){
        for(Listener listener : listeners){
            pluginManager.registerEvents(listener, this);
        }
    }

    private void registerCommands() {
        AfkCommand afkCommand = new AfkCommand(afkManager);
        afkCommand.registerCommands(this);

        CoreCommand coreCommand = new CoreCommand(teleportManager);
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

        PlaytimeCommand playtimeCommand = new PlaytimeCommand(playtimeManager);
        playtimeCommand.registerCommands(this);

        PrefixCommand prefixCommand = new PrefixCommand(prefixTypeDialog, prefixMainDialog, prefixColorDialog, prefixManager);
        prefixCommand.registerCommands(this);

        ParticleCommand particleCommand = new ParticleCommand(particleMainDialog, particleTypeDialog, particleManager);
        particleCommand.registerCommands(this);

        TeleportCommands teleportCommands = new TeleportCommands();
        teleportCommands.registerCommands(this);

        ProfileCommand profileCommand = new ProfileCommand(profileMainDialog, profileSettingsDialog, profileCosmeticsDialog, profileDataDialog);
        profileCommand.registerCommands(this);
    }

    public ParticleManager getParticleManager() {
        return particleManager;
    }

    public ProfileSettingsManager getProfileSettingsManager() {
        return profileSettingsManager;
    }

    public PlaytimeManager getPlaytimeManager() {
        return playtimeManager;
    }

    public PrefixManager getPrefixManager() {
        return prefixManager;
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

    public boolean dispatchProxyCommand(Player player, String command) {
        return commandForwarder != null && commandForwarder.dispatchProxyCommand(player, command);
    }

    public net.gahvila.gahvilacore.Music.sync.MusicSyncManager getMusicSyncManager() {
        return musicSyncManager;
    }

    public PlayerMusicBlockManager getPlayerMusicBlockManager() {
        return playerMusicBlockManager;
    }

    public void openMusicMenu(Player player) {
        if (profileSettingsManager != null && !profileSettingsManager.isGahvilaPackEnabled(player)) {
            player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikosta (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>"));
            return;
        }
        dispatchProxyCommand(player, "music");
    }
}
