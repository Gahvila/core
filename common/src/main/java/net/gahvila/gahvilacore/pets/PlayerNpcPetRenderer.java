package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Packet-driven Player NPC {@link PetRenderer} supporting custom scale attributes,
 * armor/head equipment, classic Steve skin UUID selection, and vanilla client walk interpolation.
 */
public final class PlayerNpcPetRenderer implements PetRenderer {

    private final PetVisualSpec.PlayerNpcVisualSpec spec;
    private final ImpostorPacketBackend backend;
    private final int entityId;
    private final UUID npcUuid;

    private final Object playerInfoAddPacket;
    private final Object playerInfoRemovePacket;
    private final Object scalePacket;
    private final Object equipmentPacket;
    private final Object standingMetaPacket;
    private final Object sneakingMetaPacket;
    private final Object destroyPacket;

    private final Set<UUID> activeViewers = ConcurrentHashMap.newKeySet();

    private boolean hasSyncedPos = false;
    private double syncedX;
    private double syncedY;
    private double syncedZ;
    private int ticksSinceAbsoluteSync = 0;
    private boolean wasMoving = false;
    private float lastMcYaw;
    private float lastMcPitch = 0.0f;
    private boolean lastSneaking = false;
    private int lastDanceBeat = Integer.MIN_VALUE;

    public PlayerNpcPetRenderer(PetVisualSpec.PlayerNpcVisualSpec spec, ImpostorPacketBackend backend) {
        this.spec = spec;
        this.backend = backend;
        this.entityId = backend.allocateEntityId();
        this.npcUuid = allocateSkinUuid(spec.forceClassicSteveSkin());

        this.playerInfoAddPacket = backend.createPlayerInfoAddPacket(npcUuid, spec.profileName());
        this.playerInfoRemovePacket = backend.createPlayerInfoRemovePacket(npcUuid);
        this.scalePacket = backend.createPlayerScaleAttributePacket(entityId, spec.scale());
        this.equipmentPacket = backend.createPlayerEquipmentPacket(
                entityId, spec.helmetKey(), spec.chestplateKey(), spec.leggingsKey(), spec.bootsKey()
        );
        this.standingMetaPacket = backend.createPlayerPoseMetaPacket(entityId, false);
        this.sneakingMetaPacket = backend.createPlayerPoseMetaPacket(entityId, true);
        this.destroyPacket = backend.createDestroyEntitiesPacket(new int[]{entityId});
    }

    @Override
    public void syncAndRender(
            ImpostorWorldView world,
            double x,
            double y,
            double z,
            float yawDeg,
            PetAnimationState state,
            float animTimeSec,
            boolean teleported
    ) {
        if (world == null) {
            return;
        }

        // Convert PetInstance yaw (atan2(dx, dz)) to Minecraft entity yaw (-atan2(dx, dz))
        float mcYaw = wrapDeg(-yawDeg);
        boolean dancing = (state == PetAnimationState.EMOTE);
        int beatIdx = dancing ? (int) Math.floor(animTimeSec) : Integer.MIN_VALUE;
        boolean sneaking = (state == PetAnimationState.SLEEP || state == PetAnimationState.NAP)
                || (dancing && (beatIdx & 1) == 1);
        float mcPitch = dancing ? (10.0f * (float) Math.sin(animTimeSec * Math.PI * 2.0) + 4.0f) : 0.0f;
        boolean onGround = (state != PetAnimationState.JUMP);

        double viewDistSq = spec.viewDistance() * spec.viewDistance();
        Set<UUID> shouldSee = new HashSet<>();
        for (ImpostorViewer v : world.getViewers()) {
            if (v == null || !v.online()) continue;
            double dx = v.x() - x;
            double dy = v.y() - y;
            double dz = v.z() - z;
            if (dx * dx + dy * dy + dz * dz <= viewDistSq) {
                shouldSee.add(v.uuid());
            }
        }

        for (UUID existing : activeViewers) {
            if (!shouldSee.contains(existing)) {
                activeViewers.remove(existing);
                backend.sendBundle(existing, List.of(destroyPacket, playerInfoRemovePacket));
            }
        }

        if (shouldSee.isEmpty()) {
            this.hasSyncedPos = false;
            this.ticksSinceAbsoluteSync = 0;
            this.wasMoving = false;
            this.lastMcPitch = 0.0f;
            this.lastDanceBeat = Integer.MIN_VALUE;
            return;
        }

        if (teleported) {
            Object spawnPacket = backend.createSpawnPlayerPacket(entityId, npcUuid, x, y, z, mcYaw, mcPitch);
            Object posePacket = sneaking ? sneakingMetaPacket : standingMetaPacket;
            Object headPacket = backend.createEntityHeadLookPacket(entityId, mcYaw);
            for (UUID vid : shouldSee) {
                List<Object> bundle = new ArrayList<>(7);
                if (!activeViewers.add(vid)) {
                    bundle.add(destroyPacket);
                }
                bundle.add(playerInfoAddPacket);
                bundle.add(spawnPacket);
                bundle.add(scalePacket);
                bundle.add(equipmentPacket);
                bundle.add(posePacket);
                bundle.add(headPacket);
                backend.sendBundle(vid, bundle);
            }
            this.syncedX = x;
            this.syncedY = y;
            this.syncedZ = z;
            this.lastMcYaw = mcYaw;
            this.lastMcPitch = mcPitch;
            this.lastSneaking = sneaking;
            this.hasSyncedPos = true;
            this.ticksSinceAbsoluteSync = 0;
            this.wasMoving = false;
            this.lastDanceBeat = dancing ? beatIdx : Integer.MIN_VALUE;
            return;
        }

        List<UUID> newViewers = new ArrayList<>(shouldSee.size());
        List<UUID> existingToUpdate = new ArrayList<>(shouldSee.size());
        for (UUID vid : shouldSee) {
            if (activeViewers.add(vid)) {
                newViewers.add(vid);
            } else {
                existingToUpdate.add(vid);
            }
        }

        if (existingToUpdate.isEmpty()) {
            spawnForViewers(newViewers, x, y, z, mcYaw, mcPitch, sneaking);
            this.syncedX = x;
            this.syncedY = y;
            this.syncedZ = z;
            this.lastMcYaw = mcYaw;
            this.lastMcPitch = mcPitch;
            this.lastSneaking = sneaking;
            this.hasSyncedPos = true;
            this.ticksSinceAbsoluteSync = 0;
            this.wasMoving = false;
            this.lastDanceBeat = dancing ? beatIdx : Integer.MIN_VALUE;
            return;
        }

        double rawDx = x - syncedX;
        double rawDy = y - syncedY;
        double rawDz = z - syncedZ;
        boolean movingNow = Math.abs(rawDx) >= (1.0 / 4096.0)
                || Math.abs(rawDy) >= (1.0 / 4096.0)
                || Math.abs(rawDz) >= (1.0 / 4096.0);
        boolean yawChanged = !hasSyncedPos || Math.abs(wrapDeg(mcYaw - lastMcYaw)) >= 0.5f;
        boolean pitchChanged = !hasSyncedPos || Math.abs(mcPitch - lastMcPitch) >= 2.0f;
        boolean poseChanged = sneaking != lastSneaking;
        boolean swingDue = dancing && beatIdx != lastDanceBeat;
        if (!dancing) {
            this.lastDanceBeat = Integer.MIN_VALUE;
        }
        if (movingNow || yawChanged || pitchChanged) {
            ticksSinceAbsoluteSync++;
        }

        boolean forceAbsoluteSync = !hasSyncedPos
                || Math.abs(rawDx) >= 7.0
                || Math.abs(rawDy) >= 7.0
                || Math.abs(rawDz) >= 7.0
                || (movingNow && ticksSinceAbsoluteSync >= 40)
                || (wasMoving && !movingNow && (Math.abs(rawDx) > 1e-4 || Math.abs(rawDy) > 1e-4 || Math.abs(rawDz) > 1e-4));

        if (forceAbsoluteSync) {
            List<Object> batch = new ArrayList<>(4);
            if (poseChanged) {
                batch.add(sneaking ? sneakingMetaPacket : standingMetaPacket);
            }
            batch.add(backend.createPlayerMovePacket(
                    entityId, syncedX, syncedY, syncedZ, x, y, z, mcYaw, mcPitch, onGround, true
            ));
            batch.add(backend.createEntityHeadLookPacket(entityId, mcYaw));
            if (swingDue) {
                Object swingPkt = backend.createPlayerSwingPacket(entityId, (beatIdx & 1) == 1);
                if (swingPkt != null) {
                    batch.add(swingPkt);
                }
                this.lastDanceBeat = beatIdx;
            }
            for (UUID vid : existingToUpdate) {
                backend.sendBundle(vid, batch);
            }
            this.syncedX = x;
            this.syncedY = y;
            this.syncedZ = z;
            this.ticksSinceAbsoluteSync = 0;
        } else if (poseChanged || movingNow || yawChanged || pitchChanged || swingDue) {
            int qx = (int) Math.round(rawDx * 4096.0);
            int qy = (int) Math.round(rawDy * 4096.0);
            int qz = (int) Math.round(rawDz * 4096.0);
            double nextSyncedX = syncedX + (qx / 4096.0);
            double nextSyncedY = syncedY + (qy / 4096.0);
            double nextSyncedZ = syncedZ + (qz / 4096.0);

            List<Object> batch = new ArrayList<>(4);
            if (poseChanged) {
                batch.add(sneaking ? sneakingMetaPacket : standingMetaPacket);
            }
            if (qx != 0 || qy != 0 || qz != 0 || yawChanged || pitchChanged) {
                batch.add(backend.createPlayerMovePacket(
                        entityId, syncedX, syncedY, syncedZ, nextSyncedX, nextSyncedY, nextSyncedZ,
                        mcYaw, mcPitch, onGround, false
                ));
                batch.add(backend.createEntityHeadLookPacket(entityId, mcYaw));
            }
            if (swingDue) {
                Object swingPkt = backend.createPlayerSwingPacket(entityId, (beatIdx & 1) == 1);
                if (swingPkt != null) {
                    batch.add(swingPkt);
                }
                this.lastDanceBeat = beatIdx;
            }
            if (!batch.isEmpty()) {
                for (UUID vid : existingToUpdate) {
                    backend.sendBundle(vid, batch);
                }
            }
            this.syncedX = nextSyncedX;
            this.syncedY = nextSyncedY;
            this.syncedZ = nextSyncedZ;
        }

        if (!newViewers.isEmpty()) {
            spawnForViewers(newViewers, this.syncedX, this.syncedY, this.syncedZ, mcYaw, mcPitch, sneaking);
        }

        this.lastMcYaw = mcYaw;
        this.lastMcPitch = mcPitch;
        this.lastSneaking = sneaking;
        this.hasSyncedPos = true;
        this.wasMoving = movingNow;
    }

    private void spawnForViewers(
            List<UUID> viewers,
            double x,
            double y,
            double z,
            float mcYaw,
            float mcPitch,
            boolean sneaking
    ) {
        if (viewers.isEmpty()) {
            return;
        }
        List<Object> bundle = List.of(
                playerInfoAddPacket,
                backend.createSpawnPlayerPacket(entityId, npcUuid, x, y, z, mcYaw, mcPitch),
                scalePacket,
                equipmentPacket,
                sneaking ? sneakingMetaPacket : standingMetaPacket,
                backend.createEntityHeadLookPacket(entityId, mcYaw)
        );
        for (UUID vid : viewers) {
            backend.sendBundle(vid, bundle);
        }
    }

    @Override
    public void removeViewer(UUID viewerId) {
        if (viewerId != null && activeViewers.remove(viewerId)) {
            backend.sendBundle(viewerId, List.of(destroyPacket, playerInfoRemovePacket));
        }
    }

    @Override
    public void despawnAll() {
        if (!activeViewers.isEmpty()) {
            List<Object> cleanup = List.of(destroyPacket, playerInfoRemovePacket);
            for (UUID vid : activeViewers) {
                backend.sendBundle(vid, cleanup);
            }
            activeViewers.clear();
        }
        hasSyncedPos = false;
        ticksSinceAbsoluteSync = 0;
        wasMoving = false;
        lastMcPitch = 0.0f;
        lastDanceBeat = Integer.MIN_VALUE;
    }

    /**
     * In Minecraft 1.19.3+, default skin without textures is selected by {@code floorMod(uuid.hashCode(), 18)}:
     * indices 0..8 select slim skins and 9..17 select wide skins, with index 15 selecting classic wide Steve.
     */
    private static UUID allocateSkinUuid(boolean forceClassicSteve) {
        if (!forceClassicSteve) {
            return UUID.randomUUID();
        }
        while (true) {
            UUID candidate = UUID.randomUUID();
            if (Math.floorMod(candidate.hashCode(), 18) == 15) {
                return candidate;
            }
        }
    }

    private static float wrapDeg(float deg) {
        float d = deg % 360.0f;
        if (d > 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        return d;
    }
}
