package net.gahvila.gahvilacore.minestom.server;

import net.gahvila.gahvilacore.minestom.world.BoundedChunkInstance;
import net.minestom.server.entity.Player;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.UnloadChunkPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.PlayerConnection;

/**
 * Shared host {@link Player} specialization suppressing phantom out-of-bounds
 * {@link UnloadChunkPacket}s for any {@link BoundedChunkInstance}.
 */
public class GahvilaPlayer extends Player {

    public GahvilaPlayer(PlayerConnection playerConnection, GameProfile gameProfile) {
        super(playerConnection, gameProfile);
        // Keep players tightly synced (every 1s) without lowering global entitySynchronizationTicks for static lobby entities
        setSynchronizationTicks(20L);
    }

    @Override
    public void sendPacket(SendablePacket packet) {
        if (packet instanceof UnloadChunkPacket ucp
                && getInstance() instanceof BoundedChunkInstance bci
                && !bci.isWithinBounds(ucp.chunkX(), ucp.chunkZ())) {
            return;
        }
        super.sendPacket(packet);
    }
}
