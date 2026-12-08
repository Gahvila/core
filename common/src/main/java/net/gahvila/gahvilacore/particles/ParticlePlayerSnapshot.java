package net.gahvila.gahvilacore.particles;

import java.util.UUID;

/**
 * Platform-neutral snapshot of a player's position, orientation, and movement posture for one particle tick.
 */
public record ParticlePlayerSnapshot(
        UUID uuid,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        float bodyYaw,
        boolean flying,
        boolean gliding,
        boolean sneaking,
        boolean swimming,
        boolean insideVehicle,
        boolean onGround,
        boolean sprinting
) {}
