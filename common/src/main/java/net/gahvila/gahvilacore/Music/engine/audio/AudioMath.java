package net.gahvila.gahvilacore.Music.engine.audio;

/**
 * Pure mathematical utilities for spatial stereo audio positioning,
 * ear-offset vector math, dynamic volume mixing, and pitch calculations.
 */
public final class AudioMath {

    public static final double STEREO_OFFSET_DISTANCE = 2.0;

    public record StereoOffset(double x, double y, double z) {}

    private AudioMath() {}

    /**
     * Computes the effective volume scalar of a note within its layer (0.0 to 1.0).
     */
    public static float calculateEffectiveVolume(byte layerVolume, byte noteVelocity) {
        int lVol = layerVolume & 0xFF;
        int nVel = noteVelocity & 0xFF;
        return (lVol * nVel) / 10000.0f;
    }

    /**
     * Calculates effective panning between 0.0 (far left) and 200.0 (far right).
     * 100.0 is center.
     */
    public static float calculateEffectivePanning(int layerPanning, int notePanning) {
        if (layerPanning == 100) {
            return (float) notePanning;
        }
        return (layerPanning + notePanning) / 2.0f;
    }

    /**
     * Computes the exact 3D world offset for stereo audio relative to a player's head yaw.
     * Normalized pan = (effective_panning - 100) / 100.0f (range: -1.0 to 1.0).
     */
    public static StereoOffset computeStereoOffset(float yaw, float effectivePanning) {
        float pan = (effectivePanning - 100.0f) / 100.0f; // -1.0 (far left) to 1.0 (far right)
        if (Math.abs(pan) < 0.001f) {
            return new StereoOffset(0.0, 0.0, 0.0);
        }

        float distance = pan * (float) STEREO_OFFSET_DISTANCE;
        double yawRadians = Math.toRadians(yaw);

        // In Minecraft: +X is East, -X is West, +Z is South, -Z is North.
        // Yaw 0 = South (+Z), Yaw 90 = West (-X), Yaw 180 = North (-Z), Yaw 270/-90 = East (+X).
        // Forward vector = (-sin(yaw), cos(yaw)).
        // Right vector (90 deg clockwise) = (-cos(yaw), -sin(yaw)).
        double deltaX = -Math.cos(yawRadians) * distance;
        double deltaZ = -Math.sin(yawRadians) * distance;

        return new StereoOffset(deltaX, 0.0, deltaZ);
    }

    /**
     * Computes the fractional pitch key:
     * pitch_key = note_key + (instrument_key - 45) + (note_pitch / 100.0f)
     */
    public static float computePitchKey(int noteKey, int instrumentKey, short notePitchCents) {
        return noteKey + (instrumentKey - 45) + (notePitchCents / 100.0f);
    }

    /**
     * Computes standard Minecraft note pitch multiplier: 2.0 ^ ((pitch_key - 45.0) / 12.0)
     */
    public static float computeStandardPitch(float pitchKey) {
        return (float) Math.pow(2.0, (pitchKey - 45.0) / 12.0);
    }
}
