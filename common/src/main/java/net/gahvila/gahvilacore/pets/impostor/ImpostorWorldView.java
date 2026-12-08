package net.gahvila.gahvilacore.pets.impostor;

import java.util.Collection;

/**
 * Platform-neutral world view queried by {@link ImpostorDisplayRig} and {@code PetInstance}.
 */
public interface ImpostorWorldView {

    long getWorldTime();

    boolean isChunkLoaded(int blockX, int blockZ);

    int getBlockLight(int x, int y, int z);

    int getSkyLight(int x, int y, int z);

    boolean isOpaqueOccluder(int x, int y, int z);

    boolean isPassableForVisibility(int x, int y, int z);

    /**
     * Returns the walkable top surface Y coordinate for block {@code (x, y, z)} in world coordinates,
     * or {@link Double#NaN} if the block is air, liquid, or non-supporting.
     */
    double getSurfaceTopY(int x, int y, int z);

    boolean isLiquid(int x, int y, int z);

    default boolean isWater(int x, int y, int z) {
        return false;
    }

    default boolean isHeadPassable(int x, int y, int z) {
        return isPassableForVisibility(x, y, z) && !isLiquid(x, y, z);
    }

    default double getWalkableBlockTopHeight(int x, int y, int z) {
        double top = getSurfaceTopY(x, y, z);
        return Double.isNaN(top) ? -1.0 : (top - y);
    }

    default boolean isSnowOrCarpetOverlay(int x, int y, int z) {
        return false;
    }

    default boolean isSnowyOrIcy(int x, int y, int z) {
        return false;
    }

    default boolean isPreferredPathFloor(int x, int y, int z) {
        return false;
    }

    default void playSound(String soundKey, double x, double y, double z, float volume, float pitch) {
    }

    default double clipMovementX(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dx
    ) {
        return dx;
    }

    default double clipMovementY(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dy
    ) {
        return dy;
    }

    default double clipMovementZ(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double dz
    ) {
        return dz;
    }

    Collection<ImpostorViewer> getViewers();
}
