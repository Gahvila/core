package net.gahvila.gahvilacore.music.engine.audio;

/**
 * Psychoacoustic OpenAL distance/volume mapping shared across Paper and Minestom spatial emitters.
 * Keeps packet volume strictly {@code <= 1.0} while preserving exact 3D direction and linear perceived fade.
 */
public final class SpatialPlaybackMath {

    public record PlaybackSpec(double x, double y, double z, float packetVolume) {}

    private SpatialPlaybackMath() {}

    /**
     * Resolves the exact virtual playback coordinate and packet volume to deliver {@code targetVol}
     * to the listener's ears along the exact 3D vector from eye to sound origin.
     */
    public static PlaybackSpec resolvePlayback(
            double eyeX, double eyeY, double eyeZ,
            double soundX, double soundY, double soundZ,
            float targetVol
    ) {
        if (targetVol <= 0.0001f) {
            return new PlaybackSpec(soundX, soundY, soundZ, 0.0f);
        }

        // Psychoacoustic square taper: Subjective Loudness ~ sqrt(Gain), so Gain = V^2 yields linear fade
        float clamped = Math.min(1.0f, Math.max(0.0f, targetVol));
        float v = clamped * clamped;

        double dx = soundX - eyeX;
        double dy = soundY - eyeY;
        double dz = soundZ - eyeZ;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (dist <= 0.1) {
            return new PlaybackSpec(eyeX, eyeY, eyeZ, v);
        }

        // Vanilla OpenAL heard gain = P * (1.0 - d / 16.0); enforce P <= 1.0 via d <= 16.0 * (1.0 - v)
        double maxDistForGain = 16.0 * Math.max(0.05, 1.0 - v) * 0.90;
        double playDist = Math.min(dist, Math.max(0.5, maxDistForGain));

        double falloff = Math.max(0.02, 1.0 - (playDist / 16.0));
        float packetVol = (float) Math.min(1.0, v / falloff);

        if (dist <= playDist + 0.01) {
            return new PlaybackSpec(soundX, soundY, soundZ, packetVol);
        }

        double scale = playDist / dist;
        return new PlaybackSpec(
                eyeX + dx * scale,
                eyeY + dy * scale,
                eyeZ + dz * scale,
                packetVol
        );
    }

    /**
     * Calculates the OpenAL packet volume for a distance and target perceived loudness.
     */
    public static float calculatePacketVolume(double dist, float targetVol) {
        if (targetVol <= 0.0001f) {
            return 0.0f;
        }
        float clamped = Math.min(1.0f, Math.max(0.0f, targetVol));
        float v = clamped * clamped;

        double maxDistForGain = 16.0 * Math.max(0.05, 1.0 - v) * 0.90;
        double playDist = Math.min(dist, Math.max(0.5, maxDistForGain));
        double falloff = Math.max(0.02, 1.0 - (playDist / 16.0));
        return (float) Math.min(1.0, v / falloff);
    }
}
