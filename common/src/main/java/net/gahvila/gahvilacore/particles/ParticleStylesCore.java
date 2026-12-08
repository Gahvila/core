package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared platform-neutral visual styles and generators for all cosmetic particle effects.
 * Used identically by Paper (via PacketEvents) and Minestom (via native {@code ParticlePacket}).
 */
public final class ParticleStylesCore {

    private ParticleStylesCore() {}

    // Magic carpet animation state tracking per player
    private static final Map<UUID, CarpetAnimationState> CARPET_STATES = new ConcurrentHashMap<>();

    public static class CarpetAnimationState {
        public float progress = 0.0f; // 0.0 = companion blob, 1.0 = fully deployed carpet
    }

    // Visualisoija idle, morph, and 24-bar spectrum state tracking per player
    private static final Map<UUID, VisualisoijaState> VISUALISOIJA_STATES = new ConcurrentHashMap<>();

    private static final int VISUALIZER_BARS = 24;
    private static final int VISUALIZER_MAX_SEGMENTS = 10;

    public static class VisualisoijaState {
        public double lastX = Double.NaN;
        public double lastY = Double.NaN;
        public double lastZ = Double.NaN;
        public int idleTicks = 0;
        public float expandAlpha = 0.0f;  // 0.0 = compact moving orb, 1.0 = full circular spectrum ring
        public float currentHue = 0.54f;  // Smoothly interpolated base theme hue (starts electric cyan)
        public double ringAngle = 0.0;    // Ultra-slow majestic rotation (prevents horizontal dust smearing)
        public float rollingPeak = 0.45f; // Auto-gain tracker so quiet & loud songs both use full bar range
        public final float[] smoothedBars = new float[VISUALIZER_BARS];
        public final float[] peakHold = new float[VISUALIZER_BARS];
        public final int[] peakHoldTicks = new int[VISUALIZER_BARS];
        public long lastSeenKickMs = 0L;
        public long lastSeenAccentMs = 0L;
        public long lastShockwaveMs = 0L;
        public boolean pendingMovingNote = false;
        public boolean pendingAccentSpark = false;
        public float shockwaveProgress = 1.0f; // < 1.0 while bass ground shockwave ring is expanding
        public float shockwaveStrength = 0.0f;
    }

    public static void cleanup(UUID uuid) {
        if (uuid == null) return;
        CARPET_STATES.remove(uuid);
        VISUALISOIJA_STATES.remove(uuid);
    }

    public static void clearAll() {
        CARPET_STATES.clear();
        VISUALISOIJA_STATES.clear();
    }

    /**
     * Converts HSV color components to RGB float array [r, g, b] in range [0, 1].
     */
    public static float[] hsvToRgb(float h, float s, float v) {
        h = (h % 1.0f + 1.0f) % 1.0f;
        float c = v * s;
        float x = c * (1.0f - Math.abs((h * 6.0f) % 2.0f - 1.0f));
        float m = v - c;
        float r, g, b;
        int sector = (int) (h * 6.0f);
        switch (sector) {
            case 0 -> { r = c; g = x; b = 0; }
            case 1 -> { r = x; g = c; b = 0; }
            case 2 -> { r = 0; g = c; b = x; }
            case 3 -> { r = 0; g = x; b = c; }
            case 4 -> { r = x; g = 0; b = c; }
            default -> { r = c; g = 0; b = x; }
        }
        return new float[]{r + m, g + m, b + m};
    }

    /**
     * Subtle rising smoke puffs around the player's feet / trail.
     */
    public static void smokeEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        double x = player.x();
        double y = player.y() + 0.05;
        double z = player.z();

        if (tick % 2 == 0) {
            emitter.spawn(x, y, z, ParticleKind.SMOKE, 1, 0.20f, 0.05f, 0.20f, 0.01f);
        }

        if (tick % 6 == 0) {
            emitter.spawn(x, y + 0.1, z, ParticleKind.CAMPFIRE_COSY_SMOKE, 1, 0.12f, 0.05f, 0.12f, 0.005f);
        }
    }

    /**
     * Flickering warm flames around the player's feet with occasional sparks.
     */
    public static void fireEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        double x = player.x();
        double y = player.y() + 0.08;
        double z = player.z();

        if (tick % 2 == 0) {
            emitter.spawn(x, y, z, ParticleKind.FLAME, 1, 0.20f, 0.05f, 0.20f, 0.015f);
        }

        if (tick % 5 == 0) {
            emitter.spawn(x, y + 0.2, z, ParticleKind.SMALL_FLAME, 1, 0.15f, 0.08f, 0.15f, 0.01f);
        }

        if (tick % 16 == 0) {
            emitter.spawn(x, y + 0.15, z, ParticleKind.LAVA, 1, 0.15f, 0.05f, 0.15f, 0.0f);
        }
    }

    /**
     * Kimallus: A very faint, subtle sparkling effect dancing around the player's head,
     * signifying handsomeness / charm. Kept very minimalist: at most 1-2 faint sparkles visible at once.
     */
    public static void kimallusEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        double x = player.x();
        double y = player.y() + 1.95;
        double z = player.z();

        // One delicate white sparkle every 24 ticks (~1.2s)
        if (tick % 24 == 0) {
            emitter.spawn(x, y, z, ParticleKind.END_ROD, 1, 0.22f, 0.12f, 0.22f, 0.001f);
        }

        // One faint soft golden dust speck offset by 12 ticks
        if (tick % 24 == 12) {
            emitter.spawnDust(x, y, z, 0.40f, 1.0f, 0.90f, 0.45f, 1, 0.20f, 0.12f, 0.20f, 0.0f);
        }
    }

    /**
     * Taikamatto: A blue magical critter blob floats near the player when walking/idle.
     * When the player takes flight, it erupts into a spinning vortex that wraps around the player
     * while expanding outwards, unfurling into an undulating 3D wavy flying carpet.
     * When landing, it rolls up into a rising spiral and reforms into the companion blob.
     */
    public static void taikamattoEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        CarpetAnimationState state = CARPET_STATES.computeIfAbsent(player.uuid(), k -> new CarpetAnimationState());
        boolean isFlying = player.flying() || player.gliding();

        // Smooth transition over ~1.0s at 20 ticks/sec
        if (isFlying) {
            state.progress = Math.min(1.0f, state.progress + 0.05f);
        } else {
            state.progress = Math.max(0.0f, state.progress - 0.05f);
        }

        double yawRad = Math.toRadians(player.yaw());
        double fX = -Math.sin(yawRad);
        double fZ = Math.cos(yawRad);
        double rX = Math.cos(yawRad);
        double rZ = Math.sin(yawRad);

        // Organic, lively 3D flight trajectory around the player
        int seed = player.uuid().hashCode();
        double pOffset = (seed & 0x7FFF) * 0.001; // unique phase per player

        double t = tick * 0.05 + pOffset;
        double orbit = t + Math.sin(t * 0.46) * 1.5 + Math.cos(t * 0.31) * 0.8;
        double radius = 0.85 + Math.sin(t * 0.73 + 1.2) * 0.35 + Math.cos(t * 1.15) * 0.15;
        double height = 1.35 + Math.sin(t * 0.62) * 0.45 + Math.cos(t * 1.33) * 0.20;

        // Lively quick flutter / hover shimmer
        double flutterX = Math.cos(tick * 0.28) * 0.04;
        double flutterY = Math.sin(tick * 0.32) * 0.05;
        double flutterZ = Math.sin(tick * 0.28) * 0.04;

        double blobX = player.x() + (Math.cos(orbit) * radius) + flutterX;
        double blobY = player.y() + height + flutterY;
        double blobZ = player.z() + (Math.sin(orbit) * radius) + flutterZ;

        float progress = state.progress;

        if (progress <= 0.02f) {
            // Grounded idle: lively playful companion blob
            renderCritterBlob(emitter, blobX, blobY, blobZ, tick);
        } else if (progress >= 0.98f) {
            // Fully flying: undulating 3D wavy magic carpet (emit every 2 ticks to prevent ghosting)
            if (tick % 2 == 0) {
                renderMagicCarpet(emitter, player.x(), player.y(), player.z(), fX, fZ, rX, rZ, tick, 1.0f);
            }
        } else {
            // Spinning vortex pull-out / retraction animation around player
            renderSpinningTransition(emitter, player.x(), player.y(), player.z(), yawRad, fX, fZ, rX, rZ, tick, progress);
        }
    }

    private static void renderSpinningTransition(
            ParticleEmitter emitter,
            double x, double y, double z,
            double yawRad,
            double fX, double fZ, double rX, double rZ,
            int tick, float progress
    ) {
        // Fast rotation around player: spin angle advances with tick and progress
        double spinAngle = (tick * 0.35) + (progress * Math.PI * 4.0);

        // Helical ribbon winding around the player body
        int ribbonPoints = 12;

        for (int i = 0; i < ribbonPoints; i++) {
            float frac = (float) i / (ribbonPoints - 1); // 0.0 (lead) to 1.0 (tail)
            float u = progress - (frac * 0.30f);
            if (u < 0.0f || u > 1.0f) continue;

            // Height descends from shoulder (y + 1.25) to feet (y - 0.08)
            double py = (y + 1.25) * (1.0 - u) + (y - 0.08) * u;

            // Spiral radius starts at 0.45m near shoulder/torso and expands out to 1.0m as it spins down
            double radius = 0.45 + (u * 0.55);

            // Angle spirals around player: 2 full rotations
            double angle = yawRad + spinAngle - (u * Math.PI * 3.5);

            double px = x + Math.cos(angle) * radius;
            double pz = z + Math.sin(angle) * radius;

            emitter.spawnDust(px, py, pz, 1.05f, 0.10f, 0.58f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
            if (i % 3 == 0) {
                emitter.spawnDust(px, py + 0.02, pz, 0.85f, 0.30f, 0.90f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
            }
            if (i == 0 && tick % 2 == 0) {
                // Electric spark at the leading tip of the spinning vortex
                emitter.spawn(px, py, pz, ParticleKind.ELECTRIC_SPARK, 1, 0.04f, 0.04f, 0.04f, 0.01f);
            }
        }

        // As the vortex reaches down toward feet (progress >= 0.25), unfurl and expand the carpet
        if (progress >= 0.25f && tick % 2 == 0) {
            float carpetExpansion = Math.min(1.0f, (progress - 0.25f) / 0.75f);
            renderMagicCarpet(emitter, x, y, z, fX, fZ, rX, rZ, tick, carpetExpansion);
        }
    }

    private static void renderCritterBlob(ParticleEmitter emitter, double x, double y, double z, int tick) {
        // Vibrant glowing blue critter blob core
        emitter.spawnDust(x, y, z, 1.30f, 0.12f, 0.60f, 1.0f, 2, 0.04f, 0.04f, 0.04f, 0.0f);

        // Bright sparkling eye / luminous soul
        emitter.spawnDust(x, y + 0.04, z, 0.55f, 1.0f, 1.0f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);

        // Playful fluttering micro-sparkle
        if (tick % 3 == 0) {
            emitter.spawn(x, y, z, ParticleKind.ELECTRIC_SPARK, 1, 0.04f, 0.04f, 0.04f, 0.005f);
        }

        // Faint, delicate trailing dust speck as it zips through the air
        if (tick % 2 == 0) {
            emitter.spawnDust(x, y - 0.02, z, 0.60f, 0.30f, 0.85f, 1.0f, 1, 0.02f, 0.02f, 0.02f, 0.0f);
        }
    }

    private static void renderMagicCarpet(
            ParticleEmitter emitter,
            double x, double y, double z,
            double fX, double fZ, double rX, double rZ,
            int tick, float carpetExpansion
    ) {
        // Dimensions scale smoothly as carpet unrolls (1.7m length x 1.1m width)
        double currentHalfLength = 0.85 * carpetExpansion;
        double currentHalfWidth = 0.55 * Math.min(1.0, carpetExpansion * 1.20);

        // Clean, crisp dust scale to keep the cloth thin and avoid particle volume buildup
        float dustScale = Math.max(0.35f, 0.90f * carpetExpansion);

        double baseX = x;
        double baseY = y - 0.06;
        double baseZ = z;

        int cols = 7;
        int rows = 5;

        double wavePhase = tick * 0.24;

        for (int c = 0; c < cols; c++) {
            double fRatio = ((double) c / (cols - 1)) * 2.0 - 1.0; // -1.0 (back) to +1.0 (front)
            double fDist = fRatio * currentHalfLength;

            for (int r = 0; r < rows; r++) {
                double rRatio = ((double) r / (rows - 1)) * 2.0 - 1.0; // -1.0 (left) to +1.0 (right)
                double rDist = rRatio * currentHalfWidth;

                // Gentle, thin wave ripples (wind ripple effect)
                double waveTraveling = Math.sin(wavePhase - fDist * 2.8) * 0.040;

                double edgeWeight = Math.abs(rRatio);
                double flutter = Math.sin(wavePhase * 1.38 - fDist * 3.2 + rRatio * 2.0) * (0.022 * edgeWeight);

                double rearWeight = Math.max(0.0, -fRatio);
                double rearFlap = Math.cos(wavePhase * 1.15 - fDist * 3.0) * (0.018 * rearWeight * edgeWeight);

                double waveY = (waveTraveling + flutter + rearFlap) * carpetExpansion;

                double px = baseX + (fDist * fX) + (rDist * rX);
                double py = baseY + waveY;
                double pz = baseZ + (fDist * fZ) + (rDist * rZ);

                boolean isCorner = (c == 0 || c == cols - 1) && (r == 0 || r == rows - 1);
                if (isCorner && carpetExpansion > 0.3f) {
                    emitter.spawnDust(px, py, pz, dustScale * 1.15f, 1.0f, 0.84f, 0.15f, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                } else if (r == 2) {
                    // Central luminous cyan embroidery
                    emitter.spawnDust(px, py, pz, dustScale * 1.05f, 0.30f, 0.88f, 1.0f, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                } else {
                    // Main deep sapphire blue cloth
                    emitter.spawnDust(px, py, pz, dustScale, 0.10f, 0.55f, 1.0f, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                }
            }
        }

        // Radiant soft underglow beneath the carpet center
        if (carpetExpansion > 0.4f && tick % 4 == 0) {
            emitter.spawn(baseX, baseY - 0.04, baseZ, ParticleKind.GLOW, 1, 0.30f, 0.01f, 0.30f, 0.0f);
        }

        // Accent spark during unfurl animation
        if (carpetExpansion > 0.1f && carpetExpansion < 0.95f) {
            double frontX = baseX + (currentHalfLength * fX);
            double frontZ = baseZ + (currentHalfLength * fZ);
            emitter.spawn(frontX, baseY, frontZ, ParticleKind.ELECTRIC_SPARK, 1, 0.10f, 0.01f, 0.10f, 0.01f);
        }

        // Cruising magic trail at the rear of the carpet when fully flying
        if (carpetExpansion >= 0.85f && tick % 4 == 0) {
            double rearX = baseX - (currentHalfLength * fX);
            double rearZ = baseZ - (currentHalfLength * fZ);
            emitter.spawn(rearX, baseY, rearZ, ParticleKind.GLOW, 1, 0.15f, 0.01f, 0.15f, 0.0f);
            emitter.spawn(rearX, baseY - 0.04, rearZ, ParticleKind.ENCHANT, 1, 0.15f, 0.01f, 0.15f, 0.05f);
        }
    }

    /**
     * Visualisoija: Crisp Circular 3D Spectrum Ring Visualizer (Monstercat / Trap Nation style).
     * <p>
     * While walking, renders a minimal subtle orbiting music orb that never obstructs vision.
     * After standing still for ~0.6s, smoothly unfurls into a 16-bar symmetric circular equalizer
     * driven by real 8-band GMUS/NBS spectrum data, floating peak-hold caps, color-transitioning
     * LED segments ({@code DUST_COLOR_TRANSITION}), expanding bass-kick floor shockwaves, and
     * treble note/spark accents. Throttled to 10 Hz with small dust scale so bars stay razor-sharp
     * without particle ghosting.
     */
    public static void visualisoijaEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        VisualisoijaState state = VISUALISOIJA_STATES.computeIfAbsent(player.uuid(), k -> new VisualisoijaState());

        double curX = player.x();
        double curY = player.y();
        double curZ = player.z();

        // 1. Movement detection & smooth morph between compact moving orb (0.0) and full spectrum ring (1.0)
        boolean moved = false;
        if (!Double.isNaN(state.lastX)) {
            double dx = curX - state.lastX;
            double dy = curY - state.lastY;
            double dz = curZ - state.lastZ;
            if ((dx * dx + dy * dy + dz * dz) > 0.0014) {
                moved = true;
            }
        }
        state.lastX = curX;
        state.lastY = curY;
        state.lastZ = curZ;

        if (moved) {
            state.idleTicks = 0;
            state.expandAlpha = Math.max(0.0f, state.expandAlpha - 0.14f);
        } else {
            state.idleTicks++;
            if (state.idleTicks >= 12) {
                state.expandAlpha = Math.min(1.0f, state.expandAlpha + 0.08f);
            } else {
                state.expandAlpha = Math.max(0.0f, state.expandAlpha - 0.06f);
            }
        }

        long nowMs = System.currentTimeMillis();
        boolean isPlaying = sync != null && sync.isPlaying();
        float energy = isPlaying ? Math.max(0.0f, Math.min(1.0f, sync.getEnergy())) : 0.0f;
        float kickEnv = isPlaying ? sync.getBassKickEnvelope(nowMs) : 0.0f;
        float accentEnv = isPlaying ? sync.getHighAccentEnvelope(nowMs) : 0.0f;

        // Detect newly arrived kick / accent timestamps (resilient to tick-order differences and odd-tick throttling)
        if (isPlaying) {
            long kickMs = sync.getLastBassKickMillis();
            if (kickMs > state.lastSeenKickMs) {
                state.lastSeenKickMs = kickMs;
                state.pendingMovingNote = true;
                if (nowMs - state.lastShockwaveMs >= 180L) {
                    state.lastShockwaveMs = nowMs;
                    state.shockwaveProgress = 0.0f;
                    state.shockwaveStrength = Math.max(0.55f, energy);
                }
            }
            long accentMs = sync.getLastHighAccentMillis();
            if (accentMs > state.lastSeenAccentMs) {
                state.lastSeenAccentMs = accentMs;
                state.pendingAccentSpark = true;
            }
        } else {
            state.pendingMovingNote = false;
            state.pendingAccentSpark = false;
        }

        // Advance active ground shockwave every tick
        if (state.shockwaveProgress < 1.0f) {
            state.shockwaveProgress = Math.min(1.0f, state.shockwaveProgress + 0.11f);
        }

        // 2. Smooth base theme hue (refined drifting cyan -> indigo -> magenta arc)
        float targetHue;
        if (!isPlaying) {
            targetHue = (float) ((tick * 0.0014) % 1.0);
        } else {
            float pitch = Math.max(0.5f, Math.min(2.0f, sync.getAvgPitch()));
            // Subtle musical hue pull from pitch + slow continuous drift
            float pitchNorm = (pitch - 0.5f) / 1.5f;
            float baseArc = 0.58f - pitchNorm * 0.24f; // bass -> deep cyan/blue, bright -> turquoise/emerald/violet
            float drift = (float) ((tick * 0.0012) % 1.0);
            targetHue = (baseArc + drift * 0.35f + 1.0f) % 1.0f;
        }
        float hueDiff = (targetHue - state.currentHue + 1.5f) % 1.0f - 0.5f;
        state.currentHue = (state.currentHue + hueDiff * 0.08f + 1.0f) % 1.0f;

        // Ultra-slow majestic ring rotation so vertical bars never smear sideways
        state.ringAngle += isPlaying ? (0.0030 + energy * 0.0030) : 0.0025;

        // 3. Update 24 symmetric bar levels (interpolated from 8 real bands) + Auto-Gain Control + peak-hold
        float[] rawBands = new float[MusicSyncState.SPECTRUM_BANDS];
        float frameMax = 0.0f;
        if (isPlaying) {
            sync.copySpectrumBands(rawBands);
            // Boost low-end punch on live bass kicks and high-end sparkle on accents
            rawBands[0] = Math.max(rawBands[0], kickEnv * 0.95f);
            rawBands[1] = Math.max(rawBands[1], kickEnv * 0.70f);
            rawBands[7] = Math.max(rawBands[7], accentEnv * 0.80f);
            for (int b = 0; b < rawBands.length; b++) {
                if (rawBands[b] > frameMax) frameMax = rawBands[b];
            }
            // Adaptive auto-gain: rises fast on loud hits, slowly relaxes toward 0.35 floor for quiet songs
            if (frameMax > state.rollingPeak) {
                state.rollingPeak = state.rollingPeak * 0.55f + frameMax * 0.45f;
            } else {
                state.rollingPeak = Math.max(0.35f, state.rollingPeak * 0.992f);
            }
        } else {
            state.rollingPeak = 0.45f;
        }

        int halfBars = VISUALIZER_BARS / 2; // 12 bars per mirrored semicircle
        for (int i = 0; i < VISUALIZER_BARS; i++) {
            // Mirror 0..11 across left semicircle and 11..0 across right semicircle
            int mirrorPos = (i < halfBars) ? i : (VISUALIZER_BARS - 1 - i);
            float bandPos = (mirrorPos / (float) (halfBars - 1)) * (MusicSyncState.SPECTRUM_BANDS - 1);
            int loBand = (int) Math.floor(bandPos);
            int hiBand = Math.min(MusicSyncState.SPECTRUM_BANDS - 1, loBand + 1);
            float bandFrac = bandPos - loBand;

            float target;
            if (isPlaying) {
                float rawInterp = rawBands[loBand] * (1.0f - bandFrac) + rawBands[hiBand] * bandFrac;
                float agcVal = Math.max(0.0f, Math.min(1.0f, rawInterp / state.rollingPeak));
                // Subtle power curve keeps loud bands towering while quiet bands drop cleanly for punchy contrast
                float shaped = (float) Math.pow(agcVal, 1.15);
                float sideShimmer = (float) (Math.sin(tick * 0.30 + i * 1.1) * 0.03 * Math.max(0.25f, energy));
                target = Math.max(0.0f, Math.min(1.0f, shaped + sideShimmer));
            } else {
                // Bright, sleek ambient breathing twin-wave when no music is playing
                double wave = 0.5 + 0.5 * Math.sin(tick * 0.10 - mirrorPos * 0.45);
                target = (float) (0.14 + wave * 0.24);
            }

            float prev = state.smoothedBars[i];
            float next;
            if (target >= prev) {
                // Snappy attack so bars slam upward right on beat hits
                next = prev + (target - prev) * (isPlaying ? 0.84f : 0.28f);
            } else {
                // Crisp musical gravity decay so bars bounce visibly between beats
                next = prev * (isPlaying ? 0.77f : 0.88f);
                if (next < 0.01f) next = 0.0f;
            }
            state.smoothedBars[i] = next;

            // Peak-hold cap physics (snaps up, pauses briefly, then glides down)
            if (next >= state.peakHold[i]) {
                state.peakHold[i] = next;
                state.peakHoldTicks[i] = 6;
            } else if (state.peakHoldTicks[i] > 0) {
                state.peakHoldTicks[i]--;
            } else {
                state.peakHold[i] = Math.max(0.0f, state.peakHold[i] - 0.038f);
            }
        }

        // 4. Compact moving mode: bright orbiting music orb so the cosmetic stays alive while walking
        if (state.expandAlpha <= 0.08f) {
            if (tick % 2 == 0) {
                renderVisualizerMovingOrb(emitter, curX, curY, curZ, state.currentHue, energy, kickEnv, isPlaying, tick);
                if (isPlaying && state.pendingMovingNote) {
                    state.pendingMovingNote = false;
                    double noteAngle = tick * 0.22;
                    emitter.spawn(
                            curX + Math.cos(noteAngle) * 0.72,
                            curY + 1.38,
                            curZ + Math.sin(noteAngle) * 0.72,
                            ParticleKind.NOTE, 0, state.currentHue, 0.0f, 0.0f, 1.0f
                    );
                }
            }
            state.pendingAccentSpark = false;
            return;
        }

        // 5. Full Circular 3D Spectrum Ring (emitted every 2 ticks to stay bold & crisp without horizontal smear)
        if (tick % 2 != 0) {
            return;
        }

        float expand = state.expandAlpha;
        double unroll = 0.42 + 0.58 * Math.sin(expand * Math.PI * 0.5);
        double ringRadius = (1.38 + kickEnv * 0.30) * unroll;
        double baseY = curY + 0.16;
        double segStepY = 0.165;

        int hottestTrebleBar = halfBars - 1;
        float hottestTrebleVal = -1.0f;

        for (int i = 0; i < VISUALIZER_BARS; i++) {
            int mirrorPos = (i < halfBars) ? i : (VISUALIZER_BARS - 1 - i);
            float arcFrac = mirrorPos / (float) (halfBars - 1); // 0.0 (bass) -> 1.0 (treble)
            double theta = state.ringAngle + (i * (Math.PI * 2.0 / VISUALIZER_BARS));
            double bx = curX + Math.cos(theta) * ringRadius;
            double bz = curZ + Math.sin(theta) * ringRadius;

            // Cohesive vivid 0.36-wide neon color arc from bass -> brilliance
            float barHue = (state.currentHue + arcFrac * 0.36f) % 1.0f;
            float barLevel = state.smoothedBars[i] * expand;
            int litSegments = Math.min(VISUALIZER_MAX_SEGMENTS, Math.round(barLevel * VISUALIZER_MAX_SEGMENTS));

            if (arcFrac >= 0.55f && barLevel > hottestTrebleVal) {
                hottestTrebleVal = barLevel;
                hottestTrebleBar = i;
            }

            // Segment 0: Bold, bright luminous ring base (keeps high brightness even in twilight/night)
            float[] baseFrom = hsvToRgb(barHue, 0.78f, 1.0f);
            float[] baseTo = hsvToRgb((barHue + 0.06f) % 1.0f, 0.95f, 0.85f);
            float baseScale = (0.88f + kickEnv * 0.18f) * (0.70f + 0.30f * expand);
            emitter.spawnDustTransition(
                    bx, baseY, bz, baseScale,
                    baseFrom[0], baseFrom[1], baseFrom[2],
                    baseTo[0], baseTo[1], baseTo[2],
                    1, 0.0f, 0.0f, 0.0f, 0.0f
            );

            // Active vertical LED segments (seg 1..litSegments)
            for (int seg = 1; seg <= litSegments; seg++) {
                float segFrac = (float) seg / VISUALIZER_MAX_SEGMENTS;
                double py = baseY + (seg * segStepY);
                float segHue = (barHue + segFrac * 0.08f) % 1.0f;

                // Bright luminous start (shifting hotter/whiter toward bar tops) -> vibrant saturated neon (never dark/black!)
                float startSat = Math.max(0.18f, 0.86f - segFrac * 0.58f - kickEnv * 0.18f);
                float[] segFrom = hsvToRgb(segHue, startSat, 1.0f);
                float[] segTo = hsvToRgb((segHue + 0.05f) % 1.0f, 0.95f, 0.88f);
                float segScale = (0.82f + segFrac * 0.24f) * (0.75f + 0.25f * expand);

                emitter.spawnDustTransition(
                        bx, py, bz, segScale,
                        segFrom[0], segFrom[1], segFrom[2],
                        segTo[0], segTo[1], segTo[2],
                        1, 0.0f, 0.0f, 0.0f, 0.0f
                );
            }

            // Floating Peak-Hold Cap (crisp bright white -> vibrant neon hovering above falling bars)
            if (isPlaying && expand > 0.40f && state.peakHold[i] > 0.16f) {
                double peakY = baseY + (state.peakHold[i] * VISUALIZER_MAX_SEGMENTS * segStepY) + 0.14;
                double topLitY = baseY + (litSegments * segStepY);
                if (peakY > topLitY + 0.06 || state.peakHold[i] > 0.45f) {
                    float[] peakTo = hsvToRgb(barHue, 0.80f, 1.0f);
                    emitter.spawnDustTransition(
                            bx, peakY, bz, 0.78f,
                            1.0f, 1.0f, 1.0f,
                            peakTo[0], peakTo[1], peakTo[2],
                            1, 0.0f, 0.0f, 0.0f, 0.0f
                    );
                }
            }
        }

        // 6. Bold expanding ground shockwave ring on bass kicks
        if (state.shockwaveProgress < 1.0f && expand > 0.45f) {
            float p = state.shockwaveProgress;
            double waveRadius = (1.42 + p * 1.25) * unroll;
            double waveY = curY + 0.08;
            float waveScale = Math.max(0.55f, (0.92f - p * 0.34f) * (0.78f + 0.22f * state.shockwaveStrength));
            float[] waveFrom = hsvToRgb(state.currentHue, 0.15f + p * 0.45f, 1.0f);
            float[] waveTo = hsvToRgb((state.currentHue + 0.10f) % 1.0f, 0.90f, 0.88f);

            int wavePoints = 20;
            for (int w = 0; w < wavePoints; w++) {
                double wTheta = state.ringAngle + (w * (Math.PI * 2.0 / wavePoints));
                double wx = curX + Math.cos(wTheta) * waveRadius;
                double wz = curZ + Math.sin(wTheta) * waveRadius;
                emitter.spawnDustTransition(
                        wx, waveY, wz, waveScale,
                        waveFrom[0], waveFrom[1], waveFrom[2],
                        waveTo[0], waveTo[1], waveTo[2],
                        1, 0.0f, 0.0f, 0.0f, 0.0f
                );
            }
        }

        // 7. Crisp treble accents: floating colored musical note + electric spark above hottest treble bar
        if (isPlaying && expand > 0.50f && (state.pendingAccentSpark || (accentEnv > 0.65f && tick % 4 == 0))) {
            state.pendingAccentSpark = false;
            double accentTheta = state.ringAngle + (hottestTrebleBar * (Math.PI * 2.0 / VISUALIZER_BARS));
            double ax = curX + Math.cos(accentTheta) * ringRadius;
            double az = curZ + Math.sin(accentTheta) * ringRadius;
            double ay = baseY + (Math.max(0.35f, state.peakHold[hottestTrebleBar]) * VISUALIZER_MAX_SEGMENTS * segStepY) + 0.28;
            float noteHue = (state.currentHue + 0.30f) % 1.0f;

            emitter.spawn(ax, ay, az, ParticleKind.ELECTRIC_SPARK, 2, 0.06f, 0.06f, 0.06f, 0.015f);
            emitter.spawn(ax, ay + 0.15, az, ParticleKind.NOTE, 0, noteHue, 0.0f, 0.0f, 1.0f);
        }
        state.pendingMovingNote = false;
    }

    private static void renderVisualizerMovingOrb(
            ParticleEmitter emitter,
            double x, double y, double z,
            float hue,
            float energy,
            float kickEnv,
            boolean isPlaying,
            int tick
    ) {
        double orbit = tick * (isPlaying ? 0.15 : 0.09);
        double radius = 0.72 + kickEnv * 0.16;
        double bob = Math.sin(tick * 0.13) * 0.16;

        double ox = x + Math.cos(orbit) * radius;
        double oy = y + 1.12 + bob;
        double oz = z + Math.sin(orbit) * radius;

        float[] from = hsvToRgb(hue, isPlaying ? 0.30f : 0.65f, 1.0f);
        float[] to = hsvToRgb((hue + 0.10f) % 1.0f, 0.92f, 0.88f);
        float coreScale = isPlaying ? (0.85f + energy * 0.25f + kickEnv * 0.15f) : 0.75f;

        emitter.spawnDustTransition(
                ox, oy, oz, coreScale,
                from[0], from[1], from[2],
                to[0], to[1], to[2],
                1, 0.0f, 0.0f, 0.0f, 0.0f
        );

        // Opposite bright harmonic twin orb while music is playing
        if (isPlaying) {
            double tx = x - Math.cos(orbit) * radius;
            double ty = y + 1.12 - bob;
            double tz = z - Math.sin(orbit) * radius;
            float[] twinFrom = hsvToRgb((hue + 0.26f) % 1.0f, 0.45f, 1.0f);
            float[] twinTo = hsvToRgb((hue + 0.36f) % 1.0f, 0.92f, 0.85f);
            emitter.spawnDustTransition(
                    tx, ty, tz, 0.70f + energy * 0.18f,
                    twinFrom[0], twinFrom[1], twinFrom[2],
                    twinTo[0], twinTo[1], twinTo[2],
                    1, 0.0f, 0.0f, 0.0f, 0.0f
            );
        }
    }

    // -----------------------------------------------------------------------------------------
    // Sadepilvi (Rain Cloud)
    // -----------------------------------------------------------------------------------------

    private static final double[][] CLOUD_NODES = {
            { 0.00,  0.00,  0.00}, // Central core
            { 0.22,  0.02,  0.15}, // Front-right puff
            {-0.20,  0.01,  0.18}, // Front-left puff
            { 0.20, -0.01, -0.18}, // Back-right puff
            {-0.22,  0.03, -0.15}, // Back-left puff
            { 0.00,  0.08,  0.00}  // Upper puff dome
    };

    /**
     * Sadepilvi: A fluffy storm cloud floats above the player's head with gentle bobbing,
     * dripping water droplets and occasional subtle electric sparks.
     */
    public static void sadepilviEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        double headY = player.sneaking() ? 2.30 : 2.55;
        double bob = Math.sin(tick * 0.08) * 0.04;
        double cy = player.y() + headY + bob;
        double cx = player.x();
        double cz = player.z();

        // 1. Cloud volume: Cluster of puffy cloud nodes forming an organic cloud shape
        int idx1 = tick % CLOUD_NODES.length;
        int idx2 = (tick + 3) % CLOUD_NODES.length;

        double[] p1 = CLOUD_NODES[idx1];
        emitter.spawn(cx + p1[0], cy + p1[1], cz + p1[2], ParticleKind.CLOUD, 1, 0.08f, 0.04f, 0.08f, 0.0f);

        double[] p2 = CLOUD_NODES[idx2];
        emitter.spawn(cx + p2[0], cy + p2[1], cz + p2[2], ParticleKind.CLOUD, 1, 0.08f, 0.04f, 0.08f, 0.0f);

        // Soft overcast storm-gray dust specks under the cloud every 2 ticks
        if (tick % 2 == 0) {
            double angle = (tick * 0.35) % (Math.PI * 2);
            double r = 0.22;
            double gx = cx + Math.cos(angle) * r;
            double gz = cz + Math.sin(angle) * r;
            emitter.spawnDust(gx, cy - 0.03, gz, 0.70f, 0.48f, 0.52f, 0.58f, 1, 0.03f, 0.02f, 0.03f, 0.0f);
        }

        // 2. Dripping raindrops falling downwards
        if (tick % 2 == 0) {
            double dropAngle = ((tick * 137.5) % 360.0) * (Math.PI / 180.0);
            double dropRadius = 0.04 + (((tick * 67) % 100) / 100.0) * 0.24;
            double dx = cx + Math.cos(dropAngle) * dropRadius;
            double dz = cz + Math.sin(dropAngle) * dropRadius;

            emitter.spawn(dx, cy - 0.06, dz, ParticleKind.FALLING_DRIPSTONE_WATER, 1, 0.02f, 0.01f, 0.02f, 0.01f);
        }

        // Dripping water droplet swelling under the cloud
        if (tick % 5 == 0) {
            double dropAngle = (((tick + 2) * 97.3) % 360.0) * (Math.PI / 180.0);
            double dropRadius = 0.06 + (((tick * 31) % 100) / 100.0) * 0.22;
            double dx = cx + Math.cos(dropAngle) * dropRadius;
            double dz = cz + Math.sin(dropAngle) * dropRadius;

            emitter.spawn(dx, cy - 0.04, dz, ParticleKind.DRIPPING_WATER, 1, 0.01f, 0.01f, 0.01f, 0.0f);
        }

        // 3. Occasional lightning spark inside the cloud (every ~6s / 120 ticks)
        if (tick % 120 == 0) {
            emitter.spawn(cx, cy + 0.05, cz, ParticleKind.ELECTRIC_SPARK, 2, 0.12f, 0.06f, 0.12f, 0.02f);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Linnunrata (Milky Way Galaxy - Grand-Design 2-Arm Continuous Spiral Disc)
    // -----------------------------------------------------------------------------------------

    /**
     * Linnunrata: A majestic, continuous 2-arm Grand-Design spiral galaxy spinning above the player's head.
     */
    public static void linnunrataEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        double headY = player.sneaking() ? 2.25 : 2.50;
        double cy = player.y() + headY;
        double cx = player.x();
        double cz = player.z();

        // Smooth continuous galactic rotation
        double spin = tick * 0.035;
        double tiltAngle = Math.toRadians(24.0); // 24-degree tilt for 3D perspective
        double cosTilt = Math.cos(tiltAngle);
        double sinTilt = Math.sin(tiltAngle);

        // 1. Supermassive Galactic Nucleus & Dense Circular Core
        emitter.spawnDust(cx, cy, cz, 0.95f, 1.0f, 0.98f, 0.85f, 1, 0.02f, 0.02f, 0.02f, 0.0f);
        if (tick % 4 == 0) {
            emitter.spawn(cx, cy, cz, ParticleKind.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
        }

        // Circular inner stellar cluster (dense core bulge)
        int coreStarCount = 6;
        for (int i = 0; i < coreStarCount; i++) {
            double angle = spin + i * (Math.PI * 2.0 / coreStarCount);
            double r = 0.08 + ((i % 2 == 0) ? 0.04 : 0.07);
            double bx = cx + r * Math.cos(angle);
            double bz = cz + r * Math.sin(angle) * cosTilt;
            double by = cy + r * Math.sin(angle) * sinTilt;
            emitter.spawnDust(bx, by, bz, 0.70f, 1.0f, 0.92f, 0.65f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
        }

        // 2. Two Grand-Design Continuous Spiral Arms (180 degrees apart, high continuous winding)
        int pointsPerArm = 16;
        for (int arm = 0; arm < 2; arm++) {
            double armOffset = arm * Math.PI;

            for (int i = 0; i < pointsPerArm; i++) {
                float u = (float) i / (pointsPerArm - 1);
                double r = 0.14 + 0.66 * Math.pow(u, 0.82);
                double theta = spin + armOffset + u * 4.2;

                double dx = r * Math.cos(theta);
                double dz = r * Math.sin(theta);
                double px = cx + dx;
                double py = cy + dz * sinTilt;
                double pz = cz + dz * cosTilt;

                float red, green, blue;
                if (u <= 0.20f) {
                    red = 1.00f; green = 0.94f; blue = 0.75f;
                } else if (u <= 0.55f) {
                    red = 0.15f; green = 0.85f; blue = 1.00f;
                } else if (u <= 0.78f) {
                    red = 0.98f; green = 0.22f; blue = 0.78f;
                } else {
                    red = 0.65f; green = 0.20f; blue = 0.98f;
                }

                float size = 0.50f + (1.0f - u) * 0.25f;
                emitter.spawnDust(px, py, pz, size, red, green, blue, 1, 0.01f, 0.01f, 0.01f, 0.0f);

                // Volumetric arm width: secondary offset cloud puff every alternating point
                if (i % 2 == 1) {
                    double offsetAngle = theta + ((i % 4 == 1) ? 0.09 : -0.09);
                    double offsetR = r + ((i % 4 == 1) ? 0.04 : -0.04);
                    double ox = cx + offsetR * Math.cos(offsetAngle);
                    double oz = cz + offsetR * Math.sin(offsetAngle) * cosTilt;
                    double oy = cy + offsetR * Math.sin(offsetAngle) * sinTilt;

                    emitter.spawnDust(ox, oy, oz, size * 0.85f, red * 0.9f, green * 0.9f, blue * 0.9f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                }
            }
        }

        // 3. Twinkling Halo Stars & Globular Clusters
        if (tick % 4 == 0) {
            double starAngle = spin + ((tick * 47) % 360) * (Math.PI / 180.0);
            double starR = 0.32 + (((tick * 19) % 100) / 100.0) * 0.45;
            double sx = cx + starR * Math.cos(starAngle);
            double sz = cz + starR * Math.sin(starAngle) * cosTilt;
            double sy = cy + starR * Math.sin(starAngle) * sinTilt;
            emitter.spawn(sx, sy, sz, ParticleKind.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Enkelin siivet (Growtopia Angel Wings - Fully Animated 3D Flap)
    // -----------------------------------------------------------------------------------------

    /**
     * Enkelin siivet: Growtopia-authentic Angel Wings positioned on the player's back
     * with fully animated 3D flapping & fluttering cycle.
     */
    public static void enkelinSiivetEffect(
            ParticlePlayerSnapshot player,
            ParticleEmitter emitter,
            @Nullable MusicSyncState sync,
            int tick
    ) {
        if (tick % 2 != 0) return;

        // 1. Torso orientation: Use player body yaw so wings align to the TORSO
        boolean isSneaking = player.sneaking();
        boolean isProne = player.gliding() || player.swimming();
        boolean isSitting = player.insideVehicle();

        float bodyYaw = isProne ? player.yaw() : player.bodyYaw();
        double yawRad = Math.toRadians(bodyYaw);

        // Direction vectors based on player body yaw
        double fX = -Math.sin(yawRad); // Forward X
        double fZ =  Math.cos(yawRad); // Forward Z
        double rX =  Math.cos(yawRad); // Right X
        double rZ =  Math.sin(yawRad); // Right Z

        // 2. Torso posture & 3D tilt calculation (Standing vs Sneaking vs Gliding/Swimming vs Sitting)
        double anchorX, anchorY, anchorZ;
        double tiltCos, tiltSin;

        if (isProne) {
            double tilt = Math.toRadians(player.pitch() + 90.0);
            tiltCos = Math.cos(tilt);
            tiltSin = Math.sin(tilt);
            anchorX = player.x() - (fX * 0.15);
            anchorY = player.y() + 0.45;
            anchorZ = player.z() - (fZ * 0.15);
        } else if (isSneaking) {
            double tilt = Math.toRadians(28.6);
            tiltCos = Math.cos(tilt);
            tiltSin = Math.sin(tilt);
            anchorX = player.x() - (fX * 0.22);
            anchorY = player.y() + 1.26;
            anchorZ = player.z() - (fZ * 0.22);
        } else if (isSitting) {
            tiltCos = 1.0;
            tiltSin = 0.0;
            anchorX = player.x() - (fX * 0.14);
            anchorY = player.y() + 0.95;
            anchorZ = player.z() - (fZ * 0.14);
        } else {
            tiltCos = 1.0;
            tiltSin = 0.0;
            anchorX = player.x() - (fX * 0.14);
            anchorY = player.y() + 1.25;
            anchorZ = player.z() - (fZ * 0.14);
        }

        // Dynamic flapping animation cycle
        boolean isAirborne = isProne || !player.onGround();
        double speedMult = isAirborne ? 0.28 : (player.sprinting() ? 0.24 : 0.18);
        double cycle = (tick * speedMult) % (Math.PI * 2.0);
        double flap = Math.sin(cycle);

        double ampMult = isAirborne ? 1.4 : 1.0;
        double splayAngle = flap * 0.22 * ampMult;
        double sweepAngle = flap * 0.30 * ampMult;

        double cosSplay = Math.cos(splayAngle);
        double sinSplay = Math.sin(splayAngle);
        double sinSweep = Math.sin(sweepAngle);

        double hingeX = 0.14;

        // Render both wings (side: -1.0 = left wing, +1.0 = right wing)
        for (double side : new double[]{-1.0, 1.0}) {

            // 1. Upper Rounded Shoulder Arch / Dome
            for (int i = 0; i <= 6; i++) {
                double arcAngle = Math.PI * (i / 6.0);
                double rawX = 0.29 - (0.13 * Math.cos(arcAngle));
                double rawY = 0.14 * Math.sin(arcAngle);

                double lx = rawX - hingeX;
                double rotX = (hingeX + (lx * cosSplay - rawY * sinSplay)) * side;
                double rotY = lx * sinSplay + rawY * cosSplay;
                double localF = -lx * sinSweep - 0.02;

                double dY = rotY * tiltCos - localF * tiltSin;
                double dF = rotY * tiltSin + localF * tiltCos;

                double px = anchorX + (rX * rotX) + (fX * dF);
                double py = anchorY + dY;
                double pz = anchorZ + (rZ * rotX) + (fZ * dF);

                if (i >= 2 && i <= 4) {
                    emitter.spawnDust(px, py, pz, 0.72f, 1.0f, 1.0f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                } else {
                    emitter.spawnDust(px, py, pz, 0.68f, 0.94f, 0.96f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                }
            }

            // Dome interior fill puff
            double fillLx = 0.29 - hingeX;
            double fillLy = 0.06;
            double fillRotX = (hingeX + (fillLx * cosSplay - fillLy * sinSplay)) * side;
            double fillRotY = fillLx * sinSplay + fillLy * cosSplay;
            double fillLocalF = -fillLx * sinSweep - 0.02;

            double fillDY = fillRotY * tiltCos - fillLocalF * tiltSin;
            double fillDF = fillRotY * tiltSin + fillLocalF * tiltCos;

            emitter.spawnDust(
                    anchorX + (rX * fillRotX) + (fX * fillDF),
                    anchorY + fillDY,
                    anchorZ + (rZ * fillRotX) + (fZ * fillDF),
                    0.68f, 0.94f, 0.96f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f
            );

            // 2. Three Vertical Feather Columns (Inner, Middle, Outer)
            double[] colX = {0.18, 0.29, 0.40};
            double[] colBottom = {-0.42, -0.50, -0.45};
            int[] colPoints = {6, 7, 6};

            for (int c = 0; c < 3; c++) {
                double rawX = colX[c];
                double bY = colBottom[c];
                int pts = colPoints[c];

                for (int p = 0; p < pts; p++) {
                    double rawY = -0.04 - (p / (double) (pts - 1)) * (-bY - 0.04);

                    double lx = rawX - hingeX;
                    double rotX = (hingeX + (lx * cosSplay - rawY * sinSplay)) * side;
                    double rotY = lx * sinSplay + rawY * cosSplay;
                    double localF = -lx * sinSweep - 0.02;

                    double dY = rotY * tiltCos - localF * tiltSin;
                    double dF = rotY * tiltSin + localF * tiltCos;

                    double px = anchorX + (rX * rotX) + (fX * dF);
                    double py = anchorY + dY;
                    double pz = anchorZ + (rZ * rotX) + (fZ * dF);

                    if (c == 1) {
                        emitter.spawnDust(px, py, pz, 0.72f, 1.0f, 1.0f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                    } else {
                        emitter.spawnDust(px, py, pz, 0.68f, 0.94f, 0.96f, 1.0f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                    }
                }

                // Shaded groove between columns
                if (c < 2) {
                    double rawSeamX = (colX[c] + colX[c + 1]) / 2.0;
                    for (int s = 1; s < 5; s++) {
                        double rawSeamY = -0.06 - s * 0.08;
                        double lx = rawSeamX - hingeX;
                        double rotX = (hingeX + (lx * cosSplay - rawSeamY * sinSplay)) * side;
                        double rotY = lx * sinSplay + rawSeamY * cosSplay;
                        double seamLocalF = -lx * sinSweep - 0.01;

                        double seamDY = rotY * tiltCos - seamLocalF * tiltSin;
                        double seamDF = rotY * tiltSin + seamLocalF * tiltCos;

                        double sx = anchorX + (rX * rotX) + (fX * seamDF);
                        double sy = anchorY + seamDY;
                        double sz = anchorZ + (rZ * rotX) + (fZ * seamDF);
                        emitter.spawnDust(sx, sy, sz, 0.55f, 0.82f, 0.86f, 0.92f, 1, 0.01f, 0.01f, 0.01f, 0.0f);
                    }
                }
            }

            // 3. Holy Gleam at the bottom tip of the middle feather and on flap peaks
            if (tick % 6 == 0 || flap > 0.85) {
                double rawTipX = 0.29;
                double rawTipY = -0.52;
                double lx = rawTipX - hingeX;
                double rotX = (hingeX + (lx * cosSplay - rawTipY * sinSplay)) * side;
                double rotY = lx * sinSplay + rawTipY * cosSplay;
                double tipLocalF = -lx * sinSweep - 0.02;

                double tipDY = rotY * tiltCos - tipLocalF * tiltSin;
                double tipDF = rotY * tiltSin + tipLocalF * tiltCos;

                double tx = anchorX + (rX * rotX) + (fX * tipDF);
                double ty = anchorY + tipDY;
                double tz = anchorZ + (rZ * rotX) + (fZ * tipDF);
                emitter.spawn(tx, ty, tz, ParticleKind.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
            }
        }
    }
}
