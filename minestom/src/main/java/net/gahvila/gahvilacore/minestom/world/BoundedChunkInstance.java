package net.gahvila.gahvilacore.minestom.world;

/**
 * Marker interface for bounded Minestom {@code Instance}s so the host {@code GahvilaPlayer} can
 * suppress out-of-bounds {@code UnloadChunkPacket}s emitted by Minestom's view-distance tracker.
 */
public interface BoundedChunkInstance {

    boolean isWithinBounds(int chunkX, int chunkZ);
}
