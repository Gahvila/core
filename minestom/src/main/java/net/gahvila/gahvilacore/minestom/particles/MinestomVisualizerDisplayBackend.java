package net.gahvila.gahvilacore.minestom.particles;

import net.gahvila.gahvilacore.particles.VisualizerDisplayBackend;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.MetadataHolder;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.SetPassengersPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Minestom {@link VisualizerDisplayBackend} using native Minestom packets, {@link CachedPacket},
 * and atomic {@link BundlePacket} delimiters.
 */
public final class MinestomVisualizerDisplayBackend implements VisualizerDisplayBackend {

    private static final Component SPACE_COMPONENT = Component.text(" ");
    private static final CachedPacket BUNDLE_DELIMITER = new CachedPacket(new BundlePacket());

    @Override
    public int allocateEntityId() {
        return Entity.generateId();
    }

    @Override
    public int getOwnerEntityId(UUID ownerUuid) {
        Player owner = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(ownerUuid);
        return (owner != null && owner.isOnline()) ? owner.getEntityId() : -1;
    }

    @Override
    public Collection<ViewerInfo> getNearbyViewers(UUID ownerUuid, double x, double y, double z, double viewDistance) {
        Player owner = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(ownerUuid);
        if (owner == null || !owner.isOnline()) {
            return List.of();
        }
        Instance instance = owner.getInstance();
        if (instance == null) {
            return List.of();
        }
        double maxDistSq = viewDistance * viewDistance;
        Collection<Player> players = instance.getPlayers();
        List<ViewerInfo> viewers = new ArrayList<>(players.size());
        for (Player candidate : players) {
            if (!candidate.isOnline()) continue;
            Pos pos = candidate.getPosition();
            double dx = pos.x() - x;
            double dy = pos.y() - y;
            double dz = pos.z() - z;
            if ((dx * dx + dy * dy + dz * dz) <= maxDistSq) {
                viewers.add(new ViewerInfo(candidate.getUuid(), pos.x(), pos.y(), pos.z()));
            }
        }
        return viewers;
    }

    @Override
    public Object createSpawnPacket(int entityId, UUID entityUuid, double x, double y, double z) {
        return new SpawnEntityPacket(
                entityId, entityUuid, EntityType.TEXT_DISPLAY, new Pos(x, y, z), 0f, 0, Vec.ZERO
        );
    }

    @Override
    public Object createSetPassengersPacket(int anchorEntityId, int[] passengerIds) {
        List<Integer> ids = new ArrayList<>(passengerIds.length);
        for (int id : passengerIds) {
            ids.add(id);
        }
        return new CachedPacket(new SetPassengersPacket(anchorEntityId, List.copyOf(ids)));
    }

    @Override
    public Object createInitMetaPacket(int entityId, float viewRange, int interpTicks) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, interpTicks);
        holder.set(MetadataDef.Display.SCALE, Vec.ZERO);
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, BILLBOARD_FIXED);
        holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, FULL_BRIGHTNESS);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.SHADOW_RADIUS, 0.0f);
        holder.set(MetadataDef.Display.SHADOW_STRENGTH, 0.0f);
        holder.set(MetadataDef.Display.WIDTH, 0.0f);
        holder.set(MetadataDef.Display.HEIGHT, 0.0f);
        holder.set(MetadataDef.TextDisplay.TEXT, SPACE_COMPONENT);
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        holder.set(MetadataDef.TextDisplay.USE_DEFAULT_BACKGROUND_COLOR, false);
        holder.set(MetadataDef.TextDisplay.HAS_SHADOW, false);
        holder.set(MetadataDef.TextDisplay.IS_SEE_THROUGH, false);
        return new EntityMetaDataPacket(entityId, holder.getEntries());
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
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
        holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
        holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, argb);
        return new CachedPacket(new EntityMetaDataPacket(entityId, holder.getEntries()));
    }

    @Override
    public Object createDestroyPacket(int[] entityIds) {
        List<Integer> ids = new ArrayList<>(entityIds.length);
        for (int id : entityIds) {
            ids.add(id);
        }
        return new CachedPacket(new DestroyEntitiesPacket(List.copyOf(ids)));
    }

    @Override
    public void sendBundle(UUID viewerUuid, List<Object> packets) {
        if (packets == null || packets.isEmpty()) {
            return;
        }
        Player viewer = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(viewerUuid);
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        if (packets.size() == 1) {
            if (packets.get(0) instanceof SendablePacket sp) {
                viewer.sendPacket(sp);
            }
            return;
        }
        List<SendablePacket> bundled = new ArrayList<>(packets.size() + 2);
        bundled.add(BUNDLE_DELIMITER);
        for (Object p : packets) {
            if (p instanceof SendablePacket sp) {
                bundled.add(sp);
            }
        }
        bundled.add(BUNDLE_DELIMITER);
        viewer.sendPackets(bundled);
    }
}
