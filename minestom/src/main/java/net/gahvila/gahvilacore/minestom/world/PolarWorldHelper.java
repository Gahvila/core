package net.gahvila.gahvilacore.minestom.world;

import net.hollowcube.polar.ChunkSelector;
import net.hollowcube.polar.PolarDataConverter;
import net.hollowcube.polar.PolarLoader;
import net.hollowcube.polar.PolarWorld;
import net.hollowcube.polar.PolarWorldAccess;
import net.hollowcube.polar.PolarWriter;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.ChunkLoader;
import net.minestom.server.instance.DynamicChunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.anvil.AnvilLoader;
import net.minestom.server.registry.RegistryKey;
import net.minestom.server.world.DimensionType;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Convenience helpers for loading and converting HollowCube Polar ({@code .polar}) worlds on Minestom.
 *
 * <p>Requires {@code dev.hollowcube:polar} on the runtime classpath (bundled by {@code minestom-server}).
 * Ensure vanilla block handlers are registered before calling {@link #convertAnvilToPolar} or loading
 * worlds so signs, heads, banners, and chests preserve their block entity NBT.</p>
 */
public final class PolarWorldHelper {

    public static final int DEFAULT_MIN_SECTION = -4;
    public static final int DEFAULT_MAX_SECTION = 19;

    private static final Key OVERWORLD_KEY = Key.key("minecraft:overworld");
    private static final Logger LOGGER = LoggerFactory.getLogger(PolarWorldHelper.class);

    public record ConversionStats(
            Path sourceAnvilDir,
            Path outputPolarFile,
            int chunkCount,
            long outputBytes,
            long elapsedMs
    ) {
    }

    private PolarWorldHelper() {
    }

    /**
     * Loads a {@code .polar} file into memory via {@link PolarLoader} (best for static lobbies like Aula).
     */
    public static PolarLoader loadInMemory(Path polarFile) throws IOException {
        return new PolarLoader(polarFile);
    }

    /**
     * Loads a {@code .polar} file into memory with custom {@link PolarWorldAccess} callbacks.
     */
    public static PolarLoader loadInMemory(Path polarFile, PolarWorldAccess worldAccess) throws IOException {
        return new PolarLoader(polarFile).setWorldAccess(worldAccess);
    }

    /**
     * Streams chunks from a {@code .polar} file directly into an {@link InstanceContainer} via Polar's
     * memory-mapped FFM streaming loader (lowest peak heap usage for large read-only maps).
     */
    public static CompletableFuture<Void> streamLoadInto(
            InstanceContainer instance,
            Path polarFile,
            boolean loadLighting
    ) throws IOException {
        FileChannel channel = FileChannel.open(polarFile, StandardOpenOption.READ);
        long size = channel.size();
        CompletableFuture<Void> future = PolarLoader.streamLoad(
                instance,
                channel,
                size,
                PolarDataConverter.NOOP,
                PolarWorldAccess.DEFAULT,
                loadLighting
        );
        return future.whenComplete((ignored, err) -> {
            try {
                channel.close();
            } catch (IOException ignoredClose) {
            }
        });
    }

    /**
     * Loads {@code polarFile} if present; otherwise optionally auto-converts {@code fallbackAnvilDir}
     * into {@code polarFile} once and loads the resulting {@link PolarLoader}. Falls back to
     * {@link AnvilLoader} if {@code autoConvert} is {@code false}.
     */
    public static ChunkLoader loadPolarOrAnvil(
            Path polarFile,
            Path fallbackAnvilDir,
            boolean autoConvert
    ) throws IOException {
        if (Files.isRegularFile(polarFile)) {
            return loadInMemory(polarFile);
        }
        if (autoConvert && resolveAnvilRegionDir(fallbackAnvilDir) != null) {
            ConversionStats stats = convertAnvilToPolar(
                    fallbackAnvilDir,
                    polarFile,
                    DEFAULT_MIN_SECTION,
                    DEFAULT_MAX_SECTION,
                    ChunkSelector.all()
            );
            LOGGER.info(
                    "[Polar] Auto-converted '{}' -> '{}' ({} chunks, {} KB in {} ms).",
                    fallbackAnvilDir,
                    polarFile,
                    stats.chunkCount(),
                    Math.max(1L, stats.outputBytes() / 1024L),
                    stats.elapsedMs()
            );
            return loadInMemory(polarFile);
        }
        return createAnvilLoader(fallbackAnvilDir);
    }

    /**
     * Converts an Anvil world directory into a ZSTD-compressed {@code .polar} file, writing atomically
     * via a temporary sibling file.
     *
     * <p>Unlike {@code AnvilPolar.anvilToPolar}, this converter safely tolerates legacy / 256-tall /
     * WorldEdit chunks whose NBT heightmaps have a different packed bit-width (e.g. {@code long[32]}
     * instead of {@code long[37]}), since Polar recomputes heightmaps on load.</p>
     */
    public static ConversionStats convertAnvilToPolar(
            Path anvilDir,
            Path outputPolarFile,
            int minSection,
            int maxSection,
            @Nullable ChunkSelector selector
    ) throws IOException {
        return convertAnvilToPolar(anvilDir, outputPolarFile, DimensionType.OVERWORLD, minSection, maxSection, selector);
    }

    /**
     * Converts an Anvil world directory into a ZSTD-compressed {@code .polar} file using the specified
     * {@link DimensionType} registry key.
     */
    public static ConversionStats convertAnvilToPolar(
            Path anvilDir,
            Path outputPolarFile,
            RegistryKey<DimensionType> dimensionType,
            int minSection,
            int maxSection,
            @Nullable ChunkSelector selector
    ) throws IOException {
        Path regionDir = resolveAnvilRegionDir(anvilDir);
        if (regionDir == null) {
            throw new IOException("Anvil region directory not found in: " + anvilDir);
        }
        if (minSection > maxSection) {
            throw new IllegalArgumentException("minSection (" + minSection + ") must be <= maxSection (" + maxSection + ")");
        }

        long startNanos = System.nanoTime();
        ChunkSelector effectiveSelector = selector != null ? selector : ChunkSelector.all();
        RegistryKey<DimensionType> effectiveDim = dimensionType != null ? dimensionType : DimensionType.OVERWORLD;

        InstanceContainer tempInstance = new InstanceContainer(UUID.randomUUID(), effectiveDim);
        tempInstance.setChunkSupplier(SafeHeightmapChunk::new);

        AnvilLoader anvilLoader = createAnvilLoader(anvilDir);
        List<Chunk> anvilChunks = new ArrayList<>();
        int skippedChunks = 0;

        try (Stream<Path> files = Files.walk(regionDir, 1)) {
            for (Path regionFile : files.toList()) {
                String fileName = regionFile.getFileName().toString();
                if (!fileName.endsWith(".mca")) {
                    continue;
                }
                String[] parts = fileName.split("\\.");
                if (parts.length < 4) {
                    continue;
                }
                int regionX;
                int regionZ;
                try {
                    regionX = Integer.parseInt(parts[1]);
                    regionZ = Integer.parseInt(parts[2]);
                } catch (NumberFormatException ignored) {
                    continue;
                }

                for (int x = 0; x < 32; x++) {
                    for (int z = 0; z < 32; z++) {
                        int chunkX = x + (regionX * 32);
                        int chunkZ = z + (regionZ * 32);
                        if (!effectiveSelector.test(chunkX, chunkZ)) {
                            continue;
                        }
                        try {
                            Chunk chunk = anvilLoader.loadChunk(tempInstance, chunkX, chunkZ);
                            if (chunk != null) {
                                anvilChunks.add(chunk);
                            }
                        } catch (Exception ex) {
                            skippedChunks++;
                            if (skippedChunks <= 5) {
                                LOGGER.warn("[Polar] Skipping unreadable chunk ({}, {}) in '{}': {}",
                                        chunkX, chunkZ, fileName, ex.getMessage());
                            }
                        }
                    }
                }
            }
        }

        if (skippedChunks > 0) {
            LOGGER.warn("[Polar] Skipped {} unreadable chunk(s) while converting '{}'.", skippedChunks, anvilDir);
        }

        PolarWorld world = new PolarWorld(
                PolarWorld.LATEST_VERSION,
                MinecraftServer.DATA_VERSION,
                PolarWorld.CompressionType.ZSTD,
                (byte) minSection,
                (byte) maxSection,
                new byte[0],
                List.of()
        );
        PolarLoader polarLoader = new PolarLoader(world);
        polarLoader.saveChunks(anvilChunks);

        byte[] encoded = PolarWriter.write(world);
        Path parent = outputPolarFile.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Path tempFile = outputPolarFile.resolveSibling(outputPolarFile.getFileName() + ".tmp");
        try {
            Files.write(tempFile, encoded);
            Files.move(tempFile, outputPolarFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(tempFile, outputPolarFile, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tempFile);
        }

        long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        return new ConversionStats(anvilDir, outputPolarFile, world.chunks().size(), encoded.length, elapsedMs);
    }

    public static boolean hasAnvilRegion(@Nullable Path anvilDir) {
        return resolveAnvilRegionDir(anvilDir) != null;
    }

    private static @Nullable Path resolveAnvilRegionDir(@Nullable Path anvilDir) {
        if (anvilDir == null) {
            return null;
        }
        Path legacyRegion = anvilDir.resolve("region");
        if (Files.isDirectory(legacyRegion)) {
            return legacyRegion;
        }
        Path modernRegion = anvilDir.resolve("dimensions").resolve("minecraft").resolve("overworld").resolve("region");
        if (Files.isDirectory(modernRegion)) {
            return modernRegion;
        }
        return null;
    }

    @SuppressWarnings("removal")
    private static AnvilLoader createAnvilLoader(Path anvilDir) {
        Path legacyRegion = anvilDir.resolve("region");
        if (Files.isDirectory(legacyRegion)) {
            return new AnvilLoader(anvilDir);
        }
        return new AnvilLoader(anvilDir, OVERWORLD_KEY);
    }

    /**
     * {@link DynamicChunk} subclass that gracefully ignores mismatched/legacy NBT heightmap arrays
     * (e.g. 32-long heightmaps from 256-tall or WorldEdit/FAWE worlds) during Anvil-to-Polar conversion,
     * since Polar recomputes heightmaps from blocks on load.
     */
    private static final class SafeHeightmapChunk extends DynamicChunk {
        SafeHeightmapChunk(Instance instance, int chunkX, int chunkZ) {
            super(instance, chunkX, chunkZ);
        }

        @Override
        public void loadHeightmapsFromNBT(CompoundBinaryTag heightmaps) {
            try {
                super.loadHeightmapsFromNBT(heightmaps);
            } catch (ArrayIndexOutOfBoundsException | IllegalArgumentException ignored) {
                // Ignore legacy/256-tall heightmaps; Polar regenerates heightmaps on load.
            }
        }
    }
}
