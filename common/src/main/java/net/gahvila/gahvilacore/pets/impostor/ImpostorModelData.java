package net.gahvila.gahvilacore.pets.impostor;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable baked multi-LOD, multi-pitch-band, multi-directional 2.5D merged color-quad
 * impostor atlas loaded from a {@code REMM} v7 binary file (e.g. {@code rem_model.bin}).
 *
 * <p>Each quad packs 8 bytes: {@code [x0, y0, x1, y1, r, g, b, depthAndFlags]}, where bit 7 of
 * {@code depthAndFlags} marks emissive pixels (such as glowing eyes or a lantern crystal) and
 * bits 0..6 encode signed camera-space depth in {@code [-maxDepthMeters, +maxDepthMeters]}.</p>
 */
public final class ImpostorModelData {

    private static final Logger LOGGER = LoggerFactory.getLogger(ImpostorModelData.class);
    private static final int MAGIC = 0x52454D4D; // "REMM"
    private static final int SUPPORTED_VERSION = 7;
    public static final int QUAD_STRIDE_BYTES = 8;
    public static final int DEPTH_OFFSET = 64;
    public static final int FLAG_EMISSIVE = 0x80;
    public static final String DEFAULT_REM_RESOURCE = "pets/rem/rem_model.bin";

    /**
     * Packed 2.5D impostor quad sprite for a single (uniquePose, pitchBand, direction).
     * {@code packedQuads} stores {@code quadCount * 8} unsigned bytes:
     * {@code [x0, y0, x1, y1, r, g, b, depthAndFlags]}.
     */
    public record BillboardSprite(int quadCount, byte[] packedQuads) {

        /**
         * Lossless 64-bit signature of quad {@code q}'s exact 8 bytes for O(1) slot-diff packet culling.
         */
        public long quadSignature(int q) {
            int o = q * QUAD_STRIDE_BYTES;
            return ((long) (packedQuads[o] & 0xFF) << 56)
                    | ((long) (packedQuads[o + 1] & 0xFF) << 48)
                    | ((long) (packedQuads[o + 2] & 0xFF) << 40)
                    | ((long) (packedQuads[o + 3] & 0xFF) << 32)
                    | ((long) (packedQuads[o + 4] & 0xFF) << 24)
                    | ((long) (packedQuads[o + 5] & 0xFF) << 16)
                    | ((long) (packedQuads[o + 6] & 0xFF) << 8)
                    | ((long) (packedQuads[o + 7] & 0xFF));
        }
    }

    public record Clip(
            int clipId,
            String name,
            float fps,
            boolean looping,
            int frameCount,
            int[] frameToUnique,
            // Indexed as [uniquePose][pitchBand][dirIndex]
            BillboardSprite[][][] uniqueSprites
    ) {
        public float durationSeconds() {
            return fps > 0f ? frameCount / fps : 0f;
        }

        public int uniquePoseCount() {
            return uniqueSprites.length;
        }

        public int uniquePoseIndex(int frameIndex) {
            int f = Math.floorMod(frameIndex, frameToUnique.length);
            return frameToUnique[f];
        }

        public BillboardSprite sprite(int uniquePoseIndex, int pitchBand, int dirIndex) {
            BillboardSprite[][] bands = uniqueSprites[Math.floorMod(uniquePoseIndex, uniqueSprites.length)];
            int pb = Math.max(0, Math.min(pitchBand, bands.length - 1));
            BillboardSprite[] dirs = bands[pb];
            return dirs[Math.floorMod(dirIndex, dirs.length)];
        }
    }

    public static final class LodAtlas {
        private final int lodIndex;
        private final int maxQuads;
        private final int gridW;
        private final int gridH;
        private final float pixelSize;
        private final int[] dirCountsByBand;
        private final Map<String, Clip> clips;

        private LodAtlas(
                int lodIndex,
                int maxQuads,
                int gridW,
                int gridH,
                float pixelSize,
                int[] dirCountsByBand,
                Map<String, Clip> clips
        ) {
            this.lodIndex = lodIndex;
            this.maxQuads = maxQuads;
            this.gridW = gridW;
            this.gridH = gridH;
            this.pixelSize = pixelSize;
            this.dirCountsByBand = dirCountsByBand.clone();
            this.clips = Collections.unmodifiableMap(clips);
        }

        public int lodIndex() {
            return lodIndex;
        }

        public int maxQuads() {
            return maxQuads;
        }

        public int gridW() {
            return gridW;
        }

        public int gridH() {
            return gridH;
        }

        public float pixelSize() {
            return pixelSize;
        }

        public int pitchBandCount() {
            return dirCountsByBand.length;
        }

        public int dirCount(int pitchBand) {
            int pb = Math.max(0, Math.min(pitchBand, dirCountsByBand.length - 1));
            return dirCountsByBand[pb];
        }

        public Map<String, Clip> clips() {
            return clips;
        }

        public @Nullable Clip clip(String name) {
            return clips.get(name);
        }
    }

    private final float pivotY;
    private final float yOriginMeters;
    private final float maxDepthMeters;
    private final float[] pitchAnglesDeg;
    private final List<LodAtlas> lods;

    private ImpostorModelData(
            float pivotY,
            float yOriginMeters,
            float maxDepthMeters,
            float[] pitchAnglesDeg,
            List<LodAtlas> lods
    ) {
        this.pivotY = pivotY;
        this.yOriginMeters = yOriginMeters;
        this.maxDepthMeters = maxDepthMeters;
        this.pitchAnglesDeg = pitchAnglesDeg.clone();
        this.lods = List.copyOf(lods);
    }

    public float pivotY() {
        return pivotY;
    }

    public float yOriginMeters() {
        return yOriginMeters;
    }

    public float maxDepthMeters() {
        return maxDepthMeters;
    }

    public int pitchBandCount() {
        return pitchAnglesDeg.length;
    }

    public float pitchAngleDeg(int pitchBand) {
        int pb = Math.max(0, Math.min(pitchBand, pitchAnglesDeg.length - 1));
        return pitchAnglesDeg[pb];
    }

    public int lodCount() {
        return lods.size();
    }

    public List<LodAtlas> lods() {
        return lods;
    }

    public LodAtlas lod(int index) {
        int clamped = Math.max(0, Math.min(index, lods.size() - 1));
        return lods.get(clamped);
    }

    public LodAtlas selectLod(int index) {
        return lod(index);
    }

    public Map<String, Clip> clips() {
        return lods.get(0).clips();
    }

    public @Nullable Clip clip(String name) {
        return lods.get(0).clip(name);
    }

    public String describeSummary() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lods.size(); i++) {
            if (i > 0) sb.append(", ");
            LodAtlas l = lods.get(i);
            sb.append("L").append(i).append('=').append(l.dirCount(0)).append("d/");
            sb.append(l.pitchBandCount()).append("p/").append(l.maxQuads()).append('q');
        }
        return sb.toString();
    }

    public static @Nullable ImpostorModelData loadDefaultRem(@Nullable Path dataDir) {
        Path externalPath = null;
        if (dataDir != null) {
            Path direct = dataDir.resolve("rem_model.bin");
            Path underRem = dataDir.resolve("rem").resolve("rem_model.bin");
            Path underPetsRem = dataDir.resolve("pets").resolve("rem").resolve("rem_model.bin");
            if (Files.isRegularFile(direct)) {
                externalPath = direct;
            } else if (Files.isRegularFile(underRem)) {
                externalPath = underRem;
            } else if (Files.isRegularFile(underPetsRem)) {
                externalPath = underPetsRem;
            } else {
                externalPath = direct;
            }
        }
        return loadWithFallback(externalPath, DEFAULT_REM_RESOURCE, ImpostorModelData.class.getClassLoader());
    }

    public static @Nullable ImpostorModelData loadWithFallback(
            @Nullable Path externalPath,
            String classpathResource,
            @Nullable ClassLoader loader
    ) {
        if (externalPath != null && Files.isRegularFile(externalPath)) {
            try {
                ImpostorModelData loaded = loadFromPath(externalPath);
                LOGGER.info("Loaded external impostor atlas from {} ({}, {} clips)",
                        externalPath, loaded.describeSummary(), loaded.clips().size());
                return loaded;
            } catch (IOException ex) {
                LOGGER.error("Failed to load external impostor model {}: {}", externalPath, ex.getMessage());
            }
        }
        ImpostorModelData bundled = loadFromClasspath(classpathResource, loader);
        if (bundled == null && externalPath != null) {
            LOGGER.warn("Impostor model not found at '{}' (and no bundled '{}' resource).", externalPath, classpathResource);
        }
        return bundled;
    }

    public static @Nullable ImpostorModelData loadFromClasspath(
            String resourcePath,
            @Nullable ClassLoader loader
    ) {
        if (resourcePath == null || resourcePath.isBlank()) {
            return null;
        }
        String normalized = resourcePath.startsWith("/") ? resourcePath.substring(1) : resourcePath;
        ClassLoader effectiveLoader = loader != null ? loader : ImpostorModelData.class.getClassLoader();
        InputStream res = effectiveLoader != null ? effectiveLoader.getResourceAsStream(normalized) : null;
        if (res == null && effectiveLoader != ImpostorModelData.class.getClassLoader()) {
            res = ImpostorModelData.class.getClassLoader().getResourceAsStream(normalized);
        }
        if (res == null) {
            LOGGER.warn("Bundled impostor resource '{}' not found.", normalized);
            return null;
        }
        try (InputStream stream = res) {
            ImpostorModelData loaded = loadFromStream(stream);
            LOGGER.info("Loaded bundled impostor atlas '{}' ({}, {} clips)",
                    normalized, loaded.describeSummary(), loaded.clips().size());
            return loaded;
        } catch (IOException ex) {
            LOGGER.error("Failed to load bundled impostor resource '{}': {}", normalized, ex.getMessage());
            return null;
        }
    }

    public static ImpostorModelData loadFromPath(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return loadFromStream(in);
        }
    }

    public static ImpostorModelData loadFromStream(InputStream rawIn) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(rawIn))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid REMM magic: 0x" + Integer.toHexString(magic));
            }
            int version = in.readUnsignedShort();
            if (version != SUPPORTED_VERSION) {
                throw new IOException("Unsupported REMM version: " + version + " (expected v" + SUPPORTED_VERSION + ")");
            }
            int lodCount = in.readUnsignedShort();
            int pitchBandCount = in.readUnsignedShort();
            int clipCount = in.readUnsignedShort();
            float pivotY = in.readFloat();
            float yOriginMeters = in.readFloat();
            float maxDepthMeters = in.readFloat();
            if (lodCount <= 0 || lodCount > 8 || pitchBandCount <= 0 || pitchBandCount > 8) {
                throw new IOException("Invalid REMM counts: lods=" + lodCount + " pitchBands=" + pitchBandCount);
            }

            float[] pitchAnglesDeg = new float[pitchBandCount];
            for (int pb = 0; pb < pitchBandCount; pb++) {
                pitchAnglesDeg[pb] = in.readFloat();
            }

            List<LodAtlas> lods = new ArrayList<>(lodCount);
            for (int l = 0; l < lodCount; l++) {
                int maxQuads = in.readUnsignedShort();
                int gridW = in.readUnsignedShort();
                int gridH = in.readUnsignedShort();
                float pixelSize = in.readFloat();

                int[] dirCountsByBand = new int[pitchBandCount];
                for (int pb = 0; pb < pitchBandCount; pb++) {
                    dirCountsByBand[pb] = in.readUnsignedShort();
                }

                Map<String, Clip> clips = new LinkedHashMap<>(clipCount);
                for (int c = 0; c < clipCount; c++) {
                    int nameLen = in.readUnsignedShort();
                    byte[] nameBytes = in.readNBytes(nameLen);
                    if (nameBytes.length != nameLen) {
                        throw new IOException("Unexpected EOF reading clip name");
                    }
                    String name = new String(nameBytes, StandardCharsets.UTF_8);
                    float fps = in.readFloat();
                    boolean looping = in.readBoolean();
                    int frameCount = in.readUnsignedShort();
                    int uniqueCount = in.readUnsignedShort();

                    int[] frameToUnique = new int[frameCount];
                    for (int f = 0; f < frameCount; f++) {
                        frameToUnique[f] = in.readUnsignedShort();
                    }

                    BillboardSprite[][][] uniqueSprites = new BillboardSprite[uniqueCount][pitchBandCount][];
                    for (int u = 0; u < uniqueCount; u++) {
                        for (int pb = 0; pb < pitchBandCount; pb++) {
                            int dc = dirCountsByBand[pb];
                            BillboardSprite[] dirs = new BillboardSprite[dc];
                            for (int d = 0; d < dc; d++) {
                                int qCount = in.readUnsignedShort();
                                int byteLen = qCount * QUAD_STRIDE_BYTES;
                                byte[] packed = in.readNBytes(byteLen);
                                if (packed.length != byteLen) {
                                    throw new IOException("Unexpected EOF reading impostor quads");
                                }
                                dirs[d] = new BillboardSprite(qCount, packed);
                            }
                            uniqueSprites[u][pb] = dirs;
                        }
                    }
                    clips.put(name, new Clip(c, name, fps, looping, frameCount, frameToUnique, uniqueSprites));
                }
                lods.add(new LodAtlas(l, maxQuads, gridW, gridH, pixelSize, dirCountsByBand, clips));
            }
            return new ImpostorModelData(pivotY, yOriginMeters, maxDepthMeters, pitchAnglesDeg, lods);
        }
    }
}
