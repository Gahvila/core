package net.gahvila.gahvilacore.pets.impostor;

import java.util.UUID;

/**
 * Snapshot of a viewer observing an impostor display rig.
 */
public record ImpostorViewer(
        UUID uuid,
        double x,
        double y,
        double z,
        double eyeHeight,
        boolean online
) {
}
