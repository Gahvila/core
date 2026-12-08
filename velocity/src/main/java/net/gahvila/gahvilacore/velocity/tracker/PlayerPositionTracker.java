package net.gahvila.gahvilacore.velocity.tracker;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientEntityAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPosition;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPositionAndRotation;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerRotation;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientVehicleMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerJoinGame;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.velocitypowered.api.proxy.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Tracks player 3D position, look yaw/pitch, velocity, entity ID, vehicle riding,
 * and eye height on the Velocity proxy using real-time PacketEvents C2S and S2C packets.
 */
public class PlayerPositionTracker extends PacketListenerAbstract {

    public static final double STANDING_EYE_HEIGHT = 1.62;
    public static final double SNEAKING_EYE_HEIGHT = 1.27;
    public static final double GLIDING_EYE_HEIGHT = 0.40;

    private static final long VELOCITY_MIN_DT_MS = 10L;
    private static final long VELOCITY_MAX_DT_MS = 250L;
    private static final long VELOCITY_STALE_MS = 150L;
    private static final double VELOCITY_SMOOTHING = 0.65;
    private static final double MAX_HORIZONTAL_SPEED_BPS = 80.0;
    private static final double MAX_VERTICAL_SPEED_BPS = 100.0;
    private static final double MAX_LEAD_SECONDS = 0.22;
    private static final double MAX_EXTRAPOLATION_BLOCKS = 8.0;
    private static final long DEFAULT_UNKNOWN_PING_MS = 40L;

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

    private record VelocityState(
            double vx,
            double vy,
            double vz,
            long lastUpdatedMs
    ) {
        static final VelocityState ZERO = new VelocityState(0.0, 0.0, 0.0, 0L);
    }

    private record PoseState(
            boolean sneaking,
            boolean gliding
    ) {
        static final PoseState STANDING = new PoseState(false, false);

        double eyeHeight() {
            if (gliding) {
                return GLIDING_EYE_HEIGHT;
            }
            return sneaking ? SNEAKING_EYE_HEIGHT : STANDING_EYE_HEIGHT;
        }
    }

    private final Map<UUID, TrackedPosition> positions = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerServers = new ConcurrentHashMap<>();
    private final Map<UUID, String> playerWorlds = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> entityIds = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> vehicleIds = new ConcurrentHashMap<>();
    private final Map<UUID, VelocityState> velocities = new ConcurrentHashMap<>();
    private final Map<UUID, PoseState> poses = new ConcurrentHashMap<>();
    private final Set<UUID> hasServerPosition = ConcurrentHashMap.newKeySet();
    private final Set<UUID> worldLoaded = ConcurrentHashMap.newKeySet();
    private Consumer<Player> onPlayerFirstSpawn;
    private volatile Consumer<Player> onPlayerMoved;

    public PlayerPositionTracker() {
        super(PacketListenerPriority.NORMAL);
    }

    public void setOnPlayerFirstSpawn(Consumer<Player> onPlayerFirstSpawn) {
        this.onPlayerFirstSpawn = onPlayerFirstSpawn;
    }

    public void setOnPlayerMoved(@Nullable Consumer<Player> listener) {
        this.onPlayerMoved = listener;
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        var type = event.getPacketType();
        if (type != PacketType.Play.Client.PLAYER_POSITION
                && type != PacketType.Play.Client.PLAYER_ROTATION
                && type != PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION
                && type != PacketType.Play.Client.VEHICLE_MOVE
                && type != PacketType.Play.Client.PLAYER_INPUT
                && type != PacketType.Play.Client.ENTITY_ACTION) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        UUID uuid = player.getUniqueId();

        if (type == PacketType.Play.Client.PLAYER_POSITION) {
            WrapperPlayClientPlayerPosition packet = new WrapperPlayClientPlayerPosition(event);
            Vector3d pos = packet.getPosition();
            if (packet.isOnGround()) {
                clearGliding(uuid);
            }
            handleClientPosition(player, uuid, pos.getX(), pos.getY(), pos.getZ(), false, 0f, 0f);
        } else if (type == PacketType.Play.Client.PLAYER_ROTATION) {
            WrapperPlayClientPlayerRotation packet = new WrapperPlayClientPlayerRotation(event);
            long now = System.currentTimeMillis();
            float yaw = packet.getYaw();
            float pitch = packet.getPitch();
            TrackedPosition old = positions.get(uuid);
            if (old == null) {
                String sName = resolveServerName(player, uuid);
                positions.put(uuid, new TrackedPosition(0, 0, 0, yaw, pitch, sName, false, now));
            } else {
                boolean rotChanged = Math.abs(old.yaw() - yaw) > 0.05f || Math.abs(old.pitch() - pitch) > 0.05f;
                positions.put(uuid, new TrackedPosition(
                        old.x(), old.y(), old.z(),
                        yaw, pitch,
                        old.serverName(), old.ready(),
                        old.lastUpdated()
                ));
                if (rotChanged && old.ready()) {
                    Consumer<Player> movedListener = this.onPlayerMoved;
                    if (movedListener != null) {
                        movedListener.accept(player);
                    }
                }
            }
        } else if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
            WrapperPlayClientPlayerPositionAndRotation packet = new WrapperPlayClientPlayerPositionAndRotation(event);
            Vector3d pos = packet.getPosition();
            if (packet.isOnGround()) {
                clearGliding(uuid);
            }
            handleClientPosition(player, uuid, pos.getX(), pos.getY(), pos.getZ(), true, packet.getYaw(), packet.getPitch());
        } else if (type == PacketType.Play.Client.VEHICLE_MOVE) {
            WrapperPlayClientVehicleMove packet = new WrapperPlayClientVehicleMove(event);
            Vector3d pos = packet.getPosition();
            // Vehicle yaw is the vehicle's facing direction, not necessarily the player's head yaw
            // (head look updates arrive via PLAYER_ROTATION), so preserve tracked head yaw/pitch.
            handleClientPosition(player, uuid, pos.getX(), pos.getY(), pos.getZ(), false, 0f, 0f);
        } else if (type == PacketType.Play.Client.PLAYER_INPUT) {
            try {
                WrapperPlayClientPlayerInput packet = new WrapperPlayClientPlayerInput(event);
                boolean shift = packet.isShift();
                PoseState old = poses.get(uuid);
                boolean gliding = old != null && old.gliding();
                if (old == null || old.sneaking() != shift) {
                    poses.put(uuid, new PoseState(shift, gliding));
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.ENTITY_ACTION) {
            try {
                WrapperPlayClientEntityAction packet = new WrapperPlayClientEntityAction(event);
                var action = packet.getAction();
                if (action == WrapperPlayClientEntityAction.Action.START_SNEAKING) {
                    PoseState old = poses.get(uuid);
                    poses.put(uuid, new PoseState(true, old != null && old.gliding()));
                } else if (action == WrapperPlayClientEntityAction.Action.STOP_SNEAKING) {
                    PoseState old = poses.get(uuid);
                    poses.put(uuid, new PoseState(false, old != null && old.gliding()));
                } else if (action == WrapperPlayClientEntityAction.Action.START_FLYING_WITH_ELYTRA) {
                    PoseState old = poses.get(uuid);
                    poses.put(uuid, new PoseState(old != null && old.sneaking(), true));
                }
            } catch (Exception ignored) {}
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        var type = event.getPacketType();
        boolean isVehicleMove = type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE
                || type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION
                || type == PacketType.Play.Server.ENTITY_TELEPORT
                || type == PacketType.Play.Server.ENTITY_POSITION_SYNC;
        if (isVehicleMove) {
            if (vehicleIds.isEmpty()) {
                return;
            }
        } else if (type != PacketType.Play.Server.JOIN_GAME
                && type != PacketType.Play.Server.RESPAWN
                && type != PacketType.Play.Server.PLAYER_POSITION_AND_LOOK
                && type != PacketType.Play.Server.PLAYER_ROTATION
                && type != PacketType.Play.Server.SET_PASSENGERS
                && type != PacketType.Play.Server.DESTROY_ENTITIES) {
            return;
        }

        final Player player = event.getPlayer() instanceof Player p ? p : null;
        final UUID uuid = player != null
                ? player.getUniqueId()
                : (event.getUser() != null ? event.getUser().getUUID() : null);
        if (uuid == null) {
            return;
        }

        if (type == PacketType.Play.Server.JOIN_GAME) {
            try {
                WrapperPlayServerJoinGame packet = new WrapperPlayServerJoinGame(event);
                entityIds.put(uuid, packet.getEntityId());
                String worldName = packet.getWorldName();
                if (worldName != null && !worldName.isBlank()) {
                    playerWorlds.put(uuid, worldName);
                } else {
                    playerWorlds.remove(uuid);
                }
                vehicleIds.remove(uuid);
                velocities.put(uuid, VelocityState.ZERO);
                poses.put(uuid, PoseState.STANDING);
            } catch (Exception ignored) {}
            return;
        }

        if (type == PacketType.Play.Server.RESPAWN) {
            try {
                WrapperPlayServerRespawn packet = new WrapperPlayServerRespawn(event);
                packet.getWorldName().ifPresentOrElse(
                        w -> {
                            if (!w.isBlank()) {
                                playerWorlds.put(uuid, w);
                            } else {
                                playerWorlds.remove(uuid);
                            }
                        },
                        () -> playerWorlds.remove(uuid)
                );
                vehicleIds.remove(uuid);
                velocities.put(uuid, VelocityState.ZERO);
                poses.put(uuid, PoseState.STANDING);
            } catch (Exception ignored) {}
            return;
        }

        if (type == PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
            try {
                WrapperPlayServerPlayerPositionAndLook packet = new WrapperPlayServerPlayerPositionAndLook(event);
                RelativeFlag flags = packet.getRelativeFlags();
                long now = System.currentTimeMillis();
                String sName = player != null ? resolveServerName(player, uuid) : playerServers.getOrDefault(uuid, "");
                boolean wasReady = isReady(uuid);

                // Reset velocity on server-initiated teleports/setbacks to prevent overshoot.
                velocities.put(uuid, VelocityState.ZERO);
                hasServerPosition.add(uuid);

                final Player finalPlayer = player;
                boolean[] becameReady = {false};
                positions.compute(uuid, (k, old) -> {
                    double baseX = old != null ? old.x() : 0.0;
                    double baseY = old != null ? old.y() : 0.0;
                    double baseZ = old != null ? old.z() : 0.0;
                    float baseYaw = old != null ? old.yaw() : 0.0f;
                    float basePitch = old != null ? old.pitch() : 0.0f;

                    double newX = flags.has(RelativeFlag.X) ? baseX + packet.getX() : packet.getX();
                    double newY = flags.has(RelativeFlag.Y) ? baseY + packet.getY() : packet.getY();
                    double newZ = flags.has(RelativeFlag.Z) ? baseZ + packet.getZ() : packet.getZ();
                    float newYaw = flags.has(RelativeFlag.YAW) ? baseYaw + packet.getYaw() : packet.getYaw();
                    float newPitch = flags.has(RelativeFlag.PITCH) ? basePitch + packet.getPitch() : packet.getPitch();

                    String effectiveServer = !sName.isBlank() ? sName : (old != null ? old.serverName() : "");
                    boolean isNowReady = (old != null && old.ready()) || (worldLoaded.contains(uuid) && !effectiveServer.isBlank());
                    if (isNowReady && !wasReady) {
                        becameReady[0] = true;
                    }
                    return new TrackedPosition(newX, newY, newZ, newYaw, newPitch, effectiveServer, isNowReady, now);
                });

                if (becameReady[0] && finalPlayer != null && onPlayerFirstSpawn != null) {
                    onPlayerFirstSpawn.accept(finalPlayer);
                }
            } catch (Exception ignored) {}
            return;
        }

        if (type == PacketType.Play.Server.PLAYER_ROTATION) {
            try {
                WrapperPlayServerPlayerRotation packet = new WrapperPlayServerPlayerRotation(event);
                long now = System.currentTimeMillis();
                String sName = player != null ? resolveServerName(player, uuid) : playerServers.getOrDefault(uuid, "");
                positions.compute(uuid, (k, old) -> {
                    float baseYaw = old != null ? old.yaw() : 0.0f;
                    float basePitch = old != null ? old.pitch() : 0.0f;
                    float newYaw = packet.isRelativeYaw() ? baseYaw + packet.getYaw() : packet.getYaw();
                    float newPitch = packet.isRelativePitch() ? basePitch + packet.getPitch() : packet.getPitch();
                    if (old == null) {
                        return new TrackedPosition(0, 0, 0, newYaw, newPitch, sName, false, now);
                    }
                    return new TrackedPosition(
                            old.x(), old.y(), old.z(),
                            newYaw, newPitch,
                            old.serverName(), old.ready(),
                            old.lastUpdated()
                    );
                });
            } catch (Exception ignored) {}
            return;
        }

        if (type == PacketType.Play.Server.SET_PASSENGERS) {
            Integer playerEntityId = entityIds.get(uuid);
            if (playerEntityId == null) {
                return;
            }
            try {
                WrapperPlayServerSetPassengers packet = new WrapperPlayServerSetPassengers(event);
                int vehicleEntityId = packet.getEntityId();
                boolean riding = false;
                for (int passengerId : packet.getPassengers()) {
                    if (passengerId == playerEntityId) {
                        riding = true;
                        break;
                    }
                }
                if (riding) {
                    vehicleIds.put(uuid, vehicleEntityId);
                    clearGliding(uuid);
                } else {
                    vehicleIds.remove(uuid, vehicleEntityId);
                }
            } catch (Exception ignored) {}
            return;
        }

        if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
            Integer mountedVehicle = vehicleIds.get(uuid);
            if (mountedVehicle == null) {
                return;
            }
            try {
                WrapperPlayServerDestroyEntities packet = new WrapperPlayServerDestroyEntities(event);
                for (int id : packet.getEntityIds()) {
                    if (id == mountedVehicle) {
                        vehicleIds.remove(uuid, mountedVehicle);
                        break;
                    }
                }
            } catch (Exception ignored) {}
            return;
        }

        // Fast-path skip for all entity movement packets when the player is not mounted on a vehicle.
        Integer mountedVehicle = vehicleIds.get(uuid);
        if (mountedVehicle == null) {
            return;
        }

        if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
            try {
                WrapperPlayServerEntityRelativeMove packet = new WrapperPlayServerEntityRelativeMove(event);
                if (packet.getEntityId() == mountedVehicle) {
                    applyVehicleRelativeMove(uuid, packet.getDeltaX(), packet.getDeltaY(), packet.getDeltaZ());
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
            try {
                WrapperPlayServerEntityRelativeMoveAndRotation packet = new WrapperPlayServerEntityRelativeMoveAndRotation(event);
                if (packet.getEntityId() == mountedVehicle) {
                    applyVehicleRelativeMove(uuid, packet.getDeltaX(), packet.getDeltaY(), packet.getDeltaZ());
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Server.ENTITY_TELEPORT) {
            try {
                WrapperPlayServerEntityTeleport packet = new WrapperPlayServerEntityTeleport(event);
                if (packet.getEntityId() == mountedVehicle) {
                    RelativeFlag flags = packet.getRelativeFlags();
                    Vector3d pos = packet.getPosition();
                    applyVehicleAbsoluteOrRelativeMove(uuid, pos.getX(), pos.getY(), pos.getZ(), flags);
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
            try {
                WrapperPlayServerEntityPositionSync packet = new WrapperPlayServerEntityPositionSync(event);
                if (packet.getId() == mountedVehicle) {
                    Vector3d pos = packet.getValues().getPosition();
                    applyVehicleAbsoluteOrRelativeMove(uuid, pos.getX(), pos.getY(), pos.getZ(), RelativeFlag.NONE);
                }
            } catch (Exception ignored) {}
        }
    }

    private void handleClientPosition(
            Player player,
            UUID uuid,
            double newX,
            double newY,
            double newZ,
            boolean hasRotation,
            float newYaw,
            float newPitch
    ) {
        long now = System.currentTimeMillis();
        boolean wasReady = isReady(uuid);
        String sName = resolveServerName(player, uuid);
        boolean isNowReady = wasReady || !sName.isBlank();
        boolean isFirstPosOnServer = hasServerPosition.add(uuid);

        TrackedPosition old = positions.get(uuid);
        boolean moved = false;
        if (old != null && !isFirstPosOnServer) {
            updateVelocity(uuid, old.x(), old.y(), old.z(), old.lastUpdated(), newX, newY, newZ, now);
            moved = Math.abs(old.x() - newX) > 0.001
                    || Math.abs(old.y() - newY) > 0.001
                    || Math.abs(old.z() - newZ) > 0.001
                    || (hasRotation && (Math.abs(old.yaw() - newYaw) > 0.05f || Math.abs(old.pitch() - newPitch) > 0.05f));
        } else {
            velocities.put(uuid, VelocityState.ZERO);
        }

        float yaw = hasRotation ? newYaw : (old != null ? old.yaw() : 0f);
        float pitch = hasRotation ? newPitch : (old != null ? old.pitch() : 0f);
        String effectiveServer = (!sName.isBlank()) ? sName : (old != null ? old.serverName() : "");
        positions.put(uuid, new TrackedPosition(newX, newY, newZ, yaw, pitch, effectiveServer, isNowReady, now));

        if (isNowReady && !wasReady && onPlayerFirstSpawn != null) {
            onPlayerFirstSpawn.accept(player);
        }
        if (moved && isNowReady) {
            Consumer<Player> movedListener = this.onPlayerMoved;
            if (movedListener != null) {
                movedListener.accept(player);
            }
        }
    }

    private void applyVehicleRelativeMove(UUID uuid, double dx, double dy, double dz) {
        long now = System.currentTimeMillis();
        positions.computeIfPresent(uuid, (k, old) -> {
            double newX = old.x() + dx;
            double newY = old.y() + dy;
            double newZ = old.z() + dz;
            updateVelocity(uuid, old.x(), old.y(), old.z(), old.lastUpdated(), newX, newY, newZ, now);
            return new TrackedPosition(newX, newY, newZ, old.yaw(), old.pitch(), old.serverName(), old.ready(), now);
        });
    }

    private void applyVehicleAbsoluteOrRelativeMove(UUID uuid, double x, double y, double z, RelativeFlag flags) {
        long now = System.currentTimeMillis();
        positions.computeIfPresent(uuid, (k, old) -> {
            double newX = flags != null && flags.has(RelativeFlag.X) ? old.x() + x : x;
            double newY = flags != null && flags.has(RelativeFlag.Y) ? old.y() + y : y;
            double newZ = flags != null && flags.has(RelativeFlag.Z) ? old.z() + z : z;
            updateVelocity(uuid, old.x(), old.y(), old.z(), old.lastUpdated(), newX, newY, newZ, now);
            return new TrackedPosition(newX, newY, newZ, old.yaw(), old.pitch(), old.serverName(), old.ready(), now);
        });
    }

    private void updateVelocity(
            UUID uuid,
            double oldX, double oldY, double oldZ, long oldTimeMs,
            double newX, double newY, double newZ, long nowMs
    ) {
        long dtMs = nowMs - oldTimeMs;
        if (dtMs < VELOCITY_MIN_DT_MS || dtMs > VELOCITY_MAX_DT_MS) {
            if (dtMs > VELOCITY_MAX_DT_MS) {
                velocities.put(uuid, VelocityState.ZERO);
            }
            return;
        }

        double dtSec = dtMs / 1000.0;
        double instVx = (newX - oldX) / dtSec;
        double instVy = (newY - oldY) / dtSec;
        double instVz = (newZ - oldZ) / dtSec;

        double horizSpeedSq = instVx * instVx + instVz * instVz;
        if (horizSpeedSq > MAX_HORIZONTAL_SPEED_BPS * MAX_HORIZONTAL_SPEED_BPS
                || Math.abs(instVy) > MAX_VERTICAL_SPEED_BPS) {
            // Sudden jump/teleport; reset velocity rather than poisoning extrapolation.
            velocities.put(uuid, VelocityState.ZERO);
            return;
        }

        VelocityState prev = velocities.get(uuid);
        if (prev == null || (nowMs - prev.lastUpdatedMs()) > VELOCITY_MAX_DT_MS) {
            velocities.put(uuid, new VelocityState(instVx, instVy, instVz, nowMs));
        } else {
            double vx = prev.vx() * (1.0 - VELOCITY_SMOOTHING) + instVx * VELOCITY_SMOOTHING;
            double vy = prev.vy() * (1.0 - VELOCITY_SMOOTHING) + instVy * VELOCITY_SMOOTHING;
            double vz = prev.vz() * (1.0 - VELOCITY_SMOOTHING) + instVz * VELOCITY_SMOOTHING;
            velocities.put(uuid, new VelocityState(vx, vy, vz, nowMs));
        }
    }

    private void clearGliding(UUID uuid) {
        PoseState old = poses.get(uuid);
        if (old != null && old.gliding()) {
            poses.put(uuid, new PoseState(old.sneaking(), false));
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
            boolean ready = worldLoaded.contains(uuid) && hasServerPosition.contains(uuid) && !cleanServer.isBlank();
            if (old == null) {
                return new TrackedPosition(0, 0, 0, 0, 0, cleanServer, false, System.currentTimeMillis());
            }
            return new TrackedPosition(old.x(), old.y(), old.z(), old.yaw(), old.pitch(), cleanServer, ready, old.lastUpdated());
        });
    }

    public void markSwitching(UUID uuid) {
        playerServers.put(uuid, "");
        playerWorlds.remove(uuid);
        hasServerPosition.remove(uuid);
        worldLoaded.remove(uuid);
        entityIds.remove(uuid);
        vehicleIds.remove(uuid);
        velocities.put(uuid, VelocityState.ZERO);
        poses.put(uuid, PoseState.STANDING);
        positions.compute(uuid, (k, old) -> {
            if (old == null) {
                return new TrackedPosition(0, 0, 0, 0, 0, "", false, System.currentTimeMillis());
            }
            return new TrackedPosition(old.x(), old.y(), old.z(), old.yaw(), old.pitch(), "", false, System.currentTimeMillis());
        });
    }

    public void markReady(UUID uuid) {
        worldLoaded.add(uuid);
        if (!hasServerPosition.contains(uuid)) {
            return; // Wait for S2C PLAYER_POSITION_AND_LOOK or C2S movement on the new server
        }
        positions.computeIfPresent(uuid, (k, old) -> {
            if (old.serverName().isBlank()) {
                return old;
            }
            return new TrackedPosition(
                    old.x(), old.y(), old.z(), old.yaw(), old.pitch(), old.serverName(), true, old.lastUpdated()
            );
        });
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
        playerWorlds.remove(uuid);
        entityIds.remove(uuid);
        vehicleIds.remove(uuid);
        velocities.remove(uuid);
        poses.remove(uuid);
        hasServerPosition.remove(uuid);
        worldLoaded.remove(uuid);
    }

    public String getWorldName(UUID uuid) {
        if (uuid == null) return "";
        return playerWorlds.getOrDefault(uuid, "");
    }

    public boolean isSameWorld(UUID a, UUID b) {
        if (a == null || b == null) return false;
        if (a.equals(b)) return true;
        String wa = playerWorlds.getOrDefault(a, "");
        String wb = playerWorlds.getOrDefault(b, "");
        return wa.isEmpty() || wb.isEmpty() || wa.equalsIgnoreCase(wb);
    }

    @Nullable
    public Integer getEntityId(UUID uuid) {
        return uuid != null ? entityIds.get(uuid) : null;
    }

    public double getEyeHeight(UUID uuid) {
        if (uuid == null) return STANDING_EYE_HEIGHT;
        PoseState pose = poses.get(uuid);
        return pose != null ? pose.eyeHeight() : STANDING_EYE_HEIGHT;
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

    /**
     * Returns the player's tracked position extrapolated forward along their smoothed velocity
     * to compensate for proxy round-trip latency and movement tick age when placing stereo sounds.
     */
    @Nullable
    public TrackedPosition getExtrapolatedPosition(UUID uuid, long pingMs) {
        TrackedPosition pos = getPosition(uuid);
        if (pos == null) {
            return null;
        }
        VelocityState vel = velocities.get(uuid);
        if (vel == null) {
            return pos;
        }
        long now = System.currentTimeMillis();
        if ((now - vel.lastUpdatedMs()) > VELOCITY_STALE_MS) {
            return pos;
        }

        double speedSq = vel.vx() * vel.vx() + vel.vy() * vel.vy() + vel.vz() * vel.vz();
        if (speedSq < 0.04) { // < 0.2 blocks/sec -> effectively stationary
            return pos;
        }

        long effectivePingMs = pingMs >= 0 ? Math.min(pingMs, 250L) : DEFAULT_UNKNOWN_PING_MS;
        long ageMs = Math.max(0L, Math.min(now - pos.lastUpdated(), 100L));
        double leadSec = Math.min(MAX_LEAD_SECONDS, ((effectivePingMs + ageMs) * 0.85) / 1000.0);

        double dx = vel.vx() * leadSec;
        double dy = vel.vy() * leadSec;
        double dz = vel.vz() * leadSec;
        double dispSq = dx * dx + dy * dy + dz * dz;
        if (dispSq > MAX_EXTRAPOLATION_BLOCKS * MAX_EXTRAPOLATION_BLOCKS) {
            double scale = MAX_EXTRAPOLATION_BLOCKS / Math.sqrt(dispSq);
            dx *= scale;
            dy *= scale;
            dz *= scale;
        }

        return new TrackedPosition(
                pos.x() + dx,
                pos.y() + dy,
                pos.z() + dz,
                pos.yaw(),
                pos.pitch(),
                pos.serverName(),
                pos.ready(),
                pos.lastUpdated()
        );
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
