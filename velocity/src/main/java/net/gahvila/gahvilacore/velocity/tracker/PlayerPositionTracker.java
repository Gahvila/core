package net.gahvila.gahvilacore.velocity.tracker;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPosition;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPositionAndRotation;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerRotation;
import com.velocitypowered.api.proxy.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Tracks player 3D position and look yaw/pitch on the Velocity proxy
 * using real-time PacketEvents client movement packets.
 */
public class PlayerPositionTracker extends PacketListenerAbstract {

    public record TrackedPosition(
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            String serverName,
            boolean ready,
            long lastUpdated
    ) {}

    private final Map<UUID, TrackedPosition> positions = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerServers = new ConcurrentHashMap<>();
    private Consumer<Player> onPlayerFirstSpawn;

    public PlayerPositionTracker() {
        super(PacketListenerPriority.NORMAL);
    }

    public void setOnPlayerFirstSpawn(Consumer<Player> onPlayerFirstSpawn) {
        this.onPlayerFirstSpawn = onPlayerFirstSpawn;
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        UUID uuid = player.getUniqueId();
        var type = event.getPacketType();

        if (type == PacketType.Play.Client.PLAYER_POSITION) {
            WrapperPlayClientPlayerPosition packet = new WrapperPlayClientPlayerPosition(event);
            Vector3d pos = packet.getPosition();
            boolean wasReady = isReady(uuid);
            String sName = resolveServerName(player, uuid);
            boolean isNowReady = wasReady || !sName.isBlank();
            positions.compute(uuid, (k, old) -> {
                float yaw = old != null ? old.yaw() : 0f;
                float pitch = old != null ? old.pitch() : 0f;
                String effectiveServer = (!sName.isBlank()) ? sName : (old != null ? old.serverName() : "");
                return new TrackedPosition(pos.getX(), pos.getY(), pos.getZ(), yaw, pitch, effectiveServer, isNowReady, System.currentTimeMillis());
            });
            if (isNowReady && !wasReady && onPlayerFirstSpawn != null) {
                onPlayerFirstSpawn.accept(player);
            }
        } else if (type == PacketType.Play.Client.PLAYER_ROTATION) {
            WrapperPlayClientPlayerRotation packet = new WrapperPlayClientPlayerRotation(event);
            positions.computeIfPresent(uuid, (k, old) -> new TrackedPosition(
                    old.x(), old.y(), old.z(),
                    packet.getYaw(), packet.getPitch(),
                    old.serverName(), old.ready(),
                    System.currentTimeMillis()
            ));
        } else if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
            WrapperPlayClientPlayerPositionAndRotation packet = new WrapperPlayClientPlayerPositionAndRotation(event);
            Vector3d pos = packet.getPosition();
            boolean wasReady = isReady(uuid);
            String sName = resolveServerName(player, uuid);
            boolean isNowReady = wasReady || !sName.isBlank();
            positions.compute(uuid, (k, old) -> {
                String effectiveServer = (!sName.isBlank()) ? sName : (old != null ? old.serverName() : "");
                return new TrackedPosition(
                        pos.getX(), pos.getY(), pos.getZ(),
                        packet.getYaw(), packet.getPitch(),
                        effectiveServer, isNowReady,
                        System.currentTimeMillis()
                );
            });
            if (isNowReady && !wasReady && onPlayerFirstSpawn != null) {
                onPlayerFirstSpawn.accept(player);
            }
        }
    }

    private String resolveServerName(Player player, UUID uuid) {
        String sName = playerServers.get(uuid);
        if (sName == null || sName.isBlank()) {
            sName = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (!sName.isEmpty()) {
                playerServers.put(uuid, sName);
            } else {
                var rm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                        ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager()
                        : null;
                if (rm != null) {
                    var session = rm.getActiveSession(uuid);
                    if (session != null && session.getTargetServer() != null) {
                        sName = session.getTargetServer().getServerInfo().getName();
                        playerServers.put(uuid, sName);
                    }
                }
            }
        }
        return sName;
    }

    public void updateServer(UUID uuid, String serverName) {
        String cleanServer = serverName != null ? serverName : "";
        playerServers.put(uuid, cleanServer);
        positions.compute(uuid, (k, old) -> {
            if (old == null) {
                return new TrackedPosition(0, 0, 0, 0, 0, cleanServer, false, System.currentTimeMillis());
            }
            return new TrackedPosition(old.x(), old.y(), old.z(), old.yaw(), old.pitch(), cleanServer, false, System.currentTimeMillis());
        });
    }

    public void markSwitching(UUID uuid) {
        playerServers.put(uuid, "");
        positions.compute(uuid, (k, old) -> {
            if (old == null) {
                return new TrackedPosition(0, 0, 0, 0, 0, "", false, System.currentTimeMillis());
            }
            return new TrackedPosition(old.x(), old.y(), old.z(), old.yaw(), old.pitch(), "", false, System.currentTimeMillis());
        });
    }

    public void markReady(UUID uuid) {
        positions.computeIfPresent(uuid, (k, old) -> new TrackedPosition(
                old.x(), old.y(), old.z(), old.yaw(), old.pitch(), old.serverName(), true, System.currentTimeMillis()
        ));
    }

    public boolean isReady(UUID uuid) {
        if (uuid == null) return false;
        var rm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager()
                : null;
        if (rm != null && rm.isHolding(uuid)) {
            return true;
        }
        TrackedPosition pos = positions.get(uuid);
        return pos != null && pos.ready();
    }

    public void remove(UUID uuid) {
        positions.remove(uuid);
        playerServers.remove(uuid);
    }

    @Nullable
    public TrackedPosition getRawPosition(UUID uuid) {
        return positions.get(uuid);
    }

    @Nullable
    public TrackedPosition getPosition(UUID uuid) {
        if (uuid == null) return null;
        TrackedPosition pos = positions.get(uuid);
        if (pos == null) {
            return null;
        }
        if (!pos.ready()) {
            var rm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getReconnectManager()
                    : null;
            if (rm != null && rm.isHolding(uuid)) {
                return pos;
            }
            return null;
        }
        return pos;
    }

    public List<UUID> getPlayersOnServer(String serverName) {
        if (serverName == null || serverName.isBlank()) return Collections.emptyList();
        List<UUID> list = new ArrayList<>();
        positions.forEach((uuid, pos) -> {
            if (pos.ready() && serverName.equalsIgnoreCase(pos.serverName())) {
                list.add(uuid);
            }
        });
        return list;
    }
}
