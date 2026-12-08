package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.Shape;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Chunk;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.Section;
import net.minestom.server.instance.block.Block;
import net.minestom.server.sound.SoundEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Minestom {@link ImpostorWorldView} adapter wrapping an {@link Instance}.
 */
public final class MinestomImpostorWorldView implements ImpostorWorldView {

    private final Instance instance;

    public MinestomImpostorWorldView(Instance instance) {
        this.instance = Objects.requireNonNull(instance, "instance");
    }

    public Instance getInstance() {
        return instance;
    }

    @Override
    public long getWorldTime() {
        return instance.getTime();
    }

    @Override
    public boolean isChunkLoaded(int blockX, int blockZ) {
        return instance.isChunkLoaded(blockX >> 4, blockZ >> 4);
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        Chunk chunk = instance.getChunkAt(x, z);
        if (chunk instanceof LightingChunk) {
            int secIdx = y >> 4;
            if (secIdx < chunk.getMinSection() || secIdx >= chunk.getMaxSection()) {
                return 0;
            }
            Section sec = chunk.getSection(secIdx);
            return sec.blockLight().getLevel(x & 15, y & 15, z & 15);
        }
        return 0;
    }

    @Override
    public int getSkyLight(int x, int y, int z) {
        Chunk chunk = instance.getChunkAt(x, z);
        if (chunk == null) {
            return 15;
        }
        if (chunk instanceof LightingChunk) {
            int secIdx = y >> 4;
            if (secIdx < chunk.getMinSection() || secIdx >= chunk.getMaxSection()) {
                return 15;
            }
            Section sec = chunk.getSection(secIdx);
            return sec.skyLight().getLevel(x & 15, y & 15, z & 15);
        }
        for (int cy = y + 1; cy <= y + 16; cy++) {
            Block b = instance.getBlock(x, cy, z);
            if (!b.air() && b.solid()) {
                return 0;
            }
        }
        return 15;
    }

    @Override
    public boolean isOpaqueOccluder(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        Block block = instance.getBlock(x, y, z);
        if (block.air() || block.liquid()) return false;
        String key = block.key().value();
        if (key.equals("snow")) {
            return parseSnowLayers(block) >= 4;
        }
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.equals("lantern") || key.equals("soul_lantern")
                || key.endsWith("candle")) {
            return false;
        }
        return block.solid();
    }

    @Override
    public boolean isPassableForVisibility(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        Block block = instance.getBlock(x, y, z);
        if (block.air() || block.liquid()) return true;
        String key = block.key().value();
        if (key.equals("snow")) {
            return parseSnowLayers(block) < 4;
        }
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.endsWith("candle")) {
            return true;
        }
        return !block.solid();
    }

    @Override
    public double getSurfaceTopY(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return Double.NaN;
        Block block = instance.getBlock(x, y, z);
        if (block.air() || block.liquid()) return Double.NaN;
        String key = block.key().value();
        if (key.equals("snow")) {
            return y + parseSnowLayers(block) * 0.125;
        }
        double h = getWalkableBlockTopHeightInternal(block);
        if (h > 0.0) {
            return y + h;
        }
        if (!block.solid()) {
            return Double.NaN;
        }
        Shape shape = block.collisionShape();
        double maxY = shape.relativeEnd().y();
        if (maxY > 0.0) {
            return y + Math.min(1.5, maxY);
        }
        return Double.NaN;
    }

    @Override
    public boolean isLiquid(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        return instance.getBlock(x, y, z).liquid();
    }

    @Override
    public boolean isWater(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        Block block = instance.getBlock(x, y, z);
        String key = block.key().value();
        if (key.equals("water")
                || key.equals("bubble_column")
                || key.equals("kelp")
                || key.equals("kelp_plant")
                || key.equals("seagrass")
                || key.equals("tall_seagrass")) {
            return true;
        }
        return !block.solid() && "true".equals(block.getProperty("waterlogged"));
    }

    @Override
    public boolean isHeadPassable(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        Block block = instance.getBlock(x, y, z);
        if (block.air()) return true;
        if (block.liquid() || isHazardBlock(block)) return false;
        String key = block.key().value();
        if (key.endsWith("_door") || key.endsWith("_fence_gate")) {
            return "true".equals(block.getProperty("open"));
        }
        if (key.contains("fence") || key.endsWith("_wall") || key.contains("iron_bars")
                || key.contains("glass_pane") || key.endsWith("_trapdoor")) {
            return false;
        }
        if (key.equals("snow")) {
            return parseSnowLayers(block) <= 3;
        }
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.endsWith("candle")) {
            return true;
        }
        return !block.solid();
    }

    @Override
    public double getWalkableBlockTopHeight(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return -1.0;
        return getWalkableBlockTopHeightInternal(instance.getBlock(x, y, z));
    }

    @Override
    public boolean isSnowOrCarpetOverlay(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        String key = instance.getBlock(x, y, z).key().value();
        return key.equals("snow") || key.contains("carpet");
    }

    @Override
    public boolean isSnowyOrIcy(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        String atFoot = instance.getBlock(x, y, z).key().value();
        String below = instance.getBlock(x, y - 1, z).key().value();
        return atFoot.contains("snow") || below.contains("snow") || below.contains("ice");
    }

    @Override
    public boolean isPreferredPathFloor(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) return false;
        String key = instance.getBlock(x, y, z).key().value();
        return key.contains("snow") || key.contains("planks")
                || key.contains("path") || key.endsWith("_stairs");
    }

    @Override
    public void playSound(String soundKey, double x, double y, double z, float volume, float pitch) {
        if (soundKey == null || soundKey.isBlank()) return;
        SoundEvent se = SoundEvent.fromKey(soundKey);
        Sound sound = se != null
                ? Sound.sound(se, Sound.Source.NEUTRAL, volume, pitch)
                : Sound.sound(Key.key(soundKey), Sound.Source.NEUTRAL, volume, pitch);
        instance.playSound(sound, x, y, z);
    }

    @Override
    public Collection<ImpostorViewer> getViewers() {
        Collection<Player> players = instance.getPlayers();
        List<ImpostorViewer> list = new ArrayList<>(players.size());
        for (Player p : players) {
            if (!p.isOnline()) continue;
            Pos pos = p.getPosition();
            list.add(new ImpostorViewer(p.getUuid(), pos.x(), pos.y(), pos.z(), p.getEyeHeight(), true));
        }
        return list;
    }

    @Override
    public double clipMovementX(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dx
    ) {
        return clipAxis(0, minX, minY, minZ, maxX, maxY, maxZ, dx);
    }

    @Override
    public double clipMovementY(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dy
    ) {
        return clipAxis(1, minX, minY, minZ, maxX, maxY, maxZ, dy);
    }

    @Override
    public double clipMovementZ(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dz
    ) {
        return clipAxis(2, minX, minY, minZ, maxX, maxY, maxZ, dz);
    }

    private double clipAxis(
            int axis,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double delta
    ) {
        if (Math.abs(delta) < 1e-7) {
            return delta;
        }
        double sMinX = axis == 0 ? Math.min(minX, minX + delta) : minX;
        double sMaxX = axis == 0 ? Math.max(maxX, maxX + delta) : maxX;
        double sMinY = axis == 1 ? Math.min(minY, minY + delta) : minY;
        double sMaxY = axis == 1 ? Math.max(maxY, maxY + delta) : maxY;
        double sMinZ = axis == 2 ? Math.min(minZ, minZ + delta) : minZ;
        double sMaxZ = axis == 2 ? Math.max(maxZ, maxZ + delta) : maxZ;

        int minBx = (int) Math.floor(sMinX) - 1;
        int maxBx = (int) Math.floor(sMaxX) + 1;
        int minBy = (int) Math.floor(sMinY) - 1;
        int maxBy = (int) Math.floor(sMaxY) + 1;
        int minBz = (int) Math.floor(sMinZ) - 1;
        int maxBz = (int) Math.floor(sMaxZ) + 1;

        double clipped = delta;
        for (int bx = minBx; bx <= maxBx; bx++) {
            for (int bz = minBz; bz <= maxBz; bz++) {
                boolean loaded = instance.isChunkLoaded(bx >> 4, bz >> 4);
                for (int by = minBy; by <= maxBy; by++) {
                    if (!loaded) {
                        clipped = clipAgainstBox(
                                axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0
                        );
                        continue;
                    }
                    Block block = instance.getBlock(bx, by, bz);
                    if (block.air() || block.liquid()) {
                        continue;
                    }
                    if ("powder_snow".equals(block.key().value())) {
                        clipped = clipAgainstBox(
                                axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0
                        );
                        continue;
                    }
                    Shape shape = block.collisionShape();
                    if (shape instanceof ShapeImpl impl) {
                        for (BoundingBox box : impl.boundingBoxes()) {
                            clipped = clipAgainstBox(
                                    axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                    bx + box.minX(), by + box.minY(), bz + box.minZ(),
                                    bx + box.maxX(), by + box.maxY(), bz + box.maxZ()
                            );
                        }
                    } else {
                        Point rs = shape.relativeStart();
                        Point re = shape.relativeEnd();
                        if (re.x() > rs.x() && re.y() > rs.y() && re.z() > rs.z()) {
                            clipped = clipAgainstBox(
                                    axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                    bx + rs.x(), by + rs.y(), bz + rs.z(),
                                    bx + re.x(), by + re.y(), bz + re.z()
                            );
                        }
                    }
                }
            }
        }
        return clipped;
    }

    private static double clipAgainstBox(
            int axis,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double delta,
            double bMinX, double bMinY, double bMinZ,
            double bMaxX, double bMaxY, double bMaxZ
    ) {
        if (axis == 0) {
            if (maxY - 1e-6 <= bMinY || minY + 1e-6 >= bMaxY || maxZ - 1e-6 <= bMinZ || minZ + 1e-6 >= bMaxZ) {
                return delta;
            }
            if (delta > 0.0 && maxX <= bMinX + 1e-5) {
                return Math.min(delta, Math.max(0.0, bMinX - maxX));
            }
            if (delta < 0.0 && minX >= bMaxX - 1e-5) {
                return Math.max(delta, Math.min(0.0, bMaxX - minX));
            }
            return delta;
        }
        if (axis == 1) {
            if (maxX - 1e-6 <= bMinX || minX + 1e-6 >= bMaxX || maxZ - 1e-6 <= bMinZ || minZ + 1e-6 >= bMaxZ) {
                return delta;
            }
            if (delta > 0.0 && maxY <= bMinY + 1e-5) {
                return Math.min(delta, Math.max(0.0, bMinY - maxY));
            }
            if (delta < 0.0 && minY >= bMaxY - 1e-5) {
                return Math.max(delta, Math.min(0.0, bMaxY - minY));
            }
            return delta;
        }
        if (maxX - 1e-6 <= bMinX || minX + 1e-6 >= bMaxX || maxY - 1e-6 <= bMinY || minY + 1e-6 >= bMaxY) {
            return delta;
        }
        if (delta > 0.0 && maxZ <= bMinZ + 1e-5) {
            return Math.min(delta, Math.max(0.0, bMinZ - maxZ));
        }
        if (delta < 0.0 && minZ >= bMaxZ - 1e-5) {
            return Math.max(delta, Math.min(0.0, bMaxZ - minZ));
        }
        return delta;
    }

    private static double getWalkableBlockTopHeightInternal(Block block) {
        if (block.air() || block.liquid() || isHazardBlock(block)) {
            return -1.0;
        }
        String key = block.key().value();
        if (key.contains("fence") || key.endsWith("_wall") || key.contains("iron_bars")
                || key.contains("glass_pane") || key.endsWith("_door")
                || key.contains("sign") || isTorchKey(key)
                || key.equals("lantern") || key.equals("soul_lantern")
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key) || key.endsWith("candle")
                || key.contains("pressure_plate")) {
            return -1.0;
        }
        if (key.endsWith("_trapdoor")) {
            if ("true".equals(block.getProperty("open"))) {
                return -1.0;
            }
            return "top".equals(block.getProperty("half")) ? 1.0 : 0.1875;
        }
        if (key.equals("snow")) {
            int layers = parseSnowLayers(block);
            return layers >= 8 ? 1.0 : (layers == 1 ? 0.0625 : (layers - 1) * 0.125);
        }
        if (key.contains("carpet")) {
            return 0.0625;
        }
        if (key.endsWith("_slab")) {
            return "bottom".equals(block.getProperty("type")) ? 0.5 : 1.0;
        }
        if (key.endsWith("_stairs")) {
            return "top".equals(block.getProperty("half")) ? 1.0 : 0.75;
        }
        if (key.equals("dirt_path") || key.equals("farmland")) {
            return 0.9375;
        }
        if (key.equals("mud") || key.equals("soul_sand")) {
            return 0.875;
        }
        return block.solid() ? 1.0 : -1.0;
    }

    private static boolean isHazardBlock(Block block) {
        if (block.air()) return false;
        if (block.liquid()) return block.key().value().equals("lava");
        String key = block.key().value();
        if (key.equals("campfire") || key.equals("soul_campfire")) {
            return !"false".equals(block.getProperty("lit"));
        }
        return key.equals("fire") || key.equals("soul_fire") || key.equals("magma_block")
                || key.equals("cactus") || key.equals("sweet_berry_bush") || key.equals("powder_snow");
    }

    private static boolean isTorchKey(String key) {
        return key.equals("torch") || key.equals("wall_torch")
                || key.equals("soul_torch") || key.equals("soul_wall_torch")
                || key.equals("redstone_torch") || key.equals("redstone_wall_torch");
    }

    private static boolean isSmallPlantKey(String key) {
        return key.equals("short_grass") || key.equals("tall_grass")
                || key.equals("short_dry_grass") || key.equals("tall_dry_grass")
                || key.equals("fern") || key.equals("large_fern")
                || key.equals("dead_bush") || key.equals("dandelion") || key.equals("poppy")
                || key.endsWith("_tulip") || key.endsWith("_orchid") || key.endsWith("_daisy")
                || key.endsWith("_bluet") || key.equals("cornflower") || key.equals("lily_of_the_valley")
                || key.equals("allium") || key.equals("rose_bush") || key.equals("peony")
                || key.equals("lilac") || key.equals("sunflower") || key.equals("pink_petals")
                || key.equals("wildflowers") || key.equals("leaf_litter")
                || key.endsWith("_sapling") || key.equals("vine") || key.equals("glow_lichen");
    }

    private static int parseSnowLayers(Block block) {
        String lp = block.getProperty("layers");
        if (lp != null) {
            try {
                return Math.max(1, Math.min(8, Integer.parseInt(lp)));
            } catch (NumberFormatException ignored) {
            }
        }
        return 1;
    }
}
