package net.gahvila.gahvilacore.pose;

import org.jetbrains.annotations.Nullable;

/**
 * Shared block-classification and seat geometry helpers for clicking stairs,
 * slabs, and carpets to sit on Paper and Minestom.
 */
public final class SeatBlockSpec {

    public static final double STAIR_SEAT_Y = 0.50;
    public static final double SLAB_SEAT_Y = 0.50;
    public static final double CARPET_SEAT_Y = 0.0625;
    public static final double STAIR_BACKREST_OFFSET = 0.08;
    public static final double CLICK_SIT_MAX_DIST_SQ = 3.5 * 3.5;

    private SeatBlockSpec() {
    }

    public static boolean isStairsKey(@Nullable String key) {
        return key != null && key.endsWith("_stairs");
    }

    public static boolean isSlabKey(@Nullable String key) {
        return key != null && key.endsWith("_slab");
    }

    public static boolean isCarpetKey(@Nullable String key) {
        return key != null && key.endsWith("_carpet");
    }

    /**
     * Maps a stair {@code facing} property to the outward sitting yaw (opposite the backrest).
     */
    public static float stairSeatYaw(@Nullable String facing, float fallbackYaw) {
        if (facing == null) {
            return fallbackYaw;
        }
        return switch (facing) {
            case "north" -> 0.0f;
            case "south" -> 180.0f;
            case "east" -> 90.0f;
            case "west" -> -90.0f;
            default -> fallbackYaw;
        };
    }

    public static double stairSeatOffsetX(@Nullable String facing) {
        if ("east".equals(facing)) {
            return -STAIR_BACKREST_OFFSET;
        }
        if ("west".equals(facing)) {
            return STAIR_BACKREST_OFFSET;
        }
        return 0.0;
    }

    public static double stairSeatOffsetZ(@Nullable String facing) {
        if ("south".equals(facing)) {
            return -STAIR_BACKREST_OFFSET;
        }
        if ("north".equals(facing)) {
            return STAIR_BACKREST_OFFSET;
        }
        return 0.0;
    }
}
