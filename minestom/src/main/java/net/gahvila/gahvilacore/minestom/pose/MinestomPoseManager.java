package net.gahvila.gahvilacore.minestom.pose;

import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.minestom.actionbar.MinestomActionBarManager;
import net.gahvila.gahvilacore.pose.PlayerPoseMode;
import net.gahvila.gahvilacore.pose.PoseMessages;
import net.gahvila.gahvilacore.pose.SeatBlockSpec;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.BlockVec;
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
import net.minestom.server.entity.PlayerSkin;
import net.minestom.server.entity.attribute.Attribute;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDeathEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerMoveEvent;
import net.minestom.server.event.player.PlayerPacketEvent;
import net.minestom.server.event.player.PlayerPacketOutEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.player.PlayerStartFlyingEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.network.packet.client.play.ClientInputPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerActionPacket;
import net.minestom.server.network.packet.client.play.ClientPlayerBlockPlacementPacket;
import net.minestom.server.network.packet.server.CachedPacket;
import net.minestom.server.network.packet.server.SendablePacket;
import net.minestom.server.network.packet.server.play.BlockChangePacket;
import net.minestom.server.network.packet.server.play.BundlePacket;
import net.minestom.server.network.packet.server.play.DestroyEntitiesPacket;
import net.minestom.server.network.packet.server.play.EntityAttributesPacket;
import net.minestom.server.network.packet.server.play.EntityEquipmentPacket;
import net.minestom.server.network.packet.server.play.EntityHeadLookPacket;
import net.minestom.server.network.packet.server.play.EntityMetaDataPacket;
import net.minestom.server.network.packet.server.play.EntityRotationPacket;
import net.minestom.server.network.packet.server.play.SetPassengersPacket;
import net.minestom.server.network.packet.server.play.SpawnEntityPacket;
import net.minestom.server.network.player.GameProfile;
import net.minestom.server.network.player.ResolvableProfile;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * 100% packet-based Minestom {@code /sit}, {@code /crawl}, and {@code /lay} pose manager.
 */
public final class MinestomPoseManager {

    private static final double VIEW_RANGE = 64.0;
    private static final double VIEW_RANGE_SQ = VIEW_RANGE * VIEW_RANGE;
    private static final double CRAWL_HALF_WIDTH = 0.30;
    private static final long POSE_TOGGLE_COOLDOWN_MS = 250L;
    private static final CachedPacket BUNDLE_DELIMITER = new CachedPacket(new BundlePacket());
    private static final Metadata.Entry<?> SWIMMING_POSE_ENTRY = createPoseEntry(EntityPose.SWIMMING);
    private static final Metadata.Entry<?> STANDING_POSE_ENTRY = createPoseEntry(EntityPose.STANDING);

    private static final ThreadLocal<Boolean> BYPASS_OUT_EVENT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private final Map<UUID, PoseSession> sessions = new ConcurrentHashMap<>();
    private final Map<Integer, UUID> entityIdToOwner = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastPoseToggleMs = new ConcurrentHashMap<>();
    private volatile @Nullable MinestomActionBarManager actionBarManager;
    private @Nullable Task tickTask;

    private static final class PoseSession {
        final UUID ownerId;
        final int realEntityId;
        final PlayerPoseMode mode;
        UUID instanceUid;
        double originX;
        double originY;
        double originZ;
        float yaw;
        int ageTicks = 0;

        int seatEntityId = -1;
        @Nullable UUID seatUuid;
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
        boolean hasSeatBlock = false;
        int seatBlockX = 0;
        int seatBlockY = 0;
        int seatBlockZ = 0;

        final Set<Long> crawlBarrierCells = new HashSet<>();

        int bodyEntityId = -1;
        @Nullable UUID bodyUuid;
        @Nullable ResolvableProfile bodyProfile;
        double bodyScale = 1.0;

        PoseSession(UUID ownerId, int realEntityId, PlayerPoseMode mode, UUID instanceUid, double x, double y, double z, float yaw) {
            this.ownerId = ownerId;
            this.realEntityId = realEntityId;
            this.mode = mode;
            this.instanceUid = instanceUid;
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.yaw = yaw;
        }
    }

    public void setActionBarManager(@Nullable MinestomActionBarManager actionBarManager) {
        this.actionBarManager = actionBarManager;
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerDisconnectEvent.class, event -> {
            stopPose(event.getPlayer(), false);
            lastPoseToggleMs.remove(event.getPlayer().getUuid());
        });

        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) {
                stopPose(event.getPlayer(), false);
            }
        });

        eventNode.addListener(PlayerDeathEvent.class, event -> stopPose(event.getPlayer(), false));

        eventNode.addListener(PlayerStartFlyingEvent.class, event -> stopPose(event.getPlayer(), false));

        eventNode.addListener(PlayerBlockInteractEvent.class, event -> {
            if (event.isCancelled()
                    || event.getHand() != PlayerHand.MAIN
                    || event.getBlockFace() == BlockFace.BOTTOM) {
                return;
            }
            Player player = event.getPlayer();
            ItemStack main = player.getEquipment(EquipmentSlot.MAIN_HAND);
            if (main != null && !main.isAir()) {
                return;
            }
            if (trySitOnBlock(player, event.getInstance(), event.getBlockPosition(), event.getBlock())) {
                event.setCancelled(true);
                event.setBlockingItemUse(true);
            }
        });

        eventNode.addListener(PlayerMoveEvent.class, event -> {
            Player player = event.getPlayer();
            PoseSession session = sessions.get(player.getUuid());
            if (session == null) {
                return;
            }
            if (session.mode == PlayerPoseMode.CRAWL) {
                Instance inst = player.getInstance();
                if (inst != null) {
                    updateCrawlCeiling(player, inst, event.getNewPosition(), session);
                }
            } else {
                Pos p = event.getNewPosition();
                if (distSq(p.x(), p.y(), p.z(), session.originX, session.originY, session.originZ) > 2.25 * 2.25) {
                    stopPose(player, false);
                }
            }
        });

        eventNode.addListener(PlayerPacketEvent.class, event -> {
            Player player = event.getPlayer();
            PoseSession session = sessions.get(player.getUuid());
            if (session == null) {
                return;
            }
            if (event.getPacket() instanceof ClientInputPacket input) {
                if (input.shift() && session.ageTicks >= 3) {
                    MinecraftServer.getSchedulerManager().scheduleNextTick(() -> stopPose(player, true));
                }
            } else if (session.mode == PlayerPoseMode.CRAWL
                    && (event.getPacket() instanceof ClientPlayerActionPacket
                    || event.getPacket() instanceof ClientPlayerBlockPlacementPacket)) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    PoseSession active = sessions.get(player.getUuid());
                    if (active != null && active.mode == PlayerPoseMode.CRAWL && !active.crawlBarrierCells.isEmpty()) {
                        List<SendablePacket> resend = new ArrayList<>(active.crawlBarrierCells.size());
                        for (long cell : active.crawlBarrierCells) {
                            resend.add(new BlockChangePacket(new BlockVec(unpackX(cell), unpackY(cell), unpackZ(cell)), Block.BARRIER));
                        }
                        sendBundle(player, resend);
                    }
                });
            }
        });

        eventNode.addListener(PlayerPacketOutEvent.class, event -> {
            if (Boolean.TRUE.equals(BYPASS_OUT_EVENT.get())) {
                return;
            }
            if (event.getPacket() instanceof EntityMetaDataPacket meta) {
                UUID ownerId = entityIdToOwner.get(meta.entityId());
                if (ownerId == null) {
                    return;
                }
                PoseSession session = sessions.get(ownerId);
                if (session == null) {
                    return;
                }
                if (session.mode == PlayerPoseMode.CRAWL) {
                    Metadata.Entry<?> poseEntry = meta.entries().get(MetadataDef.POSE.index());
                    if (poseEntry != null && poseEntry.value() != EntityPose.SWIMMING) {
                        Map<Integer, Metadata.Entry<?>> modified = new HashMap<>(meta.entries());
                        modified.put(MetadataDef.POSE.index(), SWIMMING_POSE_ENTRY);
                        event.setCancelled(true);
                        sendSingle(event.getPlayer(), new EntityMetaDataPacket(meta.entityId(), modified));
                    }
                } else if (session.mode == PlayerPoseMode.LAY) {
                    Metadata.Entry<?> flagsEntry = meta.entries().get(0);
                    if (flagsEntry != null && flagsEntry.value() instanceof Byte b && (b & 0x20) == 0) {
                        Map<Integer, Metadata.Entry<?>> modified = new HashMap<>(meta.entries());
                        modified.put(0, Metadata.Byte((byte) (b | 0x20)));
                        event.setCancelled(true);
                        sendSingle(event.getPlayer(), new EntityMetaDataPacket(meta.entityId(), modified));
                    }
                }
            } else if (event.getPacket() instanceof EntityEquipmentPacket equip) {
                UUID ownerId = entityIdToOwner.get(equip.entityId());
                if (ownerId == null) {
                    return;
                }
                PoseSession session = sessions.get(ownerId);
                if (session != null && session.mode == PlayerPoseMode.LAY && !event.getPlayer().getUuid().equals(ownerId)) {
                    event.setCancelled(true);
                }
            } else if (event.getPacket() instanceof SpawnEntityPacket spawnPkt) {
                UUID ownerId = entityIdToOwner.get(spawnPkt.entityId());
                if (ownerId == null || event.getPlayer().getUuid().equals(ownerId)) {
                    return;
                }
                PoseSession session = sessions.get(ownerId);
                if (session == null) {
                    return;
                }
                UUID viewerId = event.getPlayer().getUuid();
                // Resync pose on the next tick AFTER SpawnEntityPacket(owner) has been delivered to this viewer,
                // preventing SetPassengers / Lay / Crawl packets from arriving before the owner entity exists on client.
                session.viewers.remove(viewerId);
                MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                    PoseSession active = sessions.get(ownerId);
                    if (active == null) return;
                    Player owner = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(ownerId);
                    if (owner == null || !owner.isOnline()) return;
                    Instance inst = owner.getInstance();
                    if (inst == null || !inst.getUuid().equals(active.instanceUid)) return;
                    active.viewers.remove(viewerId);
                    switch (active.mode) {
                        case SIT -> syncSitViewers(owner, inst, active);
                        case LAY -> syncLayViewers(owner, inst, active);
                        case CRAWL -> syncPoseToViewers(owner, inst, active, SWIMMING_POSE_ENTRY);
                    }
                });
            } else if (event.getPacket() instanceof DestroyEntitiesPacket destroyPkt) {
                UUID viewerId = event.getPlayer().getUuid();
                for (int eid : destroyPkt.entityIds()) {
                    UUID ownerId = entityIdToOwner.get(eid);
                    if (ownerId == null || viewerId.equals(ownerId)) continue;
                    PoseSession session = sessions.get(ownerId);
                    if (session != null && session.viewers.remove(viewerId)) {
                        if (session.mode == PlayerPoseMode.SIT) {
                            sendBundleByUuid(viewerId, List.of(
                                    new SetPassengersPacket(session.seatEntityId, List.of()),
                                    new DestroyEntitiesPacket(session.seatEntityId)
                            ));
                        } else if (session.mode == PlayerPoseMode.LAY) {
                            sendBundleByUuid(viewerId, List.of(
                                    new SetPassengersPacket(session.seatEntityId, List.of()),
                                    new DestroyEntitiesPacket(List.of(session.seatEntityId, session.bodyEntityId))
                            ));
                        }
                    }
                }
            }
        });

        if (tickTask != null) {
            tickTask.cancel();
        }
        this.tickTask = MinecraftServer.getSchedulerManager().submitTask(() -> {
            tick();
            return TaskSchedule.tick(1);
        }, ExecutionType.TICK_START);
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        stopAll();
    }

    public void stopAll() {
        for (UUID uuid : new ArrayList<>(sessions.keySet())) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (player != null && player.isOnline()) {
                stopPose(player, false);
            } else {
                sessions.remove(uuid);
                entityIdToOwner.values().removeIf(uuid::equals);
            }
        }
        sessions.clear();
        entityIdToOwner.clear();
        lastPoseToggleMs.clear();
    }

    public @Nullable PlayerPoseMode getPose(UUID uuid) {
        PoseSession s = uuid != null ? sessions.get(uuid) : null;
        return s != null ? s.mode : null;
    }

    public boolean hasPose(UUID uuid) {
        return uuid != null && sessions.containsKey(uuid);
    }

    public void toggleSit(Player player) {
        toggleMode(player, PlayerPoseMode.SIT);
    }

    public void toggleCrawl(Player player) {
        toggleMode(player, PlayerPoseMode.CRAWL);
    }

    public void toggleLay(Player player) {
        toggleMode(player, PlayerPoseMode.LAY);
    }

    private void toggleMode(Player player, PlayerPoseMode mode) {
        if (player == null || !player.isOnline()) {
            return;
        }
        Instance inst = player.getInstance();
        if (inst == null) {
            return;
        }
        UUID uuid = player.getUuid();
        PoseSession current = sessions.get(uuid);
        if (current != null && current.mode == mode) {
            stopPose(player, true);
            return;
        }
        if (!acquirePoseCooldown(uuid)) {
            return;
        }
        if (!canStartPose(player, inst)) {
            Language lang = GahvilaLang.get(uuid);
            player.sendMessage(toMM(switch (mode) {
                case SIT -> PoseMessages.cannotSitAir(lang);
                case CRAWL -> PoseMessages.cannotCrawlAir(lang);
                case LAY -> PoseMessages.cannotLayAir(lang);
            }));
            return;
        }
        if (current != null) {
            stopPose(player, false);
        }

        switch (mode) {
            case SIT -> startSit(player, inst);
            case CRAWL -> startCrawl(player, inst);
            case LAY -> startLay(player, inst);
        }
    }

    public void stopPose(Player player, boolean restorePosition) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUuid();
        PoseSession session = sessions.remove(uuid);
        if (session == null) {
            return;
        }
        entityIdToOwner.remove(session.realEntityId, uuid);

        switch (session.mode) {
            case SIT -> cleanupSit(player, session, restorePosition);
            case CRAWL -> cleanupCrawl(player, session);
            case LAY -> cleanupLay(player, session, restorePosition);
        }
        if (actionBarManager != null && player.isOnline()) {
            actionBarManager.clear(player, "pose:hint");
        }
    }

    private boolean acquirePoseCooldown(UUID uuid) {
        long now = System.currentTimeMillis();
        Long last = lastPoseToggleMs.get(uuid);
        if (last != null && (now - last) < POSE_TOGGLE_COOLDOWN_MS) {
            return false;
        }
        lastPoseToggleMs.put(uuid, now);
        return true;
    }

    private void startSit(Player player, Instance inst) {
        Pos pos = player.getPosition();
        startSitAt(player, inst, pos.x(), pos.y(), pos.z(), pos.yaw(), false, 0, 0, 0);
    }

    private void startSitAt(
            Player player,
            Instance inst,
            double x,
            double y,
            double z,
            float yaw,
            boolean hasSeatBlock,
            int blockX,
            int blockY,
            int blockZ
    ) {
        PoseSession session = new PoseSession(
                player.getUuid(),
                player.getEntityId(),
                PlayerPoseMode.SIT,
                inst.getUuid(),
                x,
                y,
                z,
                yaw
        );
        session.seatEntityId = Entity.generateId();
        session.seatUuid = UUID.randomUUID();
        session.hasSeatBlock = hasSeatBlock;
        session.seatBlockX = blockX;
        session.seatBlockY = blockY;
        session.seatBlockZ = blockZ;
        sessions.put(player.getUuid(), session);
        entityIdToOwner.put(session.realEntityId, player.getUuid());

        // Align server position with the block seat so client and server coordinates never diverge while seated
        if (hasSeatBlock) {
            Pos cur = player.getPosition();
            if (distSq(cur.x(), cur.y(), cur.z(), x, y, z) > 0.02) {
                player.teleport(new Pos(x, y, z, yaw, cur.pitch()));
            }
        }

        syncSitViewers(player, inst, session);
        sendPoseHint(player, PoseMessages.actionbarSitLay(GahvilaLang.get(player.getUuid())));
    }

    /**
     * Attempts to sit a player onto a clicked stair, bottom slab, or carpet block.
     */
    public boolean trySitOnBlock(Player player, Instance inst, BlockVec blockPos, Block block) {
        if (player == null || inst == null || blockPos == null || block == null || !player.isOnline()) {
            return false;
        }
        if (hasPose(player.getUuid())
                || player.isSneaking()
                || player.isFlying()
                || player.isDead()
                || player.getVehicle() != null
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        Pos pos = player.getPosition();
        if (isInWater(inst, pos)) {
            return false;
        }

        int bx = blockPos.blockX();
        int by = blockPos.blockY();
        int bz = blockPos.blockZ();
        if (distSq(pos.x(), pos.y(), pos.z(), bx + 0.5, by + 0.5, bz + 0.5)
                > SeatBlockSpec.CLICK_SIT_MAX_DIST_SQ) {
            return false;
        }

        if ("true".equals(block.getProperty("waterlogged"))) {
            return false;
        }
        if (!acquirePoseCooldown(player.getUuid())) {
            return false;
        }

        String key = block.key().value();
        double seatX = bx + 0.5;
        double seatY;
        double seatZ = bz + 0.5;
        float seatYaw = pos.yaw();

        if (SeatBlockSpec.isStairsKey(key)) {
            if (!"bottom".equals(block.getProperty("half"))) {
                return false;
            }
            seatY = by + SeatBlockSpec.STAIR_SEAT_Y;
            String facing = block.getProperty("facing");
            seatYaw = SeatBlockSpec.stairSeatYaw(facing, seatYaw);
            if ("straight".equals(block.getProperty("shape"))) {
                seatX += SeatBlockSpec.stairSeatOffsetX(facing);
                seatZ += SeatBlockSpec.stairSeatOffsetZ(facing);
            }
        } else if (SeatBlockSpec.isSlabKey(key)) {
            if (!"bottom".equals(block.getProperty("type"))) {
                return false;
            }
            seatY = by + SeatBlockSpec.SLAB_SEAT_Y;
        } else if (SeatBlockSpec.isCarpetKey(key)) {
            seatY = by + SeatBlockSpec.CARPET_SEAT_Y;
        } else {
            return false;
        }

        if (!inst.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        Block above = inst.getBlock(bx, by + 1, bz);
        if (above.liquid() || above.collisionShape().relativeEnd().y() > 0.0) {
            return false;
        }

        UUID instanceUid = inst.getUuid();
        for (PoseSession other : sessions.values()) {
            if (other.mode == PlayerPoseMode.SIT && other.hasSeatBlock
                    && other.instanceUid.equals(instanceUid)
                    && other.seatBlockX == bx && other.seatBlockY == by && other.seatBlockZ == bz) {
                return false;
            }
        }

        player.teleport(new Pos(seatX, seatY, seatZ, seatYaw, pos.pitch()));
        startSitAt(player, inst, seatX, seatY, seatZ, seatYaw, true, bx, by, bz);
        return true;
    }

    private static boolean isStillValidSeatBlock(Instance inst, int bx, int by, int bz) {
        if (!inst.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        Block block = inst.getBlock(bx, by, bz);
        if ("true".equals(block.getProperty("waterlogged"))) {
            return false;
        }
        String key = block.key().value();
        if (SeatBlockSpec.isStairsKey(key)) {
            return "bottom".equals(block.getProperty("half"));
        }
        if (SeatBlockSpec.isSlabKey(key)) {
            return "bottom".equals(block.getProperty("type"));
        }
        return SeatBlockSpec.isCarpetKey(key);
    }

    private void startCrawl(Player player, Instance inst) {
        Pos pos = player.getPosition();
        PoseSession session = new PoseSession(
                player.getUuid(),
                player.getEntityId(),
                PlayerPoseMode.CRAWL,
                inst.getUuid(),
                pos.x(),
                pos.y(),
                pos.z(),
                pos.yaw()
        );
        sessions.put(player.getUuid(), session);
        entityIdToOwner.put(session.realEntityId, player.getUuid());

        updateCrawlCeiling(player, inst, pos, session);
        player.setPose(EntityPose.SWIMMING);
        syncPoseToViewers(player, inst, session, SWIMMING_POSE_ENTRY);
        sendPoseHint(player, PoseMessages.actionbarCrawl(GahvilaLang.get(player.getUuid())));
    }

    private void startLay(Player player, Instance inst) {
        Pos pos = player.getPosition();
        PoseSession session = new PoseSession(
                player.getUuid(),
                player.getEntityId(),
                PlayerPoseMode.LAY,
                inst.getUuid(),
                pos.x(),
                pos.y(),
                pos.z(),
                pos.yaw()
        );
        session.seatEntityId = Entity.generateId();
        session.seatUuid = UUID.randomUUID();
        session.bodyEntityId = Entity.generateId();
        session.bodyUuid = UUID.randomUUID();

        PlayerSkin skin = player.getSkin();
        if (skin != null && skin.textures() != null && !skin.textures().isEmpty()) {
            session.bodyProfile = new ResolvableProfile(new GameProfile(
                    player.getUuid(),
                    player.getUsername(),
                    List.of(new GameProfile.Property("textures", skin.textures(), skin.signature()))
            ));
        } else {
            session.bodyProfile = new ResolvableProfile(new ResolvableProfile.Partial(
                    player.getUsername(),
                    player.getUuid(),
                    List.of()
            ));
        }

        Attribute scaleAttr = Attribute.fromKey("minecraft:scale");
        if (scaleAttr != null) {
            session.bodyScale = player.getAttributeValue(scaleAttr);
        }

        sessions.put(player.getUuid(), session);
        entityIdToOwner.put(session.realEntityId, player.getUuid());

        syncLayViewers(player, inst, session);
        sendPoseHint(player, PoseMessages.actionbarSitLay(GahvilaLang.get(player.getUuid())));
    }

    private void sendPoseHint(Player player, String miniMessage) {
        Component comp = toMM(miniMessage);
        if (actionBarManager != null) {
            actionBarManager.show(player, "pose:hint", ActionBarPriority.NORMAL, comp, 3000L);
        } else {
            player.sendActionBar(comp);
        }
    }

    private void tick() {
        if (sessions.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, PoseSession> entry : new ArrayList<>(sessions.entrySet())) {
            UUID uuid = entry.getKey();
            PoseSession session = entry.getValue();
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (player == null || !player.isOnline() || player.isDead()) {
                sessions.remove(uuid);
                entityIdToOwner.remove(session.realEntityId, uuid);
                continue;
            }
            Instance inst = player.getInstance();
            if (inst == null || !inst.getUuid().equals(session.instanceUid)) {
                stopPose(player, false);
                continue;
            }
            Pos pos = player.getPosition();
            if (player.isFlying() || player.getVehicle() != null) {
                stopPose(player, false);
                continue;
            }
            if (session.mode == PlayerPoseMode.CRAWL && isInWater(inst, pos)) {
                stopPose(player, false);
                continue;
            }

            session.ageTicks++;

            switch (session.mode) {
                case SIT -> {
                    if (distSq(pos.x(), pos.y(), pos.z(), session.originX, session.originY, session.originZ) > 2.25 * 2.25
                            || (session.hasSeatBlock && !isStillValidSeatBlock(inst, session.seatBlockX, session.seatBlockY, session.seatBlockZ))) {
                        stopPose(player, false);
                        continue;
                    }
                    syncSitViewers(player, inst, session);
                    float yaw = pos.yaw();
                    if (Math.abs(wrapDeg(yaw - session.yaw)) >= 2.0f) {
                        session.yaw = yaw;
                        SendablePacket rot = new EntityRotationPacket(session.seatEntityId, yaw, 0.0f, true);
                        for (UUID vid : session.viewers) {
                            sendSingleByUuid(vid, rot);
                        }
                    }
                }
                case CRAWL -> {
                    updateCrawlCeiling(player, inst, pos, session);
                    if (player.getPose() != EntityPose.SWIMMING) {
                        player.setPose(EntityPose.SWIMMING);
                    }
                    syncPoseToViewers(player, inst, session, SWIMMING_POSE_ENTRY);
                }
                case LAY -> {
                    if (distSq(pos.x(), pos.y(), pos.z(), session.originX, session.originY, session.originZ) > 2.25 * 2.25) {
                        stopPose(player, false);
                        continue;
                    }
                    syncLayViewers(player, inst, session);
                }
            }
        }
    }

    private void syncSitViewers(Player owner, Instance inst, PoseSession session) {
        Set<UUID> inRange = collectViewers(owner, inst, session.originX, session.originY, session.originZ);

        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
                sendBundleByUuid(vid, List.of(
                        new SetPassengersPacket(session.seatEntityId, List.of()),
                        new DestroyEntitiesPacket(session.seatEntityId)
                ));
            }
        }

        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                sendBundleByUuid(vid, List.of(
                        new SpawnEntityPacket(
                                session.seatEntityId,
                                session.seatUuid,
                                EntityType.TEXT_DISPLAY,
                                new Pos(session.originX, session.originY, session.originZ, session.yaw, 0.0f),
                                session.yaw,
                                0,
                                Vec.ZERO
                        ),
                        createEmptySeatMetaPacket(session.seatEntityId),
                        new SetPassengersPacket(session.seatEntityId, List.of(session.realEntityId))
                ));
            }
        }
    }

    private void syncLayViewers(Player owner, Instance inst, PoseSession session) {
        Set<UUID> inRange = collectViewers(owner, inst, session.originX, session.originY, session.originZ);
        Map<EquipmentSlot, ItemStack> copiedEquip = copyPlayerEquipment(owner);
        Map<EquipmentSlot, ItemStack> emptyEquip = createEmptyEquipment();

        Metadata.Entry<?> hideFlagEntry = createInvisibleByteEntry(true);
        Metadata.Entry<?> restoreFlagEntry = createInvisibleByteEntry(owner.isInvisible());

        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
                List<SendablePacket> cleanup = new ArrayList<>();
                cleanup.add(new SetPassengersPacket(session.seatEntityId, List.of()));
                cleanup.add(new DestroyEntitiesPacket(List.of(session.seatEntityId, session.bodyEntityId)));
                cleanup.add(new EntityMetaDataPacket(session.realEntityId, Map.of(0, restoreFlagEntry)));
                if (!vid.equals(session.ownerId)) {
                    cleanup.add(new EntityEquipmentPacket(session.realEntityId, copiedEquip));
                }
                sendBundleByUuid(vid, cleanup);
            }
        }

        Map<Integer, Metadata.Entry<?>> bodyMetaEntries = new HashMap<>(8);
        bodyMetaEntries.put(MetadataDef.IS_SILENT.index(), Metadata.Boolean(true));
        bodyMetaEntries.put(MetadataDef.HAS_NO_GRAVITY.index(), Metadata.Boolean(true));
        bodyMetaEntries.put(MetadataDef.POSE.index(), Metadata.Pose(EntityPose.SLEEPING));
        bodyMetaEntries.put(MetadataDef.Mannequin.DISPLAYED_MODEL_PARTS_FLAGS.index(), Metadata.Byte((byte) 0x7F));
        bodyMetaEntries.put(MetadataDef.Mannequin.PROFILE.index(), Metadata.ResolvableProfile(
                session.bodyProfile != null ? session.bodyProfile : ResolvableProfile.EMPTY
        ));
        bodyMetaEntries.put(MetadataDef.Mannequin.IMMOVABLE.index(), Metadata.Boolean(true));
        bodyMetaEntries.put(MetadataDef.Mannequin.DESCRIPTION.index(), Metadata.OptComponent(null));
        float bodyYaw = wrapDeg(270.0f - session.yaw);
        double yawRad = Math.toRadians(session.yaw);
        double bodyOffset = 1.50 * session.bodyScale;
        double bodyX = session.originX - Math.sin(yawRad) * bodyOffset;
        double bodyY = session.originY + 0.125;
        double bodyZ = session.originZ + Math.cos(yawRad) * bodyOffset;
        Pos bodyPos = new Pos(bodyX, bodyY, bodyZ, bodyYaw, 0.0f);

        Attribute scaleAttr = Attribute.fromKey("minecraft:scale");

        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                List<SendablePacket> spawn = new ArrayList<>(10);
                spawn.add(new SpawnEntityPacket(
                        session.bodyEntityId,
                        session.bodyUuid,
                        EntityType.MANNEQUIN,
                        bodyPos,
                        bodyYaw,
                        0,
                        Vec.ZERO
                ));
                if (scaleAttr != null && Math.abs(session.bodyScale - 1.0) > 1e-4) {
                    spawn.add(new EntityAttributesPacket(
                            session.bodyEntityId,
                            List.of(new EntityAttributesPacket.Property(scaleAttr, session.bodyScale, List.of()))
                    ));
                }
                spawn.add(new EntityMetaDataPacket(session.bodyEntityId, bodyMetaEntries));
                spawn.add(new EntityHeadLookPacket(session.bodyEntityId, bodyYaw));
                spawn.add(new EntityEquipmentPacket(session.bodyEntityId, copiedEquip));
                spawn.add(new SpawnEntityPacket(
                        session.seatEntityId,
                        session.seatUuid,
                        EntityType.TEXT_DISPLAY,
                        new Pos(session.originX, session.originY, session.originZ, session.yaw, 0.0f),
                        session.yaw,
                        0,
                        Vec.ZERO
                ));
                spawn.add(createEmptySeatMetaPacket(session.seatEntityId));
                spawn.add(new SetPassengersPacket(session.seatEntityId, List.of(session.realEntityId)));
                spawn.add(new EntityMetaDataPacket(session.realEntityId, Map.of(0, hideFlagEntry)));
                if (!vid.equals(session.ownerId)) {
                    spawn.add(new EntityEquipmentPacket(session.realEntityId, emptyEquip));
                }
                sendBundleByUuid(vid, spawn);
            }
        }
    }

    private void syncPoseToViewers(Player owner, Instance inst, PoseSession session, Metadata.Entry<?> poseEntry) {
        Pos pos = owner.getPosition();
        Set<UUID> inRange = collectViewers(owner, inst, pos.x(), pos.y(), pos.z());
        EntityMetaDataPacket metaPkt = new EntityMetaDataPacket(session.realEntityId, Map.of(MetadataDef.POSE.index(), poseEntry));

        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
            }
        }
        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                sendSingleByUuid(vid, metaPkt);
            }
        }
    }

    private void updateCrawlCeiling(Player player, Instance inst, Pos pos, PoseSession session) {
        int headBy = pos.blockY() + 1;
        int minY = inst.getCachedDimensionType().minY();
        int maxY = minY + inst.getCachedDimensionType().height();
        Set<Long> desired = new HashSet<>(4);
        if (headBy >= minY && headBy < maxY) {
            int minBx = (int) Math.floor(pos.x() - CRAWL_HALF_WIDTH);
            int maxBx = (int) Math.floor(pos.x() + CRAWL_HALF_WIDTH);
            int minBz = (int) Math.floor(pos.z() - CRAWL_HALF_WIDTH);
            int maxBz = (int) Math.floor(pos.z() + CRAWL_HALF_WIDTH);
            for (int bx = minBx; bx <= maxBx; bx++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    if (!inst.isChunkLoaded(bx >> 4, bz >> 4)) {
                        continue;
                    }
                    Block block = inst.getBlock(bx, headBy, bz);
                    if (!block.liquid() && block.collisionShape().relativeEnd().y() <= 0.0) {
                        desired.add(packCell(bx, headBy, bz));
                    }
                }
            }
        }

        List<SendablePacket> updates = new ArrayList<>();
        for (long oldCell : new ArrayList<>(session.crawlBarrierCells)) {
            if (!desired.contains(oldCell)) {
                session.crawlBarrierCells.remove(oldCell);
                int bx = unpackX(oldCell);
                int by = unpackY(oldCell);
                int bz = unpackZ(oldCell);
                Block realBlock = inst.isChunkLoaded(bx >> 4, bz >> 4) ? inst.getBlock(bx, by, bz) : Block.AIR;
                updates.add(new BlockChangePacket(new BlockVec(bx, by, bz), realBlock));
            }
        }

        for (long newCell : desired) {
            if (session.crawlBarrierCells.add(newCell)) {
                updates.add(new BlockChangePacket(
                        new BlockVec(unpackX(newCell), unpackY(newCell), unpackZ(newCell)),
                        Block.BARRIER
                ));
            }
        }

        if (!updates.isEmpty()) {
            sendBundle(player, updates);
        }
    }

    private void cleanupSit(Player owner, PoseSession session, boolean restorePosition) {
        List<SendablePacket> destroy = List.of(
                new SetPassengersPacket(session.seatEntityId, List.of()),
                new DestroyEntitiesPacket(session.seatEntityId)
        );
        for (UUID vid : session.viewers) {
            sendBundleByUuid(vid, destroy);
        }
        session.viewers.clear();
        if (owner.isOnline() && owner.getInstance() != null
                && owner.getInstance().getUuid().equals(session.instanceUid)) {
            if (restorePosition) {
                Pos cur = owner.getPosition();
                double restoreY = session.originY + (session.hasSeatBlock ? 0.15 : 0.10);
                owner.teleport(new Pos(session.originX, restoreY, session.originZ, cur.yaw(), cur.pitch()));
            }
            owner.synchronizeNextTick();
        }
    }

    private void cleanupCrawl(Player owner, PoseSession session) {
        Instance inst = owner.getInstance();
        if (inst != null && !session.crawlBarrierCells.isEmpty()) {
            List<SendablePacket> restore = new ArrayList<>(session.crawlBarrierCells.size());
            for (long cell : session.crawlBarrierCells) {
                int bx = unpackX(cell);
                int by = unpackY(cell);
                int bz = unpackZ(cell);
                Block realBlock = inst.isChunkLoaded(bx >> 4, bz >> 4) ? inst.getBlock(bx, by, bz) : Block.AIR;
                restore.add(new BlockChangePacket(new BlockVec(bx, by, bz), realBlock));
            }
            sendBundle(owner, restore);
        }
        session.crawlBarrierCells.clear();

        if (owner.isOnline()) {
            owner.setPose(EntityPose.STANDING);
            EntityMetaDataPacket standing = new EntityMetaDataPacket(
                    session.realEntityId,
                    Map.of(MetadataDef.POSE.index(), STANDING_POSE_ENTRY)
            );
            for (UUID vid : session.viewers) {
                sendSingleByUuid(vid, standing);
            }
            sendSingle(owner, standing);
        }
        session.viewers.clear();
    }

    private void cleanupLay(Player owner, PoseSession session, boolean restorePosition) {
        Instance inst = owner.getInstance();
        Map<EquipmentSlot, ItemStack> realEquip = copyPlayerEquipment(owner);
        EntityMetaDataPacket restoreMeta = new EntityMetaDataPacket(
                session.realEntityId,
                Map.of(0, createInvisibleByteEntry(owner.isInvisible()))
        );

        for (UUID vid : session.viewers) {
            List<SendablePacket> cleanup = new ArrayList<>(4);
            cleanup.add(new SetPassengersPacket(session.seatEntityId, List.of()));
            cleanup.add(new DestroyEntitiesPacket(List.of(session.seatEntityId, session.bodyEntityId)));
            cleanup.add(restoreMeta);
            if (!vid.equals(session.ownerId)) {
                cleanup.add(new EntityEquipmentPacket(session.realEntityId, realEquip));
            }
            sendBundleByUuid(vid, cleanup);
        }
        session.viewers.clear();

        if (owner.isOnline() && inst != null && inst.getUuid().equals(session.instanceUid)) {
            if (restorePosition) {
                Pos cur = owner.getPosition();
                owner.teleport(new Pos(session.originX, session.originY + 0.10, session.originZ, cur.yaw(), cur.pitch()));
            }
            owner.synchronizeNextTick();
        }
    }

    private static Set<UUID> collectViewers(Player owner, Instance inst, double x, double y, double z) {
        Set<UUID> set = new HashSet<>();
        set.add(owner.getUuid());
        // Only include players whose clients are currently tracking owner's entity (prevents sending
        // SetPassengers before SpawnEntityPacket(owner) arrives on teleport / chunk load)
        for (Player p : owner.getViewers()) {
            if (!p.isOnline() || !inst.equals(p.getInstance())) {
                continue;
            }
            Pos l = p.getPosition();
            if (distSq(l.x(), l.y(), l.z(), x, y, z) <= VIEW_RANGE_SQ) {
                set.add(p.getUuid());
            }
        }
        return set;
    }

    private static boolean canStartPose(Player player, Instance inst) {
        if (player.isDead() || player.isFlying() || player.getVehicle() != null) {
            return false;
        }
        Pos pos = player.getPosition();
        if (isInWater(inst, pos)) {
            return false;
        }
        if (player.isOnGround()) {
            return true;
        }
        int bx = pos.blockX();
        int bz = pos.blockZ();
        int footBy = (int) Math.floor(pos.y() - 0.15);
        for (int dy = 0; dy >= -1; dy--) {
            int by = footBy + dy;
            if (!inst.isChunkLoaded(bx >> 4, bz >> 4)) {
                continue;
            }
            Block b = inst.getBlock(bx, by, bz);
            double relTop = b.collisionShape().relativeEnd().y();
            if (!b.liquid() && relTop > 0.0) {
                double maxTop = by + relTop;
                if (maxTop >= pos.y() - 0.15 && maxTop <= pos.y() + 0.05) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isInWater(Instance inst, Pos pos) {
        int bx = pos.blockX();
        int bz = pos.blockZ();
        if (!inst.isChunkLoaded(bx >> 4, bz >> 4)) {
            return false;
        }
        return inst.getBlock(bx, pos.blockY(), bz).liquid()
                || inst.getBlock(bx, (int) Math.floor(pos.y() + 0.4), bz).liquid();
    }

    private static SendablePacket createEmptySeatMetaPacket(int entityId) {
        MetadataHolder holder = new MetadataHolder(entries -> {});
        holder.setNotifyAboutChanges(false);
        holder.set(MetadataDef.Display.POSITION_ROTATION_INTERPOLATION_DURATION, 1);
        holder.set(MetadataDef.Display.VIEW_RANGE, 0.0f);
        holder.set(MetadataDef.Display.WIDTH, 0.0f);
        holder.set(MetadataDef.Display.HEIGHT, 0.0f);
        holder.set(MetadataDef.TextDisplay.TEXT, Component.empty());
        holder.set(MetadataDef.TextDisplay.BACKGROUND_COLOR, 0);
        holder.set(MetadataDef.TextDisplay.USE_DEFAULT_BACKGROUND_COLOR, false);
        return new EntityMetaDataPacket(entityId, holder.getEntries());
    }

    private static Metadata.Entry<?> createPoseEntry(EntityPose pose) {
        return Metadata.Pose(pose);
    }

    private static Metadata.Entry<?> createInvisibleByteEntry(boolean invisible) {
        return Metadata.Byte(invisible ? (byte) 0x20 : (byte) 0x00);
    }

    private static Map<EquipmentSlot, ItemStack> copyPlayerEquipment(Player player) {
        Map<EquipmentSlot, ItemStack> map = new EnumMap<>(EquipmentSlot.class);
        EquipmentSlot[] slots = {
                EquipmentSlot.HELMET,
                EquipmentSlot.CHESTPLATE,
                EquipmentSlot.LEGGINGS,
                EquipmentSlot.BOOTS,
                EquipmentSlot.MAIN_HAND,
                EquipmentSlot.OFF_HAND
        };
        for (EquipmentSlot slot : slots) {
            ItemStack stack = player.getEquipment(slot);
            map.put(slot, stack != null ? stack : ItemStack.AIR);
        }
        return map;
    }

    private static Map<EquipmentSlot, ItemStack> createEmptyEquipment() {
        Map<EquipmentSlot, ItemStack> map = new EnumMap<>(EquipmentSlot.class);
        map.put(EquipmentSlot.HELMET, ItemStack.AIR);
        map.put(EquipmentSlot.CHESTPLATE, ItemStack.AIR);
        map.put(EquipmentSlot.LEGGINGS, ItemStack.AIR);
        map.put(EquipmentSlot.BOOTS, ItemStack.AIR);
        map.put(EquipmentSlot.MAIN_HAND, ItemStack.AIR);
        map.put(EquipmentSlot.OFF_HAND, ItemStack.AIR);
        return map;
    }

    private static void sendBundleByUuid(UUID viewerId, List<SendablePacket> packets) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(viewerId);
        if (player != null && player.isOnline()) {
            sendBundle(player, packets);
        }
    }

    private static void sendBundle(Player player, List<SendablePacket> packets) {
        if (packets.isEmpty()) {
            return;
        }
        BYPASS_OUT_EVENT.set(Boolean.TRUE);
        try {
            if (packets.size() == 1) {
                player.sendPacket(packets.get(0));
                return;
            }
            List<SendablePacket> bundled = new ArrayList<>(packets.size() + 2);
            bundled.add(BUNDLE_DELIMITER);
            bundled.addAll(packets);
            bundled.add(BUNDLE_DELIMITER);
            player.sendPackets(bundled);
        } finally {
            BYPASS_OUT_EVENT.set(Boolean.FALSE);
        }
    }

    private static void sendSingleByUuid(UUID viewerId, SendablePacket packet) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(viewerId);
        if (player != null && player.isOnline()) {
            sendSingle(player, packet);
        }
    }

    private static void sendSingle(Player player, SendablePacket packet) {
        BYPASS_OUT_EVENT.set(Boolean.TRUE);
        try {
            player.sendPacket(packet);
        } finally {
            BYPASS_OUT_EVENT.set(Boolean.FALSE);
        }
    }

    private static long packCell(int bx, int by, int bz) {
        return (((long) bx & 0x3FFFFFFL) << 38) | (((long) bz & 0x3FFFFFFL) << 12) | ((long) by & 0xFFFL);
    }

    private static int unpackX(long key) {
        return (int) (key >> 38);
    }

    private static int unpackY(long key) {
        int raw = (int) (key & 0xFFFL);
        return (raw << 20) >> 20;
    }

    private static int unpackZ(long key) {
        return (int) ((key << 26) >> 38);
    }

    private static double distSq(double x0, double y0, double z0, double x1, double y1, double z1) {
        double dx = x0 - x1;
        double dy = y0 - y1;
        double dz = z0 - z1;
        return dx * dx + dy * dy + dz * dz;
    }

    private static float wrapDeg(float deg) {
        float d = deg % 360.0f;
        if (d > 180.0f) d -= 360.0f;
        if (d < -180.0f) d += 360.0f;
        return d;
    }
}
