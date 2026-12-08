package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.SongLibraryLoader;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.minestom.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Minestom song library manager backed by {@link SongCatalog}, loading local and remote HTTP
 * Note Block Studio (.nbs/.zip) songs asynchronously and notifying MusicBlock managers on completion.
 */
public class MinestomMusicManager {

    private final SongCatalog catalog = new SongCatalog();
    private final Path dataDirectory;
    private final String downloadUrl;
    private final String downloadUsername;
    private final String downloadPassword;
    private final Logger logger;

    private volatile @Nullable MinestomMusicBlockManager musicBlockManager;
    private volatile @Nullable MinestomPlayerMusicBlockManager playerMusicBlockManager;

    public MinestomMusicManager(
            Path dataDirectory,
            String downloadUrl,
            String downloadUsername,
            String downloadPassword,
            Logger logger
    ) {
        this.dataDirectory = dataDirectory;
        this.downloadUrl = downloadUrl != null ? downloadUrl : "";
        this.downloadUsername = downloadUsername != null ? downloadUsername : "";
        this.downloadPassword = downloadPassword != null ? downloadPassword : "";
        this.logger = logger;
    }

    public SongCatalog getCatalog() {
        return catalog;
    }

    public void setMusicBlockManager(@Nullable MinestomMusicBlockManager musicBlockManager) {
        this.musicBlockManager = musicBlockManager;
    }

    public void setPlayerMusicBlockManager(@Nullable MinestomPlayerMusicBlockManager playerMusicBlockManager) {
        this.playerMusicBlockManager = playerMusicBlockManager;
    }

    public boolean isLoaded() {
        return catalog.isLoaded();
    }

    public boolean isLoading() {
        return catalog.isLoading();
    }

    public void loadSongs(@Nullable Consumer<Long> onComplete) {
        if (!catalog.tryBeginLoad()) {
            return;
        }
        long startTime = System.currentTimeMillis();
        Path songsDir = dataDirectory.resolve("songs");

        CompletableFuture.runAsync(() -> {
            SongLibraryLoader.LoadResult result;
            try {
                result = catalog.loadBlocking(
                        songsDir,
                        downloadUrl,
                        downloadUsername,
                        downloadPassword,
                        false,
                        msg -> logger.info(msg),
                        msg -> logger.warn(msg)
                );
            } catch (Throwable t) {
                catalog.abortLoad();
                logger.warn("Failed loading song library: {}", t.getMessage());
                return;
            }

            Runnable finishTask = () -> {
                catalog.finishLoad(result);
                if (musicBlockManager != null) {
                    musicBlockManager.stopAll();
                    musicBlockManager.loadMusicBlocks();
                }
                if (playerMusicBlockManager != null) {
                    playerMusicBlockManager.onSongsReloaded();
                }
                long elapsed = System.currentTimeMillis() - startTime;
                if (onComplete != null) {
                    onComplete.accept(elapsed);
                }
            };

            if (MinecraftServer.isStarted()) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(finishTask);
            } else {
                finishTask.run();
            }
        });
    }

    public ArrayList<Song> getSongs() {
        return catalog.getSongs();
    }

    public @Nullable Song getSong(String name) {
        return catalog.getSong(name);
    }

    public @Nullable Song getUnlistedSong(String name) {
        return catalog.getUnlistedSong(name);
    }
}
