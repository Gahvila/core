package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Stair-, slab-, multi-layer-snow-, and door-aware 3D Grid A* pathfinder with
 * line-of-sight string-pulling and resting-clearance checks for companion pets.
 */
public final class PetPathfinder {

    private static final double PET_HEADROOM = 1.05;
    public static final double WATER_SWIM_OFFSET = 0.45;

    public record Waypoint(double x, double y, double z) {}

    private static final int[][] DIRS_8 = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private static final class Node {
        final int x;
        final int yKey;
        final int z;
        final double surfY;
        final double g;
        final double f;
        final @Nullable Node parent;

        Node(int x, int yKey, int z, double surfY, double g, double f, @Nullable Node parent) {
            this.x = x;
            this.yKey = yKey;
            this.z = z;
            this.surfY = surfY;
            this.g = g;
            this.f = f;
            this.parent = parent;
        }

        double f() {
            return f;
        }
    }

    private PetPathfinder() {}

    public static @Nullable List<Waypoint> findPathAStar(
            ImpostorWorldView world,
            double startX,
            double startY,
            double startZ,
            double goalX,
            double goalY,
            double goalZ,
            double goalTolerance,
            int maxExpansions
    ) {
        int sx = (int) Math.floor(startX);
        int sz = (int) Math.floor(startZ);
        double startSurf = findWalkableSurfaceAt(world, sx, startY, sz);
        double sY = !Double.isNaN(startSurf) ? startSurf : startY;
        int sKey = quantizeYKey(sY);

        int gx = (int) Math.floor(goalX);
        int gz = (int) Math.floor(goalZ);
        double goalSurf = findWalkableSurfaceAt(world, gx, goalY, gz);
        double gY = !Double.isNaN(goalSurf) ? goalSurf : goalY;

        double tolSq = goalTolerance * goalTolerance;
        if ((sx - gx) * (sx - gx) + (sz - gz) * (sz - gz) <= tolSq && Math.abs(sY - gY) <= 0.85) {
            return List.of();
        }

        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<Long, Double> bestG = new HashMap<>(512);

        Node startNode = new Node(sx, sKey, sz, sY, 0.0, heuristic(sx, sY, sz, gx, gY, gz), null);
        open.add(startNode);
        bestG.put(packCell(sx, sKey, sz), 0.0);

        Node closest = startNode;
        final double startScore = (sx - gx) * (sx - gx) + (sz - gz) * (sz - gz) + (sY - gY) * (sY - gY) * 2.5;
        double closestScore = startScore;

        int expanded = 0;
        while (!open.isEmpty() && expanded < maxExpansions) {
            Node cur = open.poll();
            long cKey = packCell(cur.x, cur.yKey, cur.z);
            Double knownG = bestG.get(cKey);
            if (knownG != null && cur.g > knownG + 1e-6) {
                continue;
            }
            expanded++;

            double dSq = (cur.x - gx) * (cur.x - gx) + (cur.z - gz) * (cur.z - gz);
            if (dSq <= tolSq && Math.abs(cur.surfY - gY) <= 0.85) {
                return smoothPath(world, reconstructWaypoints(cur));
            }
            double score3D = dSq + (cur.surfY - gY) * (cur.surfY - gY) * 2.5;
            if (score3D < closestScore) {
                closestScore = score3D;
                closest = cur;
            }

            for (int[] d : DIRS_8) {
                int nx = cur.x + d[0];
                int nz = cur.z + d[1];
                if (!world.isChunkLoaded(nx, nz)) continue;

                double nextSurf = findWalkableSurfaceAt(world, nx, cur.surfY, nz);
                if (Double.isNaN(nextSurf)) continue;

                double dy = nextSurf - cur.surfY;
                boolean diag = (d[0] != 0 && d[1] != 0);
                if (diag) {
                    double sideA = findWalkableSurfaceAt(world, cur.x + d[0], cur.surfY, cur.z);
                    double sideB = findWalkableSurfaceAt(world, cur.x, cur.surfY, cur.z + d[1]);
                    double maxAllowedSide = Math.max(cur.surfY, nextSurf) + 0.55;
                    if (Double.isNaN(sideA) || Double.isNaN(sideB)
                            || sideA > maxAllowedSide || sideB > maxAllowedSide
                            || sideA < cur.surfY - 1.25 || sideB < cur.surfY - 1.25) {
                        continue;
                    }
                }

                if (dy > 0.55) {
                    int jumpCeilY = (int) Math.floor(nextSurf + PET_HEADROOM);
                    if (!world.isHeadPassable(cur.x, jumpCeilY, cur.z)) {
                        continue;
                    }
                }

                double stepCost = diag ? 1.414 : 1.0;
                if (dy > 0.55) {
                    stepCost += 0.35;
                } else if (dy > 0.05) {
                    stepCost += 0.10;
                } else if (dy < -0.55) {
                    stepCost += 0.20 * Math.abs(dy);
                }

                int floorY = (int) Math.floor(nextSurf - 0.05);
                if (world.isWater(nx, (int) Math.floor(nextSurf), nz)) {
                    stepCost += 0.90;
                } else if (world.isPreferredPathFloor(nx, floorY, nz)) {
                    stepCost *= 0.94;
                }

                int waistY = (int) Math.floor(nextSurf + 0.35);
                if (!world.isHeadPassable(nx + 1, waistY, nz)
                        || !world.isHeadPassable(nx - 1, waistY, nz)
                        || !world.isHeadPassable(nx, waistY, nz + 1)
                        || !world.isHeadPassable(nx, waistY, nz - 1)) {
                    stepCost += 0.18;
                }

                int nyKey = quantizeYKey(nextSurf);
                double ng = cur.g + stepCost;
                long nKey = packCell(nx, nyKey, nz);
                Double prevG = bestG.get(nKey);
                if (prevG != null && ng >= prevG - 1e-6) {
                    continue;
                }
                bestG.put(nKey, ng);
                double nf = ng + heuristic(nx, nextSurf, nz, gx, gY, gz);
                open.add(new Node(nx, nyKey, nz, nextSurf, ng, nf, cur));
            }
        }

        if (closest != startNode && (closest.x != sx || closest.z != sz) && closestScore < startScore - 0.5) {
            return smoothPath(world, reconstructWaypoints(closest));
        }
        return null;
    }

    public static double findWalkableSurfaceAt(ImpostorWorldView world, int bx, double refY, int bz) {
        if (!world.isChunkLoaded(bx, bz)) return Double.NaN;
        int baseSupportY = (int) Math.floor(refY - 0.05);
        double bestY = Double.NaN;
        double bestDiff = Double.POSITIVE_INFINITY;
        for (int dy = 2; dy >= -3; dy--) {
            double surfY = getExactStandableSurfaceY(world, bx, baseSupportY + dy, bz);
            if (Double.isNaN(surfY)) continue;
            double delta = surfY - refY;
            if (delta <= 1.28 && delta >= -2.50) {
                if (!hasVerticalTransitionClearance(world, bx, bz, refY, surfY)) {
                    continue;
                }
                double abs = Math.abs(delta);
                if (abs < bestDiff) {
                    bestDiff = abs;
                    bestY = surfY;
                }
            }
        }
        return bestY;
    }

    public static double getExactStandableSurfaceY(ImpostorWorldView world, int bx, int supportY, int bz) {
        if (!world.isChunkLoaded(bx, bz)) return Double.NaN;
        double topH = world.getWalkableBlockTopHeight(bx, supportY, bz);
        if (topH <= 0.0) {
            if (isSwimmableWaterSurface(world, bx, supportY, bz)) {
                return supportY + WATER_SWIM_OFFSET;
            }
            return Double.NaN;
        }
        double surfY = supportY + topH;
        if (world.isSnowOrCarpetOverlay(bx, supportY, bz)
                && world.getWalkableBlockTopHeight(bx, supportY - 1, bz) <= 0.0) {
            return Double.NaN;
        }
        if (world.getWalkableBlockTopHeight(bx, supportY + 1, bz) > 0.0) {
            return Double.NaN;
        }
        int startCheckY = (int) Math.floor(surfY - 0.01) + 1;
        int headBlockY = (int) Math.floor(surfY + PET_HEADROOM);
        for (int y = startCheckY; y <= headBlockY; y++) {
            if (!world.isHeadPassable(bx, y, bz)) {
                return Double.NaN;
            }
        }
        return surfY;
    }

    public static boolean isSwimmableWaterSurface(ImpostorWorldView world, int bx, int waterY, int bz) {
        if (!world.isChunkLoaded(bx, bz)) {
            return false;
        }
        return world.isWater(bx, waterY, bz)
                && !world.isWater(bx, waterY + 1, bz)
                && world.getWalkableBlockTopHeight(bx, waterY + 1, bz) <= 0.0
                && world.isHeadPassable(bx, waterY + 1, bz);
    }

    public static double findWaterSurfaceY(ImpostorWorldView world, int bx, double refY, int bz) {
        if (!world.isChunkLoaded(bx, bz)) {
            return Double.NaN;
        }
        int baseY = (int) Math.floor(refY);
        int[] offsets = {0, 1, -1, 2, 3, 4, -2, 5, 6};
        for (int dy : offsets) {
            if (isSwimmableWaterSurface(world, bx, baseY + dy, bz)) {
                return (baseY + dy) + WATER_SWIM_OFFSET;
            }
        }
        return Double.NaN;
    }

    public static boolean hasVerticalTransitionClearance(
            ImpostorWorldView world,
            int bx,
            int bz,
            double fromY,
            double toY
    ) {
        int startY = (int) Math.floor(toY - 0.01) + 1;
        int hiHeadY = (int) Math.floor(Math.max(fromY, toY) + PET_HEADROOM);
        for (int y = startY; y <= hiHeadY; y++) {
            if (!world.isHeadPassable(bx, y, bz)) {
                return false;
            }
        }
        return true;
    }

    public static double snapToFloor(ImpostorWorldView world, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        if (!world.isChunkLoaded(bx, bz)) {
            return y;
        }
        int baseSupportY = (int) Math.floor(y - 0.05);
        int[] offsets = {0, 1, -1, 2, -2, 3, -3, 4, -4, 5, -5, 6, -6, -7, -8};
        for (int dy : offsets) {
            double surfY = getExactStandableSurfaceY(world, bx, baseSupportY + dy, bz);
            if (!Double.isNaN(surfY)) {
                return surfY;
            }
        }
        return y;
    }

    public static boolean hasBalloonHeadroom(ImpostorWorldView world, double x, double y, double z) {
        int bx = (int) Math.floor(x);
        int by = (int) Math.floor(y + 0.1);
        int bz = (int) Math.floor(z);
        if (!world.isChunkLoaded(bx, bz)) return false;
        for (int dy = 1; dy <= 4; dy++) {
            if (!world.isHeadPassable(bx, by + dy, bz)) {
                return false;
            }
        }
        return true;
    }

    public static float chooseTailSafeYaw(
            ImpostorWorldView world,
            double x,
            double y,
            double z,
            float preferredYawDeg
    ) {
        float bestYaw = preferredYawDeg;
        int bestScore = Integer.MIN_VALUE;
        int baseY = (int) Math.floor(y + 0.15);
        for (int k = 0; k < 8; k++) {
            float candYaw = preferredYawDeg + (k == 0 ? 0f : (k % 2 == 1 ? ((k + 1) / 2) * 45f : -(k / 2) * 45f));
            double rad = Math.toRadians(candYaw);
            double tx1 = x - Math.sin(rad) * 0.90;
            double tz1 = z - Math.cos(rad) * 0.90;
            double tx2 = x - Math.sin(rad) * 1.50;
            double tz2 = z - Math.cos(rad) * 1.50;
            int score = (k == 0) ? 3 : 0;
            if (world.isHeadPassable((int) Math.floor(tx1), baseY, (int) Math.floor(tz1))) {
                score += 6;
            }
            if (world.isHeadPassable((int) Math.floor(tx2), baseY, (int) Math.floor(tz2))) {
                score += 4;
            }
            if (score > bestScore) {
                bestScore = score;
                bestYaw = candYaw;
            }
        }
        return bestYaw;
    }

    private static List<Waypoint> reconstructWaypoints(Node end) {
        List<Waypoint> pts = new ArrayList<>();
        Node cur = end;
        while (cur != null && cur.parent != null) {
            pts.add(new Waypoint(cur.x + 0.5, cur.surfY, cur.z + 0.5));
            cur = cur.parent;
        }
        Collections.reverse(pts);
        return pts;
    }

    private static List<Waypoint> smoothPath(ImpostorWorldView world, List<Waypoint> raw) {
        if (raw.size() <= 2) {
            return raw;
        }
        List<Waypoint> smoothed = new ArrayList<>();
        int anchor = 0;
        smoothed.add(raw.get(0));
        while (anchor < raw.size() - 1) {
            int furthest = anchor + 1;
            int maxLook = Math.min(raw.size() - 1, anchor + 8);
            for (int probe = maxLook; probe > anchor + 1; probe--) {
                if (hasFlatOrGentleLineOfSight(world, raw.get(anchor), raw.get(probe))) {
                    furthest = probe;
                    break;
                }
            }
            smoothed.add(raw.get(furthest));
            anchor = furthest;
        }
        return smoothed;
    }

    public static boolean hasFlatOrGentleLineOfSight(
            ImpostorWorldView world,
            double x0,
            double y0,
            double z0,
            double x1,
            double y1,
            double z1
    ) {
        return hasFlatOrGentleLineOfSight(world, new Waypoint(x0, y0, z0), new Waypoint(x1, y1, z1));
    }

    private static boolean hasFlatOrGentleLineOfSight(ImpostorWorldView world, Waypoint a, Waypoint b) {
        double dx = b.x() - a.x();
        double dz = b.z() - a.z();
        double dist = Math.hypot(dx, dz);
        int steps = Math.max(2, (int) Math.ceil(dist / 0.30));
        double perpX = dist > 0.6 ? (-dz / dist) * 0.25 : 0.0;
        double perpZ = dist > 0.6 ? (dx / dist) * 0.25 : 0.0;
        double curY = a.y();
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            double sx = a.x() + dx * t;
            double sz = a.z() + dz * t;
            double ny = findWalkableSurfaceAt(world, (int) Math.floor(sx), curY, (int) Math.floor(sz));
            if (Double.isNaN(ny) || Math.abs(ny - curY) > 0.58) {
                return false;
            }
            if (dist > 0.6) {
                double ly = findWalkableSurfaceAt(world, (int) Math.floor(sx + perpX), curY, (int) Math.floor(sz + perpZ));
                double ry = findWalkableSurfaceAt(world, (int) Math.floor(sx - perpX), curY, (int) Math.floor(sz - perpZ));
                if (Double.isNaN(ly) || Math.abs(ly - ny) > 0.65
                        || Double.isNaN(ry) || Math.abs(ry - ny) > 0.65) {
                    return false;
                }
            }
            curY = ny;
        }
        return Math.abs(curY - b.y()) <= 0.65;
    }

    private static int quantizeYKey(double surfY) {
        return (int) Math.round(surfY * 2.0);
    }

    private static long packCell(int bx, int yKey, int bz) {
        return (((long) bx & 0x3FFFFFFL) << 38) | (((long) bz & 0x3FFFFFFL) << 12) | (yKey & 0xFFFL);
    }

    private static double heuristic(int x, double y, int z, int gx, double gy, int gz) {
        int dx = Math.abs(x - gx);
        int dz = Math.abs(z - gz);
        return (Math.max(dx, dz) + 0.414 * Math.min(dx, dz) + Math.abs(y - gy) * 1.15) * 1.002;
    }
}
