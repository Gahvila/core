package net.gahvila.gahvilacore.pets;

import java.util.UUID;

/**
 * Per-tick immutable snapshot of a pet owner's position and movement state.
 */
public record PetOwnerSnapshot(
        UUID uuid,
        String username,
        String worldKey,
        double x,
        double y,
        double z,
        float yawDeg,
        boolean onGround,
        boolean sneaking,
        boolean sprinting,
        boolean flying
) {
}
