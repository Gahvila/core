package net.gahvila.gahvilacore.music.engine.gmus;

/**
 * 3D spherical audio coordinate relative to a listener's eye position for GMUS positional playback.
 *
 * @param azimuthDeg   Horizontal angle in degrees ({@code -180.0..+180.0}: {@code 0} = front,
 *                     {@code +90} = right, {@code -90} = left, {@code ±180} = directly behind)
 * @param elevationDeg Vertical angle in degrees ({@code -90.0..+90.0}: {@code 0} = ear level,
 *                     {@code +90} = directly overhead, {@code -90} = directly below)
 * @param distance     Radial distance in blocks from the listener's eye position ({@code 0.0..15.0};
 *                     {@code 2.0} = standard close equal-loudness HRTF sphere, {@code > 2.5} = intentional depth)
 * @param worldLocked  {@code false} = head-locked relative to live player yaw;
 *                     {@code true} = anchored to the player's starting yaw when playback began
 */
public record SpatialPosition3D(
        float azimuthDeg,
        float elevationDeg,
        float distance,
        boolean worldLocked
) {
    public static final float DEFAULT_DISTANCE = 2.0f;
    public static final float MIN_DISTANCE = 0.0f;
    public static final float MAX_DISTANCE = 15.0f;
    public static final float CENTER_DISTANCE_EPSILON = 0.002f;

    public SpatialPosition3D {
        if (!Float.isFinite(azimuthDeg)) {
            azimuthDeg = 0.0f;
        } else if (azimuthDeg < -180.0f || azimuthDeg > 180.0f) {
            float wrapped = ((azimuthDeg + 180.0f) % 360.0f + 360.0f) % 360.0f - 180.0f;
            azimuthDeg = (wrapped == -180.0f && azimuthDeg > 0.0f) ? 180.0f : wrapped;
        }
        elevationDeg = Float.isFinite(elevationDeg)
                ? Math.max(-90.0f, Math.min(90.0f, elevationDeg))
                : 0.0f;
        distance = Float.isFinite(distance)
                ? Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, distance))
                : DEFAULT_DISTANCE;
    }

    /**
     * Returns {@code true} when the sound lies effectively at the listener's eye origin
     * and should be dispatched as an entity-bound centered sound.
     */
    public boolean isCentered() {
        return distance < CENTER_DISTANCE_EPSILON;
    }

    /**
     * Projects this 3D position onto legacy 1D NBS panning ({@code 0.0} = far left,
     * {@code 100.0} = center, {@code 200.0} = far right) via {@code sin(azimuth) * cos(elevation)}.
     */
    public float toLegacyNbsPanning() {
        if (isCentered()) {
            return 100.0f;
        }
        double lateral = Math.sin(Math.toRadians(azimuthDeg)) * Math.cos(Math.toRadians(elevationDeg));
        return Math.max(0.0f, Math.min(200.0f, 100.0f + (float) (lateral * 100.0)));
    }
}
