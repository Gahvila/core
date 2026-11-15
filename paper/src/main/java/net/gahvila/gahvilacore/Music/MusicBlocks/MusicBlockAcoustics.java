package net.gahvila.gahvilacore.Music.MusicBlocks;

import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Acoustic simulation engine for MusicBlocks.
 * Uses multi-point volumetric exposure checks to eliminate sudden loudness spikes,
 * 3D A* guided pathfinding for stairwells and doorways, and linear-to-client distance scaling.
 */
public final class MusicBlockAcoustics {

    private MusicBlockAcoustics() {}

    public enum PropagationMode {
        DIRECT,
        PORTAL,
        SHADOW,
        ISOLATED
    }

    public record AcousticProfile(
            Location soundLocation,
            float volumeMultiplier,
            float pitchModifier,
            boolean isOccluded,
            PropagationMode mode,
            float exposure
    ) {}

    private static final Set<UUID> DEBUG_PLAYERS = ConcurrentHashMap.newKeySet();

    public static boolean toggleDebug(UUID uuid) {
        if (DEBUG_PLAYERS.contains(uuid)) {
            DEBUG_PLAYERS.remove(uuid);
            return false;
        } else {
            DEBUG_PLAYERS.add(uuid);
            return true;
        }
    }

    public static boolean isDebugging(UUID uuid) {
        return uuid != null && DEBUG_PLAYERS.contains(uuid);
    }

    public static void clearDebug(UUID uuid) {
        if (uuid != null) {
            DEBUG_PLAYERS.remove(uuid);
        }
    }

    // Precomputed acoustic fixture materials to avoid string inspections
    private static final Set<Material> ACOUSTIC_FIXTURES = EnumSet.noneOf(Material.class);

    static {
        for (Material mat : Material.values()) {
            if (mat.isLegacy()) continue;
            if (mat == Material.LEVER
                    || mat == Material.END_ROD
                    || mat == Material.LIGHTNING_ROD
                    || mat == Material.TRIPWIRE_HOOK
                    || mat == Material.BELL
                    || mat == Material.CONDUIT) {
                ACOUSTIC_FIXTURES.add(mat);
                continue;
            }

            String name = mat.name();
            if (name.contains("HEAD") || name.contains("SKULL")
                    || name.contains("TORCH") || name.contains("LANTERN") || name.contains("BUTTON")) {
                ACOUSTIC_FIXTURES.add(mat);
            }
        }
    }

    // 7 volumetric sample offsets spanning the source block
    private static final double[][] BLOCK_SAMPLE_OFFSETS = {
            {0.5, 0.5, 0.5},   // Center
            {0.5, 0.85, 0.5},  // Top
            {0.5, 0.15, 0.5},  // Bottom
            {0.2, 0.5, 0.5},   // West
            {0.8, 0.5, 0.5},   // East
            {0.5, 0.5, 0.2},   // North
            {0.5, 0.5, 0.8}    // South
    };

    // 18 natural acoustic expansion directions:
    // 6 cardinal + 4 horizontal diagonals + 4 down-slope diagonals + 4 up-slope diagonals
    private static final int[][] A_STAR_DIRS = {
            // 6 cardinal
            {1, 0, 0}, {-1, 0, 0},
            {0, 1, 0}, {0, -1, 0},
            {0, 0, 1}, {0, 0, -1},
            // 4 horizontal diagonals
            {1, 0, 1}, {1, 0, -1}, {-1, 0, 1}, {-1, 0, -1},
            // 4 down-slope diagonals (essential for descending staircases and slopes)
            {1, -1, 0}, {-1, -1, 0}, {0, -1, 1}, {0, -1, -1},
            // 4 up-slope diagonals (essential for ascending staircases and slopes)
            {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}
    };

    private static final float[] A_STAR_STEP_DIST = new float[18];

    static {
        for (int i = 0; i < A_STAR_DIRS.length; i++) {
            int[] d = A_STAR_DIRS[i];
            A_STAR_STEP_DIST[i] = (float) Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        }
    }

    private static class PathNode implements Comparable<PathNode> {
        final long key;
        final float gCost;
        final float fCost;
        final long parentKey;
        final int bends;
        final float doorPenalty;

        PathNode(long key, float gCost, float fCost, long parentKey, int bends, float doorPenalty) {
            this.key = key;
            this.gCost = gCost;
            this.fCost = fCost;
            this.parentKey = parentKey;
            this.bends = bends;
            this.doorPenalty = doorPenalty;
        }

        @Override
        public int compareTo(PathNode o) {
            return Float.compare(this.fCost, o.fCost);
        }
    }

    private static class AcousticSearchContext {
        final Long2FloatOpenHashMap passabilityCache = new Long2FloatOpenHashMap(512);
        final Long2FloatOpenHashMap bestG = new Long2FloatOpenHashMap(1024);
        final PriorityQueue<PathNode> openSet = new PriorityQueue<>(256);

        AcousticSearchContext() {
            passabilityCache.defaultReturnValue(-1.0f);
            bestG.defaultReturnValue(Float.MAX_VALUE);
        }

        void reset() {
            passabilityCache.clear();
            bestG.clear();
            openSet.clear();
        }
    }

    private static final ThreadLocal<AcousticSearchContext> SEARCH_CONTEXT =
            ThreadLocal.withInitial(AcousticSearchContext::new);

    /**
     * Calculates the acoustic profile for a listener relative to a music block.
     *
     * @param blockLoc The source location of the music block
     * @param player   The listening player
     * @param maxRange The maximum audible range of the music block
     * @return AcousticProfile containing the virtual sound location, volume multiplier, and pitch modifier
     */
    public static AcousticProfile calculateAcoustics(Location blockLoc, Player player, int maxRange) {
        if (blockLoc == null || player == null || !player.isOnline()) {
            return new AcousticProfile(blockLoc, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        World world = blockLoc.getWorld();
        Location eye = player.getEyeLocation();
        Location chest = player.getLocation().add(0, 1.0, 0);
        if (world == null || !world.equals(eye.getWorld())) {
            return new AcousticProfile(blockLoc, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        Location start = blockLoc.clone().add(0.5, 0.5, 0.5);
        Vector dir = eye.toVector().subtract(start.toVector());
        double directDist = dir.length();

        if (directDist <= 0.001) {
            return new AcousticProfile(start, 1.0f, 1.0f, false, PropagationMode.DIRECT, 1.0f);
        }

        if (directDist > (maxRange + 4.0)) {
            return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        // Multi-point volumetric exposure check: prevents tiny slits/cracks from triggering full volume
        float exposure = calculateExposure(world, blockLoc, eye, chest, directDist);
        float directCloseness = (float) Math.max(0.0, 1.0 - (directDist / maxRange));

        // 1. Fully open direct line of sight (all sample rays clear)
        if (exposure >= 0.95f) {
            return new AcousticProfile(start, directCloseness, 1.0f, false, PropagationMode.DIRECT, exposure);
        }

        // 2. Search for acoustic path through openings, doors, and stairwells
        AcousticProfile pathProfile = findAcousticPath(world, start, eye, chest, directDist, maxRange);

        // If completely occluded (zero direct rays)
        if (exposure <= 0.001f) {
            return pathProfile;
        }

        // 3. Partial visibility (corner peek, crack in stairs, doorway slit)
        // Direct contribution scaled quadratically by exposure so slivers don't spike loudness
        float directVol = directCloseness * (exposure * exposure);
        float portalVol = pathProfile.volumeMultiplier();

        float finalVol = Math.max(directVol, portalVol);
        float pitch = (exposure >= 0.6f) ? 1.0f : pathProfile.pitchModifier();

        Location chosenLoc = (exposure >= 0.6f)
                ? start
                : pathProfile.soundLocation();

        PropagationMode chosenMode = (exposure >= 0.6f) ? PropagationMode.DIRECT : pathProfile.mode();

        return new AcousticProfile(chosenLoc, finalVol, pitch, exposure < 0.95f, chosenMode, exposure);
    }

    private static float calculateExposure(World world, Location blockLoc, Location eye, Location chest, double maxDist) {
        double bx = blockLoc.getX();
        double by = blockLoc.getY();
        double bz = blockLoc.getZ();
        Location blockCenter = new Location(world, bx + 0.5, by + 0.5, bz + 0.5);
        Vector blockCenterVec = blockCenter.toVector();

        int clearRays = 0;
        for (double[] offset : BLOCK_SAMPLE_OFFSETS) {
            Location sampleOrigin = new Location(world, bx + offset[0], by + offset[1], bz + offset[2]);

            // Trace from eye to sampleOrigin
            Vector fromEye = sampleOrigin.toVector().subtract(eye.toVector());
            double dEye = fromEye.length();
            if (dEye <= maxDist && dEye > 0.01) {
                RayTraceResult hitEye = world.rayTraceBlocks(eye, fromEye.normalize(), dEye, FluidCollisionMode.NEVER, true);
                if (hitEye == null || hitEye.getHitBlock() == null) {
                    clearRays++;
                    continue;
                } else {
                    double hitDistToBlock = hitEye.getHitPosition().distance(blockCenterVec);
                    if (hitDistToBlock <= 1.25) {
                        clearRays++;
                        continue;
                    }
                }
            }

            // Fallback check from chest
            Vector fromChest = sampleOrigin.toVector().subtract(chest.toVector());
            double dChest = fromChest.length();
            if (dChest <= maxDist && dChest > 0.01) {
                RayTraceResult hitChest = world.rayTraceBlocks(chest, fromChest.normalize(), dChest, FluidCollisionMode.NEVER, true);
                if (hitChest == null || hitChest.getHitBlock() == null) {
                    clearRays++;
                } else {
                    double hitDistToBlock = hitChest.getHitPosition().distance(blockCenterVec);
                    if (hitDistToBlock <= 1.25) {
                        clearRays++;
                    }
                }
            }
        }
        return (float) clearRays / (float) BLOCK_SAMPLE_OFFSETS.length;
    }

    private static AcousticProfile findAcousticPath(World world, Location start, Location eye, Location chest, double directDist, int maxRange) {
        AcousticSearchContext ctx = SEARCH_CONTEXT.get();
        ctx.reset();
        Long2FloatOpenHashMap passabilityCache = ctx.passabilityCache;
        Long2FloatOpenHashMap bestG = ctx.bestG;
        PriorityQueue<PathNode> openSet = ctx.openSet;

        int startBlockX = start.getBlockX();
        int startBlockY = start.getBlockY();
        int startBlockZ = start.getBlockZ();

        double startX = start.getX();
        double startY = start.getY();
        double startZ = start.getZ();

        double eyeX = eye.getX();
        double eyeY = eye.getY();
        double eyeZ = eye.getZ();

        double chestX = chest.getX();
        double chestY = chest.getY();
        double chestZ = chest.getZ();

        List<Long> seedKeys = new ArrayList<>(7);

        Block startBlock = world.getBlockAt(startBlockX, startBlockY, startBlockZ);
        float startPass = calculateAcousticPassability(startBlock);
        passabilityCache.put(Block.getBlockKey(startBlockX, startBlockY, startBlockZ), startPass);

        if (startPass > 0.0f || isAcousticFixture(startBlock)) {
            seedKeys.add(Block.getBlockKey(startBlockX, startBlockY, startBlockZ));
        }

        for (int i = 0; i < 6; i++) { // Only 6 cardinal directions for initial seeds
            int[] d = A_STAR_DIRS[i];
            int sx = startBlockX + d[0];
            int sy = startBlockY + d[1];
            int sz = startBlockZ + d[2];
            long sKey = Block.getBlockKey(sx, sy, sz);

            Block neighbor = world.getBlockAt(sx, sy, sz);
            float neighborPass = calculateAcousticPassability(neighbor);
            passabilityCache.put(sKey, neighborPass);

            if (neighborPass > 0.0f || isAcousticFixture(neighbor)) {
                seedKeys.add(sKey);
            }
        }

        // Encased in solid blocks with zero air openings: total silence
        if (seedKeys.isEmpty()) {
            return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        for (long seedKey : seedKeys) {
            int sx = Block.getBlockKeyX(seedKey);
            int sy = Block.getBlockKeyY(seedKey);
            int sz = Block.getBlockKeyZ(seedKey);

            double sdxEye = eyeX - (sx + 0.5);
            double sdyEye = eyeY - (sy + 0.5);
            double sdzEye = eyeZ - (sz + 0.5);
            double sEyeSq = sdxEye * sdxEye + sdyEye * sdyEye + sdzEye * sdzEye;

            double sdyChest = chestY - (sy + 0.5);
            double sChestSq = sdxEye * sdxEye + sdyChest * sdyChest + sdzEye * sdzEye;

            float seedH = (float) Math.sqrt(Math.min(sEyeSq, sChestSq));
            openSet.add(new PathNode(seedKey, 0.0f, seedH, -1L, 0, 1.0f));
            bestG.put(seedKey, 0.0f);
        }

        int maxSearchNodes = 1200;
        int examined = 0;

        long bestDirectPortalKey = -1L;
        float bestDirectPathDist = Float.MAX_VALUE;
        int bestDirectBends = 0;
        float bestDirectDoorPenalty = 1.0f;

        double searchRadiusSq = (double) (maxRange + 4) * (maxRange + 4);
        int minY = Math.min(start.getBlockY(), eye.getBlockY()) - 3;
        int maxY = Math.max(start.getBlockY(), eye.getBlockY()) + 3;

        while (!openSet.isEmpty() && examined < maxSearchNodes) {
            PathNode cur = openSet.poll();
            if (cur == null) break;

            if (cur.gCost > bestG.get(cur.key)) {
                continue;
            }

            // OPTIMIZATION: If the minimum possible path from this node (fCost) is already >= bestDirectPathDist,
            // no remaining node in the queue (all of which have fCost >= cur.fCost) can ever beat bestDirectPathDist!
            if (cur.fCost >= bestDirectPathDist) {
                break;
            }
            examined++;

            int cx = Block.getBlockKeyX(cur.key);
            int cy = Block.getBlockKeyY(cur.key);
            int cz = Block.getBlockKeyZ(cur.key);

            double nodeCenterX = cx + 0.5;
            double nodeCenterY = cy + 0.5;
            double nodeCenterZ = cz + 0.5;

            double dxEye = eyeX - nodeCenterX;
            double dyEye = eyeY - nodeCenterY;
            double dzEye = eyeZ - nodeCenterZ;
            double distToEye = Math.sqrt(dxEye * dxEye + dyEye * dyEye + dzEye * dzEye);
            float totalPathDist = cur.gCost + (float) distToEye;

            // OPTIMIZATION: Only trace rays if this node could possibly beat the best portal found so far
            if (totalPathDist < bestDirectPathDist && totalPathDist <= (maxRange + 4)) {
                Location curCenter = new Location(world, nodeCenterX, nodeCenterY, nodeCenterZ);
                Vector toEye = new Vector(dxEye, dyEye, dzEye);

                // Check direct line of sight through open air to eye level or chest level
                // Sound CANNOT pass through solid blocks/walls - line of sight must be completely clear
                boolean visible = false;
                RayTraceResult hitEye = world.rayTraceBlocks(curCenter, toEye.normalize(), distToEye, FluidCollisionMode.NEVER, true);
                if (hitEye == null || hitEye.getHitBlock() == null) {
                    visible = true;
                } else {
                    double dxChest = chestX - nodeCenterX;
                    double dyChest = chestY - nodeCenterY;
                    double dzChest = chestZ - nodeCenterZ;
                    double distToChest = Math.sqrt(dxChest * dxChest + dyChest * dyChest + dzChest * dzChest);
                    Vector toChest = new Vector(dxChest, dyChest, dzChest);
                    RayTraceResult hitChest = world.rayTraceBlocks(curCenter, toChest.normalize(), distToChest, FluidCollisionMode.NEVER, true);
                    if (hitChest == null || hitChest.getHitBlock() == null) {
                        visible = true;
                    }
                }

                if (visible) {
                    bestDirectPathDist = totalPathDist;
                    bestDirectPortalKey = cur.key;
                    bestDirectBends = cur.bends;
                    bestDirectDoorPenalty = cur.doorPenalty;

                    if (totalPathDist <= directDist * 1.15) {
                        break; // Optimal direct path found
                    }
                }
            }

            // Expand 18 3D directions (including stair and slope diagonals)
            for (int i = 0; i < 18; i++) {
                int[] d = A_STAR_DIRS[i];
                int nx = cx + d[0];
                int ny = cy + d[1];
                int nz = cz + d[2];

                if (ny < minY || ny > maxY) {
                    continue; // Stay within relevant vertical slice
                }

                double dx = (nx + 0.5) - startX;
                double dy = (ny + 0.5) - startY;
                double dz = (nz + 0.5) - startZ;
                if ((dx * dx + dy * dy + dz * dz) > searchRadiusSq) {
                    continue;
                }

                float stepDist = A_STAR_STEP_DIST[i];
                float newGCost = cur.gCost + stepDist;
                long nKey = Block.getBlockKey(nx, ny, nz);

                if (newGCost >= bestG.get(nKey)) {
                    continue;
                }

                // Calculate admissible heuristic distance to listener
                double ndxEye = eyeX - (nx + 0.5);
                double ndyEye = eyeY - (ny + 0.5);
                double ndzEye = eyeZ - (nz + 0.5);
                double ndEyeSq = ndxEye * ndxEye + ndyEye * ndyEye + ndzEye * ndzEye;

                double ndyChest = chestY - (ny + 0.5);
                double ndChestSq = ndxEye * ndxEye + ndyChest * ndyChest + ndzEye * ndzEye;

                float h = (float) Math.sqrt(Math.min(ndEyeSq, ndChestSq));
                float newFCost = newGCost + h;

                // Prune branches that are already guaranteed to be worse than bestDirectPathDist
                if (newFCost >= bestDirectPathDist) {
                    continue;
                }

                // Check destination passability FIRST: if target is solid, skip corner-cutting check
                float passability = getPassability(world, nx, ny, nz, passabilityCache);
                if (passability <= 0.0f) {
                    continue;
                }

                // Prevent diagonal corner cutting through seams between solid blocks
                if (d[0] != 0 && d[2] != 0) { // Horizontal diagonal
                    if (getPassability(world, cx + d[0], cy, cz, passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy, cz + d[2], passabilityCache) <= 0.0f) {
                        continue; // Both orthogonal neighbors solid: sealed corner
                    }
                } else if (d[0] != 0 && d[1] != 0) { // X-Y slope diagonal
                    if (getPassability(world, cx + d[0], cy, cz, passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy + d[1], cz, passabilityCache) <= 0.0f) {
                        continue; // Wall and floor/ceiling solid: sealed seam
                    }
                } else if (d[2] != 0 && d[1] != 0) { // Z-Y slope diagonal
                    if (getPassability(world, cx, cy, cz + d[2], passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy + d[1], cz, passabilityCache) <= 0.0f) {
                        continue; // Wall and floor/ceiling solid: sealed seam
                    }
                }

                int newBends = cur.bends;
                if (cur.parentKey != -1L) {
                    int px = Block.getBlockKeyX(cur.parentKey);
                    int py = Block.getBlockKeyY(cur.parentKey);
                    int pz = Block.getBlockKeyZ(cur.parentKey);
                    int prevDx = cx - px;
                    int prevDy = cy - py;
                    int prevDz = cz - pz;
                    if (prevDx != d[0] || prevDy != d[1] || prevDz != d[2]) {
                        newBends++;
                    }
                }

                float newDoorPenalty = cur.doorPenalty * passability;

                bestG.put(nKey, newGCost);
                openSet.add(new PathNode(nKey, newGCost, newFCost, cur.key, newBends, newDoorPenalty));
            }
        }

        // Direct portal found (sound escapes through open door, window opening, balcony, or stairwell)
        if (bestDirectPortalKey != -1L) {
            int px = Block.getBlockKeyX(bestDirectPortalKey);
            int py = Block.getBlockKeyY(bestDirectPortalKey);
            int pz = Block.getBlockKeyZ(bestDirectPortalKey);
            Location portalLoc = new Location(world, px + 0.5, py + 0.5, pz + 0.5);

            float closeness = Math.max(0.0f, 1.0f - (bestDirectPathDist / maxRange));
            float diffraction = Math.max(0.20f, 1.0f - (bestDirectBends * 0.15f)) * bestDirectDoorPenalty;
            float finalVol = closeness * diffraction;

            float pitchModifier = 1.0f;
            if (bestDirectDoorPenalty < 0.9f || bestDirectBends >= 2) {
                pitchModifier = 0.9439f; // 1 semitone down for multiple bends or closed doors
            } else if (bestDirectBends == 1) {
                pitchModifier = 0.9715f; // half semitone down
            }
            return new AcousticProfile(portalLoc, finalVol, pitchModifier, true, PropagationMode.PORTAL, 0.0f);
        }

        // Complete isolation: No air path connects player to sound source through any opening
        return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
    }

    /**
     * Identifies tiny decorative attachments and props that sound naturally wraps around
     * (levers, lightning rods, end rods, heads/skulls, torches, lanterns, buttons, bells, tripwires).
     * Structural blocks (walls, glass, stairs, slabs, fences, gates, doors) are NOT fixtures.
     */
    public static boolean isAcousticFixture(Block block) {
        return block != null && ACOUSTIC_FIXTURES.contains(block.getType());
    }

    private static float getPassability(World world, int x, int y, int z, Long2FloatOpenHashMap cache) {
        long key = Block.getBlockKey(x, y, z);
        float cached = cache.get(key);
        if (cached >= 0.0f) {
            return cached;
        }
        Block block = world.getBlockAt(x, y, z);
        float p = calculateAcousticPassability(block);
        cache.put(key, p);
        return p;
    }

    private static float calculateAcousticPassability(Block block) {
        if (block == null) return 0.0f;
        Material mat = block.getType();
        if (mat.isAir()) {
            return 1.0f;
        }
        if (block.isPassable()) {
            return 1.0f;
        }

        // Only inspect BlockData if it can be an Openable door or trapdoor
        if (Tag.DOORS.isTagged(mat) || Tag.TRAPDOORS.isTagged(mat)) {
            BlockData data = block.getBlockData();
            if (data instanceof Openable openable) {
                if (openable.isOpen()) {
                    return 1.0f;
                }
                if (Tag.WOODEN_DOORS.isTagged(mat) || Tag.WOODEN_TRAPDOORS.isTagged(mat)) {
                    return 0.35f; // Closed wooden door allows sound path with muffling
                }
                return 0.0f; // Iron door blocks air flow completely
            }
        }

        // All other solid blocks (stone, wood planks, glass, stairs, slabs, fences, walls, etc.) completely block sound path
        return 0.0f;
    }

    private static double distance(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
