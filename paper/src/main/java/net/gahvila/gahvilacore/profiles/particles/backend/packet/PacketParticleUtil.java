package net.gahvila.gahvilacore.profiles.particles.backend.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Utility for high-performance, packet-based particle rendering via PacketEvents.
 * Direct packet dispatch bypasses Bukkit entity overhead and particle pipeline allocations.
 */
public final class PacketParticleUtil {

    public static final double DEFAULT_VIEW_DISTANCE = 48.0;
    public static final double DEFAULT_VIEW_DISTANCE_SQ = DEFAULT_VIEW_DISTANCE * DEFAULT_VIEW_DISTANCE;

    private PacketParticleUtil() {}

    /**
     * Spawns a particle via packet to all nearby players within view distance.
     */
    public static void spawnParticle(Location loc, Particle<?> particle, int count, float offsetX, float offsetY, float offsetZ, float speed) {
        if (!isAvailable() || loc == null || loc.getWorld() == null) return;

        WrapperPlayServerParticle packet = new WrapperPlayServerParticle(
                particle,
                false,
                new Vector3d(loc.getX(), loc.getY(), loc.getZ()),
                new Vector3f(offsetX, offsetY, offsetZ),
                speed,
                count
        );

        sendNearby(loc, DEFAULT_VIEW_DISTANCE_SQ, packet);
    }

    /**
     * Convenience overload for simple particle types without extra data.
     */
    public static void spawnParticle(Location loc, ParticleType<?> type, int count, float offsetX, float offsetY, float offsetZ, float speed) {
        spawnParticle(loc, new Particle<>(type), count, offsetX, offsetY, offsetZ, speed);
    }

    /**
     * Spawns a particle at exact coordinates (double x, y, z) in a world.
     */
    public static void spawnParticle(World world, double x, double y, double z, Particle<?> particle, int count, float offsetX, float offsetY, float offsetZ, float speed) {
        if (!isAvailable() || world == null) return;

        WrapperPlayServerParticle packet = new WrapperPlayServerParticle(
                particle,
                false,
                new Vector3d(x, y, z),
                new Vector3f(offsetX, offsetY, offsetZ),
                speed,
                count
        );

        sendNearby(world, x, y, z, DEFAULT_VIEW_DISTANCE_SQ, packet);
    }

    /**
     * Convenience overload for simple particle types at exact coordinates.
     */
    public static void spawnParticle(World world, double x, double y, double z, ParticleType<?> type, int count, float offsetX, float offsetY, float offsetZ, float speed) {
        spawnParticle(world, x, y, z, new Particle<>(type), count, offsetX, offsetY, offsetZ, speed);
    }

    /**
     * Broadcasts a packet wrapper to all players within radius squared in the same world.
     */
    public static void sendNearby(Location loc, double radiusSq, PacketWrapper<?> packet) {
        World world = loc.getWorld();
        if (world == null) return;
        sendNearby(world, loc.getX(), loc.getY(), loc.getZ(), radiusSq, packet);
    }

    /**
     * Broadcasts a packet wrapper to all players within radius squared of coordinates in a world.
     */
    public static void sendNearby(World world, double x, double y, double z, double radiusSq, PacketWrapper<?> packet) {
        try {
            var playerManager = PacketEvents.getAPI().getPlayerManager();
            for (Player player : world.getPlayers()) {
                Location pLoc = player.getLocation();
                double dx = pLoc.getX() - x;
                double dy = pLoc.getY() - y;
                double dz = pLoc.getZ() - z;
                if ((dx * dx + dy * dy + dz * dz) <= radiusSq) {
                    playerManager.sendPacketSilently(player, packet);
                }
            }
        } catch (Throwable ignored) {
            // Safe guard against unexpected packet delivery errors
        }
    }

    private static boolean isAvailable() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }
}

