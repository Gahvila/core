package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared platform-neutral controller for high-fidelity **3D Holographic EQ Audio Wings**.
 * <p>
 * Mounted directly as passengers on the player's entity ID (zero movement detachment, automatic
 * crouch height adjustment, zero teleport packets), rendering 144 double-sided {@code TextDisplay}
 * quads per player (100% shared {@code CachedPacket} updates across all viewers):
 * <ul>
 *     <li><b>3D Wing Camber + Glowing Wing-Bone Spine:</b> progressive curved sweep from shoulder to
 *     wingtips joined by 4 slim glowing cyber-arch ribs per side that pulse on bass kicks.</li>
 *     <li><b>2-Segment Root-to-Tip Gradient Blades:</b> 8 feathers per wing mapped 1:1 to the 8-band
 *     spectrum, each split into a rich deep-neon root segment and a plasma-hot tip segment.</li>
 *     <li><b>Fake Additive Neon Bloom:</b> a wider, soft-alpha outer aura layered behind every bright
 *     core blade on both front and back faces for glowing light-blade edges.</li>
 *     <li><b>Peak-Hold Wingtips &amp; Organic Secondary Motion:</b> floating white peak caps, turn-drag
 *     wingtip flex, airborne jump/fall wing flare, and live hue-matched {@code DUST_COLOR_TRANSITION}
 *     wingtip ribbons.</li>
 * </ul>
 */
public final class HolographicVisualizerManager {

    private static final int FEATHERS_PER_WING = 8; // Exact 1:1 match to MusicSyncState.SPECTRUM_BANDS
    private static final int TOTAL_FEATHERS = FEATHERS_PER_WING * 2; // 0..7 = Left, 8..15 = Right
    private static final int SPINE_SEGS_PER_WING = 4; // Connects roots 0->2->4->6->7
    private static final int TOTAL_SPINE_SEGS = SPINE_SEGS_PER_WING * 2;

    // Quad slot layout (all double-sided: +0 = front, +1 = back)
    private static final int SLOT_ROOT_BASE = 0;                                        // 0..31   (32 quads: root gradient half)
    private static final int SLOT_TIP_BASE = SLOT_ROOT_BASE + TOTAL_FEATHERS * 2;       // 32..63  (32 quads: hot tip gradient half)
    private static final int SLOT_BLOOM_BASE = SLOT_TIP_BASE + TOTAL_FEATHERS * 2;      // 64..95  (32 quads: wider soft outer bloom aura)
    private static final int SLOT_CAP_BASE = SLOT_BLOOM_BASE + TOTAL_FEATHERS * 2;      // 96..127 (32 quads: white peak-hold tips)
    private static final int SLOT_SPINE_BASE = SLOT_CAP_BASE + TOTAL_FEATHERS * 2;      // 128..143 (16 quads: glowing wing-bone spine)
    private static final int TOTAL_QUADS = SLOT_SPINE_BASE + TOTAL_SPINE_SEGS * 2;      // 144 quads total

    private static final int[] SPINE_ROOT_INDICES = {0, 2, 4, 6, 7};

    private static final double VIEW_DISTANCE = 36.0;
    private static final float DISPLAY_VIEW_RANGE = 0.75f;
    private static final int QUAD_INTERP_TICKS = 1; // Crisp 50ms EQ bar response

    // Wing mounting & sculpted silhouette parameters (blocks)
    // Player passenger attachment sits at y + 1.80 (standing) / y + 1.50 (sneaking),
    // so -0.64 puts the wing root right at shoulder blades (y + 1.16 standing / y + 0.86 sneaking).
    private static final float SHOULDER_WORLD_Y = 1.16f;
    private static final float PLAYER_PASSENGER_MOUNT_Y = 1.80f;
    private static final float SHOULDER_REL_Y = SHOULDER_WORLD_Y - PLAYER_PASSENGER_MOUNT_Y;
    private static final float BACK_OFFSET = 0.24f;

    // Depth-ordered offsets along wing normal so bright cores always render cleanly in front of outer bloom
    private static final float BLOOM_NORMAL_OFFSET = 0.005f;
    private static final float SPINE_NORMAL_OFFSET = 0.011f;
    private static final float CORE_NORMAL_OFFSET = 0.015f;

    private static final float CAP_HEIGHT = 0.044f;
    private static final float CAP_GAP = 0.060f;
    private static final float SPINE_WIDTH = 0.052f;

    /** Sculpted arch envelope across the 8 feathers (inner shoulder -> tallest upper crest -> sleek wingtip). */
    private static final float[] ARCH_PROFILE = {
            0.76f, 0.94f, 1.00f, 0.95f, 0.87f, 0.77f, 0.65f, 0.52f
    };

    private final VisualizerDisplayBackend backend;
    private final Map<UUID, VisualizerRig> rigs = new ConcurrentHashMap<>();

    public HolographicVisualizerManager(VisualizerDisplayBackend backend) {
        this.backend = backend;
    }

    private static final class VisualizerRig {
        final int[] quadEntityIds = new int[TOTAL_QUADS];
        final UUID[] quadUuids = new UUID[TOTAL_QUADS];
        final Object destroyPacket;

        int mountedVehicleId = -1;
        @Nullable Object passengersPacket;

        final Set<UUID> viewers = new HashSet<>();
        /** Counts down ticks after a viewer first sees the wings so we re-send SetPassengers after owner spawn settles. */
        final Map<UUID, Integer> pendingReattach = new HashMap<>();
        boolean initialized = false;
        double lastX = Double.NaN;
        double lastY = Double.NaN;
        double lastZ = Double.NaN;
        float smoothYawDeg = 0.0f;
        float turnMomentum = 0.0f; // Smoothed angular yaw velocity for secondary wingtip flex
        float smoothVelY = 0.0f;   // Smoothed vertical velocity for jump/fall wing flare
        float movingBlend = 0.0f;  // 0.0 = unfurled standing wings, 1.0 = sleek swept moving wings

        // Cached per-quad transforms & sign-continuous quaternions for dirty tracking & new viewers
        final float[] slotTx = new float[TOTAL_QUADS];
        final float[] slotTy = new float[TOTAL_QUADS];
        final float[] slotTz = new float[TOTAL_QUADS];
        final float[] slotSx = new float[TOTAL_QUADS];
        final float[] slotSy = new float[TOTAL_QUADS];
        final float[] slotSz = new float[TOTAL_QUADS];
        final float[][] slotQuat = new float[TOTAL_QUADS][4];
        final int[] slotArgb = new int[TOTAL_QUADS];
        final long[] slotSig = new long[TOTAL_QUADS];

        // Audio spectrum, AGC, onset transient detection & peak-hold physics (8 mirrored bands)
        float currentHue = 0.49f; // Starts in electric cyan -> azure -> violet -> hot magenta
        float rollingPeak = 0.80f;
        final float[] slowBandAvg = new float[MusicSyncState.SPECTRUM_BANDS];
        final float[] smoothedBands = new float[FEATHERS_PER_WING];
        final float[] peakHold = new float[FEATHERS_PER_WING];
        final int[] peakHoldTicks = new int[FEATHERS_PER_WING];

        long lastSeenKickMs = 0L;
        long lastSeenAccentMs = 0L;
        long lastKickBurstMs = 0L;
        long lastAccentPopMs = 0L;

        VisualizerRig(VisualizerDisplayBackend backend) {
            for (int i = 0; i < TOTAL_QUADS; i++) {
                int id = backend.allocateEntityId();
                quadEntityIds[i] = id;
                quadUuids[i] = UUID.randomUUID();
                slotQuat[i][3] = 1.0f;
                slotSig[i] = Long.MIN_VALUE;
            }
            // Destroy ONLY our wing quads (never the player's own entity!)
            this.destroyPacket = backend.createDestroyPacket(quadEntityIds);
        }
    }

    public void tickPlayer(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        UUID ownerId = player.uuid();
        int ownerEntityId = backend.getOwnerEntityId(ownerId);
        if (ownerEntityId < 0) {
            hideIfSpawned(ownerId);
            return;
        }
        VisualizerRig rig = rigs.computeIfAbsent(ownerId, k -> new VisualizerRig(backend));

        boolean vehicleChanged = false;
        if (rig.mountedVehicleId != ownerEntityId || rig.passengersPacket == null) {
            rig.mountedVehicleId = ownerEntityId;
            rig.passengersPacket = backend.createSetPassengersPacket(ownerEntityId, rig.quadEntityIds);
            vehicleChanged = true;
        }

        double curX = player.x();
        double curY = player.y();
        double curZ = player.z();

        // 1. Movement, airborne velocity & smooth torso yaw / turn-momentum tracking
        boolean teleported = false;
        boolean moved = false;
        double moveDx = 0.0;
        double moveDy = 0.0;
        double moveDz = 0.0;
        if (!rig.initialized) {
            rig.initialized = true;
            rig.smoothYawDeg = player.yaw();
            rig.turnMomentum = 0.0f;
            rig.smoothVelY = 0.0f;
            teleported = true;
        } else {
            moveDx = curX - rig.lastX;
            moveDy = curY - rig.lastY;
            moveDz = curZ - rig.lastZ;
            double distSq = moveDx * moveDx + moveDy * moveDy + moveDz * moveDz;
            if (distSq > 16.0) {
                teleported = true;
                rig.smoothYawDeg = player.yaw();
                rig.turnMomentum = 0.0f;
                rig.smoothVelY = 0.0f;
            } else if (distSq > 0.0016) {
                moved = true;
            }
        }
        rig.lastX = curX;
        rig.lastY = curY;
        rig.lastZ = curZ;

        // Smooth vertical velocity for organic airborne wing flare (falling spreads/lifts, rising tucks slightly)
        if (!teleported) {
            float clampedDy = (float) Math.max(-1.0, Math.min(1.0, moveDy));
            rig.smoothVelY = rig.smoothVelY * 0.62f + clampedDy * 0.38f;
            if (Math.abs(rig.smoothVelY) < 0.005f) {
                rig.smoothVelY = 0.0f;
            }
        }

        // Blend smoothly between unfurled standing wings (0) and aerodynamic swept moving wings (1)
        if (moved) {
            rig.movingBlend = Math.min(1.0f, rig.movingBlend + 0.16f);
        } else {
            rig.movingBlend = Math.max(0.0f, rig.movingBlend - 0.11f);
        }

        // Track movement heading slightly when running forward, or follow torso yaw smoothly when standing
        float targetYaw = player.yaw();
        if (moved && (moveDx * moveDx + moveDz * moveDz) > 0.012) {
            float moveYaw = (float) Math.toDegrees(Math.atan2(-moveDx, moveDz));
            if (Math.abs(wrapAngleDeg(targetYaw, moveYaw)) < 75.0f) {
                targetYaw = moveYaw;
            }
        }
        if (!teleported) {
            float yawDelta = wrapAngleDeg(rig.smoothYawDeg, targetYaw);
            rig.smoothYawDeg = normalizeDeg(rig.smoothYawDeg + yawDelta * (moved ? 0.28f : 0.24f));
            // Turn momentum drives subtle secondary follow-through flex on the outer wingtips
            float clampedTurn = Math.max(-35.0f, Math.min(35.0f, yawDelta));
            rig.turnMomentum = rig.turnMomentum * 0.65f + clampedTurn * 0.35f;
        }

        long nowMs = System.currentTimeMillis();
        boolean isPlaying = sync != null && sync.isPlaying();
        float energy = isPlaying ? clamp01(sync.getEnergy()) : 0.0f;
        float kickEnv = isPlaying ? sync.getBassKickEnvelope(nowMs) : 0.0f;
        float accentEnv = isPlaying ? sync.getHighAccentEnvelope(nowMs) : 0.0f;

        boolean freshKick = false;
        boolean freshAccent = false;
        if (isPlaying) {
            long kickMs = sync.getLastBassKickMillis();
            if (kickMs > rig.lastSeenKickMs) {
                rig.lastSeenKickMs = kickMs;
                freshKick = true;
            }
            long accentMs = sync.getLastHighAccentMillis();
            if (accentMs > rig.lastSeenAccentMs) {
                rig.lastSeenAccentMs = accentMs;
                freshAccent = true;
            }
        }

        // 2. Smooth neon palette drift (electric cyan -> azure -> violet -> hot magenta)
        float targetHue;
        if (!isPlaying) {
            targetHue = (float) ((0.49 + 0.06 * Math.sin(tick * 0.02)) % 1.0);
        } else {
            float pitch = Math.max(0.5f, Math.min(2.0f, sync.getAvgPitch()));
            float pitchNorm = (pitch - 0.5f) / 1.5f;
            float slowCycle = (float) ((tick * 0.00075) % 1.0);
            targetHue = (0.50f - pitchNorm * 0.10f + slowCycle + 1.0f) % 1.0f;
        }
        float hueDiff = (targetHue - rig.currentHue + 1.5f) % 1.0f - 0.5f;
        rig.currentHue = (rig.currentHue + hueDiff * 0.08f + 1.0f) % 1.0f;

        // 3. 8-Band Spectrum + Balanced Musical Dynamics (fluid motion with clean drops)
        float[] rawBands = new float[MusicSyncState.SPECTRUM_BANDS];
        float[] shapedBands = new float[MusicSyncState.SPECTRUM_BANDS];
        float[] effectiveBands = new float[MusicSyncState.SPECTRUM_BANDS];
        if (isPlaying) {
            sync.copySpectrumBands(rawBands);
            if (freshKick) {
                rawBands[0] = Math.max(rawBands[0], 0.78f);
            } else if ((nowMs - rig.lastSeenKickMs) < 70L) {
                rawBands[0] = Math.max(rawBands[0], 0.38f);
            }
            if (freshAccent) {
                rawBands[7] = Math.max(rawBands[7], 0.52f);
            }

            float frameMax = 0.0f;
            for (int b = 0; b < rawBands.length; b++) {
                if (rawBands[b] > frameMax) frameMax = rawBands[b];
            }
            if (frameMax > rig.rollingPeak) {
                rig.rollingPeak = rig.rollingPeak * 0.55f + frameMax * 0.45f;
            } else {
                rig.rollingPeak = Math.max(0.80f, rig.rollingPeak * 0.990f);
            }

            for (int b = 0; b < rawBands.length; b++) {
                float agc = clamp01(rawBands[b] / rig.rollingPeak);
                float baseline = rig.slowBandAvg[b];
                rig.slowBandAvg[b] = baseline * 0.86f + agc * 0.14f;

                float gated = Math.max(0.0f, agc - baseline * 0.25f);
                float transientBoost = Math.max(0.0f, agc - baseline) * 0.45f;
                float combined = clamp01(gated * 0.92f + transientBoost);
                shapedBands[b] = (float) Math.pow(combined, 1.38);
            }

            // Light spatial neighbor blend so feathers ripple like a cohesive wing wave
            for (int b = 0; b < rawBands.length; b++) {
                float self = shapedBands[b];
                float left = b > 0 ? shapedBands[b - 1] : self;
                float right = b < rawBands.length - 1 ? shapedBands[b + 1] : self;
                effectiveBands[b] = self * 0.82f + (left + right) * 0.09f;
            }
        } else {
            rig.rollingPeak = 0.80f;
            for (int b = 0; b < rig.slowBandAvg.length; b++) {
                rig.slowBandAvg[b] *= 0.85f;
            }
        }

        int hottestTrebleBand = 5;
        float hottestTrebleLevel = -1.0f;
        int tallestBand = 2;
        float tallestLevel = -1.0f;

        for (int f = 0; f < FEATHERS_PER_WING; f++) {
            float target;
            if (isPlaying) {
                target = effectiveBands[f];
            } else {
                double wave = 0.5 + 0.5 * Math.sin(tick * 0.09 - f * 0.55);
                target = (float) (0.04 + wave * 0.16);
            }

            float prev = rig.smoothedBands[f];
            float next;
            if (target >= prev) {
                next = prev + (target - prev) * (isPlaying ? 0.72f : 0.25f);
            } else {
                next = prev * (isPlaying ? 0.72f : 0.86f);
                if (next < 0.01f) next = 0.0f;
            }
            rig.smoothedBands[f] = next;

            // Peak-hold glowing wingtip cap physics
            if (next >= rig.peakHold[f]) {
                rig.peakHold[f] = next;
                rig.peakHoldTicks[f] = 6;
            } else if (rig.peakHoldTicks[f] > 0) {
                rig.peakHoldTicks[f]--;
            } else {
                rig.peakHold[f] = Math.max(0.0f, rig.peakHold[f] - 0.038f);
            }

            if (next > tallestLevel) {
                tallestLevel = next;
                tallestBand = f;
            }
            if (f >= 4 && next > hottestTrebleLevel) {
                hottestTrebleLevel = next;
                hottestTrebleBand = f;
            }
        }

        // 4. Compute 3D Wing Coordinate Frame (player basis + progressive 3D camber + secondary motion)
        double yawRad = Math.toRadians(rig.smoothYawDeg);
        double sinYaw = Math.sin(yawRad);
        double cosYaw = Math.cos(yawRad);
        double fwdX = -sinYaw;
        double fwdZ = cosYaw;
        double backX = sinYaw;
        double backZ = -cosYaw;
        double leftX = cosYaw;
        double leftZ = sinYaw;

        // Airborne wing lift: falling flares wings upward/wider; rising tucks subtly downward
        float fallLift = Math.max(0.0f, Math.min(1.0f, -rig.smoothVelY * 2.2f));
        float riseTuck = Math.max(0.0f, Math.min(1.0f, rig.smoothVelY * 2.4f));
        float spread = (1.0f - 0.26f * rig.movingBlend) + 0.12f * fallLift;
        float lengthScale = 1.0f - 0.20f * rig.movingBlend;
        float baseSweepDeg = 25.0f + 16.0f * rig.movingBlend - 6.0f * fallLift;
        float breatheDeg = (float) (Math.sin(tick * 0.09) * (isPlaying ? 3.0 : 2.2));
        float kickFlapDeg = -8.5f * kickEnv;
        float turnFlexDeg = Math.max(-16.0f, Math.min(16.0f, rig.turnMomentum * 0.48f));
        float airTiltShiftDeg = -11.0f * fallLift + 5.0f * riseTuck;

        List<Object> deltaUpdates = new ArrayList<>(TOTAL_QUADS);

        double leftTipX = curX, leftTipY = curY + SHOULDER_WORLD_Y, leftTipZ = curZ;
        double rightTipX = curX, rightTipY = curY + SHOULDER_WORLD_Y, rightTipZ = curZ;
        double leftAccentX = curX, leftAccentY = curY + SHOULDER_WORLD_Y, leftAccentZ = curZ;
        double rightAccentX = curX, rightAccentY = curY + SHOULDER_WORLD_Y, rightAccentZ = curZ;
        int accentBand = (hottestTrebleLevel >= 0.32f) ? hottestTrebleBand : tallestBand;

        // Temporary per-wing arrays to connect the 3D cambered wing-bone spine cleanly between roots
        double[] wingRootX = new double[FEATHERS_PER_WING];
        double[] wingRootY = new double[FEATHERS_PER_WING];
        double[] wingRootZ = new double[FEATHERS_PER_WING];
        double[] wingNormX = new double[FEATHERS_PER_WING];
        double[] wingNormZ = new double[FEATHERS_PER_WING];

        for (int wingIdx = 0; wingIdx < 2; wingIdx++) {
            double side = (wingIdx == 0) ? 1.0 : -1.0; // +1 = Left wing, -1 = Right wing

            for (int f = 0; f < FEATHERS_PER_WING; f++) {
                float u = f / (float) (FEATHERS_PER_WING - 1); // 0.0 (inner shoulder) -> 1.0 (outer wingtip)
                float level = rig.smoothedBands[f];
                float peak = rig.peakHold[f];

                // Progressive 3D camber: inner shoulder sits shallow (~18°), outer wingtips cup smoothly back (~40°+)
                // Turn drag flexes the leading wing's outer tips slightly back and trailing wing forward
                double camberSweepDeg = baseSweepDeg * (0.68 + 0.62 * u * u)
                        + breatheDeg * (0.65 + 0.35 * u)
                        + kickFlapDeg * (0.55 + 0.45 * u)
                        + side * turnFlexDeg * u * u;
                double sweepRad = Math.toRadians(Math.max(8.0, Math.min(64.0, camberSweepDeg)));
                double cosSweep = Math.cos(sweepRad);
                double sinSweep = Math.sin(sweepRad);

                // Local curved wing outward axis W & front normal N at this feather station
                double wx = side * cosSweep * leftX + sinSweep * backX;
                double wz = side * cosSweep * leftZ + sinSweep * backZ;
                double nx = side * sinSweep * leftX + cosSweep * fwdX;
                double nz = side * sinSweep * leftZ + cosSweep * fwdZ;

                // Curved wing-bone root attachment behind the shoulder blades (relative to player passenger y+1.80)
                double rootOut = (0.17 + u * 1.08) * spread;
                double rootUp = 0.02 + 0.28 * Math.sin(u * Math.PI * 0.85) - 0.08 * u + 0.09 * fallLift * u;
                double rx = backX * BACK_OFFSET + wx * rootOut;
                double ry = SHOULDER_REL_Y + rootUp;
                double rz = backZ * BACK_OFFSET + wz * rootOut;

                wingRootX[f] = rx;
                wingRootY[f] = ry;
                wingRootZ[f] = rz;
                wingNormX[f] = nx;
                wingNormZ[f] = nz;

                // Fan tilt from straight up (+Y) outward along W: 16° inner -> 76° outer wingtip (+ airborne flare)
                double tiltDeg = Math.max(8.0, Math.min(84.0, 16.0 + u * 60.0 + rig.movingBlend * 6.0 + airTiltShiftDeg));
                double tiltRad = Math.toRadians(tiltDeg);
                double cosTilt = Math.cos(tiltRad);
                double sinTilt = Math.sin(tiltRad);

                // Feather length axis Fy = cos(tilt) * Up + sin(tilt) * W
                double fyX = sinTilt * wx;
                double fyY = cosTilt;
                double fyZ = sinTilt * wz;

                // Right-handed front basis (Fx, Fy, Fz = N): Fx = Fy x N
                double fxX = fyY * nz;
                double fxY = fyZ * nx - fyX * nz;
                double fxZ = -fyY * nx;

                float[] qFront = basisToQuat(fxX, fxY, fxZ, fyX, fyY, fyZ, nx, 0.0, nz);
                float[] qBack = basisToQuat(-fxX, -fxY, -fxZ, fyX, fyY, fyZ, -nx, 0.0, -nz);

                // Sculpted feather length & sleek tapering width
                float arch = ARCH_PROFILE[f];
                float minLen = (0.15f + 0.12f * arch) * lengthScale;
                float maxLen = (0.58f + 0.72f * arch) * lengthScale;
                float len = minLen + level * (maxLen - minLen);
                float peakLen = minLen + peak * (maxLen - minLen);
                float widthScale = 1.0f + kickEnv * 0.08f + level * 0.08f;
                float barWidth = (0.138f - 0.024f * u) * widthScale;

                // --- 2-Segment Root-to-Tip Color Gradient (#4) ---
                float rootLen = len * 0.52f;
                float tipLen = len - rootLen;

                // Root segment: deep saturated neon anchoring into the glowing wing spine
                float rootHue = (rig.currentHue + u * 0.36f) % 1.0f;
                float rootSat = Math.max(0.55f, 0.96f - level * 0.16f);
                float rootVal = 0.80f + level * 0.18f;
                float[] rootRgb = ParticleStylesCore.hsvToRgb(rootHue, rootSat, rootVal);
                int rootAlpha = Math.max(0, Math.min(238, Math.round((0.58f + level * 0.34f + kickEnv * 0.04f) * 255.0f)));
                int rootArgb = packArgb(rootAlpha, rootRgb[0], rootRgb[1], rootRgb[2]);

                // Tip segment: shifts hue slightly & heats up toward blazing white-tinted plasma on beats
                float tipHue = (rootHue + 0.075f) % 1.0f;
                float tipSat = Math.max(0.16f, 0.86f - level * 0.52f - kickEnv * 0.16f);
                float[] tipRgb = ParticleStylesCore.hsvToRgb(tipHue, tipSat, 1.0f);
                int tipAlpha = Math.max(0, Math.min(246, Math.round((0.54f + level * 0.42f + kickEnv * 0.05f) * 255.0f)));
                int tipArgb = packArgb(tipAlpha, tipRgb[0], tipRgb[1], tipRgb[2]);

                // Outer soft bloom aura (#2): wider & slightly longer translucent glow behind bright core
                float bloomWidth = barWidth * 1.62f;
                float bloomLen = len * 1.07f;
                float bloomHue = (rootHue + 0.03f) % 1.0f;
                float[] bloomRgb = ParticleStylesCore.hsvToRgb(bloomHue, 0.78f, 1.0f);
                int bloomAlpha = Math.max(0, Math.min(115, Math.round((0.18f + level * 0.24f + kickEnv * 0.06f) * 255.0f)));
                int bloomArgb = packArgb(bloomAlpha, bloomRgb[0], bloomRgb[1], bloomRgb[2]);

                int featherIndex = wingIdx * FEATHERS_PER_WING + f;
                int pairOffset = featherIndex * 2;

                // Root core quad (0 -> rootLen)
                double rootCx = rx + fyX * (0.5 * rootLen);
                double rootCy = ry + fyY * (0.5 * rootLen);
                double rootCz = rz + fyZ * (0.5 * rootLen);
                updateDoubleSidedQuad(
                        rig, SLOT_ROOT_BASE + pairOffset,
                        rootCx, rootCy, rootCz, nx, nz, CORE_NORMAL_OFFSET,
                        barWidth * 1.04f, rootLen, qFront, qBack, rootArgb, deltaUpdates
                );

                // Tip plasma core quad (rootLen -> len)
                double tipCx = rx + fyX * (rootLen + 0.5 * tipLen);
                double tipCy = ry + fyY * (rootLen + 0.5 * tipLen);
                double tipCz = rz + fyZ * (rootLen + 0.5 * tipLen);
                updateDoubleSidedQuad(
                        rig, SLOT_TIP_BASE + pairOffset,
                        tipCx, tipCy, tipCz, nx, nz, CORE_NORMAL_OFFSET,
                        barWidth * 0.94f, tipLen, qFront, qBack, tipArgb, deltaUpdates
                );

                // Outer soft neon bloom halo (recessed behind core at BLOOM_NORMAL_OFFSET)
                double bloomCx = rx + fyX * (0.5 * bloomLen - 0.02);
                double bloomCy = ry + fyY * (0.5 * bloomLen - 0.02);
                double bloomCz = rz + fyZ * (0.5 * bloomLen - 0.02);
                updateDoubleSidedQuad(
                        rig, SLOT_BLOOM_BASE + pairOffset,
                        bloomCx, bloomCy, bloomCz, nx, nz, BLOOM_NORMAL_OFFSET,
                        bloomWidth, bloomLen, qFront, qBack, bloomArgb, deltaUpdates
                );

                // Peak-hold pure white glowing wingtip cap aligned cleanly with the curved feather blade
                int capSlot = SLOT_CAP_BASE + pairOffset;
                boolean showCap = isPlaying ? (peak > 0.05f) : (peak > 0.04f);
                if (showCap) {
                    double capDist = Math.max(len, peakLen) + CAP_GAP + 0.5 * CAP_HEIGHT;
                    double capCx = rx + fyX * capDist;
                    double capCy = ry + fyY * capDist;
                    double capCz = rz + fyZ * capDist;
                    float capWidth = barWidth * 1.10f;
                    int capArgb = packArgb(isPlaying ? 242 : 185, 1.0f, 1.0f, 1.0f);

                    updateDoubleSidedQuad(
                            rig, capSlot,
                            capCx, capCy, capCz, nx, nz, CORE_NORMAL_OFFSET,
                            capWidth, CAP_HEIGHT, qFront, qBack, capArgb, deltaUpdates
                    );
                } else {
                    hideQuad(rig, capSlot, deltaUpdates);
                    hideQuad(rig, capSlot + 1, deltaUpdates);
                }

                // Track world coordinates of wingtips & hottest accent feather for kinetic particles
                if (f == FEATHERS_PER_WING - 1) {
                    double tipDist = len + 0.10;
                    if (wingIdx == 0) {
                        leftTipX = curX + rx + fyX * tipDist;
                        leftTipY = curY + SHOULDER_WORLD_Y + rootUp + fyY * tipDist;
                        leftTipZ = curZ + rz + fyZ * tipDist;
                    } else {
                        rightTipX = curX + rx + fyX * tipDist;
                        rightTipY = curY + SHOULDER_WORLD_Y + rootUp + fyY * tipDist;
                        rightTipZ = curZ + rz + fyZ * tipDist;
                    }
                }
                if (f == accentBand) {
                    double tipDist = Math.max(len, peakLen) + 0.16;
                    if (wingIdx == 0) {
                        leftAccentX = curX + rx + fyX * tipDist;
                        leftAccentY = curY + SHOULDER_WORLD_Y + rootUp + fyY * tipDist;
                        leftAccentZ = curZ + rz + fyZ * tipDist;
                    } else {
                        rightAccentX = curX + rx + fyX * tipDist;
                        rightAccentY = curY + SHOULDER_WORLD_Y + rootUp + fyY * tipDist;
                        rightAccentZ = curZ + rz + fyZ * tipDist;
                    }
                }
            }

            // --- Glowing 4-Segment Curved Wing-Bone Spine Arch (#1) ---
            float spineSat = Math.max(0.18f, 0.58f - kickEnv * 0.36f - energy * 0.14f);
            float[] spineRgb = ParticleStylesCore.hsvToRgb((rig.currentHue + 0.04f) % 1.0f, spineSat, 1.0f);
            int spineAlpha = Math.max(0, Math.min(242, Math.round((0.72f + kickEnv * 0.22f + energy * 0.06f) * 255.0f)));
            int spineArgb = packArgb(spineAlpha, spineRgb[0], spineRgb[1], spineRgb[2]);

            for (int seg = 0; seg < SPINE_SEGS_PER_WING; seg++) {
                int i0 = SPINE_ROOT_INDICES[seg];
                int i1 = SPINE_ROOT_INDICES[seg + 1];
                double dx = wingRootX[i1] - wingRootX[i0];
                double dy = wingRootY[i1] - wingRootY[i0];
                double dz = wingRootZ[i1] - wingRootZ[i0];
                double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (segLen < 1e-4) {
                    continue;
                }
                double syX = dx / segLen;
                double syY = dy / segLen;
                double syZ = dz / segLen;

                // Average front normal orthogonalized against spine segment axis Sy
                double avgNx = wingNormX[i0] + wingNormX[i1];
                double avgNz = wingNormZ[i0] + wingNormZ[i1];
                double dot = avgNx * syX + avgNz * syZ;
                double szX = avgNx - dot * syX;
                double szY = -dot * syY;
                double szZ = avgNz - dot * syZ;
                double szLen = Math.sqrt(szX * szX + szY * szY + szZ * szZ);
                if (szLen < 1e-4) {
                    continue;
                }
                szX /= szLen;
                szY /= szLen;
                szZ /= szLen;

                // Right-handed Sx = Sy x Sz
                double sxX = syY * szZ - syZ * szY;
                double sxY = syZ * szX - syX * szZ;
                double sxZ = syX * szY - syY * szX;

                float[] qSpineFront = basisToQuat(sxX, sxY, sxZ, syX, syY, syZ, szX, szY, szZ);
                float[] qSpineBack = basisToQuat(-sxX, -sxY, -sxZ, syX, syY, syZ, -szX, -szY, -szZ);

                double midX = 0.5 * (wingRootX[i0] + wingRootX[i1]);
                double midY = 0.5 * (wingRootY[i0] + wingRootY[i1]);
                double midZ = 0.5 * (wingRootZ[i0] + wingRootZ[i1]);

                // Taper spine slightly toward the outer wingtip, with subtle pulse on kicks
                float segWidth = (SPINE_WIDTH * (1.10f - 0.12f * seg)) * (1.0f + kickEnv * 0.16f);
                float quadLen = (float) (segLen + 0.025);

                int spineSlot = SLOT_SPINE_BASE + (wingIdx * SPINE_SEGS_PER_WING + seg) * 2;
                updateOrientedQuad(
                        rig, spineSlot,
                        (float) (midX + szX * SPINE_NORMAL_OFFSET),
                        (float) (midY + szY * SPINE_NORMAL_OFFSET),
                        (float) (midZ + szZ * SPINE_NORMAL_OFFSET),
                        segWidth, quadLen, qSpineFront, spineArgb, deltaUpdates
                );
                updateOrientedQuad(
                        rig, spineSlot + 1,
                        (float) (midX - szX * SPINE_NORMAL_OFFSET),
                        (float) (midY - szY * SPINE_NORMAL_OFFSET),
                        (float) (midZ - szZ * SPINE_NORMAL_OFFSET),
                        segWidth, quadLen, qSpineBack, spineArgb, deltaUpdates
                );
            }
        }

        // 5. Sync passenger mount & shared delta updates to nearby viewers (zero teleport packets!)
        boolean forceRemount = vehicleChanged || teleported;
        syncViewers(ownerId, rig, curX, curY, curZ, forceRemount, deltaUpdates);

        // 6. Color-Matched Kinetic Wingtip Ribbons & Beat-Flare Particles (#5)
        float tipHue = (rig.currentHue + 0.38f) % 1.0f;
        float[] tipFromRgb = ParticleStylesCore.hsvToRgb(tipHue, 0.28f, 1.0f);
        float[] tipToRgb = ParticleStylesCore.hsvToRgb((tipHue + 0.10f) % 1.0f, 0.92f, 0.90f);

        if (isPlaying && freshKick && (nowMs - rig.lastKickBurstMs >= 170L)) {
            rig.lastKickBurstMs = nowMs;
            float burstSpeed = 0.12f + Math.max(0.30f, energy) * 0.09f;
            float[] kickFrom = ParticleStylesCore.hsvToRgb(rig.currentHue, 0.25f, 1.0f);
            float[] kickTo = ParticleStylesCore.hsvToRgb((rig.currentHue + 0.22f) % 1.0f, 0.92f, 0.92f);
            double midSweep = Math.toRadians(baseSweepDeg);
            double cMid = Math.cos(midSweep);
            double sMid = Math.sin(midSweep);
            for (int sideSign = -1; sideSign <= 1; sideSign += 2) {
                double wx = sideSign * cMid * leftX + sMid * backX;
                double wz = sideSign * cMid * leftZ + sMid * backZ;
                for (int s = 0; s < 3; s++) {
                    double frac = 0.28 + s * 0.30;
                    double tilt = Math.toRadians(22.0 + frac * 52.0);
                    double vx = Math.sin(tilt) * wx;
                    double vy = Math.cos(tilt) * 0.62;
                    double vz = Math.sin(tilt) * wz;
                    double px = curX + backX * BACK_OFFSET + wx * (0.48 + frac * 0.90);
                    double py = curY + SHOULDER_WORLD_Y + 0.25 + (1.0 - frac) * 0.42;
                    double pz = curZ + backZ * BACK_OFFSET + wz * (0.48 + frac * 0.90);
                    emitter.spawn(px, py, pz, ParticleKind.END_ROD, 0, (float) vx, (float) vy, (float) vz, burstSpeed);
                }
                // Soft color-matched glow puff right off both outer tips on heavy kicks
                double gx = sideSign > 0 ? leftTipX : rightTipX;
                double gy = sideSign > 0 ? leftTipY : rightTipY;
                double gz = sideSign > 0 ? leftTipZ : rightTipZ;
                emitter.spawnDustTransition(
                        gx, gy, gz, 0.78f + energy * 0.24f,
                        kickFrom[0], kickFrom[1], kickFrom[2],
                        kickTo[0], kickTo[1], kickTo[2],
                        1, 0.0f, 0.0f, 0.0f, 0.0f
                );
            }
        }

        // Color-matched neon wingtip ribbons while moving/airborne, gentle shimmer while standing
        if ((moved || fallLift > 0.15f) && tick % 2 == 0) {
            float ribbonScale = 0.62f + energy * 0.22f + kickEnv * 0.12f;
            emitter.spawnDustTransition(
                    leftTipX, leftTipY, leftTipZ, ribbonScale,
                    tipFromRgb[0], tipFromRgb[1], tipFromRgb[2],
                    tipToRgb[0], tipToRgb[1], tipToRgb[2],
                    1, 0.0f, 0.0f, 0.0f, 0.0f
            );
            emitter.spawnDustTransition(
                    rightTipX, rightTipY, rightTipZ, ribbonScale,
                    tipFromRgb[0], tipFromRgb[1], tipFromRgb[2],
                    tipToRgb[0], tipToRgb[1], tipToRgb[2],
                    1, 0.0f, 0.0f, 0.0f, 0.0f
            );
        } else if (!moved && tick % 4 == 0) {
            boolean useLeft = ((tick / 4) & 1) == 0;
            emitter.spawnDustTransition(
                    useLeft ? leftTipX : rightTipX,
                    useLeft ? leftTipY : rightTipY,
                    useLeft ? leftTipZ : rightTipZ,
                    0.52f + energy * 0.16f,
                    tipFromRgb[0], tipFromRgb[1], tipFromRgb[2],
                    tipToRgb[0], tipToRgb[1], tipToRgb[2],
                    1, 0.0f, 0.0f, 0.0f, 0.0f
            );
        }

        // Treble / hi-hat accents: crisp sparks + floating colored Minecraft pixel NOTE icon off wingtips
        if (isPlaying && (freshAccent || (accentEnv > 0.68f && tick % 5 == 0)) && (nowMs - rig.lastAccentPopMs >= 150L)) {
            rig.lastAccentPopMs = nowMs;
            boolean useLeft = ((tick / 3) & 1) == 0;
            double ax = useLeft ? leftAccentX : rightAccentX;
            double ay = useLeft ? leftAccentY : rightAccentY;
            double az = useLeft ? leftAccentZ : rightAccentZ;
            float noteHue = (rig.currentHue + (accentBand / (float) (FEATHERS_PER_WING - 1)) * 0.36f) % 1.0f;

            emitter.spawn(ax, ay, az, ParticleKind.ELECTRIC_SPARK, 2, 0.06f, 0.06f, 0.06f, 0.015f);
            emitter.spawn(ax, ay + 0.10, az, ParticleKind.NOTE, 0, noteHue, 0.0f, 0.0f, 1.0f);
        }
    }

    public void cleanup(@Nullable UUID ownerId) {
        if (ownerId == null) return;
        VisualizerRig rig = rigs.remove(ownerId);
        if (rig != null) {
            despawnRigDisplays(rig);
        }
    }

    public void hideIfSpawned(@Nullable UUID ownerId) {
        if (ownerId == null) return;
        VisualizerRig rig = rigs.get(ownerId);
        if (rig != null) {
            despawnRigDisplays(rig);
            rig.initialized = false;
        }
    }

    public void clearAll() {
        for (VisualizerRig rig : rigs.values()) {
            despawnRigDisplays(rig);
        }
        rigs.clear();
    }

    private void updateDoubleSidedQuad(
            VisualizerRig rig,
            int frontSlot,
            double cx, double cy, double cz,
            double nx, double nz,
            float normalOffset,
            float quadW,
            float quadH,
            float[] qFront,
            float[] qBack,
            int argb,
            List<Object> deltaUpdates
    ) {
        updateOrientedQuad(
                rig, frontSlot,
                (float) (cx + nx * normalOffset), (float) cy, (float) (cz + nz * normalOffset),
                quadW, quadH, qFront, argb, deltaUpdates
        );
        updateOrientedQuad(
                rig, frontSlot + 1,
                (float) (cx - nx * normalOffset), (float) cy, (float) (cz - nz * normalOffset),
                quadW, quadH, qBack, argb, deltaUpdates
        );
    }

    private void updateOrientedQuad(
            VisualizerRig rig,
            int slot,
            float centerX,
            float centerY,
            float centerZ,
            float quadW,
            float quadH,
            float[] qRaw,
            int argb,
            List<Object> deltaUpdates
    ) {
        // Enforce quaternion double-cover sign continuity so client SLERP never spins 360° backwards
        float[] prevQ = rig.slotQuat[slot];
        float qx = qRaw[0], qy = qRaw[1], qz = qRaw[2], qw = qRaw[3];
        if ((prevQ[0] * qx + prevQ[1] * qy + prevQ[2] * qz + prevQ[3] * qw) < 0.0f) {
            qx = -qx;
            qy = -qy;
            qz = -qz;
            qw = -qw;
        }
        prevQ[0] = qx;
        prevQ[1] = qy;
        prevQ[2] = qz;
        prevQ[3] = qw;

        // Exact space-quad centering in rotated quad local frame (matches DisplayModelPetRenderer)
        float[] off = rotateVec(qx, qy, qz, qw, -0.1f * quadW, -0.5f * quadH, 0.0f);
        float tx = centerX + off[0];
        float ty = centerY + off[1];
        float tz = centerZ + off[2];
        float sx = 8.0f * quadW;
        float sy = 4.0f * quadH;
        float sz = 1.0f;

        long sig = computeSlotSignature(tx, ty, tz, sx, sy, qx, qy, qz, qw, argb);
        rig.slotTx[slot] = tx;
        rig.slotTy[slot] = ty;
        rig.slotTz[slot] = tz;
        rig.slotSx[slot] = sx;
        rig.slotSy[slot] = sy;
        rig.slotSz[slot] = sz;
        rig.slotArgb[slot] = argb;

        if (sig != rig.slotSig[slot]) {
            rig.slotSig[slot] = sig;
            deltaUpdates.add(backend.createUpdateMetaPacket(
                    rig.quadEntityIds[slot], tx, ty, tz, sx, sy, sz, qx, qy, qz, qw, argb
            ));
        }
    }

    private void hideQuad(VisualizerRig rig, int slot, List<Object> deltaUpdates) {
        float[] q = rig.slotQuat[slot];
        long sig = 0x5A5A5A5A5A5A5A5AL;
        rig.slotTx[slot] = 0.0f;
        rig.slotTy[slot] = SHOULDER_REL_Y;
        rig.slotTz[slot] = 0.0f;
        rig.slotSx[slot] = 0.0f;
        rig.slotSy[slot] = 0.0f;
        rig.slotSz[slot] = 0.0f;
        rig.slotArgb[slot] = 0;

        if (sig != rig.slotSig[slot]) {
            rig.slotSig[slot] = sig;
            deltaUpdates.add(backend.createUpdateMetaPacket(
                    rig.quadEntityIds[slot], 0.0f, SHOULDER_REL_Y, 0.0f, 0.0f, 0.0f, 0.0f, q[0], q[1], q[2], q[3], 0
            ));
        }
    }

    private static long computeSlotSignature(
            float tx, float ty, float tz,
            float sx, float sy,
            float qx, float qy, float qz, float qw,
            int argb
    ) {
        long h = 1469598103934665603L;
        h = (h ^ Math.round(tx * 200.0f)) * 1099511628211L;
        h = (h ^ Math.round(ty * 200.0f)) * 1099511628211L;
        h = (h ^ Math.round(tz * 200.0f)) * 1099511628211L;
        h = (h ^ Math.round(sx * 100.0f)) * 1099511628211L;
        h = (h ^ Math.round(sy * 100.0f)) * 1099511628211L;
        h = (h ^ Math.round(qx * 256.0f)) * 1099511628211L;
        h = (h ^ Math.round(qy * 256.0f)) * 1099511628211L;
        h = (h ^ Math.round(qz * 256.0f)) * 1099511628211L;
        h = (h ^ Math.round(qw * 256.0f)) * 1099511628211L;
        h = (h ^ argb) * 1099511628211L;
        return h;
    }

    private void syncViewers(
            UUID ownerId,
            VisualizerRig rig,
            double x,
            double y,
            double z,
            boolean forceRemount,
            List<Object> deltaUpdates
    ) {
        Collection<VisualizerDisplayBackend.ViewerInfo> nearby = backend.getNearbyViewers(
                ownerId, x, y, z, VIEW_DISTANCE
        );
        Set<UUID> nearbyIds = new HashSet<>(nearby.size());
        for (VisualizerDisplayBackend.ViewerInfo info : nearby) {
            nearbyIds.add(info.uuid());
        }

        // 1. Destroy wing quads for viewers who walked out of range or changed worlds
        if (!rig.viewers.isEmpty()) {
            List<Object> destroyList = List.of(rig.destroyPacket);
            Iterator<UUID> it = rig.viewers.iterator();
            while (it.hasNext()) {
                UUID existing = it.next();
                if (!nearbyIds.contains(existing)) {
                    it.remove();
                    rig.pendingReattach.remove(existing);
                    backend.sendBundle(existing, destroyList);
                }
            }
        }

        // 2. Build shared bundles once for all existing viewers
        List<Object> remountBundle = null;
        if (forceRemount && rig.passengersPacket != null) {
            remountBundle = new ArrayList<>(deltaUpdates.size() + 1);
            remountBundle.add(rig.passengersPacket);
            remountBundle.addAll(deltaUpdates);
        }

        List<Object> spawnBundle = null;
        for (UUID viewerId : nearbyIds) {
            if (rig.viewers.add(viewerId)) {
                if (spawnBundle == null) {
                    spawnBundle = buildSpawnBundle(rig, x, y + PLAYER_PASSENGER_MOUNT_Y, z);
                }
                backend.sendBundle(viewerId, spawnBundle);
                // Re-send SetPassengers 2 ticks later so viewers who just teleported in always attach after owner spawns
                if (!viewerId.equals(ownerId)) {
                    rig.pendingReattach.put(viewerId, 2);
                }
            } else {
                boolean needsLateReattach = false;
                Integer ticksLeft = rig.pendingReattach.get(viewerId);
                if (ticksLeft != null) {
                    if (ticksLeft <= 1) {
                        rig.pendingReattach.remove(viewerId);
                        needsLateReattach = true;
                    } else {
                        rig.pendingReattach.put(viewerId, ticksLeft - 1);
                    }
                }
                if ((forceRemount || needsLateReattach) && rig.passengersPacket != null) {
                    if (remountBundle == null) {
                        remountBundle = new ArrayList<>(deltaUpdates.size() + 1);
                        remountBundle.add(rig.passengersPacket);
                        remountBundle.addAll(deltaUpdates);
                    }
                    backend.sendBundle(viewerId, remountBundle);
                } else if (!deltaUpdates.isEmpty()) {
                    backend.sendBundle(viewerId, deltaUpdates);
                }
            }
        }
    }

    private List<Object> buildSpawnBundle(VisualizerRig rig, double x, double y, double z) {
        List<Object> packets = new ArrayList<>(TOTAL_QUADS * 3 + 1);
        for (int i = 0; i < TOTAL_QUADS; i++) {
            int id = rig.quadEntityIds[i];
            float[] q = rig.slotQuat[i];
            packets.add(backend.createSpawnPacket(id, rig.quadUuids[i], x, y, z));
            packets.add(backend.createInitMetaPacket(id, DISPLAY_VIEW_RANGE, QUAD_INTERP_TICKS));
            packets.add(backend.createUpdateMetaPacket(
                    id,
                    rig.slotTx[i], rig.slotTy[i], rig.slotTz[i],
                    rig.slotSx[i], rig.slotSy[i], rig.slotSz[i],
                    q[0], q[1], q[2], q[3],
                    rig.slotArgb[i]
            ));
        }
        if (rig.passengersPacket != null) {
            packets.add(rig.passengersPacket);
        }
        return packets;
    }

    private void despawnRigDisplays(VisualizerRig rig) {
        if (!rig.viewers.isEmpty()) {
            List<Object> single = List.of(rig.destroyPacket);
            for (UUID viewerId : rig.viewers) {
                backend.sendBundle(viewerId, single);
            }
            rig.viewers.clear();
        }
        rig.pendingReattach.clear();
    }

    private static float[] rotateVec(float qx, float qy, float qz, float qw, float vx, float vy, float vz) {
        float tx = 2.0f * (qy * vz - qz * vy);
        float ty = 2.0f * (qz * vx - qx * vz);
        float tz = 2.0f * (qx * vy - qy * vx);
        return new float[]{
                vx + qw * tx + (qy * tz - qz * ty),
                vy + qw * ty + (qz * tx - qx * tz),
                vz + qw * tz + (qx * ty - qy * tx)
        };
    }

    private static float[] basisToQuat(
            double m00, double m10, double m20,
            double m01, double m11, double m21,
            double m02, double m12, double m22
    ) {
        double trace = m00 + m11 + m22;
        double qw, qx, qy, qz;
        if (trace > 0.0) {
            double s = Math.sqrt(trace + 1.0) * 2.0;
            qw = 0.25 * s;
            qx = (m21 - m12) / s;
            qy = (m02 - m20) / s;
            qz = (m10 - m01) / s;
        } else if (m00 > m11 && m00 > m22) {
            double s = Math.sqrt(1.0 + m00 - m11 - m22) * 2.0;
            qw = (m21 - m12) / s;
            qx = 0.25 * s;
            qy = (m01 + m10) / s;
            qz = (m02 + m20) / s;
        } else if (m11 > m22) {
            double s = Math.sqrt(1.0 + m11 - m00 - m22) * 2.0;
            qw = (m02 - m20) / s;
            qx = (m01 + m10) / s;
            qy = 0.25 * s;
            qz = (m12 + m21) / s;
        } else {
            double s = Math.sqrt(1.0 + m22 - m00 - m11) * 2.0;
            qw = (m10 - m01) / s;
            qx = (m02 + m20) / s;
            qy = (m12 + m21) / s;
            qz = 0.25 * s;
        }
        double len = Math.sqrt(qx * qx + qy * qy + qz * qz + qw * qw);
        if (len > 1e-8) {
            qx /= len;
            qy /= len;
            qz /= len;
            qw /= len;
        }
        return new float[]{(float) qx, (float) qy, (float) qz, (float) qw};
    }

    private static float wrapAngleDeg(float fromDeg, float toDeg) {
        float diff = (toDeg - fromDeg) % 360.0f;
        if (diff > 180.0f) {
            diff -= 360.0f;
        } else if (diff < -180.0f) {
            diff += 360.0f;
        }
        return diff;
    }

    private static float normalizeDeg(float deg) {
        float r = deg % 360.0f;
        return r < 0.0f ? r + 360.0f : r;
    }

    private static int packArgb(int alpha, float r, float g, float b) {
        int a = Math.max(0, Math.min(255, alpha));
        int ri = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
        int gi = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
        int bi = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
        return (a << 24) | (ri << 16) | (gi << 8) | bi;
    }

    private static float clamp01(float v) {
        return Math.max(0.0f, Math.min(1.0f, v));
    }
}
