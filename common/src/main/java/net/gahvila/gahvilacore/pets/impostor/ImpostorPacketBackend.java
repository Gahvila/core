package net.gahvila.gahvilacore.pets.impostor;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Platform-neutral packet allocation, construction, and bundle dispatch backend
 * for {@link ImpostorDisplayRig}.
 */
public interface ImpostorPacketBackend {

    int allocateEntityId();

    Object createSpawnTextDisplayPacket(int entityId, UUID uuid, double x, double y, double z);

    Object createSpawnBlockDisplayPacket(int entityId, UUID uuid, double x, double y, double z);

    Object createDestroyEntitiesPacket(int[] entityIds);

    Object createSetPassengersPacket(int anchorEntityId, int[] passengerIds);

    Object createTeleportPacket(int entityId, double x, double y, double z);

    Object createAnchorMetaPacket(
            int entityId,
            int posRotInterpTicks,
            float shadowRadius,
            float shadowStrength,
            float width,
            float height,
            float viewRange
    );

    Object createQuadInitMetaPacket(int entityId, float viewRange, Component spaceText);

    Object createQuadHideMetaPacket(int entityId);

    Object createQuadUpdateMetaPacket(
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
    );

    /**
     * Combined spawn metadata packet for a quad slot so initial spawn needs only one metadata packet per quad.
     */
    default Object createQuadSpawnMetaPacket(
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
        return createQuadUpdateMetaPacket(
                entityId, tx, ty, tz, sx, sy, sz, qx, qy, qz, qw, argb, brightnessPacked, seeThrough
        );
    }

    Object createSpeechMetaPacket(
            int entityId,
            @Nullable Component text,
            float ty,
            float scale,
            int bgColor,
            float viewRange,
            boolean visible
    );

    Object createBlockDisplaySpawnMetaPacket(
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
    );

    Object createBlockDisplayUpdateMetaPacket(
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
    );

    Object createTextQuadSpawnMetaPacket(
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
    );

    Object createTextQuadUpdateMetaPacket(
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
    );

    Object createPlayerInfoAddPacket(UUID npcUuid, String profileName);

    Object createPlayerInfoRemovePacket(UUID npcUuid);

    Object createSpawnPlayerPacket(int entityId, UUID npcUuid, double x, double y, double z, float yawDeg, float pitchDeg);

    Object createPlayerScaleAttributePacket(int entityId, double scale);

    Object createPlayerEquipmentPacket(
            int entityId,
            @Nullable String helmetKey,
            @Nullable String chestplateKey,
            @Nullable String leggingsKey,
            @Nullable String bootsKey
    );

    Object createPlayerPoseMetaPacket(int entityId, boolean sneaking);

    Object createPlayerMovePacket(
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
    );

    Object createEntityHeadLookPacket(int entityId, float headYawDeg);

    default @Nullable Object createPlayerSwingPacket(int entityId, boolean offHand) {
        return null;
    }

    void sendBundle(UUID viewerId, List<Object> packets);

    void sendSingle(UUID viewerId, Object packet);
}
