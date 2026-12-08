package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Snow;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Paper {@link ImpostorWorldView} adapter wrapping a Bukkit {@link World}.
 */
public final class PaperImpostorWorldView implements ImpostorWorldView {

    private final World world;

    public PaperImpostorWorldView(World world) {
        this.world = Objects.requireNonNull(world, "world");
    }

    public World getWorld() {
        return world;
    }

    @Override
    public long getWorldTime() {
        return world.getTime();
    }

    @Override
    public boolean isChunkLoaded(int blockX, int blockZ) {
        return world.isChunkLoaded(blockX >> 4, blockZ >> 4);
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return 0;
        }
        return world.getBlockAt(x, y, z).getLightFromBlocks();
    }

    @Override
    public int getSkyLight(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return 15;
        }
        return world.getBlockAt(x, y, z).getLightFromSky();
    }

    @Override
    public boolean isOpaqueOccluder(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir() || block.isLiquid()) {
            return false;
        }
        if (type == Material.SNOW && block.getBlockData() instanceof Snow snow) {
            return snow.getLayers() >= 4;
        }
        String key = type.getKey().getKey().toLowerCase(Locale.ROOT);
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.equals("lantern") || key.equals("soul_lantern")
                || key.endsWith("candle")) {
            return false;
        }
        return type.isSolid();
    }

    @Override
    public boolean isPassableForVisibility(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir() || block.isLiquid()) {
            return true;
        }
        if (type == Material.SNOW && block.getBlockData() instanceof Snow snow) {
            return snow.getLayers() < 4;
        }
        String key = type.getKey().getKey().toLowerCase(Locale.ROOT);
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.endsWith("candle")) {
            return true;
        }
        return !type.isSolid();
    }

    @Override
    public double getSurfaceTopY(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return Double.NaN;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir() || block.isLiquid()) {
            return Double.NaN;
        }
        BlockData data = block.getBlockData();
        if (data instanceof Snow snow) {
            return y + snow.getLayers() * 0.125;
        }
        double h = getWalkableBlockTopHeightInternal(block, type, data);
        if (h > 0.0) {
            return y + h;
        }
        if (!type.isSolid()) {
            return Double.NaN;
        }
        Collection<BoundingBox> boxes = block.getCollisionShape().getBoundingBoxes();
        if (!boxes.isEmpty()) {
            double maxY = 0.0;
            for (BoundingBox box : boxes) {
                if (box.getMaxY() > maxY) {
                    maxY = box.getMaxY();
                }
            }
            if (maxY > 0.0) {
                return y + Math.min(1.5, maxY);
            }
        }
        return Double.NaN;
    }

    @Override
    public boolean isLiquid(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        return world.getBlockAt(x, y, z).isLiquid();
    }

    @Override
    public boolean isWater(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type == Material.WATER
                || type == Material.BUBBLE_COLUMN
                || type == Material.KELP
                || type == Material.KELP_PLANT
                || type == Material.SEAGRASS
                || type == Material.TALL_SEAGRASS) {
            return true;
        }
        return !type.isSolid() && block.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged();
    }

    @Override
    public boolean isHeadPassable(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir()) return true;
        if (block.isLiquid() || isHazardBlock(block, type)) return false;

        String key = type.getKey().getKey().toLowerCase(Locale.ROOT);
        BlockData data = block.getBlockData();
        if (key.endsWith("_door") || key.endsWith("_fence_gate")) {
            return data instanceof Openable openable && openable.isOpen();
        }
        if (key.contains("fence") || key.endsWith("_wall") || key.contains("iron_bars")
                || key.contains("glass_pane") || key.endsWith("_trapdoor")) {
            return false;
        }
        if (data instanceof Snow snow) {
            return snow.getLayers() <= 3;
        }
        if (key.contains("carpet") || key.contains("sign") || isTorchKey(key)
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key)
                || key.contains("pressure_plate") || key.endsWith("candle")) {
            return true;
        }
        return !type.isSolid();
    }

    @Override
    public double getWalkableBlockTopHeight(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return -1.0;
        }
        Block block = world.getBlockAt(x, y, z);
        return getWalkableBlockTopHeightInternal(block, block.getType(), block.getBlockData());
    }

    @Override
    public boolean isSnowOrCarpetOverlay(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        String key = world.getBlockAt(x, y, z).getType().getKey().getKey().toLowerCase(Locale.ROOT);
        return key.equals("snow") || key.contains("carpet");
    }

    @Override
    public boolean isSnowyOrIcy(int x, int y, int z) {
        if (!isChunkLoaded(x, z)) {
            return false;
        }
        String atFoot = (y >= world.getMinHeight() && y < world.getMaxHeight())
                ? world.getBlockAt(x, y, z).getType().getKey().getKey().toLowerCase(Locale.ROOT)
                : "";
        String below = ((y - 1) >= world.getMinHeight() && (y - 1) < world.getMaxHeight())
                ? world.getBlockAt(x, y - 1, z).getType().getKey().getKey().toLowerCase(Locale.ROOT)
                : "";
        return atFoot.contains("snow") || below.contains("snow") || below.contains("ice");
    }

    @Override
    public boolean isPreferredPathFloor(int x, int y, int z) {
        if (y < world.getMinHeight() || y >= world.getMaxHeight() || !isChunkLoaded(x, z)) {
            return false;
        }
        String key = world.getBlockAt(x, y, z).getType().getKey().getKey().toLowerCase(Locale.ROOT);
        return key.contains("snow") || key.contains("planks")
                || key.contains("path") || key.endsWith("_stairs");
    }

    @Override
    public void playSound(String soundKey, double x, double y, double z, float volume, float pitch) {
        if (soundKey == null || soundKey.isBlank()) {
            return;
        }
        try {
            world.playSound(new Location(world, x, y, z), soundKey, SoundCategory.NEUTRAL, volume, pitch);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public Collection<ImpostorViewer> getViewers() {
        List<Player> players = world.getPlayers();
        List<ImpostorViewer> list = new ArrayList<>(players.size());
        for (Player p : players) {
            if (!p.isOnline()) continue;
            Location loc = p.getLocation();
            list.add(new ImpostorViewer(p.getUniqueId(), loc.getX(), loc.getY(), loc.getZ(), p.getEyeHeight(), true));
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

        int worldMinY = world.getMinHeight();
        int worldMaxY = world.getMaxHeight();
        double clipped = delta;

        for (int bx = minBx; bx <= maxBx; bx++) {
            for (int bz = minBz; bz <= maxBz; bz++) {
                boolean loaded = isChunkLoaded(bx, bz);
                for (int by = minBy; by <= maxBy; by++) {
                    if (!loaded || by < worldMinY) {
                        clipped = clipAgainstBox(
                                axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0
                        );
                        continue;
                    }
                    if (by >= worldMaxY) {
                        continue;
                    }
                    Block block = world.getBlockAt(bx, by, bz);
                    Material type = block.getType();
                    if (type.isAir() || block.isLiquid()) {
                        continue;
                    }
                    if (type == Material.POWDER_SNOW) {
                        clipped = clipAgainstBox(
                                axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                bx, by, bz, bx + 1.0, by + 1.0, bz + 1.0
                        );
                        continue;
                    }
                    Collection<BoundingBox> boxes = block.getCollisionShape().getBoundingBoxes();
                    if (boxes.isEmpty()) {
                        continue;
                    }
                    for (BoundingBox box : boxes) {
                        clipped = clipAgainstBox(
                                axis, minX, minY, minZ, maxX, maxY, maxZ, clipped,
                                bx + box.getMinX(), by + box.getMinY(), bz + box.getMinZ(),
                                bx + box.getMaxX(), by + box.getMaxY(), bz + box.getMaxZ()
                        );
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

    private static double getWalkableBlockTopHeightInternal(Block block, Material type, BlockData data) {
        if (type.isAir() || block.isLiquid() || isHazardBlock(block, type)) {
            return -1.0;
        }
        String key = type.getKey().getKey().toLowerCase(Locale.ROOT);
        if (key.contains("fence") || key.endsWith("_wall") || key.contains("iron_bars")
                || key.contains("glass_pane") || key.endsWith("_door")
                || key.contains("sign") || isTorchKey(key)
                || key.equals("lantern") || key.equals("soul_lantern")
                || key.contains("banner") || key.endsWith("_button") || key.equals("lever")
                || key.endsWith("rail") || isSmallPlantKey(key) || key.endsWith("candle")
                || key.contains("pressure_plate")) {
            return -1.0;
        }
        if (data instanceof TrapDoor trap) {
            if (trap.isOpen()) {
                return -1.0;
            }
            return trap.getHalf() == Bisected.Half.TOP ? 1.0 : 0.1875;
        }
        if (data instanceof Snow snow) {
            int layers = snow.getLayers();
            return layers >= 8 ? 1.0 : (layers == 1 ? 0.0625 : (layers - 1) * 0.125);
        }
        if (key.contains("carpet")) {
            return 0.0625;
        }
        if (data instanceof Slab slab) {
            return slab.getType() == Slab.Type.BOTTOM ? 0.5 : 1.0;
        }
        if (data instanceof Stairs stairs) {
            return stairs.getHalf() == Bisected.Half.TOP ? 1.0 : 0.75;
        }
        if (type == Material.DIRT_PATH || type == Material.FARMLAND) {
            return 0.9375;
        }
        if (type == Material.MUD || type == Material.SOUL_SAND) {
            return 0.875;
        }
        return type.isSolid() ? 1.0 : -1.0;
    }

    private static boolean isHazardBlock(Block block, Material type) {
        if (type.isAir()) return false;
        if (block.isLiquid()) return type == Material.LAVA;
        if (type == Material.CAMPFIRE || type == Material.SOUL_CAMPFIRE) {
            return !(block.getBlockData() instanceof Lightable lightable) || lightable.isLit();
        }
        return type == Material.FIRE
                || type == Material.SOUL_FIRE
                || type == Material.MAGMA_BLOCK
                || type == Material.CACTUS
                || type == Material.SWEET_BERRY_BUSH
                || type == Material.POWDER_SNOW;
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
}
