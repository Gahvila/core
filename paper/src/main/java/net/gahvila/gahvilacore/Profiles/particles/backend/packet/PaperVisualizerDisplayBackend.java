package net.gahvila.gahvilacore.profiles.particles.backend.packet;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.gahvila.gahvilacore.particles.VisualizerDisplayBackend;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Paper {@link VisualizerDisplayBackend} backed by PacketEvents {@code 2.14.0}.
 */
public final class PaperVisualizerDisplayBackend implements VisualizerDisplayBackend {

    private static final int IDX_INTERPOLATION_DELAY = 8;
    private static final int IDX_TRANSFORMATION_INTERP_DURATION = 9;
    private static final int IDX_TRANSLATION = 11;
    private static final int IDX_SCALE = 12;
    private static final int IDX_ROTATION_LEFT = 13;
    private static final int IDX_BILLBOARD = 15;
    private static final int IDX_BRIGHTNESS_OVERRIDE = 16;
    private static final int IDX_VIEW_RANGE = 17;
    private static final int IDX_SHADOW_RADIUS = 18;
    private static final int IDX_SHADOW_STRENGTH = 19;
    private static final int IDX_WIDTH = 20;
    private static final int IDX_HEIGHT = 21;
    private static final int IDX_TEXT = 23;
    private static final int IDX_BACKGROUND_COLOR = 25;
    private static final int IDX_TEXT_DISPLAY_FLAGS = 27;

    private static final Component SPACE_COMPONENT = Component.text(" ");
    private static final AtomicInteger FALLBACK_ENTITY_ID = new AtomicInteger(1_950_000_000);

    @Override
    @SuppressWarnings("deprecation")
    public int allocateEntityId() {
        try {
            return Bukkit.getUnsafe().nextEntityId();
        } catch (Throwable ignored) {
            return FALLBACK_ENTITY_ID.incrementAndGet();
        }
    }

    @Override
    public int getOwnerEntityId(UUID ownerUuid) {
        Player owner = Bukkit.getPlayer(ownerUuid);
        return (owner != null && owner.isOnline()) ? owner.getEntityId() : -1;
    }

    @Override
    public Collection<ViewerInfo> getNearbyViewers(UUID ownerUuid, double x, double y, double z, double viewDistance) {
        Player owner = Bukkit.getPlayer(ownerUuid);
        if (owner == null || !owner.isOnline()) {
            return List.of();
        }
        World world = owner.getWorld();
        if (world == null) {
            return List.of();
        }
        double maxDistSq = viewDistance * viewDistance;
        List<Player> worldPlayers = world.getPlayers();
        List<ViewerInfo> viewers = new ArrayList<>(worldPlayers.size());
        for (Player candidate : worldPlayers) {
            if (!candidate.isOnline()) continue;
            Location loc = candidate.getLocation();
            double dx = loc.getX() - x;
            double dy = loc.getY() - y;
            double dz = loc.getZ() - z;
            if ((dx * dx + dy * dy + dz * dz) <= maxDistSq) {
                viewers.add(new ViewerInfo(candidate.getUniqueId(), loc.getX(), loc.getY(), loc.getZ()));
            }
        }
        return viewers;
    }

    @Override
    public Object createSpawnPacket(int entityId, UUID entityUuid, double x, double y, double z) {
        return new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(entityUuid),
                EntityTypes.TEXT_DISPLAY,
                new Vector3d(x, y, z),
                0f,
                0f,
                0f,
                0,
                Optional.empty()
        );
    }

    @Override
    public Object createSetPassengersPacket(int vehicleEntityId, int[] passengerIds) {
        return new WrapperPlayServerSetPassengers(vehicleEntityId, passengerIds.clone());
    }

    @Override
    public Object createInitMetaPacket(int entityId, float viewRange, int interpTicks) {
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, interpTicks),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(0f, 0f, 0f)),
                new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, BILLBOARD_FIXED),
                new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, FULL_BRIGHTNESS),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_SHADOW_RADIUS, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_SHADOW_STRENGTH, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, SPACE_COMPONENT),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, (byte) 0)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
    }

    @Override
    public Object createUpdateMetaPacket(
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
    ) {
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)),
                new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw)),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, argb)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
    }

    @Override
    public Object createDestroyPacket(int[] entityIds) {
        return new WrapperPlayServerDestroyEntities(entityIds.clone());
    }

    @Override
    public void sendBundle(UUID viewerUuid, List<Object> packets) {
        if (packets == null || packets.isEmpty() || !isPacketEventsAvailable()) {
            return;
        }
        Player viewer = Bukkit.getPlayer(viewerUuid);
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        try {
            User user = PacketEvents.getAPI().getPlayerManager().getUser(viewer);
            if (user == null) {
                return;
            }
            if (packets.size() == 1) {
                if (packets.get(0) instanceof PacketWrapper<?> wrapper) {
                    user.sendPacketSilently(wrapper);
                }
                return;
            }
            user.writePacketSilently(new WrapperPlayServerBundle());
            for (Object pkt : packets) {
                if (pkt instanceof PacketWrapper<?> wrapper) {
                    user.writePacketSilently(wrapper);
                }
            }
            user.writePacketSilently(new WrapperPlayServerBundle());
            user.flushPackets();
        } catch (Throwable ignored) {
        }
    }

    private static boolean isPacketEventsAvailable() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }
}
