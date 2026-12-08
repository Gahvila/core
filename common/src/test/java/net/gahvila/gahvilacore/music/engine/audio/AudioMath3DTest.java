package net.gahvila.gahvilacore.music.engine.audio;

import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class AudioMath3DTest {

    private static final double EPS = 1e-6;

    /**
     * Exact Minecraft OpenAL linear clamped attenuation model:
     * gain = min(1, packetVol), maxDist = 16 * max(1, packetVol),
     * perceived = gain * max(0, 1 - d / maxDist).
     */
    private static double simulateOpenAlPerceivedGain(float packetVol, double dist) {
        double gain = Math.min(1.0, packetVol);
        double maxDist = 16.0 * Math.max(1.0, packetVol);
        return gain * Math.max(0.0, 1.0 - dist / maxDist);
    }

    @ParameterizedTest(name = "yaw={0}, az={1}, el={2}, dist={3} -> ({4}, {5}, {6})")
    @CsvSource({
            // Yaw 0: facing South (+Z), right = West (-X), up = +Y
            "0,    0,    0,  2.0,   0.0,  0.0,  2.0",
            "0,   90,    0,  2.0,  -2.0,  0.0,  0.0",
            "0,  -90,    0,  2.0,   2.0,  0.0,  0.0",
            "0,  180,    0,  2.0,   0.0,  0.0, -2.0",
            "0, -180,    0,  2.0,   0.0,  0.0, -2.0",
            "0,    0,   90,  2.0,   0.0,  2.0,  0.0",
            "0,    0,  -90,  2.0,   0.0, -2.0,  0.0",

            // Yaw 90: facing West (-X), right = North (-Z), up = +Y
            "90,   0,    0,  2.0,  -2.0,  0.0,  0.0",
            "90,  90,    0,  2.0,   0.0,  0.0, -2.0",
            "90, -90,    0,  2.0,   0.0,  0.0,  2.0",
            "90, 180,    0,  2.0,   2.0,  0.0,  0.0",
            "90,  45,   90,  3.5,   0.0,  3.5,  0.0",
            "90, -45,  -90,  3.5,   0.0, -3.5,  0.0",

            // Yaw 180: facing North (-Z), right = East (+X), up = +Y
            "180,   0,   0,  2.0,   0.0,  0.0, -2.0",
            "180,  90,   0,  2.0,   2.0,  0.0,  0.0",
            "180, -90,   0,  2.0,  -2.0,  0.0,  0.0",
            "180, 180,   0,  2.0,   0.0,  0.0,  2.0",
            "180,   0,  90,  4.0,   0.0,  4.0,  0.0",
            "180,   0, -90,  4.0,   0.0, -4.0,  0.0",

            // Yaw 270 (facing East +X), right = South (+Z), up = +Y
            "270,   0,   0,  2.0,   2.0,  0.0,  0.0",
            "270,  90,   0,  2.0,   0.0,  0.0,  2.0",
            "270, -90,   0,  2.0,   0.0,  0.0, -2.0",
            "270, 180,   0,  2.0,  -2.0,  0.0,  0.0",
            "270,  90,  90,  2.5,   0.0,  2.5,  0.0",
            "270, -90, -90,  2.5,   0.0, -2.5,  0.0"
    })
    void compute3DOffsetCardinalDirectionsAcrossYaws(
            float yaw,
            float az,
            float el,
            float dist,
            double expectedX,
            double expectedY,
            double expectedZ
    ) {
        AudioMath.StereoOffset off = AudioMath.compute3DOffset(yaw, az, el, dist);
        assertEquals(expectedX, off.x(), EPS, "x mismatch");
        assertEquals(expectedY, off.y(), EPS, "y mismatch");
        assertEquals(expectedZ, off.z(), EPS, "z mismatch");
    }

    @Test
    void compute3DOffsetMatchesLegacyStereoAtEarLevelSides() {
        for (float yaw : new float[]{0f, 37.5f, 90f, 142f, 180f, 270f, -63f}) {
            AudioMath.StereoOffset legacyRight = AudioMath.computeStereoOffset(yaw, 200.0f);
            AudioMath.StereoOffset pos3DRight = AudioMath.compute3DOffset(yaw, 90.0f, 0.0f, 2.0f);
            assertEquals(legacyRight.x(), pos3DRight.x(), EPS);
            assertEquals(legacyRight.y(), pos3DRight.y(), EPS);
            assertEquals(legacyRight.z(), pos3DRight.z(), EPS);

            AudioMath.StereoOffset legacyLeft = AudioMath.computeStereoOffset(yaw, 0.0f);
            AudioMath.StereoOffset pos3DLeft = AudioMath.compute3DOffset(yaw, -90.0f, 0.0f, 2.0f);
            assertEquals(legacyLeft.x(), pos3DLeft.x(), EPS);
            assertEquals(legacyLeft.y(), pos3DLeft.y(), EPS);
            assertEquals(legacyLeft.z(), pos3DLeft.z(), EPS);
        }
    }

    @Test
    void compute3DOffsetPreservesRadialDistanceAndZeroOrigin() {
        AudioMath.StereoOffset zero = AudioMath.compute3DOffset(45f, 60f, 30f, 0.0f);
        assertEquals(0.0, zero.x(), EPS);
        assertEquals(0.0, zero.y(), EPS);
        assertEquals(0.0, zero.z(), EPS);

        AudioMath.StereoOffset off = AudioMath.compute3DOffset(123.4f, -47.2f, 38.6f, 7.25f);
        double radial = Math.sqrt(off.x() * off.x() + off.y() * off.y() + off.z() * off.z());
        assertEquals(7.25, radial, EPS);
    }

    @Test
    void compensate3DVolumeMaintainsEqualLoudnessInsideCloseSphere() {
        for (float targetVol : new float[]{0.35f, 0.65f, 0.80f, 0.92f}) {
            double refPerceived = targetVol;
            for (float dist : new float[]{0.0f, 0.5f, 1.0f, 2.0f, 2.5f}) {
                float packetVol = AudioMath.compensate3DVolume(targetVol, dist);
                double perceived = simulateOpenAlPerceivedGain(packetVol, dist);
                assertEquals(refPerceived, perceived, 1e-4,
                        "Expected equal loudness inside close sphere for vol=" + targetVol + ", dist=" + dist);
            }
        }
    }

    @Test
    void compensate3DVolumeRollsOffNaturallyBeyondCloseSphere() {
        for (float targetVol : new float[]{0.50f, 0.80f, 0.95f, 1.00f}) {
            double perceivedAtBoundary = simulateOpenAlPerceivedGain(
                    AudioMath.compensate3DVolume(targetVol, 2.5f), 2.5);
            double prevPerceived = perceivedAtBoundary;

            for (float dist : new float[]{3.0f, 5.0f, 8.0f, 12.0f, 15.0f}) {
                float packetVol = AudioMath.compensate3DVolume(targetVol, dist);
                double perceived = simulateOpenAlPerceivedGain(packetVol, dist);
                assertTrue(perceived < prevPerceived,
                        "Expected perceived volume to decrease with distance at vol=" + targetVol + ", dist=" + dist);
                prevPerceived = perceived;
            }

            // At 15 blocks (near 16-block cutoff), distant reverb/echo must genuinely sound quiet, not boosted back to 100%
            assertTrue(prevPerceived < perceivedAtBoundary * 0.15,
                    "Expected strong attenuation at 15 blocks for vol=" + targetVol + ", got " + prevPerceived);
        }
    }

    @Test
    void spatialPosition3DClampsWrapsAndProjectsLegacyPan() {
        SpatialPosition3D wrapped = new SpatialPosition3D(270.0f, 120.0f, 25.0f, true);
        assertEquals(-90.0f, wrapped.azimuthDeg(), 1e-4f);
        assertEquals(90.0f, wrapped.elevationDeg(), 1e-4f);
        assertEquals(15.0f, wrapped.distance(), 1e-4f);
        assertTrue(wrapped.worldLocked());

        assertEquals(100.0f, new SpatialPosition3D(0.0f, 0.0f, 2.0f, false).toLegacyNbsPanning(), 1e-4f);
        assertEquals(200.0f, new SpatialPosition3D(90.0f, 0.0f, 2.0f, false).toLegacyNbsPanning(), 1e-4f);
        assertEquals(0.0f, new SpatialPosition3D(-90.0f, 0.0f, 2.0f, false).toLegacyNbsPanning(), 1e-4f);
        assertEquals(100.0f, new SpatialPosition3D(180.0f, 0.0f, 2.0f, false).toLegacyNbsPanning(), 1e-4f);
        assertEquals(100.0f, new SpatialPosition3D(90.0f, 90.0f, 2.0f, false).toLegacyNbsPanning(), 1e-4f);
        assertTrue(new SpatialPosition3D(45.0f, 30.0f, 0.0f, false).isCentered());
    }
}
