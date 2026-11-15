package net.gahvila.gahvilacore.Music.engine;

import net.gahvila.gahvilacore.Music.engine.decoder.NbsDecoder;
import net.gahvila.gahvilacore.Music.engine.model.Song;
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
            return NbsDecoder.decode(file);
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    public Song readSongInputStream(@NotNull InputStream inputStream) {
        try {
            return NbsDecoder.decode(inputStream);
        } catch (Exception e) {
            return null;
        }
    }
}
