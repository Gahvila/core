package net.gahvila.gahvilacore.pets.impostor;

/**
 * Animation cadence tier governing adaptive packet update intervals and anchor interpolation.
 */
public enum ImpostorAnimationCadence {
    FAST(0.025, 3.5, 2),
    IDLE(0.030, 4.0, 3),
    SLEEP(0.040, 5.0, 4);

    private final double anchorMovePosThreshold;
    private final double anchorMoveYawThresholdDeg;
    private final int anchorInterpolationTicks;

    ImpostorAnimationCadence(
            double anchorMovePosThreshold,
            double anchorMoveYawThresholdDeg,
            int anchorInterpolationTicks
    ) {
        this.anchorMovePosThreshold = anchorMovePosThreshold;
        this.anchorMoveYawThresholdDeg = anchorMoveYawThresholdDeg;
        this.anchorInterpolationTicks = anchorInterpolationTicks;
    }

    public int resolveIntervalTicks(int lodIndex, ImpostorRenderConfig cfg) {
        int base = Math.max(1, cfg.getUpdateIntervalTicks());
        if (!cfg.isAdaptiveFramerate()) {
            return base;
        }
        return switch (lodIndex) {
            case 0 -> switch (this) {
                case FAST -> base;
                case IDLE -> Math.max(base * 2, 4);
                case SLEEP -> Math.max(base * 3, 8);
            };
            case 1 -> switch (this) {
                case FAST -> Math.max(base * 2, 4);
                case IDLE -> Math.max(base * 3, 6);
                case SLEEP -> Math.max(base * 4, 12);
            };
            default -> switch (this) {
                case FAST -> Math.max(base * 3, 6);
                case IDLE -> Math.max(base * 4, 10);
                case SLEEP -> Math.max(base * 5, 16);
            };
        };
    }

    public double anchorMovePosThreshold() {
        return anchorMovePosThreshold;
    }

    public double anchorMoveYawThresholdDeg() {
        return anchorMoveYawThresholdDeg;
    }

    public int anchorInterpolationTicks() {
        return anchorInterpolationTicks;
    }
}
