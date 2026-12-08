package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.music.musicblocks.MusicBlockManager;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockManager;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.bukkit.Bukkit;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.function.Consumer;

import static net.gahvila.gahvilacore.config.ConfigManager.getDownloadPassword;
import static net.gahvila.gahvilacore.config.ConfigManager.getDownloadUrl;
import static net.gahvila.gahvilacore.config.ConfigManager.getDownloadUsername;
import static net.gahvila.gahvilacore.GahvilaCore.instance;

public class MusicManager {
    private final SongCatalog catalog = new SongCatalog();
    private MusicBlockManager musicBlockManager;
    private PlayerMusicBlockManager playerMusicBlockManager;

    public static ArrayList<Song> songs = new ArrayList<>();
    public static HashMap<String, Song> namedSong = new HashMap<>();

    public static volatile Boolean isLoading = false;
    public static volatile Boolean isLoaded = false;

    public MusicManager() {
    }

    public SongCatalog getCatalog() {
        return catalog;
    }

    public void setMusicBlockManager(MusicBlockManager musicBlockManager) {
        this.musicBlockManager = musicBlockManager;
    }

    public MusicBlockManager getMusicBlockManager() {
        return musicBlockManager;
    }

    public void setPlayerMusicBlockManager(PlayerMusicBlockManager playerMusicBlockManager) {
        this.playerMusicBlockManager = playerMusicBlockManager;
    }

    public PlayerMusicBlockManager getPlayerMusicBlockManager() {
        return playerMusicBlockManager;
    }

    public Boolean getLoadState() {
        return catalog.isLoaded();
    }

    public void loadSongs(Consumer<Long> onComplete) {
        if (!catalog.tryBeginLoad()) return;
        isLoading = true;
        isLoaded = false;
        long startTime = System.currentTimeMillis();

        String username = getDownloadUsername();
        String password = getDownloadPassword();
        String url = getDownloadUrl();

        Bukkit.getScheduler().runTaskAsynchronously(instance, () -> {
            Path songsDir = instance.getDataFolder().toPath().resolve("songs");
            SongLibraryLoader.LoadResult result = catalog.loadBlocking(
                    songsDir,
                    url,
                    username,
                    password,
                    false,
                    null,
                    msg -> instance.getLogger().warning(msg)
            );

            Bukkit.getScheduler().runTask(instance, () -> {
                catalog.finishLoad(result);
                songs.clear();
                songs.addAll(catalog.getAllRawSongs());
                namedSong.clear();
                namedSong.putAll(catalog.getNamedSongsMap());

                if (musicBlockManager != null) {
                    musicBlockManager.stopAll();
                    musicBlockManager.loadMusicBlocks();
                }

                isLoaded = true;
                isLoading = false;

                if (playerMusicBlockManager != null) {
                    playerMusicBlockManager.onSongsReloaded();
                }
                long executionTime = System.currentTimeMillis() - startTime;
                if (onComplete != null) {
                    onComplete.accept(executionTime);
                }
            });
        });
    }

    public ArrayList<Song> getSongs() {
        return catalog.getSongs();
    }

    public Song getSong(String name) {
        return catalog.getSong(name);
    }

    public Song getUnlistedSong(String name) {
        return catalog.getUnlistedSong(name);
    }
}
