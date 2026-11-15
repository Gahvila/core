package net.gahvila.gahvilacore.Profiles.Particles.Backend.Effect;

import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.data.ParticleDustData;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.sync.MusicSyncState;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Packet.PacketParticleUtil;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reusable visual styles and generators for particle effects.
 * Direct packet dispatch via PacketEvents provides maximum server & client performance.
 */
public final class ParticleStyles {

    private ParticleStyles() {}

    // Magic carpet animation state tracking per player
    private static final Map<UUID, CarpetAnimationState> CARPET_STATES = new ConcurrentHashMap<>();

    public static class CarpetAnimationState {
        public float progress = 0.0f; // 0.0 = companion blob, 1.0 = fully deployed carpet
    }

    // Visualisoija idle & fade-in state tracking per player
    private static final Map<UUID, VisualisoijaState> VISUALISOIJA_STATES = new ConcurrentHashMap<>();

    public static class VisualisoijaState {
        public double lastX = Double.NaN;
        public double lastY = Double.NaN;
        public double lastZ = Double.NaN;
        public int idleTicks = 0;
        public float fadeAlpha = 0.0f; // 0.0 = invisible, 1.0 = fully visible
        public float currentHue = 0.55f; // Smoothly interpolated unified theme hue
    }

    public static void cleanup(UUID uuid) {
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

    // Regular Icosahedron base geometry (12 vertices, 30 edges, 20 triangular faces)
    // Golden ratio phi = (1 + sqrt(5)) / 2
    private static final double ICOSA_A = 0.5257311121191336; // 1 / sqrt(1 + phi^2)
    private static final double ICOSA_B = 0.8506508083520399; // phi / sqrt(1 + phi^2)

    private static final double[][] ICOSA_VERTICES = {
        {0, ICOSA_A, ICOSA_B},   // 0
        {0, ICOSA_A, -ICOSA_B},  // 1
        {0, -ICOSA_A, ICOSA_B},  // 2
        {0, -ICOSA_A, -ICOSA_B}, // 3
        {ICOSA_A, ICOSA_B, 0},   // 4
        {ICOSA_A, -ICOSA_B, 0},  // 5
        {-ICOSA_A, ICOSA_B, 0},  // 6
        {-ICOSA_A, -ICOSA_B, 0}, // 7
        {ICOSA_B, 0, ICOSA_A},   // 8
        {ICOSA_B, 0, -ICOSA_A},  // 9
        {-ICOSA_B, 0, ICOSA_A},  // 10
        {-ICOSA_B, 0, -ICOSA_A}  // 11
    };

    private static final int[][] ICOSA_EDGES = {
        {0, 2}, {0, 4}, {0, 6}, {0, 8}, {0, 10},
        {1, 3}, {1, 4}, {1, 6}, {1, 9}, {1, 11},
        {2, 5}, {2, 7}, {2, 8}, {2, 10},
        {3, 5}, {3, 7}, {3, 9}, {3, 11},
        {4, 6}, {4, 8}, {4, 9},
        {5, 7}, {5, 8}, {5, 9},
        {6, 10}, {6, 11},
        {7, 10}, {7, 11},
        {8, 9}, {10, 11}
    };

    /**
     * Subtle rising smoke puffs around the player's feet / trail.
     */
    public static void smokeEffect(Player player, int tick) {
        Location loc = player.getLocation().add(0, 0.05, 0);

        if (tick % 2 == 0) {
            PacketParticleUtil.spawnParticle(loc, ParticleTypes.SMOKE, 1, 0.20f, 0.05f, 0.20f, 0.01f);
        }

        if (tick % 6 == 0) {
            PacketParticleUtil.spawnParticle(loc.add(0, 0.1, 0), ParticleTypes.CAMPFIRE_COSY_SMOKE, 1, 0.12f, 0.05f, 0.12f, 0.005f);
        }
    }

    /**
     * Flickering warm flames around the player's feet with occasional sparks.
     */
    public static void fireEffect(Player player, int tick) {
        Location loc = player.getLocation().add(0, 0.08, 0);

        if (tick % 2 == 0) {
            PacketParticleUtil.spawnParticle(loc, ParticleTypes.FLAME, 1, 0.20f, 0.05f, 0.20f, 0.015f);
        }

        if (tick % 5 == 0) {
            PacketParticleUtil.spawnParticle(loc.add(0, 0.2, 0), ParticleTypes.SMALL_FLAME, 1, 0.15f, 0.08f, 0.15f, 0.01f);
        }

        if (tick % 16 == 0) {
            PacketParticleUtil.spawnParticle(loc.add(0, 0.15, 0), ParticleTypes.LAVA, 1, 0.15f, 0.05f, 0.15f, 0.0f);
        }
    }

    /**
     * Kimallus: A very faint, subtle sparkling effect dancing around the player's head,
     * signifying handsomeness / charm. Kept very minimalist: at most 1-2 faint sparkles visible at once.
     */
    public static void kimallusEffect(Player player, int tick) {
        Location loc = player.getLocation().add(0, 1.95, 0);

        // One delicate white sparkle every 24 ticks (~1.2s)
        if (tick % 24 == 0) {
            PacketParticleUtil.spawnParticle(loc, ParticleTypes.END_ROD, 1, 0.22f, 0.12f, 0.22f, 0.001f);
        }

        // One faint soft golden dust speck offset by 12 ticks
        if (tick % 24 == 12) {
            var goldDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.40f, 1.0f, 0.90f, 0.45f));
            PacketParticleUtil.spawnParticle(loc, goldDust, 1, 0.20f, 0.12f, 0.20f, 0.0f);
        }
    }

    /**
     * Taikamatto: A blue magical critter blob floats near the player when walking/idle.
     * When the player takes flight, it erupts into a spinning vortex that wraps around the player
     * while expanding outwards, unfurling into an undulating 3D wavy flying carpet.
     * When landing, it rolls up into a rising spiral and reforms into the companion blob.
     */
    public static void taikamattoEffect(Player player, int tick) {
        CarpetAnimationState state = CARPET_STATES.computeIfAbsent(player.getUniqueId(), k -> new CarpetAnimationState());
        boolean isFlying = player.isFlying() || player.isGliding();

        // Smooth transition over ~1.0s at 20 ticks/sec
        if (isFlying) {
            state.progress = Math.min(1.0f, state.progress + 0.05f);
        } else {
            state.progress = Math.max(0.0f, state.progress - 0.05f);
        }

        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        double yawRad = Math.toRadians(loc.getYaw());
        double fX = -Math.sin(yawRad);
        double fZ = Math.cos(yawRad);
        double rX = Math.cos(yawRad);
        double rZ = Math.sin(yawRad);

        // Organic, lively 3D flight trajectory around the player
        int seed = player.getUniqueId().hashCode();
        double pOffset = (seed & 0x7FFF) * 0.001; // unique phase per player

        double t = tick * 0.05 + pOffset;
        double orbit = t + Math.sin(t * 0.46) * 1.5 + Math.cos(t * 0.31) * 0.8;
        double radius = 0.85 + Math.sin(t * 0.73 + 1.2) * 0.35 + Math.cos(t * 1.15) * 0.15;
        double height = 1.35 + Math.sin(t * 0.62) * 0.45 + Math.cos(t * 1.33) * 0.20;

        // Lively quick flutter / hover shimmer
        double flutterX = Math.cos(tick * 0.28) * 0.04;
        double flutterY = Math.sin(tick * 0.32) * 0.05;
        double flutterZ = Math.sin(tick * 0.28) * 0.04;

        double blobX = loc.getX() + (Math.cos(orbit) * radius) + flutterX;
        double blobY = loc.getY() + height + flutterY;
        double blobZ = loc.getZ() + (Math.sin(orbit) * radius) + flutterZ;

        float progress = state.progress;

        if (progress <= 0.02f) {
            // Grounded idle: lively playful companion blob
            renderCritterBlob(world, blobX, blobY, blobZ, tick);
        } else if (progress >= 0.98f) {
            // Fully flying: undulating 3D wavy magic carpet (emit every 2 ticks to prevent ghosting)
            if (tick % 2 == 0) {
                renderMagicCarpet(world, loc, fX, fZ, rX, rZ, tick, 1.0f);
            }
        } else {
            // Spinning vortex pull-out / retraction animation around player
            renderSpinningTransition(world, loc, fX, fZ, rX, rZ, tick, progress, isFlying);
        }
    }

    private static void renderSpinningTransition(World world, Location loc, double fX, double fZ, double rX, double rZ, int tick, float progress, boolean isFlying) {
        double yawRad = Math.toRadians(loc.getYaw());

        // Fast rotation around player: spin angle advances with tick and progress
        double spinAngle = (tick * 0.35) + (progress * Math.PI * 4.0);

        // Helical ribbon winding around the player body
        int ribbonPoints = 12;
        var ribbonCore = new Particle<>(ParticleTypes.DUST, new ParticleDustData(1.05f, 0.10f, 0.58f, 1.0f));
        var ribbonGlint = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.85f, 0.30f, 0.90f, 1.0f));

        for (int i = 0; i < ribbonPoints; i++) {
            float frac = (float) i / (ribbonPoints - 1); // 0.0 (lead) to 1.0 (tail)
            float u = progress - (frac * 0.30f);
            if (u < 0.0f || u > 1.0f) continue;

            // Height descends from shoulder (loc.y + 1.25) to feet (loc.y - 0.08)
            double py = (loc.getY() + 1.25) * (1.0 - u) + (loc.getY() - 0.08) * u;

            // Spiral radius starts at 0.45m near shoulder/torso and expands out to 1.0m as it spins down
            double radius = 0.45 + (u * 0.55);

            // Angle spirals around player: 2 full rotations
            double angle = yawRad + spinAngle - (u * Math.PI * 3.5);

            double px = loc.getX() + Math.cos(angle) * radius;
            double pz = loc.getZ() + Math.sin(angle) * radius;

            PacketParticleUtil.spawnParticle(world, px, py, pz, ribbonCore, 1, 0.01f, 0.01f, 0.01f, 0.0f);
            if (i % 3 == 0) {
                PacketParticleUtil.spawnParticle(world, px, py + 0.02, pz, ribbonGlint, 1, 0.01f, 0.01f, 0.01f, 0.0f);
            }
            if (i == 0 && tick % 2 == 0) {
                // Electric spark at the leading tip of the spinning vortex
                PacketParticleUtil.spawnParticle(world, px, py, pz, ParticleTypes.ELECTRIC_SPARK, 1, 0.04f, 0.04f, 0.04f, 0.01f);
            }
        }

        // As the vortex reaches down toward feet (progress >= 0.25), unfurl and expand the carpet
        if (progress >= 0.25f && tick % 2 == 0) {
            float carpetExpansion = Math.min(1.0f, (progress - 0.25f) / 0.75f);
            renderMagicCarpet(world, loc, fX, fZ, rX, rZ, tick, carpetExpansion);
        }
    }

    private static void renderCritterBlob(World world, double x, double y, double z, int tick) {
        // Vibrant glowing blue critter blob core
        var coreDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(1.30f, 0.12f, 0.60f, 1.0f));
        PacketParticleUtil.spawnParticle(world, x, y, z, coreDust, 2, 0.04f, 0.04f, 0.04f, 0.0f);

        // Bright sparkling eye / luminous soul
        var eyeDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.55f, 1.0f, 1.0f, 1.0f));
        PacketParticleUtil.spawnParticle(world, x, y + 0.04, z, eyeDust, 1, 0.01f, 0.01f, 0.01f, 0.0f);

        // Playful fluttering micro-sparkle
        if (tick % 3 == 0) {
            PacketParticleUtil.spawnParticle(world, x, y, z, ParticleTypes.ELECTRIC_SPARK, 1, 0.04f, 0.04f, 0.04f, 0.005f);
        }

        // Faint, delicate trailing dust speck as it zips through the air
        if (tick % 2 == 0) {
            var trailDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.60f, 0.30f, 0.85f, 1.0f));
            PacketParticleUtil.spawnParticle(world, x, y - 0.02, z, trailDust, 1, 0.02f, 0.02f, 0.02f, 0.0f);
        }
    }

    private static void renderMagicCarpet(World world, Location loc, double fX, double fZ, double rX, double rZ, int tick, float carpetExpansion) {
        // Dimensions scale smoothly as carpet unrolls (1.7m length x 1.1m width)
        double currentHalfLength = 0.85 * carpetExpansion;
        double currentHalfWidth = 0.55 * Math.min(1.0, carpetExpansion * 1.20);

        // Clean, crisp dust scale to keep the cloth thin and avoid particle volume buildup
        float dustScale = Math.max(0.35f, 0.90f * carpetExpansion);
        var blueCarpetDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(dustScale, 0.10f, 0.55f, 1.0f));
        var centerPatternDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(dustScale * 1.05f, 0.30f, 0.88f, 1.0f));
        var cornerTasselDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(dustScale * 1.15f, 1.0f, 0.84f, 0.15f));

        double baseX = loc.getX();
        double baseY = loc.getY() - 0.06;
        double baseZ = loc.getZ();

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
                // 1) Primary wave traveling backwards along the cloth length
                double waveTraveling = Math.sin(wavePhase - fDist * 2.8) * 0.040;

                // 2) Fluttering edge ripple (flaps slightly toward lateral edges)
                double edgeWeight = Math.abs(rRatio);
                double flutter = Math.sin(wavePhase * 1.38 - fDist * 3.2 + rRatio * 2.0) * (0.022 * edgeWeight);

                // 3) Trailing corner & rear flap
                double rearWeight = Math.max(0.0, -fRatio);
                double rearFlap = Math.cos(wavePhase * 1.15 - fDist * 3.0) * (0.018 * rearWeight * edgeWeight);

                double waveY = (waveTraveling + flutter + rearFlap) * carpetExpansion;

                double px = baseX + (fDist * fX) + (rDist * rX);
                double py = baseY + waveY;
                double pz = baseZ + (fDist * fZ) + (rDist * rZ);

                boolean isCorner = (c == 0 || c == cols - 1) && (r == 0 || r == rows - 1);
                if (isCorner && carpetExpansion > 0.3f) {
                    PacketParticleUtil.spawnParticle(world, px, py, pz, cornerTasselDust, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                } else if (r == 2) {
                    // Central luminous cyan embroidery
                    PacketParticleUtil.spawnParticle(world, px, py, pz, centerPatternDust, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                } else {
                    // Main deep sapphire blue cloth (single particle with zero offset for crisp definition)
                    PacketParticleUtil.spawnParticle(world, px, py, pz, blueCarpetDust, 1, 0.0f, 0.0f, 0.0f, 0.0f);
                }
            }
        }

        // Radiant soft underglow beneath the carpet center
        if (carpetExpansion > 0.4f && tick % 4 == 0) {
            PacketParticleUtil.spawnParticle(world, baseX, baseY - 0.04, baseZ, ParticleTypes.GLOW, 1, 0.30f, 0.01f, 0.30f, 0.0f);
        }

        // Accent spark during unfurl animation
        if (carpetExpansion > 0.1f && carpetExpansion < 0.95f) {
            double frontX = baseX + (currentHalfLength * fX);
            double frontZ = baseZ + (currentHalfLength * fZ);
            PacketParticleUtil.spawnParticle(world, frontX, baseY, frontZ, ParticleTypes.ELECTRIC_SPARK, 1, 0.10f, 0.01f, 0.10f, 0.01f);
        }

        // Cruising magic trail at the rear of the carpet when fully flying
        if (carpetExpansion >= 0.85f && tick % 4 == 0) {
            double rearX = baseX - (currentHalfLength * fX);
            double rearZ = baseZ - (currentHalfLength * fZ);
            PacketParticleUtil.spawnParticle(world, rearX, baseY, rearZ, ParticleTypes.GLOW, 1, 0.15f, 0.01f, 0.15f, 0.0f);
            PacketParticleUtil.spawnParticle(world, rearX, baseY - 0.04, rearZ, ParticleTypes.ENCHANT, 1, 0.15f, 0.01f, 0.15f, 0.05f);
        }
    }

    /**
     * Visualisoija: Retro 3D Icosahedron Audio Visualizer (Winamp / Windows Media Player style).
     * Envelopes the player in a massive, sharp 3D regular icosahedron wireframe (20 triangular faces, 12 vertices, 30 edges).
     * Appears only when the player has been idle for 1 second, fading in smoothly.
     * The polyhedron slowly tumbles and rotates in 3D around the player with multi-color neon gradients.
     * Oscilloscope vertex jitter vibrates with sound energy.
     * Bass kicks violently expand the geometry in an elastic shockwave.
     */
    public static void visualisoijaEffect(Player player, int tick) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        // 1. Idle detection & smooth fade animation
        VisualisoijaState state = VISUALISOIJA_STATES.computeIfAbsent(player.getUniqueId(), k -> new VisualisoijaState());

        double curX = loc.getX();
        double curY = loc.getY();
        double curZ = loc.getZ();

        boolean moved = false;
        if (!Double.isNaN(state.lastX)) {
            double dx = curX - state.lastX;
            double dy = curY - state.lastY;
            double dz = curZ - state.lastZ;
            // Movement greater than ~3.5cm indicates walking, jumping, or falling
            if ((dx * dx + dy * dy + dz * dz) > 0.0012) {
                moved = true;
            }
        }
        state.lastX = curX;
        state.lastY = curY;
        state.lastZ = curZ;

        if (moved) {
            state.idleTicks = 0;
            // Smooth fade out when moving (~6-8 ticks, 0.35s)
            state.fadeAlpha = Math.max(0.0f, state.fadeAlpha - 0.14f);
        } else {
            state.idleTicks++;
            // Must stand idle for at least 1 second (20 server ticks) before fading in
            if (state.idleTicks >= 20) {
                // Smooth fade in over ~20 ticks (1.0s)
                state.fadeAlpha = Math.min(1.0f, state.fadeAlpha + 0.05f);
            } else {
                state.fadeAlpha = Math.max(0.0f, state.fadeAlpha - 0.08f);
            }
        }

        if (state.fadeAlpha <= 0.02f) {
            return; // Completely invisible while moving or before 1s idle delay
        }

        float alpha = state.fadeAlpha;

        MusicSyncState sync = GahvilaCore.getInstance() != null && GahvilaCore.getInstance().getMusicSyncManager() != null
                ? GahvilaCore.getInstance().getMusicSyncManager().getSyncState(player)
                : null;
        boolean isPlaying = sync != null && sync.isPlaying();

        double cx = curX;
        double cy = curY + 1.25; // Centered around player's torso
        double cz = curZ;

        float tempo = isPlaying ? sync.getTempo() : 20.0f;
        float energy = isPlaying ? sync.getEnergy() : 0.0f;
        boolean bassKick = isPlaying && sync.isBassKick();
        boolean highAccent = isPlaying && sync.isHighAccent();

        // Large surrounding radius: base 2.2m, gentle breathing idle pulse, shockwave kick up to 2.9m+
        double idlePulse = Math.sin(tick * 0.07) * 0.06;
        double kickExpansion = bassKick ? 0.70 : (energy * 0.40);

        // Smooth expansion as it fades in
        double unroll = 0.70 + 0.30 * Math.sin(alpha * Math.PI * 0.5);
        double radius = (2.20 + idlePulse + kickExpansion) * unroll;

        // 3D rotation angles (compound tumbling rotation for full 3D depth)
        // Energy-weighted rotation: gently drifts during rests/sustains and accelerates on energetic note passages
        double tempoFactor = Math.max(0.6, Math.min(1.5, tempo / 18.0));
        double rotSpeed = isPlaying ? (0.015 + (energy * 0.022) * tempoFactor) : 0.014;
        double aX = tick * (rotSpeed * 0.65);
        double aY = tick * rotSpeed;
        double aZ = tick * (rotSpeed * 0.35);

        double cosX = Math.cos(aX), sinX = Math.sin(aX);
        double cosY = Math.cos(aY), sinY = Math.sin(aY);
        double cosZ = Math.cos(aZ), sinZ = Math.sin(aZ);

        // Oscilloscope vertex jitter/shake proportional to audio energy
        double jitterAmp = energy * 0.12;

        // Unified multi-color chromatic shifting system:
        // The visualizer maintains a cohesive, harmonious theme across all vertices and edges,
        // while smoothly flowing through an expanded spectrum of rich neon colors.
        float targetHue;
        if (!isPlaying) {
            // Idle Screensaver: slow, serene color cycle through the full spectrum (sapphire -> purple -> magenta -> coral -> gold -> emerald -> cyan)
            targetHue = (float) ((tick * 0.0035) % 1.0);
        } else {
            // Music Mode: Pitch dynamically maps across an expanded chromatic spectrum:
            // Low Bass (Violet/Magenta) -> Low-Mids (Indigo/Blue) -> Mids (Cyber Cyan/Teal) -> High-Mids (Laser Emerald) -> Treble (Gold/Amber/Orange)
            float pitch = sync.getAvgPitch();
            float pitchHue;
            if (pitch < 0.60f) {
                // Low Bass: Neon Magenta to Deep Violet (0.83 to 0.95)
                pitchHue = 0.83f + Math.max(0.0f, pitch / 0.60f) * 0.12f;
            } else if (pitch < 0.90f) {
                // Low-Mids: Royal Blue to Indigo (0.65 to 0.78)
                pitchHue = 0.65f + ((pitch - 0.60f) / 0.30f) * 0.13f;
            } else if (pitch < 1.15f) {
                // Mids: Cyber Cyan to Aqua (0.50 to 0.60)
                pitchHue = 0.50f + ((pitch - 0.90f) / 0.25f) * 0.10f;
            } else if (pitch < 1.40f) {
                // High-Mids: Laser Emerald to Mint Lime (0.32 to 0.45)
                pitchHue = 0.32f + ((pitch - 1.15f) / 0.25f) * 0.13f;
            } else {
                // High Treble: Radiant Gold to Sunburst Orange (0.08 to 0.18)
                float t = Math.min(1.0f, (pitch - 1.40f) / 0.40f);
                pitchHue = 0.16f - (t * 0.09f);
            }

            // Subtle continuous drift so even repeating notes glide smoothly through variations
            float timeOffset = (float) ((tick * 0.002) % 1.0);
            targetHue = (pitchHue + timeOffset * 0.15f) % 1.0f;
        }

        // Smooth angular interpolation for liquid, seamless color shifting
        float diff = (targetHue - state.currentHue + 1.5f) % 1.0f - 0.5f;
        state.currentHue = (state.currentHue + diff * 0.12f + 1.0f) % 1.0f;

        float sat = bassKick ? 0.50f : 0.92f;
        float val = 1.0f;

        // Primary wireframe color
        float[] primaryRgb = hsvToRgb(state.currentHue, sat, val);

        // Harmonious secondary shade (shifted by a subtle 15 degrees in hue for elegant 3D depth)
        float[] secondaryRgb = hsvToRgb((state.currentHue + 0.04f) % 1.0f, sat * 0.88f, val);

        // Luminous vertex node color: bright gem-like highlight of the current theme
        float vr, vg, vb;
        if (bassKick) {
            // Explosive white-hot flash across all vertices on kick drum
            vr = 1.00f; vg = 0.95f; vb = 1.00f;
        } else {
            vr = Math.min(1.0f, primaryRgb[0] * 0.65f + 0.35f);
            vg = Math.min(1.0f, primaryRgb[1] * 0.65f + 0.35f);
            vb = Math.min(1.0f, primaryRgb[2] * 0.65f + 0.35f);
        }

        float vertexScale = (float) Math.max(0.35, (0.85 + energy * 0.45) * alpha);
        float edgeScale = vertexScale * 0.85f;

        // 2. Compute rotated 3D coordinates for all 12 icosahedron vertices
        double[][] worldV = new double[12][3];
        for (int k = 0; k < 12; k++) {
            double x0 = ICOSA_VERTICES[k][0];
            double y0 = ICOSA_VERTICES[k][1];
            double z0 = ICOSA_VERTICES[k][2];

            // 3D rotation: X -> Y -> Z
            double y1 = y0 * cosX - z0 * sinX;
            double z1 = y0 * sinX + z0 * cosX;
            double x1 = x0;

            double x2 = x1 * cosY + z1 * sinY;
            double z2 = -x1 * sinY + z1 * cosY;
            double y2 = y1;

            double x3 = x2 * cosZ - y2 * sinZ;
            double y3 = x2 * sinZ + y2 * cosZ;
            double z3 = z2;

            // Oscilloscope jitter along the vertex vector
            double vJitter = jitterAmp > 0 ? (Math.sin(tick * 3.1 + k * 2.7) * jitterAmp) : 0.0;
            double vRadius = radius + vJitter;

            worldV[k][0] = cx + (x3 * vRadius);
            worldV[k][1] = cy + (y3 * vRadius);
            worldV[k][2] = cz + (z3 * vRadius);
        }

        // 3. Render 30 sharp wireframe edges with cohesive harmonic depth
        var ep1 = new Particle<>(ParticleTypes.DUST, new ParticleDustData(edgeScale, primaryRgb[0], primaryRgb[1], primaryRgb[2]));
        var ep2 = new Particle<>(ParticleTypes.DUST, new ParticleDustData(edgeScale, secondaryRgb[0], secondaryRgb[1], secondaryRgb[2]));

        for (int[] edge : ICOSA_EDGES) {
            double[] p1 = worldV[edge[0]];
            double[] p2 = worldV[edge[1]];

            // 1/3 point
            double ex1 = p1[0] * 0.67 + p2[0] * 0.33;
            double ey1 = p1[1] * 0.67 + p2[1] * 0.33;
            double ez1 = p1[2] * 0.67 + p2[2] * 0.33;
            PacketParticleUtil.spawnParticle(world, ex1, ey1, ez1, ep1, 1, 0, 0, 0, 0);

            // 2/3 point
            double ex2 = p1[0] * 0.33 + p2[0] * 0.67;
            double ey2 = p1[1] * 0.33 + p2[1] * 0.67;
            double ez2 = p1[2] * 0.33 + p2[2] * 0.67;
            PacketParticleUtil.spawnParticle(world, ex2, ey2, ez2, ep2, 1, 0, 0, 0, 0);
        }

        // 4. Render 12 sharp vertex corner nodes with glowing highlight colors
        var vp = new Particle<>(ParticleTypes.DUST, new ParticleDustData(vertexScale * 1.35f, vr, vg, vb));
        for (int k = 0; k < 12; k++) {
            PacketParticleUtil.spawnParticle(world, worldV[k][0], worldV[k][1], worldV[k][2], vp, 1, 0, 0, 0, 0);

            if (bassKick && tick % 2 == 0) {
                PacketParticleUtil.spawnParticle(world, worldV[k][0], worldV[k][1], worldV[k][2], ParticleTypes.ELECTRIC_SPARK, 1, 0.02f, 0.02f, 0.02f, 0.01f);
            }
        }

        // 5. Center glow & treble accents (active when visualizer is visible)
        if (bassKick && alpha > 0.5f) {
            PacketParticleUtil.spawnParticle(world, cx, cy, cz, ParticleTypes.GLOW, 1, 0.25f, 0.25f, 0.25f, 0.0f);
        } else if (highAccent && tick % 3 == 0 && alpha > 0.5f) {
            PacketParticleUtil.spawnParticle(world, cx, cy + (radius * 0.7), cz, ParticleTypes.ELECTRIC_SPARK, 1, 0.08f, 0.04f, 0.08f, 0.01f);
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
    public static void sadepilviEffect(Player player, int tick) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        // Position cloud above player's head, adjusting if crouching
        double headY = player.isSneaking() ? 2.30 : 2.55;
        double bob = Math.sin(tick * 0.08) * 0.04;
        double cy = loc.getY() + headY + bob;
        double cx = loc.getX();
        double cz = loc.getZ();

        // 1. Cloud volume: Cluster of puffy cloud nodes forming an organic cloud shape
        int idx1 = tick % CLOUD_NODES.length;
        int idx2 = (tick + 3) % CLOUD_NODES.length;

        double[] p1 = CLOUD_NODES[idx1];
        PacketParticleUtil.spawnParticle(world, cx + p1[0], cy + p1[1], cz + p1[2], ParticleTypes.CLOUD, 1, 0.08f, 0.04f, 0.08f, 0.0f);

        double[] p2 = CLOUD_NODES[idx2];
        PacketParticleUtil.spawnParticle(world, cx + p2[0], cy + p2[1], cz + p2[2], ParticleTypes.CLOUD, 1, 0.08f, 0.04f, 0.08f, 0.0f);

        // Soft overcast storm-gray dust specks under the cloud every 2 ticks
        if (tick % 2 == 0) {
            double angle = (tick * 0.35) % (Math.PI * 2);
            double r = 0.22;
            double gx = cx + Math.cos(angle) * r;
            double gz = cz + Math.sin(angle) * r;
            var stormDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.70f, 0.48f, 0.52f, 0.58f));
            PacketParticleUtil.spawnParticle(world, gx, cy - 0.03, gz, stormDust, 1, 0.03f, 0.02f, 0.03f, 0.0f);
        }

        // 2. Dripping raindrops falling downwards
        if (tick % 2 == 0) {
            double dropAngle = ((tick * 137.5) % 360.0) * (Math.PI / 180.0);
            double dropRadius = 0.04 + (((tick * 67) % 100) / 100.0) * 0.24;
            double dx = cx + Math.cos(dropAngle) * dropRadius;
            double dz = cz + Math.sin(dropAngle) * dropRadius;

            PacketParticleUtil.spawnParticle(world, dx, cy - 0.06, dz, ParticleTypes.FALLING_DRIPSTONE_WATER, 1, 0.02f, 0.01f, 0.02f, 0.01f);
        }

        // Dripping water droplet swelling under the cloud
        if (tick % 5 == 0) {
            double dropAngle = (((tick + 2) * 97.3) % 360.0) * (Math.PI / 180.0);
            double dropRadius = 0.06 + (((tick * 31) % 100) / 100.0) * 0.22;
            double dx = cx + Math.cos(dropAngle) * dropRadius;
            double dz = cz + Math.sin(dropAngle) * dropRadius;

            PacketParticleUtil.spawnParticle(world, dx, cy - 0.04, dz, ParticleTypes.DRIPPING_WATER, 1, 0.01f, 0.01f, 0.01f, 0.0f);
        }

        // 3. Occasional lightning spark inside the cloud (every ~6s / 120 ticks)
        if (tick % 120 == 0) {
            PacketParticleUtil.spawnParticle(world, cx, cy + 0.05, cz, ParticleTypes.ELECTRIC_SPARK, 2, 0.12f, 0.06f, 0.12f, 0.02f);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Linnunrata (Milky Way Galaxy - Grand-Design 2-Arm Continuous Spiral Disc)
    // -----------------------------------------------------------------------------------------

    /**
     * Linnunrata: A majestic, continuous 2-arm Grand-Design spiral galaxy spinning above the player's head.
     * Features:
     * - Strict 2-arm Grand Design geometry (180-degree opposite spiral arms, zero 4-fold/cross symmetry)
     * - Deep continuous logarithmic winding (240+ degrees) forming a filled, swirling cosmic disc
     * - Brilliant supermassive core & circular golden stellar cluster
     * - Volumetric nebular clouds along both arms with 4 astrophysical color zones
     * - Twinkling globular clusters and outer halo stars
     */
    public static void linnunrataEffect(Player player, int tick) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        double headY = player.isSneaking() ? 2.25 : 2.50;
        double cy = loc.getY() + headY;
        double cx = loc.getX();
        double cz = loc.getZ();

        // Smooth continuous galactic rotation
        double spin = tick * 0.035;
        double tiltAngle = Math.toRadians(24.0); // 24-degree tilt for 3D perspective
        double cosTilt = Math.cos(tiltAngle);
        double sinTilt = Math.sin(tiltAngle);

        // 1. Supermassive Galactic Nucleus & Dense Circular Core
        var coreSupernova = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.95f, 1.0f, 0.98f, 0.85f));
        PacketParticleUtil.spawnParticle(world, cx, cy, cz, coreSupernova, 1, 0.02f, 0.02f, 0.02f, 0.0f);
        if (tick % 4 == 0) {
            PacketParticleUtil.spawnParticle(world, cx, cy, cz, ParticleTypes.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
        }

        // Circular inner stellar cluster (dense core bulge)
        var coreGold = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.70f, 1.0f, 0.92f, 0.65f));
        int coreStarCount = 6;
        for (int i = 0; i < coreStarCount; i++) {
            double angle = spin + i * (Math.PI * 2.0 / coreStarCount);
            double r = 0.08 + ((i % 2 == 0) ? 0.04 : 0.07);
            double bx = cx + r * Math.cos(angle);
            double bz = cz + r * Math.sin(angle) * cosTilt;
            double by = cy + r * Math.sin(angle) * sinTilt;
            PacketParticleUtil.spawnParticle(world, bx, by, bz, coreGold, 1, 0.01f, 0.01f, 0.01f, 0.0f);
        }

        // 2. Two Grand-Design Continuous Spiral Arms (180 degrees apart, high continuous winding)
        int pointsPerArm = 16;
        for (int arm = 0; arm < 2; arm++) {
            double armOffset = arm * Math.PI; // Strict 2-arm symmetry: 0 and 180 degrees

            for (int i = 0; i < pointsPerArm; i++) {
                float u = (float) i / (pointsPerArm - 1); // 0.0 (near core) to 1.0 (outer rim)
                double r = 0.14 + 0.66 * Math.pow(u, 0.82); // Smooth logarithmic radial expansion
                double theta = spin + armOffset + u * 4.2;   // Deep 240-degree continuous winding

                // Main arm spine point
                double dx = r * Math.cos(theta);
                double dz = r * Math.sin(theta);
                double px = cx + dx;
                double py = cy + dz * sinTilt;
                double pz = cz + dz * cosTilt;

                // Color gradient along the continuous arm:
                // u <= 0.20: Golden-white stellar nurseries
                // 0.20 < u <= 0.55: Brilliant cyan / electric sapphire blue stars
                // 0.55 < u <= 0.78: Luminous hot magenta / pink H II gas nebulae
                // 0.78 < u <= 1.0: Deep cosmic violet / indigo outer dust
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
                var spineDust = new Particle<>(ParticleTypes.DUST, new ParticleDustData(size, red, green, blue));
                PacketParticleUtil.spawnParticle(world, px, py, pz, spineDust, 1, 0.01f, 0.01f, 0.01f, 0.0f);

                // Volumetric arm width: secondary offset cloud puff every alternating point
                if (i % 2 == 1) {
                    double offsetAngle = theta + ((i % 4 == 1) ? 0.09 : -0.09);
                    double offsetR = r + ((i % 4 == 1) ? 0.04 : -0.04);
                    double ox = cx + offsetR * Math.cos(offsetAngle);
                    double oz = cz + offsetR * Math.sin(offsetAngle) * cosTilt;
                    double oy = cy + offsetR * Math.sin(offsetAngle) * sinTilt;

                    var nebularPuff = new Particle<>(ParticleTypes.DUST, new ParticleDustData(size * 0.85f, red * 0.9f, green * 0.9f, blue * 0.9f));
                    PacketParticleUtil.spawnParticle(world, ox, oy, oz, nebularPuff, 1, 0.01f, 0.01f, 0.01f, 0.0f);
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
            PacketParticleUtil.spawnParticle(world, sx, sy, sz, ParticleTypes.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
        }
    }

    // -----------------------------------------------------------------------------------------
    // Enkelin siivet (Growtopia Angel Wings - Fully Animated 3D Flap)
    // -----------------------------------------------------------------------------------------

    /**
     * Enkelin siivet: Growtopia-authentic Angel Wings positioned on the player's back.
     * Architectural design matching the Growtopia pixel art:
     * - Rounded, puffy upper shoulder arch/dome connecting the feathers
     * - Three distinct parallel vertical hanging feather columns per wing
     * - Stepped bottom tips with the middle feather hanging longest
     * - Subtle light-gray/silver seam shading defining each feather vane
     * - Fully animated 3D flapping & fluttering cycle (outward splay, upward lift, and depth sweep)
     */
    public static void enkelinSiivetEffect(Player player, int tick) {
        if (tick % 2 != 0) return;

        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) return;

        // 1. Torso orientation: Use true player body yaw so wings align to the TORSO, not the head/camera
        boolean isSneaking = player.isSneaking();
        boolean isProne = player.isGliding() || player.isSwimming();
        boolean isSitting = player.isInsideVehicle();

        float bodyYaw = isProne ? loc.getYaw() : player.getBodyYaw();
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
            double tilt = Math.toRadians(loc.getPitch() + 90.0);
            tiltCos = Math.cos(tilt);
            tiltSin = Math.sin(tilt);
            anchorX = loc.getX() - (fX * 0.15);
            anchorY = loc.getY() + 0.45;
            anchorZ = loc.getZ() - (fZ * 0.15);
        } else if (isSneaking) {
            // Torso pivots 28.6 deg (0.50 rad) forward around neck; back surface shifts backward to -0.22m at y = 1.26m
            double tilt = Math.toRadians(28.6);
            tiltCos = Math.cos(tilt);
            tiltSin = Math.sin(tilt);
            anchorX = loc.getX() - (fX * 0.22);
            anchorY = loc.getY() + 1.26;
            anchorZ = loc.getZ() - (fZ * 0.22);
        } else if (isSitting) {
            tiltCos = 1.0;
            tiltSin = 0.0;
            anchorX = loc.getX() - (fX * 0.14);
            anchorY = loc.getY() + 0.95;
            anchorZ = loc.getZ() - (fZ * 0.14);
        } else {
            // Normal standing / walking: Torso is upright, back surface is -0.14m behind center at y = 1.25m
            tiltCos = 1.0;
            tiltSin = 0.0;
            anchorX = loc.getX() - (fX * 0.14);
            anchorY = loc.getY() + 1.25;
            anchorZ = loc.getZ() - (fZ * 0.14);
        }

        // Dynamic flapping animation cycle:
        boolean isAirborne = isProne || !player.isOnGround();
        double speedMult = isAirborne ? 0.28 : (player.isSprinting() ? 0.24 : 0.18);
        double cycle = (tick * speedMult) % (Math.PI * 2.0);
        double flap = Math.sin(cycle);

        // Amplitude: expands wider when moving/airborne
        double ampMult = isAirborne ? 1.4 : 1.0;
        double splayAngle = flap * 0.22 * ampMult; // Flap angle in XY plane (outward rotation ~13-18 deg)
        double sweepAngle = flap * 0.30 * ampMult; // Sweep in depth (~17-24 deg)

        double cosSplay = Math.cos(splayAngle);
        double sinSplay = Math.sin(splayAngle);
        double sinSweep = Math.sin(sweepAngle);

        // Hinge point on back: x = 0.14 from spine
        double hingeX = 0.14;

        // Particle styles:
        var whiteGleam = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.72f, 1.0f, 1.0f, 1.0f));
        var whitePlumage = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.68f, 0.94f, 0.96f, 1.0f));
        var seamShade = new Particle<>(ParticleTypes.DUST, new ParticleDustData(0.55f, 0.82f, 0.86f, 0.92f));

        // Render both wings (side: -1.0 = left wing, +1.0 = right wing)
        for (double side : new double[]{-1.0, 1.0}) {

            // 1. Upper Rounded Shoulder Arch / Dome
            // Center of dome: raw x = 0.29, radius = 0.13m
            for (int i = 0; i <= 6; i++) {
                double arcAngle = Math.PI * (i / 6.0);
                double rawX = 0.29 - (0.13 * Math.cos(arcAngle));
                double rawY = 0.14 * Math.sin(arcAngle);

                // 3D Flap transformation around shoulder hinge
                double lx = rawX - hingeX;
                double rotX = (hingeX + (lx * cosSplay - rawY * sinSplay)) * side;
                double rotY = lx * sinSplay + rawY * cosSplay;
                double localF = -lx * sinSweep - 0.02;

                double dY = rotY * tiltCos - localF * tiltSin;
                double dF = rotY * tiltSin + localF * tiltCos;

                double px = anchorX + (rX * rotX) + (fX * dF);
                double py = anchorY + dY;
                double pz = anchorZ + (rZ * rotX) + (fZ * dF);

                PacketParticleUtil.spawnParticle(world, px, py, pz, (i >= 2 && i <= 4) ? whiteGleam : whitePlumage, 1, 0.01f, 0.01f, 0.01f, 0.0f);
            }

            // Dome interior fill puff
            double fillLx = 0.29 - hingeX;
            double fillLy = 0.06;
            double fillRotX = (hingeX + (fillLx * cosSplay - fillLy * sinSplay)) * side;
            double fillRotY = fillLx * sinSplay + fillLy * cosSplay;
            double fillLocalF = -fillLx * sinSweep - 0.02;

            double fillDY = fillRotY * tiltCos - fillLocalF * tiltSin;
            double fillDF = fillRotY * tiltSin + fillLocalF * tiltCos;

            PacketParticleUtil.spawnParticle(world, anchorX + (rX * fillRotX) + (fX * fillDF), anchorY + fillDY, anchorZ + (rZ * fillRotX) + (fZ * fillDF), whitePlumage, 1, 0.01f, 0.01f, 0.01f, 0.0f);

            // 2. Three Vertical Feather Columns (Inner, Middle, Outer)
            double[] colX = {0.18, 0.29, 0.40};
            double[] colBottom = {-0.42, -0.50, -0.45};
            int[] colPoints = {6, 7, 6};

            for (int c = 0; c < 3; c++) {
                double rawX = colX[c];
                double bY = colBottom[c];
                int pts = colPoints[c];

                for (int p = 0; p < pts; p++) {
                    double rawY = -0.04 - (p / (double)(pts - 1)) * (-bY - 0.04);

                    // 3D Flap transformation
                    double lx = rawX - hingeX;
                    double rotX = (hingeX + (lx * cosSplay - rawY * sinSplay)) * side;
                    double rotY = lx * sinSplay + rawY * cosSplay;
                    double localF = -lx * sinSweep - 0.02;

                    double dY = rotY * tiltCos - localF * tiltSin;
                    double dF = rotY * tiltSin + localF * tiltCos;

                    double px = anchorX + (rX * rotX) + (fX * dF);
                    double py = anchorY + dY;
                    double pz = anchorZ + (rZ * rotX) + (fZ * dF);

                    boolean isCenterSpine = (c == 1);
                    PacketParticleUtil.spawnParticle(world, px, py, pz, isCenterSpine ? whiteGleam : whitePlumage, 1, 0.01f, 0.01f, 0.01f, 0.0f);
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
                        PacketParticleUtil.spawnParticle(world, sx, sy, sz, seamShade, 1, 0.01f, 0.01f, 0.01f, 0.0f);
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
                PacketParticleUtil.spawnParticle(world, tx, ty, tz, ParticleTypes.END_ROD, 1, 0.01f, 0.01f, 0.01f, 0.001f);
            }
        }
    }
}
