package net.gahvila.gahvilacore.reconnect;

import net.gahvila.gahvilacore.network.ChannelConstants;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Listens for proxy reconnect_bypass messages to suppress spawn teleports
 * and restore the exact pre-restart player location when a player reconnects from held downtime.
 */
public class PaperReconnectListener implements Listener, PluginMessageListener {

    public record ReconnectRestore(
            double x, double y, double z,
            float yaw, float pitch,
            boolean hasCoordinates,
            long timestamp
    ) {
        public Location toLocation(World world) {
            if (world == null || !hasCoordinates) return null;
            return new Location(world, x, y, z, yaw, pitch);
        }
    }

    private static final Map<UUID, ReconnectRestore> PENDING_RESTORES = new ConcurrentHashMap<>();
    private static final Set<UUID> RESTORED_PLAYERS = ConcurrentHashMap.newKeySet();
    private static final long BYPASS_EXPIRATION_MS = 25_000L; // 25 seconds validity window

    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, @NotNull byte[] message) {
        if (!ChannelConstants.RECONNECT_CHANNEL.equals(channel)) {
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
            String action = in.readUTF();
            if (ChannelConstants.RECONNECT_BYPASS_ACTION.equals(action)) {
                long mostSig = in.readLong();
                long leastSig = in.readLong();
                UUID uuid = new UUID(mostSig, leastSig);
                if (!uuid.equals(player.getUniqueId())) {
                    return;
                }

                double x = 0;
                double y = 0;
                double z = 0;
                float yaw = 0;
                float pitch = 0;
                boolean hasCoords = false;

                if (in.available() >= 8 * 3 + 4 * 2) {
                    x = in.readDouble();
                    y = in.readDouble();
                    z = in.readDouble();
                    yaw = in.readFloat();
                    pitch = in.readFloat();
                    if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                            || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                            || Math.abs(x) > 30_000_000.0 || Math.abs(z) > 30_000_000.0
                            || y < -512.0 || y > 2048.0) {
                        return;
                    }
                    pitch = Math.max(-90.0f, Math.min(90.0f, pitch));
                    hasCoords = (x != 0 || y != 0 || z != 0);
                }

                ReconnectRestore restore = new ReconnectRestore(x, y, z, yaw, pitch, hasCoords, System.currentTimeMillis());
                PENDING_RESTORES.put(uuid, restore);

                // If the player is already online and hasn't been teleported yet, apply restore immediately
                if (player.isOnline() && !RESTORED_PLAYERS.contains(uuid)) {
                    applyRestore(player, restore);
                }
            }
        } catch (Exception ignored) {}
    }

    /**
     * Checks if the player is reconnecting from held proxy downtime.
     */
    public static boolean isBypassed(UUID uuid) {
        if (uuid == null) return false;
        ReconnectRestore restore = PENDING_RESTORES.get(uuid);
        if (restore == null) {
            return RESTORED_PLAYERS.contains(uuid);
        }
        return (System.currentTimeMillis() - restore.timestamp()) < BYPASS_EXPIRATION_MS;
    }

    /**
     * Consumes and returns the pending restore data for a player.
     */
    @Nullable
    public static ReconnectRestore consumeRestore(UUID uuid) {
        if (uuid == null) return null;
        ReconnectRestore restore = PENDING_RESTORES.remove(uuid);
        if (restore == null) return null;
        if ((System.currentTimeMillis() - restore.timestamp()) >= BYPASS_EXPIRATION_MS) {
            return null;
        }
        return restore;
    }

    /**
     * Applies the restore to the player, teleporting them to their exact saved coordinates.
     */
    public static void applyRestore(Player player, ReconnectRestore restore) {
        if (player == null || !player.isOnline() || restore == null) return;
        UUID uuid = player.getUniqueId();
        RESTORED_PLAYERS.add(uuid);

        if (restore.hasCoordinates()) {
            Location loc = restore.toLocation(player.getWorld());
            if (loc != null) {
                player.teleportAsync(loc);
            }
        }
    }

    public static boolean isRestored(UUID uuid) {
        return uuid != null && RESTORED_PLAYERS.contains(uuid);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        PENDING_RESTORES.remove(uuid);
        RESTORED_PLAYERS.remove(uuid);
    }
}
