package net.gahvila.gahvilacore.particles;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Platform-neutral packet backend for client-side {@code TextDisplay} holographic visualizer entities.
 * Implemented by Paper (PacketEvents) and Minestom (native packets).
 */
public interface VisualizerDisplayBackend {

    /**
     * Lightweight snapshot of a nearby viewer player and their world coordinates.
     */
    record ViewerInfo(UUID uuid, double x, double y, double z) {}

    /** Fullbright emissive packed brightness: {@code (15 << 4) | (15 << 20)}. */
    int FULL_BRIGHTNESS = (15 << 4) | (15 << 20);

    /** Minecraft Display billboard mode: fixed 3D world orientation via quaternion rotation. */
    byte BILLBOARD_FIXED = 0;

    /** Minecraft Display billboard mode: rotates around vertical Y-axis only to face each viewer. */
    byte BILLBOARD_VERTICAL = 1;

    int allocateEntityId();

    /**
     * Returns the live Minecraft entity ID of {@code ownerUuid}, or {@code -1} if unavailable.
     * Used to mount client-side wing quads directly as passengers on the player entity so they
     * track at native client FPS with zero movement detachment.
     */
    int getOwnerEntityId(UUID ownerUuid);

    /**
     * Returns online viewers in the same world/instance as {@code ownerUuid}
     * within {@code viewDistance} blocks of {@code (x, y, z)}.
     */
    Collection<ViewerInfo> getNearbyViewers(UUID ownerUuid, double x, double y, double z, double viewDistance);

    /**
     * Spawns a {@code TEXT_DISPLAY} entity at {@code (x, y, z)}.
     */
    Object createSpawnPacket(int entityId, UUID entityUuid, double x, double y, double z);

    /**
     * Mounts {@code passengerIds} onto {@code vehicleEntityId} (the player's entity ID).
     */
    Object createSetPassengersPacket(int vehicleEntityId, int[] passengerIds);

    /**
     * Initial static metadata for a holographic wing feather / cap quad:
     * {@link #BILLBOARD_FIXED}, {@link #FULL_BRIGHTNESS}, space glyph text, view range,
     * transformation interpolation duration, and initial hidden zero scale.
     */
    Object createInitMetaPacket(int entityId, float viewRange, int interpTicks);

    /**
     * Per-tick interpolated 3D transform (translation, scale, left-rotation quaternion) + glowing ARGB update.
     * Sets {@code INTERPOLATION_DELAY = 0} so the client smoothly interpolates over {@code interpTicks}.
     */
    Object createUpdateMetaPacket(
            int entityId,
            float tx,
            float ty,
            float tz,
            float sx,
            float sy,
            float sz,
            float qx,
            float qy,
            float qz,
            float qw,
            int argb
    );

    /**
     * Destroys the given client-side entity IDs.
     */
    Object createDestroyPacket(int[] entityIds);

    /**
     * Sends {@code packets} atomically (wrapped in bundle delimiters when {@code size > 1}) to {@code viewerUuid}.
     */
    void sendBundle(UUID viewerUuid, List<Object> packets);
}
