package net.gahvila.gahvilacore.pets.impostor;

/**
 * Rendering configuration for a multi-LOD 2.5D billboard impostor rig.
 */
public interface ImpostorRenderConfig {

    float getScale();

    double getViewDistance();

    double getLod1Distance();

    double getLod2Distance();

    double getLodHysteresis();

    double getAngleHysteresisFraction();

    String getForcedLod();

    int getUpdateIntervalTicks();

    boolean isAdaptiveFramerate();

    boolean isDynamicLighting();

    float getDepthRelief();

    boolean isGroundShadow();

    boolean isAntiClipEnabled();

    boolean isAntiClipWalls();

    boolean isAntiClipFloor();

    boolean isAntiClipCeiling();

    boolean isAntiClipKeepCoreVisible();

    boolean isSpeechBubbles();

    default boolean isRenderEnabled() {
        return true;
    }

    default int resolveForcedLodIndex() {
        String raw = getForcedLod();
        if (raw == null || raw.isBlank()) {
            return -1;
        }
        return switch (raw.trim()) {
            case "0" -> 0;
            case "1" -> 1;
            case "2" -> 2;
            default -> -1;
        };
    }

    static Builder builder() {
        return new Builder();
    }

    static ImpostorRenderConfig defaults() {
        return builder().build();
    }

    /**
     * Immutable {@link ImpostorRenderConfig} implementation with companion-pet defaults.
     */
    record Simple(
            boolean enabled,
            float scale,
            double viewDistance,
            double lod1Distance,
            double lod2Distance,
            double lodHysteresis,
            double angleHysteresisFraction,
            String forcedLod,
            int updateIntervalTicks,
            boolean adaptiveFramerate,
            boolean dynamicLighting,
            float depthRelief,
            boolean groundShadow,
            boolean antiClipEnabled,
            boolean antiClipWalls,
            boolean antiClipFloor,
            boolean antiClipCeiling,
            boolean antiClipKeepCoreVisible,
            boolean speechBubbles
    ) implements ImpostorRenderConfig {
        @Override public boolean isRenderEnabled() { return enabled; }
        @Override public float getScale() { return scale; }
        @Override public double getViewDistance() { return viewDistance; }
        @Override public double getLod1Distance() { return lod1Distance; }
        @Override public double getLod2Distance() { return lod2Distance; }
        @Override public double getLodHysteresis() { return lodHysteresis; }
        @Override public double getAngleHysteresisFraction() { return angleHysteresisFraction; }
        @Override public String getForcedLod() { return forcedLod; }
        @Override public int getUpdateIntervalTicks() { return updateIntervalTicks; }
        @Override public boolean isAdaptiveFramerate() { return adaptiveFramerate; }
        @Override public boolean isDynamicLighting() { return dynamicLighting; }
        @Override public float getDepthRelief() { return depthRelief; }
        @Override public boolean isGroundShadow() { return groundShadow; }
        @Override public boolean isAntiClipEnabled() { return antiClipEnabled; }
        @Override public boolean isAntiClipWalls() { return antiClipWalls; }
        @Override public boolean isAntiClipFloor() { return antiClipFloor; }
        @Override public boolean isAntiClipCeiling() { return antiClipCeiling; }
        @Override public boolean isAntiClipKeepCoreVisible() { return antiClipKeepCoreVisible; }
        @Override public boolean isSpeechBubbles() { return speechBubbles; }
    }

    final class Builder {
        private boolean enabled = true;
        private float scale = 0.85f;
        private double viewDistance = 40.0;
        private double lod1Distance = 12.0;
        private double lod2Distance = 24.0;
        private double lodHysteresis = 2.0;
        private double angleHysteresisFraction = 0.22;
        private String forcedLod = "auto";
        private int updateIntervalTicks = 2;
        private boolean adaptiveFramerate = true;
        private boolean dynamicLighting = true;
        private float depthRelief = 0.0f;
        private boolean groundShadow = true;
        private boolean antiClipEnabled = true;
        private boolean antiClipWalls = true;
        private boolean antiClipFloor = true;
        private boolean antiClipCeiling = true;
        private boolean antiClipKeepCoreVisible = true;
        private boolean speechBubbles = false;

        private Builder() {}

        public Builder enabled(boolean v) { this.enabled = v; return this; }
        public Builder scale(float v) { this.scale = v; return this; }
        public Builder viewDistance(double v) { this.viewDistance = v; return this; }
        public Builder lod1Distance(double v) { this.lod1Distance = v; return this; }
        public Builder lod2Distance(double v) { this.lod2Distance = v; return this; }
        public Builder lodHysteresis(double v) { this.lodHysteresis = v; return this; }
        public Builder angleHysteresisFraction(double v) { this.angleHysteresisFraction = v; return this; }
        public Builder forcedLod(String v) { this.forcedLod = v != null ? v : "auto"; return this; }
        public Builder updateIntervalTicks(int v) { this.updateIntervalTicks = v; return this; }
        public Builder adaptiveFramerate(boolean v) { this.adaptiveFramerate = v; return this; }
        public Builder dynamicLighting(boolean v) { this.dynamicLighting = v; return this; }
        public Builder depthRelief(float v) { this.depthRelief = v; return this; }
        public Builder groundShadow(boolean v) { this.groundShadow = v; return this; }
        public Builder antiClipEnabled(boolean v) { this.antiClipEnabled = v; return this; }
        public Builder antiClipWalls(boolean v) { this.antiClipWalls = v; return this; }
        public Builder antiClipFloor(boolean v) { this.antiClipFloor = v; return this; }
        public Builder antiClipCeiling(boolean v) { this.antiClipCeiling = v; return this; }
        public Builder antiClipKeepCoreVisible(boolean v) { this.antiClipKeepCoreVisible = v; return this; }
        public Builder speechBubbles(boolean v) { this.speechBubbles = v; return this; }

        public Simple build() {
            return new Simple(
                    enabled, scale, viewDistance, lod1Distance, lod2Distance, lodHysteresis,
                    angleHysteresisFraction, forcedLod, updateIntervalTicks, adaptiveFramerate,
                    dynamicLighting, depthRelief, groundShadow, antiClipEnabled, antiClipWalls,
                    antiClipFloor, antiClipCeiling, antiClipKeepCoreVisible, speechBubbles
            );
        }
    }
}
