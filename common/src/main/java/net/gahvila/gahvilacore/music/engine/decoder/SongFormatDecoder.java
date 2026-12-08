package net.gahvila.gahvilacore.music.engine.decoder;

import net.gahvila.gahvilacore.music.engine.model.Song;
import org.jetbrains.annotations.NotNull;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Unified auto-detecting song decoder supporting:
 * <ul>
 *     <li>GMUS v1 binary ({@code .gmus}, raw or gzip-compressed)</li>
 *     <li>GMUS v1 JSON ({@code .gmus.json})</li>
 *     <li>Open Note Block Studio ({@code .nbs}, Classic v0 through v6)</li>
 *     <li>ZIP archives ({@code .zip}) containing either {@code .gmus}/{@code .gmus.json} or {@code .nbs}</li>
 * </ul>
 */
public final class SongFormatDecoder {

    private SongFormatDecoder() {}

    @NotNull
    public static Song decode(@NotNull File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        Song song = decode(bytes);
        song.getMetadata().setSourceFile(file);
        return song;
    }

    @NotNull
    public static Song decode(@NotNull InputStream inputStream) {
        try {
            return decode(inputStream.readAllBytes());
        } catch (IOException e) {
            throw new NbsDecodeException("Failed to read song input stream", e);
        }
    }

    @NotNull
    public static Song decode(@NotNull byte[] bytes) {
        if (bytes.length < 2) {
            throw new NbsDecodeException("Song data stream is too short", 0);
        }

        // 1. Direct GMUS binary, gzip-compressed GMUS, or GMUS JSON
        if (GmusDecoder.isGmusMagic(bytes)
                || GmusDecoder.isGzipMagic(bytes)
                || GmusDecoder.isJsonObjectStart(bytes)) {
            return GmusDecoder.decode(bytes);
        }

        // 2. ZIP container: prefer .gmus / .gmus.json if present, otherwise fall back to NbsDecoder
        if (bytes.length >= 4
                && bytes[0] == 0x50 && bytes[1] == 0x4B && bytes[2] == 0x03 && bytes[3] == 0x04) {
            byte[] gmusInZip = tryExtractGmusFromZip(bytes);
            if (gmusInZip != null) {
                return GmusDecoder.decode(gmusInZip);
            }
            return NbsDecoder.decode(bytes);
        }

        // 3. Classic / OpenNBS binary (.nbs)
        return NbsDecoder.decode(bytes);
    }

    private static byte[] tryExtractGmusFromZip(byte[] zipBytes) {
        byte[] gmusBinary = null;
        byte[] gmusJson = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (name.endsWith(".gmus") && (gmusBinary == null || name.endsWith("song.gmus"))) {
                    gmusBinary = zis.readAllBytes();
                } else if (name.endsWith(".gmus.json") && (gmusJson == null || name.endsWith("song.gmus.json"))) {
                    gmusJson = zis.readAllBytes();
                }
            }
        } catch (IOException ignored) {
            return null;
        }
        return gmusBinary != null ? gmusBinary : gmusJson;
    }
}
