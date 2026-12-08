package net.gahvila.gahvilacore.music.engine;

import net.gahvila.gahvilacore.music.engine.decoder.SongFormatDecoder;
import net.gahvila.gahvilacore.music.engine.model.Song;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.InputStream;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Native, zero-dependency NBS API replacement.
 */
public final class NBSAPI {

    public static final NBSAPI INSTANCE = new NBSAPI();

    private final ScheduledExecutorService threadPool =
            Executors.newScheduledThreadPool(1, Thread.ofVirtual().factory());

    private NBSAPI() {}

    public ScheduledExecutorService getThreadPool() {
        return threadPool;
    }

    @Nullable
    public Song readSongFile(@NotNull File file) {
        try {
            return SongFormatDecoder.decode(file);
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    public Song readSongInputStream(@NotNull InputStream inputStream) {
        try {
            return SongFormatDecoder.decode(inputStream);
        } catch (Exception e) {
            return null;
        }
    }
}
