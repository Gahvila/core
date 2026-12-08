package net.gahvila.gahvilacore.minestom.reconnect;

import net.gahvila.gahvilacore.network.ChannelConstants;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minestom equivalent of {@code PaperReconnectListener}: listens for Velocity {@code reconnect_bypass}
 * plugin messages so reconnecting players restore their exact pre-restart coordinates instead of being sent to spawn.
 */
public class MinestomReconnectHandler {

    public record ReconnectRestore(
            double x, double y, double z,
            float yaw, float pitch,
            boolean hasCoordinates,
            long timestamp
    ) {
        public @Nullable Pos toPos() {
            return hasCoordinates ? new Pos(x, y, z, yaw, pitch) : null;
        }
    }

    private static final long BYPASS_EXPIRATION_MS = 25_000L;

    private final Map<UUID, ReconnectRestore> pendingRestores = new ConcurrentHashMap<>();
    private final Set<UUID> restoredPlayers = ConcurrentHashMap.newKeySet();

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerPluginMessageEvent.class, this::onPluginMessage);
        eventNode.addListener(PlayerDisconnectEvent.class, event -> {
            UUID uuid = event.getPlayer().getUuid();
            pendingRestores.remove(uuid);
            restoredPlayers.remove(uuid);
        });
    }

    public void shutdown() {
        pendingRestores.clear();
        restoredPlayers.clear();
    }

    private void onPluginMessage(PlayerPluginMessageEvent event) {
        if (!ChannelConstants.RECONNECT_CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        byte[] message = event.getMessage();
        if (message == null || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String action = in.readUTF();
            if (ChannelConstants.RECONNECT_BYPASS_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                Player sender = event.getPlayer();
                if (sender == null || !uuid.equals(sender.getUuid())) {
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

                // Ignore Velocity's 350ms backup reconnect_bypass if this player was already restored
                if (restoredPlayers.contains(uuid)) {
                    return;
                }

                ReconnectRestore restore = new ReconnectRestore(x, y, z, yaw, pitch, hasCoords, System.currentTimeMillis());
                pendingRestores.put(uuid, restore);

                if (sender.isOnline() && sender.getInstance() != null && !restoredPlayers.contains(uuid)) {
                    applyRestore(sender, restore);
                }
            }
        } catch (Exception ignored) {
        }
    }

    public boolean isBypassed(UUID uuid) {
        if (uuid == null) return false;
        ReconnectRestore restore = pendingRestores.get(uuid);
        if (restore == null) {
            return restoredPlayers.contains(uuid);
        }
        return (System.currentTimeMillis() - restore.timestamp()) < BYPASS_EXPIRATION_MS;
    }

    public @Nullable ReconnectRestore consumeRestore(UUID uuid) {
        if (uuid == null) return null;
        ReconnectRestore restore = pendingRestores.remove(uuid);
        if (restore == null) return null;
        if ((System.currentTimeMillis() - restore.timestamp()) >= BYPASS_EXPIRATION_MS) {
            return null;
        }
        return restore;
    }

    public void applyRestore(Player player, ReconnectRestore restore) {
        if (player == null || !player.isOnline() || restore == null) return;
        if (!restoredPlayers.add(player.getUuid())) {
            return; // Already restored; never issue a duplicate teleport
        }
        Pos pos = restore.toPos();
        Instance inst = player.getInstance();
        if (pos == null || inst == null) {
            return;
        }
        Runnable doTeleport = () -> MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (player.isOnline() && inst.equals(player.getInstance())) {
                player.teleport(pos);
            }
        }).executionType(ExecutionType.TICK_START).schedule();

        if (inst.isChunkLoaded(pos)) {
            doTeleport.run();
        } else {
            inst.loadChunk(pos).thenRun(doTeleport);
        }
    }

    public boolean isRestored(UUID uuid) {
        return uuid != null && restoredPlayers.contains(uuid);
    }
}
