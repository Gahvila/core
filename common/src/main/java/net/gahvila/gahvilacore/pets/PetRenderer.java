package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;

import java.util.UUID;

/**
 * Abstraction for rendering a live companion pet into a world.
 */
public interface PetRenderer {

    void syncAndRender(
            ImpostorWorldView world,
            double x,
            double y,
            double z,
            float yawDeg,
            PetAnimationState state,
            float animTimeSec,
            boolean teleported
    );

    void removeViewer(UUID viewerId);

    void despawnAll();
}
