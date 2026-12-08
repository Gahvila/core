package net.gahvila.gahvilacore.music.acoustics;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Platform-neutral 3D acoustic simulation engine for MusicBlocks.
 * Uses 7-point volumetric raytraced exposure checks to eliminate sudden loudness spikes,
 * 18-direction 3D A* pathfinding for doorways/windows/stairwells, and diffraction/muffling pitch shifts.
 */
public final class MusicBlockAcousticsCore {

    private MusicBlockAcousticsCore() {}

    public enum PropagationMode {
        DIRECT,
        PORTAL,
        SHADOW,
        ISOLATED
    }

    public record AcousticProfile(
            SoundLocation soundLocation,
            float volumeMultiplier,
            float pitchModifier,
            boolean isOccluded,
            PropagationMode mode,
            float exposure
    ) {}

    private static final Set<UUID> DEBUG_PLAYERS = ConcurrentHashMap.newKeySet();

    public static boolean toggleDebug(@Nullable UUID uuid) {
        if (uuid == null) {
            return false;
        }
        if (DEBUG_PLAYERS.contains(uuid)) {
            DEBUG_PLAYERS.remove(uuid);
            return false;
        }
        DEBUG_PLAYERS.add(uuid);
        return true;
    }

    public static boolean isDebugging(@Nullable UUID uuid) {
        return uuid != null && DEBUG_PLAYERS.contains(uuid);
    }

    public static void clearDebug(@Nullable UUID uuid) {
        if (uuid != null) {
            DEBUG_PLAYERS.remove(uuid);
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
            {1, 0, 0}, {-1, 0, 0},
            {0, 1, 0}, {0, -1, 0},
            {0, 0, 1}, {0, 0, -1},
            {1, 0, 1}, {1, 0, -1}, {-1, 0, 1}, {-1, 0, -1},
            {1, -1, 0}, {-1, -1, 0}, {0, -1, 1}, {0, -1, -1},
            {1, 1, 0}, {-1, 1, 0}, {0, 1, 1}, {0, 1, -1}
    };

    private static final float[] A_STAR_STEP_DIST = new float[18];

    static {
        for (int i = 0; i < A_STAR_DIRS.length; i++) {
            int[] d = A_STAR_DIRS[i];
            A_STAR_STEP_DIST[i] = (float) Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        }
    }

    // 64-bit Minecraft block-coordinate packing: X (26 bits) | Z (26 bits) | Y (12 bits)
    private static long packBlockKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
                | (((long) z & 0x3FFFFFFL) << 12)
                | ((long) y & 0xFFFL);
    }

    private static int unpackX(long key) {
        return (int) (key >> 38);
    }

    private static int unpackY(long key) {
        return (int) ((key << 52) >> 52);
    }

    private static int unpackZ(long key) {
        return (int) ((key << 26) >> 38);
    }

    /**
     * Lightweight primitive long -> float open-addressing hash map (zero boxing, zero external deps).
     */
    private static final class LongFloatMap {
        private static final long EMPTY = Long.MIN_VALUE;
        private long[] keys;
        private float[] values;
        private int mask;
        private int size;
        private int threshold;
        private final float defaultValue;

        LongFloatMap(int initialCapacity, float defaultValue) {
            int cap = 1;
            while (cap < Math.max(16, initialCapacity * 2)) {
                cap <<= 1;
            }
            this.keys = new long[cap];
            this.values = new float[cap];
            Arrays.fill(this.keys, EMPTY);
            this.mask = cap - 1;
            this.threshold = (int) (cap * 0.65f);
            this.defaultValue = defaultValue;
        }

        void clear() {
            if (size > 0) {
                Arrays.fill(keys, EMPTY);
                size = 0;
            }
        }

        float get(long key) {
            long k = key == EMPTY ? EMPTY + 1 : key;
            int idx = mix(k) & mask;
            while (true) {
                long cur = keys[idx];
                if (cur == EMPTY) {
                    return defaultValue;
                }
                if (cur == k) {
                    return values[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        void put(long key, float value) {
            long k = key == EMPTY ? EMPTY + 1 : key;
            if (size >= threshold) {
                rehash();
            }
            int idx = mix(k) & mask;
            while (true) {
                long cur = keys[idx];
                if (cur == EMPTY) {
                    keys[idx] = k;
                    values[idx] = value;
                    size++;
                    return;
                }
                if (cur == k) {
                    values[idx] = value;
                    return;
                }
                idx = (idx + 1) & mask;
            }
        }

        private void rehash() {
            long[] oldKeys = keys;
            float[] oldVals = values;
            int newCap = oldKeys.length << 1;
            keys = new long[newCap];
            values = new float[newCap];
            Arrays.fill(keys, EMPTY);
            mask = newCap - 1;
            threshold = (int) (newCap * 0.65f);
            size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                long k = oldKeys[i];
                if (k != EMPTY) {
                    put(k, oldVals[i]);
                }
            }
        }

        private static int mix(long z) {
            z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
            z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
            return (int) (z ^ (z >>> 33));
        }
    }

    private static final class PathNode implements Comparable<PathNode> {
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

    private static final class AcousticSearchContext {
        final LongFloatMap passabilityCache = new LongFloatMap(512, -1.0f);
        final LongFloatMap bestG = new LongFloatMap(1024, Float.MAX_VALUE);
        final PriorityQueue<PathNode> openSet = new PriorityQueue<>(256);

        void reset() {
            passabilityCache.clear();
            bestG.clear();
            openSet.clear();
        }
    }

    private static final ThreadLocal<AcousticSearchContext> SEARCH_CONTEXT =
            ThreadLocal.withInitial(AcousticSearchContext::new);

    /**
     * Checks whether a Minecraft block key/name corresponds to a decorative acoustic fixture
     * (levers, rods, heads/skulls, torches, lanterns, buttons, bells, tripwire hooks, conduits).
     */
    public static boolean isAcousticFixtureKey(@Nullable String blockNameOrKey) {
        if (blockNameOrKey == null || blockNameOrKey.isEmpty()) {
            return false;
        }
        String upper = blockNameOrKey;
        int colon = upper.indexOf(':');
        if (colon >= 0) {
            upper = upper.substring(colon + 1);
        }
        upper = upper.toUpperCase(java.util.Locale.ROOT);
        if (upper.equals("LEVER")
                || upper.equals("END_ROD")
                || upper.equals("LIGHTNING_ROD")
                || upper.equals("TRIPWIRE_HOOK")
                || upper.equals("BELL")
                || upper.equals("CONDUIT")) {
            return true;
        }
        return upper.contains("HEAD")
                || upper.contains("SKULL")
                || upper.contains("TORCH")
                || upper.contains("LANTERN")
                || upper.contains("BUTTON");
    }

    /**
     * Calculates the acoustic profile for a listener relative to a music block.
     */
    public static AcousticProfile calculateAcoustics(
            @Nullable AcousticWorldView world,
            double blockX, double blockY, double blockZ,
            double eyeX, double eyeY, double eyeZ,
            double chestX, double chestY, double chestZ,
            int maxRange
    ) {
        String worldName = world != null ? world.worldName() : "";
        SoundLocation start = new SoundLocation(worldName, blockX + 0.5, blockY + 0.5, blockZ + 0.5);
        if (world == null) {
            return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        double dx = eyeX - start.x();
        double dy = eyeY - start.y();
        double dz = eyeZ - start.z();
        double directDist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (directDist <= 0.001) {
            return new AcousticProfile(start, 1.0f, 1.0f, false, PropagationMode.DIRECT, 1.0f);
        }
        if (directDist > (maxRange + 4.0)) {
            return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        float exposure = calculateExposure(world, blockX, blockY, blockZ, eyeX, eyeY, eyeZ, chestX, chestY, chestZ, directDist);
        float directCloseness = (float) Math.max(0.0, 1.0 - (directDist / maxRange));

        // 1. Fully open direct line of sight
        if (exposure >= 0.95f) {
            return new AcousticProfile(start, directCloseness, 1.0f, false, PropagationMode.DIRECT, exposure);
        }

        // 2. Search for acoustic path through openings, doors, and stairwells
        AcousticProfile pathProfile = findAcousticPath(
                world, start, eyeX, eyeY, eyeZ, chestX, chestY, chestZ, directDist, maxRange
        );

        if (exposure <= 0.001f) {
            return pathProfile;
        }

        // 3. Partial visibility: scale direct contribution quadratically by exposure
        float directVol = directCloseness * (exposure * exposure);
        float portalVol = pathProfile.volumeMultiplier();

        float finalVol = Math.max(directVol, portalVol);
        float pitch = (exposure >= 0.6f) ? 1.0f : pathProfile.pitchModifier();
        SoundLocation chosenLoc = (exposure >= 0.6f) ? start : pathProfile.soundLocation();
        PropagationMode chosenMode = (exposure >= 0.6f) ? PropagationMode.DIRECT : pathProfile.mode();

        return new AcousticProfile(chosenLoc, finalVol, pitch, exposure < 0.95f, chosenMode, exposure);
    }

    private static float calculateExposure(
            AcousticWorldView world,
            double bx, double by, double bz,
            double eyeX, double eyeY, double eyeZ,
            double chestX, double chestY, double chestZ,
            double maxDist
    ) {
        double centerX = bx + 0.5;
        double centerY = by + 0.5;
        double centerZ = bz + 0.5;

        int clearRays = 0;
        for (double[] offset : BLOCK_SAMPLE_OFFSETS) {
            double sx = bx + offset[0];
            double sy = by + offset[1];
            double sz = bz + offset[2];

            double dEye = distance(eyeX, eyeY, eyeZ, sx, sy, sz);
            if (dEye <= maxDist && dEye > 0.01) {
                if (world.isRayClear(eyeX, eyeY, eyeZ, sx, sy, sz, centerX, centerY, centerZ, 1.25)) {
                    clearRays++;
                    continue;
                }
            }

            double dChest = distance(chestX, chestY, chestZ, sx, sy, sz);
            if (dChest <= maxDist && dChest > 0.01) {
                if (world.isRayClear(chestX, chestY, chestZ, sx, sy, sz, centerX, centerY, centerZ, 1.25)) {
                    clearRays++;
                }
            }
        }
        return (float) clearRays / (float) BLOCK_SAMPLE_OFFSETS.length;
    }

    private static AcousticProfile findAcousticPath(
            AcousticWorldView world,
            SoundLocation start,
            double eyeX, double eyeY, double eyeZ,
            double chestX, double chestY, double chestZ,
            double directDist,
            int maxRange
    ) {
        AcousticSearchContext ctx = SEARCH_CONTEXT.get();
        ctx.reset();
        LongFloatMap passabilityCache = ctx.passabilityCache;
        LongFloatMap bestG = ctx.bestG;
        PriorityQueue<PathNode> openSet = ctx.openSet;

        int startBlockX = (int) Math.floor(start.x());
        int startBlockY = (int) Math.floor(start.y());
        int startBlockZ = (int) Math.floor(start.z());

        double startX = start.x();
        double startY = start.y();
        double startZ = start.z();

        List<Long> seedKeys = new ArrayList<>(7);

        long startKey = packBlockKey(startBlockX, startBlockY, startBlockZ);
        float startPass = world.getAcousticPassability(startBlockX, startBlockY, startBlockZ);
        passabilityCache.put(startKey, startPass);
        if (startPass > 0.0f || world.isAcousticFixture(startBlockX, startBlockY, startBlockZ)) {
            seedKeys.add(startKey);
        }

        for (int i = 0; i < 6; i++) {
            int[] d = A_STAR_DIRS[i];
            int sx = startBlockX + d[0];
            int sy = startBlockY + d[1];
            int sz = startBlockZ + d[2];
            long sKey = packBlockKey(sx, sy, sz);

            float neighborPass = world.getAcousticPassability(sx, sy, sz);
            passabilityCache.put(sKey, neighborPass);
            if (neighborPass > 0.0f || world.isAcousticFixture(sx, sy, sz)) {
                seedKeys.add(sKey);
            }
        }

        if (seedKeys.isEmpty()) {
            return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }

        for (long seedKey : seedKeys) {
            int sx = unpackX(seedKey);
            int sy = unpackY(seedKey);
            int sz = unpackZ(seedKey);

            double sdxEye = eyeX - (sx + 0.5);
            double sdyEye = eyeY - (sy + 0.5);
            double sdzEye = eyeZ - (sz + 0.5);
            double sEyeSq = sdxEye * sdxEye + sdyEye * sdyEye + sdzEye * sdzEye;

            double sdyChest = chestY - (sy + 0.5);
            double sChestSq = sdxEye * sdxEye + sdyChest * sdyChest + sdzEye * sdzEye;

            float seedH = (float) Math.sqrt(Math.min(sEyeSq, sChestSq));
            openSet.add(new PathNode(seedKey, 0.0f, seedH, Long.MIN_VALUE, 0, 1.0f));
            bestG.put(seedKey, 0.0f);
        }

        int maxSearchNodes = 1200;
        int examined = 0;

        long bestDirectPortalKey = Long.MIN_VALUE;
        float bestDirectPathDist = Float.MAX_VALUE;
        int bestDirectBends = 0;
        float bestDirectDoorPenalty = 1.0f;

        double searchRadiusSq = (double) (maxRange + 4) * (maxRange + 4);
        int eyeBlockY = (int) Math.floor(eyeY);
        int minY = Math.min(startBlockY, eyeBlockY) - 3;
        int maxY = Math.max(startBlockY, eyeBlockY) + 3;

        while (!openSet.isEmpty() && examined < maxSearchNodes) {
            PathNode cur = openSet.poll();
            if (cur == null) break;

            if (cur.gCost > bestG.get(cur.key)) {
                continue;
            }
            if (cur.fCost >= bestDirectPathDist) {
                break;
            }
            examined++;

            int cx = unpackX(cur.key);
            int cy = unpackY(cur.key);
            int cz = unpackZ(cur.key);

            double nodeCenterX = cx + 0.5;
            double nodeCenterY = cy + 0.5;
            double nodeCenterZ = cz + 0.5;

            double distToEye = distance(nodeCenterX, nodeCenterY, nodeCenterZ, eyeX, eyeY, eyeZ);
            float totalPathDist = cur.gCost + (float) distToEye;

            if (totalPathDist < bestDirectPathDist && totalPathDist <= (maxRange + 4)) {
                boolean visible = world.isRayClear(nodeCenterX, nodeCenterY, nodeCenterZ, eyeX, eyeY, eyeZ, 0, 0, 0, 0.0)
                        || world.isRayClear(nodeCenterX, nodeCenterY, nodeCenterZ, chestX, chestY, chestZ, 0, 0, 0, 0.0);

                if (visible) {
                    bestDirectPathDist = totalPathDist;
                    bestDirectPortalKey = cur.key;
                    bestDirectBends = cur.bends;
                    bestDirectDoorPenalty = cur.doorPenalty;

                    if (totalPathDist <= directDist * 1.15) {
                        break;
                    }
                }
            }

            for (int i = 0; i < 18; i++) {
                int[] d = A_STAR_DIRS[i];
                int nx = cx + d[0];
                int ny = cy + d[1];
                int nz = cz + d[2];

                if (ny < minY || ny > maxY) {
                    continue;
                }

                double dx = (nx + 0.5) - startX;
                double dy = (ny + 0.5) - startY;
                double dz = (nz + 0.5) - startZ;
                if ((dx * dx + dy * dy + dz * dz) > searchRadiusSq) {
                    continue;
                }

                float newGCost = cur.gCost + A_STAR_STEP_DIST[i];
                long nKey = packBlockKey(nx, ny, nz);

                if (newGCost >= bestG.get(nKey)) {
                    continue;
                }

                double ndxEye = eyeX - (nx + 0.5);
                double ndyEye = eyeY - (ny + 0.5);
                double ndzEye = eyeZ - (nz + 0.5);
                double ndEyeSq = ndxEye * ndxEye + ndyEye * ndyEye + ndzEye * ndzEye;

                double ndyChest = chestY - (ny + 0.5);
                double ndChestSq = ndxEye * ndxEye + ndyChest * ndyChest + ndzEye * ndzEye;

                float h = (float) Math.sqrt(Math.min(ndEyeSq, ndChestSq));
                float newFCost = newGCost + h;

                if (newFCost >= bestDirectPathDist) {
                    continue;
                }

                float passability = getPassability(world, nx, ny, nz, passabilityCache);
                if (passability <= 0.0f) {
                    continue;
                }

                // Prevent diagonal corner cutting through sealed seams
                if (d[0] != 0 && d[2] != 0) {
                    if (getPassability(world, cx + d[0], cy, cz, passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy, cz + d[2], passabilityCache) <= 0.0f) {
                        continue;
                    }
                } else if (d[0] != 0 && d[1] != 0) {
                    if (getPassability(world, cx + d[0], cy, cz, passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy + d[1], cz, passabilityCache) <= 0.0f) {
                        continue;
                    }
                } else if (d[2] != 0 && d[1] != 0) {
                    if (getPassability(world, cx, cy, cz + d[2], passabilityCache) <= 0.0f
                            && getPassability(world, cx, cy + d[1], cz, passabilityCache) <= 0.0f) {
                        continue;
                    }
                }

                int newBends = cur.bends;
                if (cur.parentKey != Long.MIN_VALUE) {
                    int px = unpackX(cur.parentKey);
                    int py = unpackY(cur.parentKey);
                    int pz = unpackZ(cur.parentKey);
                    if ((cx - px) != d[0] || (cy - py) != d[1] || (cz - pz) != d[2]) {
                        newBends++;
                    }
                }

                float newDoorPenalty = cur.doorPenalty * passability;
                bestG.put(nKey, newGCost);
                openSet.add(new PathNode(nKey, newGCost, newFCost, cur.key, newBends, newDoorPenalty));
            }
        }

        if (bestDirectPortalKey != Long.MIN_VALUE) {
            int px = unpackX(bestDirectPortalKey);
            int py = unpackY(bestDirectPortalKey);
            int pz = unpackZ(bestDirectPortalKey);
            SoundLocation portalLoc = new SoundLocation(world.worldName(), px + 0.5, py + 0.5, pz + 0.5);

            float closeness = Math.max(0.0f, 1.0f - (bestDirectPathDist / maxRange));
            float diffraction = Math.max(0.20f, 1.0f - (bestDirectBends * 0.15f)) * bestDirectDoorPenalty;
            float finalVol = closeness * diffraction;

            float pitchModifier = 1.0f;
            if (bestDirectDoorPenalty < 0.9f || bestDirectBends >= 2) {
                pitchModifier = 0.9439f; // 1 semitone down
            } else if (bestDirectBends == 1) {
                pitchModifier = 0.9715f; // half semitone down
            }
            return new AcousticProfile(portalLoc, finalVol, pitchModifier, true, PropagationMode.PORTAL, 0.0f);
        }

        return new AcousticProfile(start, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
    }

    private static float getPassability(AcousticWorldView world, int x, int y, int z, LongFloatMap cache) {
        long key = packBlockKey(x, y, z);
        float cached = cache.get(key);
        if (cached >= 0.0f) {
            return cached;
        }
        float p = world.getAcousticPassability(x, y, z);
        cache.put(key, p);
        return p;
    }

    private static double distance(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
