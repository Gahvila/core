package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.minestom.server.collision.BoundingBox;
import net.minestom.server.collision.Shape;
import net.minestom.server.collision.ShapeImpl;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

import java.util.List;
import java.util.Locale;

/**
 * Minestom {@link AcousticWorldView} implementation using 3D DDA voxel traversal
 * with exact {@link Block#collisionShape()} ray-AABB intersection and passability checks
 * for {@link MusicBlockAcousticsCore}.
 */
public final class MinestomAcousticWorldView implements AcousticWorldView {

    private final Instance instance;
    private final String worldName;

    public MinestomAcousticWorldView(Instance instance, String worldName) {
        this.instance = instance;
        this.worldName = worldName;
    }

    @Override
    public String worldName() {
        return worldName;
    }

    @Override
    public boolean isRayClear(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double blockCenterX, double blockCenterY, double blockCenterZ,
            double centerTolerance
    ) {
        double dx = endX - startX;
        double dy = endY - startY;
        double dz = endZ - startZ;
        double totalDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (totalDist <= 0.001) {
            return true;
        }

        double dirX = dx / totalDist;
        double dirY = dy / totalDist;
        double dirZ = dz / totalDist;

        int x = (int) Math.floor(startX);
        int y = (int) Math.floor(startY);
        int z = (int) Math.floor(startZ);

        int endBlockX = (int) Math.floor(endX);
        int endBlockY = (int) Math.floor(endY);
        int endBlockZ = (int) Math.floor(endZ);

        int stepX = dirX > 0 ? 1 : (dirX < 0 ? -1 : 0);
        int stepY = dirY > 0 ? 1 : (dirY < 0 ? -1 : 0);
        int stepZ = dirZ > 0 ? 1 : (dirZ < 0 ? -1 : 0);

        double tDeltaX = stepX != 0 ? Math.abs(1.0 / dirX) : Double.POSITIVE_INFINITY;
        double tDeltaY = stepY != 0 ? Math.abs(1.0 / dirY) : Double.POSITIVE_INFINITY;
        double tDeltaZ = stepZ != 0 ? Math.abs(1.0 / dirZ) : Double.POSITIVE_INFINITY;

        double tMaxX = stepX > 0 ? ((x + 1.0) - startX) * tDeltaX
                : (stepX < 0 ? (startX - x) * tDeltaX : Double.POSITIVE_INFINITY);
        double tMaxY = stepY > 0 ? ((y + 1.0) - startY) * tDeltaY
                : (stepY < 0 ? (startY - y) * tDeltaY : Double.POSITIVE_INFINITY);
        double tMaxZ = stepZ > 0 ? ((z + 1.0) - startZ) * tDeltaZ
                : (stepZ < 0 ? (startZ - z) * tDeltaZ : Double.POSITIVE_INFINITY);

        double t = 0.0;
        double tolSq = centerTolerance * centerTolerance;
        int maxSteps = (int) Math.ceil(totalDist * 3.0) + 4;

        for (int i = 0; i < maxSteps; i++) {
            double hitT = rayHitBlockT(x, y, z, startX, startY, startZ, dirX, dirY, dirZ, totalDist, t);
            if (hitT <= totalDist) {
                if (centerTolerance > 0.0) {
                    double hitX = startX + dirX * hitT;
                    double hitY = startY + dirY * hitT;
                    double hitZ = startZ + dirZ * hitT;
                    double hx = hitX - blockCenterX;
                    double hy = hitY - blockCenterY;
                    double hz = hitZ - blockCenterZ;
                    return (hx * hx + hy * hy + hz * hz) <= tolSq;
                }
                return false;
            }

            if (x == endBlockX && y == endBlockY && z == endBlockZ) {
                return true;
            }

            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                t = tMaxX;
                tMaxX += tDeltaX;
                x += stepX;
            } else if (tMaxY <= tMaxZ) {
                t = tMaxY;
                tMaxY += tDeltaY;
                y += stepY;
            } else {
                t = tMaxZ;
                tMaxZ += tDeltaZ;
                z += stepZ;
            }

            if (t > totalDist) {
                return true;
            }
        }
        return true;
    }

    private double rayHitBlockT(
            int x, int y, int z,
            double startX, double startY, double startZ,
            double dirX, double dirY, double dirZ,
            double totalDist,
            double ddaEntryT
    ) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) {
            return Math.max(0.0, ddaEntryT);
        }
        Block block = instance.getBlock(x, y, z);
        if (isPassable(block) || isOpenDoorOrTrapdoor(block)) {
            return Double.POSITIVE_INFINITY;
        }
        Shape shape = block.collisionShape();
        if (shape instanceof ShapeImpl si) {
            List<BoundingBox> boxes = si.boundingBoxes();
            double bestT = Double.POSITIVE_INFINITY;
            for (int i = 0; i < boxes.size(); i++) {
                BoundingBox box = boxes.get(i);
                double hitT = intersectRayAabb(
                        startX, startY, startZ,
                        dirX, dirY, dirZ,
                        totalDist,
                        x + box.minX(), y + box.minY(), z + box.minZ(),
                        x + box.maxX(), y + box.maxY(), z + box.maxZ()
                );
                if (hitT < bestT) {
                    bestT = hitT;
                }
            }
            return bestT;
        }
        if (shape instanceof BoundingBox box) {
            return intersectRayAabb(
                    startX, startY, startZ,
                    dirX, dirY, dirZ,
                    totalDist,
                    x + box.minX(), y + box.minY(), z + box.minZ(),
                    x + box.maxX(), y + box.maxY(), z + box.maxZ()
            );
        }
        return intersectRayAabb(
                startX, startY, startZ,
                dirX, dirY, dirZ,
                totalDist,
                x, y, z,
                x + 1.0, y + 1.0, z + 1.0
        );
    }

    private static double intersectRayAabb(
            double startX, double startY, double startZ,
            double dirX, double dirY, double dirZ,
            double totalDist,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ
    ) {
        double tMin = 0.0;
        double tMax = totalDist;

        if (Math.abs(dirX) < 1.0e-12) {
            if (startX < minX || startX > maxX) return Double.POSITIVE_INFINITY;
        } else {
            double inv = 1.0 / dirX;
            double t1 = (minX - startX) * inv;
            double t2 = (maxX - startX) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMax < tMin) return Double.POSITIVE_INFINITY;
        }

        if (Math.abs(dirY) < 1.0e-12) {
            if (startY < minY || startY > maxY) return Double.POSITIVE_INFINITY;
        } else {
            double inv = 1.0 / dirY;
            double t1 = (minY - startY) * inv;
            double t2 = (maxY - startY) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMax < tMin) return Double.POSITIVE_INFINITY;
        }

        if (Math.abs(dirZ) < 1.0e-12) {
            if (startZ < minZ || startZ > maxZ) return Double.POSITIVE_INFINITY;
        } else {
            double inv = 1.0 / dirZ;
            double t1 = (minZ - startZ) * inv;
            double t2 = (maxZ - startZ) * inv;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMax < tMin) return Double.POSITIVE_INFINITY;
        }

        if (tMax < 0.0 || tMin > totalDist) {
            return Double.POSITIVE_INFINITY;
        }
        return Math.max(0.0, tMin);
    }

    private static boolean isPassable(Block block) {
        if (block.air() || block.liquid()) {
            return true;
        }
        Shape shape = block.collisionShape();
        if (shape instanceof ShapeImpl si) {
            return si.boundingBoxes().isEmpty();
        }
        if (shape instanceof BoundingBox bb) {
            return bb.width() <= 0.0 && bb.height() <= 0.0 && bb.depth() <= 0.0;
        }
        return !block.solid();
    }

    @Override
    public float getAcousticPassability(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) {
            return 0.0f;
        }
        Block block = instance.getBlock(x, y, z);
        if (block.air()) {
            return 1.0f;
        }
        String key = block.key().value().toLowerCase(Locale.ROOT);
        if (key.endsWith("_door") || key.endsWith("_trapdoor")) {
            if ("true".equals(block.getProperty("open"))) {
                return 1.0f;
            }
            if (!key.contains("iron") && !key.contains("copper")) {
                return 0.35f; // Closed wooden door/trapdoor allows muffled sound path
            }
            return 0.0f;
        }
        if (isPassable(block)) {
            return 1.0f;
        }
        return 0.0f;
    }

    @Override
    public boolean isAcousticFixture(int x, int y, int z) {
        if (!instance.isChunkLoaded(x >> 4, z >> 4)) {
            return false;
        }
        Block block = instance.getBlock(x, y, z);
        return MusicBlockAcousticsCore.isAcousticFixtureKey(block.key().value());
    }

    private static boolean isOpenDoorOrTrapdoor(Block block) {
        String key = block.key().value().toLowerCase(Locale.ROOT);
        return (key.endsWith("_door") || key.endsWith("_trapdoor"))
                && "true".equals(block.getProperty("open"));
    }
}
