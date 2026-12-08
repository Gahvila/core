package net.gahvila.gahvilacore.music.acoustics;

/**
 * Platform-neutral world read view consumed by {@link MusicBlockAcousticsCore}.
 */
public interface AcousticWorldView {

    String worldName();

    /**
     * Checks whether a ray from {@code (startX, startY, startZ)} to {@code (endX, endY, endZ)}
     * is unobstructed. If {@code centerTolerance > 0}, hits within {@code centerTolerance} blocks
     * of {@code (blockCenterX, blockCenterY, blockCenterZ)} are treated as hitting the source block itself
     * (and therefore clear).
     */
    boolean isRayClear(
            double startX, double startY, double startZ,
            double endX, double endY, double endZ,
            double blockCenterX, double blockCenterY, double blockCenterZ,
            double centerTolerance
    );

    /**
     * Returns acoustic passability for the block at {@code (x, y, z)}:
     * {@code 1.0f} for air/passable/open doors, {@code 0.35f} for closed wooden doors/trapdoors,
     * {@code 0.0f} for solid barriers.
     */
    float getAcousticPassability(int x, int y, int z);

    /**
     * Returns whether the block at {@code (x, y, z)} is a tiny decorative fixture (torch, lever,
     * lantern, skull, button, bell, etc.) that sound wraps around.
     */
    boolean isAcousticFixture(int x, int y, int z);
}
