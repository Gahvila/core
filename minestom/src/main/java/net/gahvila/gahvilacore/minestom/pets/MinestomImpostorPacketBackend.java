package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorDisplayRig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.EquipmentSlot;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Metadata;
import net.minestom.server.entity.MetadataDef;
import net.minestom.server.entity.MetadataHolder;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.instance.block.Block;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.item.component.SwingAnimation;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityAttributesPacket;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityPositionAndRotationPacket;
import net.minestom.server.network.packet.server.play.EntityPositionSyncPacket;
import net.minestom.server.network.packet.server.play.EntityTeleportPacket;
import net.minestom.server.network.packet.server.play.PlayerInfoRemovePacket;
import net.minestom.server.network.packet.server.play.PlayerInfoUpdatePacket;
import net.minestom.server.network.packet.server.play.SetPassengersPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.packet.server.play.SwingAnimationPacket;
import net.minestom.server.network.packet.server.play.data.PositionPath;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Minestom {@link ImpostorPacketBackend} using native Minestom packets, {@link CachedPacket},
 * and {@link BundlePacket} atomic delimiters.
 */
public final class MinestomImpostorPacketBackend implements ImpostorPacketBackend {

    private static final byte FLAGS_NORMAL = 0x00;
    private static final byte FLAGS_SEE_THROUGH = 0x02;
    private static final int TEXT_DISPLAY_FLAGS_INDEX = MetadataDef.TextDisplay.TEXT_DISPLAY_FLAGS.index();
    private static final Metadata.Entry<Byte> META_FLAGS_NORMAL = Metadata.Byte(FLAGS_NORMAL);
    private static final Metadata.Entry<Byte> META_FLAGS_SEE_THROUGH = Metadata.Byte(FLAGS_SEE_THROUGH);
    private static final CachedPacket BUNDLE_DELIMITER = new CachedPacket(new BundlePacket());

    @Override
    public int allocateEntityId() {
        return Entity.generateId();
    }

    @Override
    public Object createSpawnTextDisplayPacket(int entityId, UUID uuid, double x, double y, double z) {
        return new SpawnEntityPacket(
                entityId, uuid, EntityType.TEXT_DISPLAY, new Pos(x, y, z), 0f, 0, Vec.ZERO
        );
    }

    @Override
    public Object createSpawnBlockDisplayPacket(int entityId, UUID uuid, double x, double y, double z) {
        return new SpawnEntityPacket(
                entityId, uuid, EntityType.BLOCK_DISPLAY, new Pos(x, y, z), 0f, 0, Vec.ZERO
        );
    }

    @Override
    public Object createDestroyEntitiesPacket(int[] entityIds) {
        List<Integer> ids = new ArrayList<>(entityIds.length);
        for (int id : entityIds) {
            ids.add(id);
        }
        return new CachedPacket(new DestroyEntitiesPacket(List.copyOf(ids)));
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
    public Object createTeleportPacket(int entityId, double x, double y, double z) {
        return new CachedPacket(new EntityTeleportPacket(entityId, new Pos(x, y, z), Vec.ZERO, 0, true));
    }

    @Override
    public Object createAnchorMetaPacket(
            int entityId,
            int posRotInterpTicks,
            float shadowRadius,
            float shadowStrength,
            float width,
            float height,
            float viewRange
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.POSITION_ROTATION_INTERPOLATION_DURATION, posRotInterpTicks);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.SHADOW_RADIUS, shadowRadius);
        holder.set(MetadataDef.Display.SHADOW_STRENGTH, shadowStrength);
        holder.set(MetadataDef.Display.WIDTH, width);
        holder.set(MetadataDef.Display.HEIGHT, height);
        holder.set(MetadataDef.TextDisplay.TEXT, Component.empty());
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        holder.set(MetadataDef.TextDisplay.USE_DEFAULT_BACKGROUND_COLOR, false);
        return new EntityMetaDataPacket(entityId, holder.getEntries());
    }

    @Override
    public Object createQuadInitMetaPacket(int entityId, float viewRange, Component spaceText) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, 0);
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, ImpostorDisplayRig.BILLBOARD_FIXED);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.WIDTH, 0.0f);
        holder.set(MetadataDef.Display.HEIGHT, 0.0f);
        holder.set(MetadataDef.TextDisplay.TEXT, spaceText);
        return new EntityMetaDataPacket(entityId, holder.getEntries());
    }

    @Override
    public Object createQuadHideMetaPacket(int entityId) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.SCALE, Vec.ZERO);
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        return new CachedPacket(new EntityMetaDataPacket(entityId, holder.getEntries()));
    }

    @Override
    public Object createQuadUpdateMetaPacket(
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
            int argb,
            int brightnessPacked,
            boolean seeThrough
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
        holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
        holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
        holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, brightnessPacked);
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, argb);
        Map<Integer, Metadata.Entry<?>> entries = new HashMap<>(holder.getEntries());
        entries.put(TEXT_DISPLAY_FLAGS_INDEX, seeThrough ? META_FLAGS_SEE_THROUGH : META_FLAGS_NORMAL);
        return new CachedPacket(new EntityMetaDataPacket(entityId, entries));
    }

    @Override
    public Object createQuadSpawnMetaPacket(
            int entityId,
            float viewRange,
            Component spaceText,
            boolean active,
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
            int argb,
            int brightnessPacked,
            boolean seeThrough
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, 0);
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, ImpostorDisplayRig.BILLBOARD_FIXED);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.WIDTH, 0.0f);
        holder.set(MetadataDef.Display.HEIGHT, 0.0f);
        holder.set(MetadataDef.TextDisplay.TEXT, spaceText);

        if (active) {
            holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
            holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
            holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
            holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, brightnessPacked);
            holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, argb);
        } else {
            holder.set(MetadataDef.Display.SCALE, Vec.ZERO);
            holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, ImpostorDisplayRig.WORLD_LIGHTING);
            holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        }

        Map<Integer, Metadata.Entry<?>> entries = new HashMap<>(holder.getEntries());
        entries.put(TEXT_DISPLAY_FLAGS_INDEX, seeThrough ? META_FLAGS_SEE_THROUGH : META_FLAGS_NORMAL);
        return new EntityMetaDataPacket(entityId, entries);
    }

    @Override
    public Object createSpeechMetaPacket(
            int entityId,
            @Nullable Component text,
            float ty,
            float scale,
            int bgColor,
            float viewRange,
            boolean visible
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, 2);
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, ImpostorDisplayRig.BILLBOARD_CENTER);
        holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, ImpostorDisplayRig.FULL_BRIGHTNESS);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(0.0, ty, 0.0));
        holder.set(MetadataDef.TextDisplay.USE_DEFAULT_BACKGROUND_COLOR, false);
        holder.set(MetadataDef.TextDisplay.HAS_SHADOW, true);
        holder.set(MetadataDef.TextDisplay.IS_SEE_THROUGH, false);
        if (!visible || text == null) {
            holder.set(MetadataDef.Display.SCALE, Vec.ZERO);
            holder.set(MetadataDef.TextDisplay.TEXT, Component.empty());
            holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        } else {
            holder.set(MetadataDef.Display.SCALE, new Vec(scale, scale, scale));
            holder.set(MetadataDef.TextDisplay.TEXT, text);
            holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, bgColor);
        }
        return new CachedPacket(new EntityMetaDataPacket(entityId, holder.getEntries()));
    }

    @Override
    public Object createBlockDisplaySpawnMetaPacket(
            int entityId,
            String blockKey,
            float viewRange,
            float tx,
            float ty,
            float tz,
            float sx,
            float sy,
            float sz,
            float qx,
            float qy,
            float qz,
            float qw
    ) {
        Block block = Block.fromKey(blockKey);
        if (block == null) {
            block = Block.YELLOW_CONCRETE;
        }
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, 0);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
        holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
        holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, ImpostorDisplayRig.BILLBOARD_FIXED);
        holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, ImpostorDisplayRig.WORLD_LIGHTING);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.WIDTH, 2.0f);
        holder.set(MetadataDef.Display.HEIGHT, 2.0f);
        holder.set(MetadataDef.BlockDisplay.DISPLAYED_BLOCK_STATE, block);
        return new EntityMetaDataPacket(entityId, holder.getEntries());
    }

    @Override
    public Object createBlockDisplayUpdateMetaPacket(
            int entityId,
            int interpTicks,
            float tx,
            float ty,
            float tz,
            float sx,
            float sy,
            float sz,
            float qx,
            float qy,
            float qz,
            float qw
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, interpTicks);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
        holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
        holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
        return new CachedPacket(new EntityMetaDataPacket(entityId, holder.getEntries()));
    }

    @Override
    public Object createTextQuadSpawnMetaPacket(
            int entityId,
            float viewRange,
            Component spaceText,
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
            int argb,
            int brightnessPacked
    ) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.INTERPOLATION_DELAY, 0);
        holder.set(MetadataDef.Display.TRANSFORMATION_INTERPOLATION_DURATION, 0);
        holder.set(MetadataDef.Display.TRANSLATION, new Vec(tx, ty, tz));
        holder.set(MetadataDef.Display.SCALE, new Vec(sx, sy, sz));
        holder.set(MetadataDef.Display.ROTATION_LEFT, new float[]{qx, qy, qz, qw});
        holder.set(MetadataDef.Display.BILLBOARD_CONSTRAINTS, ImpostorDisplayRig.BILLBOARD_FIXED);
        holder.set(MetadataDef.Display.BRIGHTNESS_OVERRIDE, brightnessPacked);
        holder.set(MetadataDef.Display.VIEW_RANGE, viewRange);
        holder.set(MetadataDef.Display.WIDTH, 2.0f);
        holder.set(MetadataDef.Display.HEIGHT, 2.0f);
        holder.set(MetadataDef.TextDisplay.TEXT, spaceText);
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, argb);
        Map<Integer, Metadata.Entry<?>> entries = new HashMap<>(holder.getEntries());
        entries.put(TEXT_DISPLAY_FLAGS_INDEX, META_FLAGS_NORMAL);
        return new EntityMetaDataPacket(entityId, entries);
    }

    @Override
    public Object createTextQuadUpdateMetaPacket(
            int entityId,
            int interpTicks,
            float tx,
            float ty,
            float tz,
            float sx,
            float sy,
            float sz,
            float qx,
            float qy,
            float qz,
            float qw
    ) {
        return createBlockDisplayUpdateMetaPacket(entityId, interpTicks, tx, ty, tz, sx, sy, sz, qx, qy, qz, qw);
    }

    @Override
    public Object createPlayerInfoAddPacket(UUID npcUuid, String profileName) {
        PlayerInfoUpdatePacket.Entry entry = new PlayerInfoUpdatePacket.Entry(
                npcUuid,
                profileName,
                List.of(),
                false,
                0,
                GameMode.SURVIVAL,
                null,
                null,
                0,
                true
        );
        return new PlayerInfoUpdatePacket(
                EnumSet.of(
                        PlayerInfoUpdatePacket.Action.ADD_PLAYER,
                        PlayerInfoUpdatePacket.Action.UPDATE_LISTED
                ),
                entry
        );
    }

    @Override
    public Object createPlayerInfoRemovePacket(UUID npcUuid) {
        return new CachedPacket(new PlayerInfoRemovePacket(npcUuid));
    }

    @Override
    public Object createSpawnPlayerPacket(
            int entityId,
            UUID npcUuid,
            double x,
            double y,
            double z,
            float yawDeg,
            float pitchDeg
    ) {
        return new SpawnEntityPacket(
                entityId,
                npcUuid,
                EntityType.PLAYER,
                new Pos(x, y, z, yawDeg, pitchDeg),
                yawDeg,
                0,
                Vec.ZERO
        );
    }

    @Override
    public Object createPlayerScaleAttributePacket(int entityId, double scale) {
        Attribute scaleAttr = Attribute.fromKey("minecraft:scale");
        if (scaleAttr == null) {
            scaleAttr = Attribute.fromKey("scale");
        }
        return new CachedPacket(new EntityAttributesPacket(
                entityId,
                List.of(new EntityAttributesPacket.Property(scaleAttr, scale, List.of()))
        ));
    }

    @Override
    public Object createPlayerEquipmentPacket(
            int entityId,
            @Nullable String helmetKey,
            @Nullable String chestplateKey,
            @Nullable String leggingsKey,
            @Nullable String bootsKey
    ) {
        Map<EquipmentSlot, ItemStack> equip = new EnumMap<>(EquipmentSlot.class);
        putEquipmentIfPresent(equip, EquipmentSlot.HELMET, helmetKey);
        putEquipmentIfPresent(equip, EquipmentSlot.CHESTPLATE, chestplateKey);
        putEquipmentIfPresent(equip, EquipmentSlot.LEGGINGS, leggingsKey);
        putEquipmentIfPresent(equip, EquipmentSlot.BOOTS, bootsKey);
        return new CachedPacket(new EntityEquipmentPacket(entityId, equip));
    }

    private static void putEquipmentIfPresent(
            Map<EquipmentSlot, ItemStack> equip,
            EquipmentSlot slot,
            @Nullable String itemKey
    ) {
        if (itemKey == null || itemKey.isBlank()) {
            return;
        }
        Material mat = Material.fromKey(itemKey);
        if (mat != null) {
            equip.put(slot, ItemStack.of(mat));
        }
    }

    @Override
    public Object createPlayerPoseMetaPacket(int entityId, boolean sneaking) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.IS_CROUCHING, sneaking);
        holder.set(MetadataDef.POSE, sneaking ? EntityPose.SNEAKING : EntityPose.STANDING);
        holder.set(MetadataDef.Avatar.DISPLAYED_MODEL_PARTS_FLAGS, (byte) 0x7F);
        return new CachedPacket(new EntityMetaDataPacket(entityId, holder.getEntries()));
    }

    @Override
    public Object createPlayerMovePacket(
            int entityId,
            double prevX,
            double prevY,
            double prevZ,
            double x,
            double y,
            double z,
            float yawDeg,
            float pitchDeg,
            boolean onGround,
            boolean forceTeleport
    ) {
        double dx = x - prevX;
        double dy = y - prevY;
        double dz = z - prevZ;
        Pos next = new Pos(x, y, z, yawDeg, pitchDeg);
        if (!forceTeleport && Math.abs(dx) < 7.5 && Math.abs(dy) < 7.5 && Math.abs(dz) < 7.5) {
            Pos prev = new Pos(prevX, prevY, prevZ, yawDeg, pitchDeg);
            return new CachedPacket(EntityPositionAndRotationPacket.getPacket(entityId, next, prev, onGround));
        }
        return new CachedPacket(new EntityPositionSyncPacket(entityId, new PositionPath.Linear(next), yawDeg, pitchDeg, onGround));
    }

    @Override
    public Object createEntityHeadLookPacket(int entityId, float headYawDeg) {
        return new CachedPacket(new EntityHeadLookPacket(entityId, headYawDeg));
    }

    @Override
    public Object createPlayerSwingPacket(int entityId, boolean offHand) {
        return new CachedPacket(new SwingAnimationPacket(
                entityId,
                offHand ? PlayerHand.OFF : PlayerHand.MAIN,
                SwingAnimation.DEFAULT
        ));
    }

    @Override
    public void sendBundle(UUID viewerId, List<Object> packets) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(viewerId);
        if (player == null || !player.isOnline() || packets.isEmpty()) {
            return;
        }
        if (packets.size() == 1) {
            if (packets.get(0) instanceof SendablePacket sp) {
                player.sendPacket(sp);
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
        player.sendPackets(bundled);
    }

    @Override
    public void sendSingle(UUID viewerId, Object packet) {
        if (!(packet instanceof SendablePacket sp)) {
            return;
        }
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(viewerId);
        if (player != null && player.isOnline()) {
            player.sendPacket(sp);
        }
    }
}
