package net.gahvila.gahvilacore.particles;

/**
 * Platform-neutral packet particle sink bound to a player's current world/instance.
 */
public interface ParticleEmitter {

    double DEFAULT_VIEW_DISTANCE = 48.0;
    double DEFAULT_VIEW_DISTANCE_SQ = DEFAULT_VIEW_DISTANCE * DEFAULT_VIEW_DISTANCE;

    /**
     * Spawns a simple particle type at the given world coordinates for nearby viewers.
     */
    void spawn(
            double x,
            double y,
            double z,
            ParticleKind kind,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    );

    /**
     * Spawns a colored dust particle at the given world coordinates for nearby viewers.
     *
     * @param scale dust size multiplier
     * @param red   red channel in {@code [0.0, 1.0]}
     * @param green green channel in {@code [0.0, 1.0]}
     * @param blue  blue channel in {@code [0.0, 1.0]}
     */
    void spawnDust(
            double x,
            double y,
            double z,
            float scale,
            float red,
            float green,
            float blue,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    );

    /**
     * Spawns a color-transitioning dust particle that shifts smoothly from
     * {@code (fromRed, fromGreen, fromBlue)} to {@code (toRed, toGreen, toBlue)} over its lifetime.
     * Defaults to {@link #spawnDust} if an implementation does not override it.
     */
    default void spawnDustTransition(
            double x,
            double y,
            double z,
            float scale,
            float fromRed,
            float fromGreen,
            float fromBlue,
            float toRed,
            float toGreen,
            float toBlue,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    ) {
        spawnDust(x, y, z, scale, fromRed, fromGreen, fromBlue, count, offsetX, offsetY, offsetZ, speed);
    }
}
