package net.gahvila.gahvilacore.velocity.motd;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyPingEvent;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.ServerPing;
import com.velocitypowered.api.util.Favicon;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

/**
 * High-performance Velocity MOTD & Favicon handler with custom PNG compression
 * (transparent pixel zeroing, adaptive scanline filtering, indexed 8-bit palette
 * encoding, Deflate level 9, stripped metadata chunks) and lock-free ServerPing caching.
 */
public class VelocityMotdManager {

    private static final byte[] PNG_SIGNATURE = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    public record MotdTemplate(String rawCombined, Component staticComponent, boolean hasDynamicPlaceholders) {}

    private record PingCacheKey(int protocolVersion, String versionName, int onlinePlayers, int maxPlayers, int templateIndex) {}

    private record CachedPingSnapshot(int protocol, int online, int max, ServerPing ping) {}

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private volatile boolean enabled = true;
    private volatile int configuredMaxPlayers = -1;
    private volatile String iconFileName = "server-icon.png";
    private volatile boolean quantizePalette = true;

    private volatile List<MotdTemplate> templates = List.of();
    private volatile Favicon optimizedFavicon;

    // Lock-free single-template snapshot + multi-template/protocol cache
    private volatile CachedPingSnapshot fastSnapshot;
    private final Map<PingCacheKey, ServerPing> pingCache = new ConcurrentHashMap<>();

    public VelocityMotdManager(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger, Path dataDirectory) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
    }

    public void init() {
        reload();
    }

    public synchronized void reload() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());

            if (!config.contains("motd.enabled")) {
                config.set("motd.enabled", true);
                config.set("motd.icon", "server-icon.png");
                config.set("motd.quantize-palette", true);
                config.set("motd.max-players", -1);
                Map<String, String> defaultEntry = new LinkedHashMap<>();
                defaultEntry.put("line1", "A Minecraft Server");
                defaultEntry.put("line2", "");
                config.set("motd.entries", List.of(defaultEntry));
            }

            this.enabled = !config.contains("motd.enabled") || config.getBoolean("motd.enabled");
            this.configuredMaxPlayers = config.contains("motd.max-players") ? config.getInt("motd.max-players") : -1;
            this.iconFileName = config.getOrDefault("motd.icon", "server-icon.png");
            this.quantizePalette = !config.contains("motd.quantize-palette") || config.getBoolean("motd.quantize-palette");

            loadTemplates(config);
            loadAndCompressFavicon();

            fastSnapshot = null;
            pingCache.clear();
        } catch (Exception e) {
            logger.error("Failed to load VelocityMotdManager: {}", e.getMessage(), e);
        }
    }

    private void loadTemplates(Yaml config) {
        List<MotdTemplate> loaded = new ArrayList<>();
        Object rawEntries = config.get("motd.entries");

        if (rawEntries instanceof List<?> list && !list.isEmpty()) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    String line1 = map.containsKey("line1") ? String.valueOf(map.get("line1")) : "";
                    String line2 = map.containsKey("line2") ? String.valueOf(map.get("line2")) : "";
                    String combined = line2.isEmpty() ? line1 : line1 + "\n" + line2;
                    loaded.add(buildTemplate(combined));
                } else if (item instanceof String str && !str.isBlank()) {
                    loaded.add(buildTemplate(str));
                }
            }
        }

        if (loaded.isEmpty()) {
            String defaultLine1 = config.getOrDefault("motd.line1", "A Minecraft Server");
            String defaultLine2 = config.getOrDefault("motd.line2", "");
            String combined = defaultLine2.isEmpty() ? defaultLine1 : defaultLine1 + "\n" + defaultLine2;
            loaded.add(buildTemplate(combined));
        }

        this.templates = List.copyOf(loaded);
    }

    private MotdTemplate buildTemplate(String rawCombined) {
        boolean dynamic = rawCombined.contains("<online>") || rawCombined.contains("<max>");
        Component staticComp = dynamic ? null : toMM(rawCombined).compact();
        return new MotdTemplate(rawCombined, staticComp, dynamic);
    }

    private void loadAndCompressFavicon() {
        try {
            Path iconPath = resolveIconPath();
            if (iconPath == null || !Files.exists(iconPath)) {
                this.optimizedFavicon = null;
                return;
            }

            BufferedImage rawImage = ImageIO.read(iconPath.toFile());
            if (rawImage == null) {
                this.optimizedFavicon = null;
                return;
            }

            BufferedImage scaled64 = ensure64x64(rawImage);

            ByteArrayOutputStream vanillaBaos = new ByteArrayOutputStream(8192);
            ImageIO.write(scaled64, "PNG", vanillaBaos);
            byte[] baselineBytes = vanillaBaos.toByteArray();

            byte[] compressedBytes = compressPngOptimal(scaled64, baselineBytes, quantizePalette);
            String base64Uri = "data:image/png;base64," + Base64.getEncoder().encodeToString(compressedBytes);
            this.optimizedFavicon = new Favicon(base64Uri);

            logger.info("Cached compressed MOTD icon ({} -> {} bytes)", baselineBytes.length, compressedBytes.length);
        } catch (Exception e) {
            logger.warn("Failed to load/compress MOTD server icon: {}", e.getMessage());
        }
    }

    private Path resolveIconPath() {
        if (iconFileName != null && !iconFileName.isBlank()) {
            Path pluginIcon = dataDirectory.resolve(iconFileName);
            if (Files.exists(pluginIcon)) {
                return pluginIcon;
            }
            Path rootIcon = Path.of(iconFileName);
            if (Files.exists(rootIcon)) {
                return rootIcon;
            }
        }
        Path defaultRoot = Path.of("server-icon.png");
        if (Files.exists(defaultRoot)) {
            return defaultRoot;
        }
        Path defaultPlugin = dataDirectory.resolve("server-icon.png");
        if (Files.exists(defaultPlugin)) {
            return defaultPlugin;
        }
        return null;
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onProxyPing(ProxyPingEvent event) {
        if (!enabled) {
            return;
        }

        ServerPing original = event.getPing();
        ServerPing.Version version = original.getVersion();
        int protocol = version != null ? version.getProtocol() : 0;
        int online = server.getPlayerCount();
        int max = configuredMaxPlayers > 0
                ? configuredMaxPlayers
                : original.getPlayers().map(ServerPing.Players::getMax).orElse(100);

        List<MotdTemplate> currentTemplates = this.templates;
        if (currentTemplates.size() == 1) {
            CachedPingSnapshot snap = this.fastSnapshot;
            if (snap != null && snap.protocol == protocol && snap.online == online && snap.max == max) {
                event.setPing(snap.ping);
                return;
            }
        }

        int templateIdx = currentTemplates.size() > 1
                ? ThreadLocalRandom.current().nextInt(currentTemplates.size())
                : 0;

        PingCacheKey key = new PingCacheKey(
                protocol,
                version != null ? version.getName() : "Velocity",
                online,
                max,
                templateIdx
        );

        ServerPing cached = pingCache.get(key);
        if (cached == null) {
            if (pingCache.size() > 512) {
                pingCache.clear();
            }
            cached = buildServerPing(key, currentTemplates.get(templateIdx));
            pingCache.put(key, cached);
        }

        if (currentTemplates.size() == 1) {
            this.fastSnapshot = new CachedPingSnapshot(protocol, online, max, cached);
        }

        event.setPing(cached);
    }

    private ServerPing buildServerPing(PingCacheKey key, MotdTemplate template) {
        Component description;
        if (template.hasDynamicPlaceholders()) {
            String rendered = template.rawCombined()
                    .replace("<online>", String.valueOf(key.onlinePlayers()))
                    .replace("<max>", String.valueOf(key.maxPlayers()));
            description = toMM(rendered).compact();
        } else {
            description = template.staticComponent();
        }

        ServerPing.Builder builder = ServerPing.builder()
                .version(new ServerPing.Version(key.protocolVersion(), key.versionName()))
                .onlinePlayers(key.onlinePlayers())
                .maximumPlayers(key.maxPlayers())
                .description(description);

        Favicon fav = this.optimizedFavicon;
        if (fav != null) {
            builder.favicon(fav);
        }

        return builder.build();
    }

    // =========================================================================
    // Custom PNG Compression & Optimization Engine
    // =========================================================================

    private static BufferedImage ensure64x64(BufferedImage src) {
        if (src.getWidth() == 64 && src.getHeight() == 64 && src.getType() == BufferedImage.TYPE_INT_ARGB) {
            return src;
        }
        BufferedImage dst = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = dst.createGraphics();
        try {
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.drawImage(src, 0, 0, 64, 64, null);
        } finally {
            g2d.dispose();
        }
        return dst;
    }

    private static byte[] compressPngOptimal(BufferedImage img64, byte[] baselineImageIoBytes, boolean allowPaletteQuantization) {
        int[] argb = img64.getRGB(0, 0, 64, 64, null, 0, 64);

        // Zero RGB channels on fully transparent pixels to eliminate hidden noise
        for (int i = 0; i < argb.length; i++) {
            if (((argb[i] >>> 24) & 0xFF) == 0) {
                argb[i] = 0;
            }
        }

        byte[] bestBytes = baselineImageIoBytes;

        // 1. Try minimal Truecolor RGBA PNG with adaptive scanline filtering + Deflate Level 9
        try {
            byte[] filteredRgba = encodeMinimalTruecolorPng(argb, 64, 64);
            if (filteredRgba.length < bestBytes.length) {
                bestBytes = filteredRgba;
            }
        } catch (Exception ignored) {}

        // 2. Try Indexed 8-bit Palette PNG (lossless if <= 256 colors, or quantized if enabled)
        try {
            byte[] indexedExact = tryEncodeIndexedPng(argb, 64, 64, false);
            if (indexedExact != null && indexedExact.length < bestBytes.length) {
                bestBytes = indexedExact;
            } else if (allowPaletteQuantization) {
                byte[] indexedQuantized = tryEncodeIndexedPng(argb, 64, 64, true);
                if (indexedQuantized != null && indexedQuantized.length < bestBytes.length) {
                    bestBytes = indexedQuantized;
                }
            }
        } catch (Exception ignored) {}

        return bestBytes;
    }

    private static byte[] encodeMinimalTruecolorPng(int[] argb, int width, int height) throws IOException {
        int rowStride = width * 4;
        ByteArrayOutputStream rawScanlines = new ByteArrayOutputStream((rowStride + 1) * height);
        byte[] prevRow = new byte[rowStride];
        byte[] currRow = new byte[rowStride];
        byte[][] filterCandidates = new byte[5][rowStride];

        for (int y = 0; y < height; y++) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                int pixel = argb[rowOffset + x];
                int bi = x * 4;
                currRow[bi] = (byte) ((pixel >>> 16) & 0xFF);     // R
                currRow[bi + 1] = (byte) ((pixel >>> 8) & 0xFF);  // G
                currRow[bi + 2] = (byte) (pixel & 0xFF);          // B
                currRow[bi + 3] = (byte) ((pixel >>> 24) & 0xFF); // A
            }

            int bestFilter = 0;
            long bestScore = Long.MAX_VALUE;

            for (int f = 0; f < 5; f++) {
                byte[] candidate = filterCandidates[f];
                long score = 0;
                for (int i = 0; i < rowStride; i++) {
                    int raw = currRow[i] & 0xFF;
                    int a = (i >= 4) ? (currRow[i - 4] & 0xFF) : 0;
                    int b = prevRow[i] & 0xFF;
                    int c = (i >= 4) ? (prevRow[i - 4] & 0xFF) : 0;

                    int pred = switch (f) {
                        case 0 -> 0;
                        case 1 -> a;
                        case 2 -> b;
                        case 3 -> (a + b) >>> 1;
                        case 4 -> paethPredictor(a, b, c);
                        default -> 0;
                    };
                    byte filtered = (byte) (raw - pred);
                    candidate[i] = filtered;
                    score += Math.abs((int) filtered);
                }
                if (score < bestScore) {
                    bestScore = score;
                    bestFilter = f;
                }
            }

            rawScanlines.write(bestFilter);
            rawScanlines.write(filterCandidates[bestFilter], 0, rowStride);
            System.arraycopy(currRow, 0, prevRow, 0, rowStride);
        }

        byte[] compressedIdat = deflateMax(rawScanlines.toByteArray());

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream(compressedIdat.length + 64);
        pngOut.write(PNG_SIGNATURE);

        ByteArrayOutputStream ihdr = new ByteArrayOutputStream(13);
        DataOutputStream ihdrData = new DataOutputStream(ihdr);
        ihdrData.writeInt(width);
        ihdrData.writeInt(height);
        ihdrData.writeByte(8);
        ihdrData.writeByte(6);
        ihdrData.writeByte(0);
        ihdrData.writeByte(0);
        ihdrData.writeByte(0);
        writePngChunk(pngOut, "IHDR", ihdr.toByteArray());
        writePngChunk(pngOut, "IDAT", compressedIdat);
        writePngChunk(pngOut, "IEND", new byte[0]);

        return pngOut.toByteArray();
    }

    private static byte[] tryEncodeIndexedPng(int[] argb, int width, int height, boolean quantizeIfOver256) throws IOException {
        Map<Integer, Integer> colorCounts = new LinkedHashMap<>();
        for (int pixel : argb) {
            colorCounts.merge(pixel, 1, Integer::sum);
        }

        List<Integer> palette = new ArrayList<>();
        if (colorCounts.size() <= 256) {
            palette.addAll(colorCounts.keySet());
        } else if (quantizeIfOver256) {
            Map<Integer, int[]> buckets = new HashMap<>();
            for (int pixel : argb) {
                int a = (pixel >>> 24) & 0xFF;
                if (a < 16) {
                    buckets.computeIfAbsent(0, k -> new int[]{0, 0, 0, 0, 0})[4]++;
                    continue;
                }
                int key = ((a >>> 4) << 15)
                        | (((pixel >>> 19) & 0x1F) << 10)
                        | (((pixel >>> 11) & 0x1F) << 5)
                        | ((pixel >>> 3) & 0x1F);
                int[] acc = buckets.computeIfAbsent(key, k -> new int[5]);
                acc[0] += (pixel >>> 16) & 0xFF;
                acc[1] += (pixel >>> 8) & 0xFF;
                acc[2] += pixel & 0xFF;
                acc[3] += a;
                acc[4]++;
            }

            List<int[]> sortedBuckets = new ArrayList<>(buckets.values());
            sortedBuckets.sort((x, y) -> Integer.compare(y[4], x[4]));
            int limit = Math.min(256, sortedBuckets.size());
            for (int i = 0; i < limit; i++) {
                int[] acc = sortedBuckets.get(i);
                int count = Math.max(1, acc[4]);
                int a = acc[3] / count;
                if (a == 0) {
                    palette.add(0);
                } else {
                    int r = acc[0] / count;
                    int g = acc[1] / count;
                    int b = acc[2] / count;
                    palette.add((a << 24) | (r << 16) | (g << 8) | b);
                }
            }
        } else {
            return null;
        }

        palette.sort(Comparator.comparingInt(c -> (c >>> 24) & 0xFF));

        int paletteSize = palette.size();
        int[] paletteArray = new int[paletteSize];
        Map<Integer, Integer> exactLookup = new HashMap<>(paletteSize * 2);
        int lastNonOpaqueIdx = -1;

        for (int i = 0; i < paletteSize; i++) {
            int c = palette.get(i);
            paletteArray[i] = c;
            exactLookup.put(c, i);
            if (((c >>> 24) & 0xFF) < 255) {
                lastNonOpaqueIdx = i;
            }
        }

        ByteArrayOutputStream rawScanlines = new ByteArrayOutputStream((width + 1) * height);
        for (int y = 0; y < height; y++) {
            rawScanlines.write(0);
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                int pixel = argb[rowOffset + x];
                Integer idx = exactLookup.get(pixel);
                if (idx == null) {
                    idx = findNearestPaletteIndex(pixel, paletteArray);
                    exactLookup.put(pixel, idx);
                }
                rawScanlines.write(idx);
            }
        }

        byte[] compressedIdat = deflateMax(rawScanlines.toByteArray());

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream(compressedIdat.length + 512);
        pngOut.write(PNG_SIGNATURE);

        ByteArrayOutputStream ihdr = new ByteArrayOutputStream(13);
        DataOutputStream ihdrData = new DataOutputStream(ihdr);
        ihdrData.writeInt(width);
        ihdrData.writeInt(height);
        ihdrData.writeByte(8);
        ihdrData.writeByte(3);
        ihdrData.writeByte(0);
        ihdrData.writeByte(0);
        ihdrData.writeByte(0);
        writePngChunk(pngOut, "IHDR", ihdr.toByteArray());

        byte[] plte = new byte[paletteSize * 3];
        for (int i = 0; i < paletteSize; i++) {
            int c = paletteArray[i];
            plte[i * 3] = (byte) ((c >>> 16) & 0xFF);
            plte[i * 3 + 1] = (byte) ((c >>> 8) & 0xFF);
            plte[i * 3 + 2] = (byte) (c & 0xFF);
        }
        writePngChunk(pngOut, "PLTE", plte);

        if (lastNonOpaqueIdx >= 0) {
            byte[] trns = new byte[lastNonOpaqueIdx + 1];
            for (int i = 0; i <= lastNonOpaqueIdx; i++) {
                trns[i] = (byte) ((paletteArray[i] >>> 24) & 0xFF);
            }
            writePngChunk(pngOut, "tRNS", trns);
        }

        writePngChunk(pngOut, "IDAT", compressedIdat);
        writePngChunk(pngOut, "IEND", new byte[0]);
        return pngOut.toByteArray();
    }

    private static int findNearestPaletteIndex(int pixel, int[] palette) {
        int pa = (pixel >>> 24) & 0xFF;
        int pr = (pixel >>> 16) & 0xFF;
        int pg = (pixel >>> 8) & 0xFF;
        int pb = pixel & 0xFF;

        int bestIdx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < palette.length; i++) {
            int c = palette[i];
            int da = pa - ((c >>> 24) & 0xFF);
            int dr = pr - ((c >>> 16) & 0xFF);
            int dg = pg - ((c >>> 8) & 0xFF);
            int db = pb - (c & 0xFF);
            int dist = da * da * 2 + dr * dr + dg * dg + db * db;
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
                if (dist == 0) break;
            }
        }
        return bestIdx;
    }

    private static int paethPredictor(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) return a;
        if (pb <= pc) return b;
        return c;
    }

    private static byte[] deflateMax(byte[] input) {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        try {
            deflater.setStrategy(Deflater.FILTERED);
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(input.length);
            byte[] buf = new byte[4096];
            while (!deflater.finished()) {
                int count = deflater.deflate(buf);
                if (count > 0) {
                    bos.write(buf, 0, count);
                }
            }
            byte[] filteredResult = bos.toByteArray();

            deflater.reset();
            deflater.setStrategy(Deflater.DEFAULT_STRATEGY);
            deflater.setInput(input);
            deflater.finish();
            ByteArrayOutputStream bos2 = new ByteArrayOutputStream(input.length);
            while (!deflater.finished()) {
                int count = deflater.deflate(buf);
                if (count > 0) {
                    bos2.write(buf, 0, count);
                }
            }
            byte[] defaultResult = bos2.toByteArray();
            return filteredResult.length <= defaultResult.length ? filteredResult : defaultResult;
        } finally {
            deflater.end();
        }
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        DataOutputStream dos = new DataOutputStream(out);
        dos.writeInt(data.length);
        dos.write(typeBytes);
        dos.write(data);

        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);
        dos.writeInt((int) crc.getValue());
    }
}
