package net.gahvila.gahvilacore.music.engine.audio;

/**
 * Pure mathematical utilities for spatial stereo audio positioning,
 * ear-offset vector math, dynamic volume mixing, and pitch calculations.
 */
public final class AudioMath {

    public static final double STEREO_OFFSET_DISTANCE = 2.0;
    public static final double CLOSE_3D_COMPENSATION_RADIUS = 2.5;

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
     * Returns true when effective panning is centered (no stereo offset needed).
     */
    public static boolean isCentered(float effectivePanning) {
        return Math.abs(effectivePanning - 100.0f) < 0.1f;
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
     * Computes the exact horizon-stabilized 3D world offset relative to {@code referenceYawDeg}.
     * Ignores player head pitch so overhead/below sounds stay anchored to the world horizon.
     * <p>
     * Uses Minecraft's exact horizontal basis:
     * {@code forward = (-sin(yaw), 0, cos(yaw))}, {@code right = (-cos(yaw), 0, -sin(yaw))}, {@code up = (0, 1, 0)}.
     *
     * @param referenceYawDeg Reference yaw in degrees (live eye yaw for head-locked, starting yaw for world-locked)
     * @param azimuthDeg      Horizontal angle in degrees ({@code 0} = front, {@code +90} = right, {@code -90} = left, {@code ±180} = behind)
     * @param elevationDeg    Vertical angle in degrees ({@code 0} = ear level, {@code +90} = directly overhead, {@code -90} = directly below)
     * @param distance        Radial distance in blocks from the listener's eye position
     */
    public static StereoOffset compute3DOffset(
            float referenceYawDeg,
            float azimuthDeg,
            float elevationDeg,
            float distance
    ) {
        if (!Float.isFinite(distance) || distance <= 0.0001f) {
            return new StereoOffset(0.0, 0.0, 0.0);
        }
        double yawRad = Math.toRadians(Float.isFinite(referenceYawDeg) ? referenceYawDeg : 0.0f);
        double azRad = Math.toRadians(Float.isFinite(azimuthDeg) ? azimuthDeg : 0.0f);
        double elClamped = Float.isFinite(elevationDeg) ? Math.max(-90.0f, Math.min(90.0f, elevationDeg)) : 0.0f;
        double elRad = Math.toRadians(elClamped);

        double sinYaw = Math.sin(yawRad);
        double cosYaw = Math.cos(yawRad);

        // Minecraft horizontal basis:
        // forward = (-sin(yaw), 0, cos(yaw)), right = (-cos(yaw), 0, -sin(yaw)), up = (0, 1, 0)
        double fwdX = -sinYaw;
        double fwdZ = cosYaw;
        double rightX = -cosYaw;
        double rightZ = -sinYaw;

        double horiz = Math.cos(elRad) * distance;
        double fwdComp = Math.cos(azRad) * horiz;
        double rightComp = Math.sin(azRad) * horiz;

        double dx = fwdX * fwdComp + rightX * rightComp;
        double dy = Math.sin(elRad) * distance;
        double dz = fwdZ * fwdComp + rightZ * rightComp;

        return new StereoOffset(dx, dy, dz);
    }

    /**
     * Computes the fractional pitch key:
     * pitch_key = note_key + (instrument_key - 45) + (note_pitch / 100.0f)
     */
    public static float computePitchKey(int noteKey, int instrumentKey, short notePitchCents) {
        return noteKey + (instrumentKey - 45) + (notePitchCents / 100.0f);
    }

    /**
     * Converts decibels to linear amplitude scalar.
     */
    public static float dbToLinear(float db) {
        if (Math.abs(db) < 0.001f) {
            return 1.0f;
        }
        return (float) Math.pow(10.0, db / 20.0);
    }

    /**
     * Converts GMUS signed pan (-100 left .. 0 center .. +100 right) to NBS panning (0..200, 100=center).
     */
    public static float gmusPanToNbsPanning(int gmusPan) {
        return Math.max(0.0f, Math.min(200.0f, 100.0f + gmusPan));
    }

    /**
     * Compensates for Minecraft OpenAL's linear distance attenuation (1 - d / (16 * max(1, vol)))
     * when stereo panning offsets a sound up to {@link #STEREO_OFFSET_DISTANCE} blocks from the listener's head.
     * Ensures panned stereo notes maintain equal perceived loudness relative to entity-bound centered notes.
     */
    public static float compensateStereoPanVolume(float targetVolume, float effectivePanning) {
        if (targetVolume <= 0.0001f || isCentered(effectivePanning)) {
            return targetVolume;
        }
        float pan = Math.min(1.0f, Math.abs(effectivePanning - 100.0f) / 100.0f);
        double dist = pan * STEREO_OFFSET_DISTANCE;
        if (dist < 0.002) {
            return targetVolume;
        }

        // OpenAL rolloff with AL_LINEAR_DISTANCE_CLAMPED:
        //   maxDist = 16 * max(1, packetVol), gain = min(1, packetVol)
        //   perceived = gain * (1 - dist / maxDist)
        if (targetVolume < 1.0f) {
            double linearFactor = 1.0 - (dist / 16.0);
            float compensated = (float) (targetVolume / linearFactor);
            if (compensated <= 1.0f) {
                return compensated;
            }
            // Near full scale (0.875..1.0): extend maxDist past 16 blocks while keeping gain=1.0
            double deficit = Math.max(0.04, 1.0 - targetVolume);
            float extended = (float) (dist / (16.0 * deficit));
            return Math.min(4.0f, Math.max(1.0f, extended));
        }

        return Math.min(4.0f, Math.max(targetVolume, 2.5f));
    }

    /**
     * Compensates for Minecraft OpenAL's linear distance attenuation ({@code 1 - d / (16 * max(1, vol))})
     * for 3D positional audio at {@code distanceBlocks} from the listener's eye position.
     * <ul>
     *   <li>Inside the close HRTF sphere ({@code distanceBlocks <= 2.5} blocks), compensates linear rolloff
     *       so orbiting front, side, back, overhead, and below maintains equal perceived loudness.</li>
     *   <li>Beyond {@code 2.5} blocks (intentional depth), only compensates up to the {@code 2.5}-block
     *       baseline so distant echoes/reverb naturally attenuate with distance instead of boosting back to 100%.</li>
     * </ul>
     */
    public static float compensate3DVolume(float targetVolume, float distanceBlocks) {
        if (!Float.isFinite(targetVolume) || !Float.isFinite(distanceBlocks)
                || targetVolume <= 0.0001f || distanceBlocks < 0.002f) {
            return targetVolume;
        }
        if (distanceBlocks >= 16.0f) {
            return Math.min(1.0f, targetVolume);
        }

        double desiredPerceived;
        if (distanceBlocks <= CLOSE_3D_COMPENSATION_RADIUS) {
            desiredPerceived = Math.min(1.0, targetVolume);
        } else {
            double farFactor = Math.max(0.0, (16.0 - distanceBlocks) / (16.0 - CLOSE_3D_COMPENSATION_RADIUS));
            desiredPerceived = Math.min(1.0, targetVolume) * farFactor;
        }

        double linearFactor = 1.0 - (distanceBlocks / 16.0);
        double compensated = desiredPerceived / linearFactor;
        if (compensated <= 1.0) {
            return (float) compensated;
        }

        // Near full scale: extend OpenAL maxDist = 16 * packetVol while gain stays clamped at 1.0
        double deficit = Math.max(0.04, 1.0 - desiredPerceived);
        double extended = distanceBlocks / (16.0 * deficit);
        return (float) Math.min(4.0, Math.max(1.0, extended));
    }

    /**
     * Computes standard Minecraft note pitch multiplier: 2.0 ^ ((pitch_key - 45.0) / 12.0)
     */
    public static float computeStandardPitch(float pitchKey) {
        return (float) Math.pow(2.0, (pitchKey - 45.0) / 12.0);
    }
}
