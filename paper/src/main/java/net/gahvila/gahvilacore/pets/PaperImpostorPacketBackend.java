package net.gahvila.gahvilacore.pets;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import net.gahvila.gahvilacore.pets.impostor.ImpostorDisplayRig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Paper {@link ImpostorPacketBackend} backed by PacketEvents {@code 2.14.0}.
 */
public final class PaperImpostorPacketBackend implements ImpostorPacketBackend {

    private static final int IDX_POS_ROT_INTERP_DURATION = 10;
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
    private static final int IDX_BLOCK_STATE = 23;
    private static final int IDX_BACKGROUND_COLOR = 25;
    private static final int IDX_TEXT_DISPLAY_FLAGS = 27;

    private static final byte FLAG_SHADOW = 0x01;
    private static final byte FLAG_SEE_THROUGH = 0x02;

    private static final AtomicInteger FALLBACK_ENTITY_ID = new AtomicInteger(1_900_000_000);
    private final Map<String, Integer> blockStateIdCache = new ConcurrentHashMap<>();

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
    public Object createSpawnTextDisplayPacket(int entityId, UUID uuid, double x, double y, double z) {
        return new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(uuid),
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
    public Object createSpawnBlockDisplayPacket(int entityId, UUID uuid, double x, double y, double z) {
        return new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(uuid),
                EntityTypes.BLOCK_DISPLAY,
                new Vector3d(x, y, z),
                0f,
                0f,
                0f,
                0,
                Optional.empty()
        );
    }

    @Override
    public Object createDestroyEntitiesPacket(int[] entityIds) {
        return new WrapperPlayServerDestroyEntities(entityIds.clone());
    }

    @Override
    public Object createSetPassengersPacket(int anchorEntityId, int[] passengerIds) {
        return new WrapperPlayServerSetPassengers(anchorEntityId, passengerIds.clone());
    }

    @Override
    public Object createTeleportPacket(int entityId, double x, double y, double z) {
        return new WrapperPlayServerEntityTeleport(entityId, new Vector3d(x, y, z), 0f, 0f, true);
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
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_POS_ROT_INTERP_DURATION, EntityDataTypes.INT, posRotInterpTicks),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_SHADOW_RADIUS, EntityDataTypes.FLOAT, shadowRadius),
                new EntityData<>(IDX_SHADOW_STRENGTH, EntityDataTypes.FLOAT, shadowStrength),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, width),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, height),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, Component.empty()),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, (byte) 0)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
    }

    @Override
    public Object createQuadInitMetaPacket(int entityId, float viewRange, Component spaceText) {
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, ImpostorDisplayRig.BILLBOARD_FIXED),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, spaceText)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
    }

    @Override
    public Object createQuadHideMetaPacket(int entityId) {
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(0f, 0f, 0f)),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, 0)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)),
                new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw)),
                new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, brightnessPacked),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, argb),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, seeThrough ? FLAG_SEE_THROUGH : (byte) 0)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        List<EntityData<?>> data = new ArrayList<>(14);
        data.add(new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0));
        data.add(new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, 0));
        data.add(new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, ImpostorDisplayRig.BILLBOARD_FIXED));
        data.add(new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange));
        data.add(new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 0.0f));
        data.add(new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 0.0f));
        data.add(new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, spaceText));
        if (active) {
            data.add(new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)));
            data.add(new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)));
            data.add(new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw)));
            data.add(new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, brightnessPacked));
            data.add(new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, argb));
        } else {
            data.add(new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(0f, 0f, 0f)));
            data.add(new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, ImpostorDisplayRig.WORLD_LIGHTING));
            data.add(new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, 0));
        }
        data.add(new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, seeThrough ? FLAG_SEE_THROUGH : (byte) 0));
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        Component msg = (visible && text != null) ? text : Component.empty();
        Vector3f sc = (visible && text != null) ? new Vector3f(scale, scale, scale) : new Vector3f(0f, 0f, 0f);
        int bg = (visible && text != null) ? bgColor : 0;

        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, 2),
                new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, ImpostorDisplayRig.BILLBOARD_CENTER),
                new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, ImpostorDisplayRig.FULL_BRIGHTNESS),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0f, ty, 0f)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, sc),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, msg),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, bg),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, FLAG_SHADOW)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)),
                new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw)),
                new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, ImpostorDisplayRig.BILLBOARD_FIXED),
                new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, ImpostorDisplayRig.WORLD_LIGHTING),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(IDX_BLOCK_STATE, EntityDataTypes.BLOCK_STATE, resolveBlockStateId(blockKey))
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, interpTicks),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)),
                new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw))
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        List<EntityData<?>> data = List.of(
                new EntityData<>(IDX_INTERPOLATION_DELAY, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSFORMATION_INTERP_DURATION, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(tx, ty, tz)),
                new EntityData<>(IDX_SCALE, EntityDataTypes.VECTOR3F, new Vector3f(sx, sy, sz)),
                new EntityData<>(IDX_ROTATION_LEFT, EntityDataTypes.QUATERNION, new Quaternion4f(qx, qy, qz, qw)),
                new EntityData<>(IDX_BILLBOARD, EntityDataTypes.BYTE, ImpostorDisplayRig.BILLBOARD_FIXED),
                new EntityData<>(IDX_BRIGHTNESS_OVERRIDE, EntityDataTypes.INT, brightnessPacked),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, viewRange),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 2.0f),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, spaceText),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, argb),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, (byte) 0)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        WrapperPlayServerPlayerInfoUpdate.PlayerInfo info = new WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                new UserProfile(npcUuid, profileName),
                false,
                0,
                GameMode.SURVIVAL,
                null,
                null
        );
        return new WrapperPlayServerPlayerInfoUpdate(
                EnumSet.of(
                        WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                        WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED
                ),
                info
        );
    }

    @Override
    public Object createPlayerInfoRemovePacket(UUID npcUuid) {
        return new WrapperPlayServerPlayerInfoRemove(npcUuid);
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
        return new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(npcUuid),
                EntityTypes.PLAYER,
                new Vector3d(x, y, z),
                pitchDeg,
                yawDeg,
                yawDeg,
                0,
                Optional.empty()
        );
    }

    @Override
    public Object createPlayerScaleAttributePacket(int entityId, double scale) {
        return new WrapperPlayServerUpdateAttributes(
                entityId,
                List.of(new WrapperPlayServerUpdateAttributes.Property(Attributes.SCALE, scale, List.of()))
        );
    }

    @Override
    public Object createPlayerEquipmentPacket(
            int entityId,
            @Nullable String helmetKey,
            @Nullable String chestplateKey,
            @Nullable String leggingsKey,
            @Nullable String bootsKey
    ) {
        List<Equipment> list = new ArrayList<>(4);
        addEquipmentIfPresent(list, EquipmentSlot.HELMET, helmetKey);
        addEquipmentIfPresent(list, EquipmentSlot.CHEST_PLATE, chestplateKey);
        addEquipmentIfPresent(list, EquipmentSlot.LEGGINGS, leggingsKey);
        addEquipmentIfPresent(list, EquipmentSlot.BOOTS, bootsKey);
        return new WrapperPlayServerEntityEquipment(entityId, list);
    }

    private static void addEquipmentIfPresent(List<Equipment> list, EquipmentSlot slot, @Nullable String itemKey) {
        if (itemKey == null || itemKey.isBlank()) {
            return;
        }
        ItemType type = ItemTypes.getByName(itemKey);
        if (type != null) {
            list.add(new Equipment(slot, ItemStack.builder().type(type).build()));
        }
    }

    @Override
    public Object createPlayerPoseMetaPacket(int entityId, boolean sneaking) {
        List<EntityData<?>> data = List.of(
                new EntityData<>(0, EntityDataTypes.BYTE, sneaking ? (byte) 0x02 : (byte) 0x00),
                new EntityData<>(6, EntityDataTypes.ENTITY_POSE, sneaking ? EntityPose.CROUCHING : EntityPose.STANDING)
        );
        return new WrapperPlayServerEntityMetadata(entityId, data);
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
        if (!forceTeleport && Math.abs(dx) < 7.5 && Math.abs(dy) < 7.5 && Math.abs(dz) < 7.5) {
            return new WrapperPlayServerEntityRelativeMoveAndRotation(
                    entityId, dx, dy, dz, yawDeg, pitchDeg, onGround
            );
        }
        if (isPacketEventsAvailable()
                && PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(ServerVersion.V_1_21_2)) {
            return new WrapperPlayServerEntityPositionSync(
                    entityId,
                    new EntityPositionData(new Vector3d(x, y, z), Vector3d.zero(), yawDeg, pitchDeg),
                    onGround
            );
        }
        return new WrapperPlayServerEntityTeleport(entityId, new Vector3d(x, y, z), yawDeg, pitchDeg, onGround);
    }

    @Override
    public Object createEntityHeadLookPacket(int entityId, float headYawDeg) {
        return new WrapperPlayServerEntityHeadLook(entityId, headYawDeg);
    }

    @Override
    public Object createPlayerSwingPacket(int entityId, boolean offHand) {
        return new WrapperPlayServerEntityAnimation(
                entityId,
                offHand
                        ? WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_OFF_HAND
                        : WrapperPlayServerEntityAnimation.EntityAnimationType.SWING_MAIN_ARM
        );
    }

    private int resolveBlockStateId(String blockKey) {
        return blockStateIdCache.computeIfAbsent(blockKey, key -> {
            try {
                if (isPacketEventsAvailable()) {
                    WrappedBlockState state = WrappedBlockState.getByString(
                            PacketEvents.getAPI().getServerManager().getVersion().toClientVersion(),
                            key
                    );
                    if (state != null) {
                        return state.getGlobalId();
                    }
                }
            } catch (Throwable ignored) {
            }
            return 0;
        });
    }

    @Override
    public void sendBundle(UUID viewerId, List<Object> packets) {
        if (!isPacketEventsAvailable() || packets.isEmpty()) {
            return;
        }
        User user = resolveUser(viewerId);
        if (user == null) {
            return;
        }
        try {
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

    @Override
    public void sendSingle(UUID viewerId, Object packet) {
        if (!isPacketEventsAvailable() || !(packet instanceof PacketWrapper<?> wrapper)) {
            return;
        }
        User user = resolveUser(viewerId);
        if (user == null) {
            return;
        }
        try {
            user.sendPacketSilently(wrapper);
        } catch (Throwable ignored) {
        }
    }

    private static @Nullable User resolveUser(UUID viewerId) {
        Player player = Bukkit.getPlayer(viewerId);
        if (player == null || !player.isOnline()) {
            return null;
        }
        return PacketEvents.getAPI().getPlayerManager().getUser(player);
    }

    private static boolean isPacketEventsAvailable() {
        try {
            return PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }
}
