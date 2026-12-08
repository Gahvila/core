package net.gahvila.gahvilacore.pose;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.component.builtin.item.ItemProfile;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.Equipment;
import com.github.retrooper.packetevents.protocol.player.EquipmentSlot;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientSteerVehicle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.actionbar.PaperActionBarManager;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * 100% packet-based Paper {@code /sit}, {@code /crawl}, and {@code /lay} pose manager.
 */
public final class PaperPoseManager {

    private static final double VIEW_RANGE = 64.0;
    private static final double VIEW_RANGE_SQ = VIEW_RANGE * VIEW_RANGE;
    private static final double CRAWL_HALF_WIDTH = 0.30;

    private static final int IDX_POS_ROT_INTERP_DURATION = 10;
    private static final int IDX_VIEW_RANGE = 17;
    private static final int IDX_WIDTH = 20;
    private static final int IDX_HEIGHT = 21;
    private static final int IDX_TEXT = 23;
    private static final int IDX_BACKGROUND_COLOR = 25;
    private static final int IDX_TEXT_DISPLAY_FLAGS = 27;

    private static final AtomicInteger FALLBACK_ENTITY_ID = new AtomicInteger(1_950_000_000);

    private final GahvilaCore plugin;
    private final Map<UUID, PoseSession> sessions = new ConcurrentHashMap<>();
    private final Map<Integer, UUID> entityIdToOwner = new ConcurrentHashMap<>();

    private @Nullable BukkitTask tickTask;
    private @Nullable PacketListenerCommon packetListener;
    private volatile @Nullable PaperActionBarManager actionBarManager;

    private static final class PoseSession {
        final UUID ownerId;
        final int realEntityId;
        final PlayerPoseMode mode;
        UUID worldUid;
        double originX;
        double originY;
        double originZ;
        float yaw;
        int ageTicks = 0;

        // SIT + LAY shared virtual seat
        int seatEntityId = -1;
        @Nullable UUID seatUuid;
        final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
        boolean hasSeatBlock = false;
        int seatBlockX = 0;
        int seatBlockY = 0;
        int seatBlockZ = 0;

        // CRAWL fake barrier cells (client-only)
        final Set<Long> crawlBarrierCells = new HashSet<>();

        // LAY fake sleeping mannequin clone
        int bodyEntityId = -1;
        @Nullable UUID bodyUuid;
        @Nullable ItemProfile bodyProfile;
        double bodyScale = 1.0;

        PoseSession(UUID ownerId, int realEntityId, PlayerPoseMode mode, UUID worldUid, double x, double y, double z, float yaw) {
            this.ownerId = ownerId;
            this.realEntityId = realEntityId;
            this.mode = mode;
            this.worldUid = worldUid;
            this.originX = x;
            this.originY = y;
            this.originZ = z;
            this.yaw = yaw;
        }
    }

    public PaperPoseManager(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    public void setActionBarManager(@Nullable PaperActionBarManager actionBarManager) {
        this.actionBarManager = actionBarManager;
    }

    public void start() {
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
        if (isPacketEventsAvailable()) {
            PacketListenerAbstract listener = new PacketListenerAbstract(PacketListenerPriority.NORMAL) {
                @Override
                public void onPacketReceive(PacketReceiveEvent event) {
                    handlePacketReceive(event);
                }

                @Override
                public void onPacketSend(PacketSendEvent event) {
                    handlePacketSend(event);
                }
            };
            PacketEvents.getAPI().getEventManager().registerListener(listener);
            this.packetListener = listener;
        }
    }

    public void stop() {
        if (tickTask != null && !tickTask.isCancelled()) {
            tickTask.cancel();
        }
        tickTask = null;
        if (packetListener != null && isPacketEventsAvailable()) {
            try {
                PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            } catch (Throwable ignored) {
            }
        }
        packetListener = null;
        stopAll();
    }

    public void stopAll() {
        for (UUID uuid : new ArrayList<>(sessions.keySet())) {
            Player player = Bukkit.getPlayer(uuid);
            if (player != null && player.isOnline()) {
                stopPose(player, false);
            } else {
                sessions.remove(uuid);
                entityIdToOwner.values().removeIf(uuid::equals);
            }
        }
        sessions.clear();
        entityIdToOwner.clear();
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
        UUID uuid = player.getUniqueId();
        Language lang = GahvilaLang.get(uuid);
        if (!isPacketEventsAvailable()) {
            player.sendMessage(toMM(PoseMessages.unavailable(lang)));
            return;
        }
        PoseSession current = sessions.get(uuid);
        if (current != null && current.mode == mode) {
            stopPose(player, true);
            return;
        }
        if (!canStartPose(player)) {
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
            case SIT -> startSit(player);
            case CRAWL -> startCrawl(player);
            case LAY -> startLay(player);
        }
    }

    public void stopPose(UUID uuid) {
        if (uuid == null) {
            return;
        }
        Player player = Bukkit.getPlayer(uuid);
        if (player != null && player.isOnline()) {
            stopPose(player, false);
        } else {
            PoseSession removed = sessions.remove(uuid);
            if (removed != null) {
                entityIdToOwner.remove(removed.realEntityId, uuid);
            }
        }
    }

    public void stopPose(Player player, boolean restorePosition) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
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

    public void onPlayerTeleported(Player player, Location from, Location to) {
        PoseSession session = sessions.get(player.getUniqueId());
        if (session == null) {
            return;
        }
        if (to == null || from.getWorld() != to.getWorld()) {
            stopPose(player, false);
            return;
        }
        double limit = session.mode == PlayerPoseMode.CRAWL ? 6.0 : 2.25;
        if (from.distanceSquared(to) > limit * limit) {
            stopPose(player, false);
        }
    }

    public void onPlayerToggleSneak(Player player, boolean sneaking) {
        if (!sneaking) {
            return;
        }
        PoseSession session = sessions.get(player.getUniqueId());
        if (session != null && session.ageTicks >= 3) {
            stopPose(player, true);
        }
    }

    private void startSit(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        startSitAt(player, world, loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), false, 0, 0, 0);
    }

    private void startSitAt(
            Player player,
            World world,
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
                player.getUniqueId(),
                player.getEntityId(),
                PlayerPoseMode.SIT,
                world.getUID(),
                x,
                y,
                z,
                yaw
        );
        session.seatEntityId = allocateEntityId();
        session.seatUuid = UUID.randomUUID();
        session.hasSeatBlock = hasSeatBlock;
        session.seatBlockX = blockX;
        session.seatBlockY = blockY;
        session.seatBlockZ = blockZ;
        sessions.put(player.getUniqueId(), session);
        entityIdToOwner.put(session.realEntityId, player.getUniqueId());

        syncSitViewers(player, session);
        sendPoseHint(player, PoseMessages.actionbarSitLay(GahvilaLang.get(player.getUniqueId())));
    }

    /**
     * Attempts to sit a player onto a clicked stair, bottom slab, or carpet block.
     */
    public boolean trySitOnBlock(Player player, Block block) {
        if (player == null || block == null || !player.isOnline()) {
            return false;
        }
        if (hasPose(player.getUniqueId())
                || player.isSneaking()
                || player.isFlying()
                || player.isGliding()
                || player.isDead()
                || player.getVehicle() != null
                || player.getGameMode() == GameMode.SPECTATOR
                || player.isInWater()) {
            return false;
        }

        World world = block.getWorld();
        Location playerLoc = player.getLocation();
        if (!world.getUID().equals(playerLoc.getWorld().getUID())) {
            return false;
        }

        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        if (distSq(playerLoc.getX(), playerLoc.getY(), playerLoc.getZ(), bx + 0.5, by + 0.5, bz + 0.5)
                > SeatBlockSpec.CLICK_SIT_MAX_DIST_SQ) {
            return false;
        }

        BlockData data = block.getBlockData();
        if (data instanceof Waterlogged waterlogged && waterlogged.isWaterlogged()) {
            return false;
        }

        double seatX = bx + 0.5;
        double seatY;
        double seatZ = bz + 0.5;
        float seatYaw = playerLoc.getYaw();

        if (data instanceof Stairs stairs) {
            if (stairs.getHalf() != Bisected.Half.BOTTOM) {
                return false;
            }
            seatY = by + SeatBlockSpec.STAIR_SEAT_Y;
            String facing = stairs.getFacing().name().toLowerCase(Locale.ROOT);
            seatYaw = SeatBlockSpec.stairSeatYaw(facing, seatYaw);
            if (stairs.getShape() == Stairs.Shape.STRAIGHT) {
                seatX += SeatBlockSpec.stairSeatOffsetX(facing);
                seatZ += SeatBlockSpec.stairSeatOffsetZ(facing);
            }
        } else if (data instanceof Slab slab) {
            if (slab.getType() != Slab.Type.BOTTOM) {
                return false;
            }
            seatY = by + SeatBlockSpec.SLAB_SEAT_Y;
        } else if (SeatBlockSpec.isCarpetKey(block.getType().getKey().getKey())) {
            seatY = by + SeatBlockSpec.CARPET_SEAT_Y;
        } else {
            return false;
        }

        Block above = world.getBlockAt(bx, by + 1, bz);
        if (above.isLiquid() || !above.getCollisionShape().getBoundingBoxes().isEmpty()) {
            return false;
        }

        UUID worldUid = world.getUID();
        for (PoseSession other : sessions.values()) {
            if (other.mode == PlayerPoseMode.SIT && other.hasSeatBlock
                    && other.worldUid.equals(worldUid)
                    && other.seatBlockX == bx && other.seatBlockY == by && other.seatBlockZ == bz) {
                return false;
            }
        }

        Location target = new Location(world, seatX, seatY, seatZ, seatYaw, playerLoc.getPitch());
        if (!player.teleport(target)) {
            return false;
        }

        startSitAt(player, world, seatX, seatY, seatZ, seatYaw, true, bx, by, bz);
        return true;
    }

    private static boolean isStillValidSeatBlock(World world, int bx, int by, int bz) {
        Block block = world.getBlockAt(bx, by, bz);
        BlockData data = block.getBlockData();
        if (data instanceof Waterlogged waterlogged && waterlogged.isWaterlogged()) {
            return false;
        }
        if (data instanceof Stairs stairs) {
            return stairs.getHalf() == Bisected.Half.BOTTOM;
        }
        if (data instanceof Slab slab) {
            return slab.getType() == Slab.Type.BOTTOM;
        }
        return SeatBlockSpec.isCarpetKey(block.getType().getKey().getKey());
    }

    private void startCrawl(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        PoseSession session = new PoseSession(
                player.getUniqueId(),
                player.getEntityId(),
                PlayerPoseMode.CRAWL,
                world.getUID(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw()
        );
        sessions.put(player.getUniqueId(), session);
        entityIdToOwner.put(session.realEntityId, player.getUniqueId());

        updateCrawlCeiling(player, session);
        syncPoseToViewers(player, session, EntityPose.SWIMMING);
        sendPoseHint(player, PoseMessages.actionbarCrawl(GahvilaLang.get(player.getUniqueId())));
    }

    private void startLay(Player player) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        PoseSession session = new PoseSession(
                player.getUniqueId(),
                player.getEntityId(),
                PlayerPoseMode.LAY,
                world.getUID(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw()
        );
        session.seatEntityId = allocateEntityId();
        session.seatUuid = UUID.randomUUID();
        session.bodyEntityId = allocateEntityId();
        session.bodyUuid = UUID.randomUUID();

        List<ItemProfile.Property> texProps = new ArrayList<>(1);
        for (ProfileProperty prop : player.getPlayerProfile().getProperties()) {
            if ("textures".equals(prop.getName())) {
                texProps.add(new ItemProfile.Property(prop.getName(), prop.getValue(), prop.getSignature()));
            }
        }
        session.bodyProfile = new ItemProfile(player.getName(), player.getUniqueId(), texProps);

        try {
            AttributeInstance scaleAttr = player.getAttribute(Attribute.SCALE);
            if (scaleAttr != null) {
                session.bodyScale = scaleAttr.getValue();
            }
        } catch (Throwable ignored) {
        }

        sessions.put(player.getUniqueId(), session);
        entityIdToOwner.put(session.realEntityId, player.getUniqueId());

        syncLayViewers(player, session);
        sendPoseHint(player, PoseMessages.actionbarSitLay(GahvilaLang.get(player.getUniqueId())));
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
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline() || player.isDead()
                    || !player.getWorld().getUID().equals(session.worldUid)) {
                stopPose(uuid);
                continue;
            }
            if (player.isFlying() || player.isGliding() || player.getVehicle() != null) {
                stopPose(player, false);
                continue;
            }
            if (session.mode == PlayerPoseMode.CRAWL && player.isInWater()) {
                stopPose(player, false);
                continue;
            }

            session.ageTicks++;

            switch (session.mode) {
                case SIT -> {
                    Location loc = player.getLocation();
                    if (distSq(loc.getX(), loc.getY(), loc.getZ(), session.originX, session.originY, session.originZ) > 2.25 * 2.25
                            || (session.hasSeatBlock && !isStillValidSeatBlock(player.getWorld(), session.seatBlockX, session.seatBlockY, session.seatBlockZ))) {
                        stopPose(player, false);
                        continue;
                    }
                    syncSitViewers(player, session);
                    float yaw = loc.getYaw();
                    if (Math.abs(wrapDeg(yaw - session.yaw)) >= 2.0f) {
                        session.yaw = yaw;
                        PacketWrapper<?> rot = new WrapperPlayServerEntityRotation(session.seatEntityId, yaw, 0.0f, true);
                        for (UUID vid : session.viewers) {
                            sendSingle(vid, rot);
                        }
                    }
                }
                case CRAWL -> {
                    updateCrawlCeiling(player, session);
                    syncPoseToViewers(player, session, EntityPose.SWIMMING);
                }
                case LAY -> {
                    Location loc = player.getLocation();
                    if (distSq(loc.getX(), loc.getY(), loc.getZ(), session.originX, session.originY, session.originZ) > 2.25 * 2.25) {
                        stopPose(player, false);
                        continue;
                    }
                    syncLayViewers(player, session);
                }
            }
        }
    }

    private void syncSitViewers(Player owner, PoseSession session) {
        World world = owner.getWorld();
        Set<UUID> inRange = collectViewers(world, owner.getUniqueId(), session.originX, session.originY, session.originZ);

        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
                sendBundle(vid, List.of(
                        new WrapperPlayServerSetPassengers(session.seatEntityId, new int[0]),
                        new WrapperPlayServerDestroyEntities(new int[]{session.seatEntityId})
                ));
            }
        }

        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                sendBundle(vid, List.of(
                        new WrapperPlayServerSpawnEntity(
                                session.seatEntityId,
                                Optional.of(session.seatUuid),
                                EntityTypes.TEXT_DISPLAY,
                                new Vector3d(session.originX, session.originY, session.originZ),
                                0.0f,
                                session.yaw,
                                session.yaw,
                                0,
                                Optional.empty()
                        ),
                        createEmptySeatMetaPacket(session.seatEntityId),
                        new WrapperPlayServerSetPassengers(session.seatEntityId, new int[]{session.realEntityId})
                ));
            }
        }
    }

    private void syncLayViewers(Player owner, PoseSession session) {
        World world = owner.getWorld();
        Set<UUID> inRange = collectViewers(world, owner.getUniqueId(), session.originX, session.originY, session.originZ);

        List<Equipment> copiedEquip = copyPlayerEquipment(owner);
        List<Equipment> emptyEquip = createEmptyEquipment();

        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
                List<PacketWrapper<?>> cleanup = new ArrayList<>(4);
                cleanup.add(new WrapperPlayServerSetPassengers(session.seatEntityId, new int[0]));
                cleanup.add(new WrapperPlayServerDestroyEntities(new int[]{session.seatEntityId, session.bodyEntityId}));
                cleanup.add(new WrapperPlayServerEntityMetadata(session.realEntityId, List.of(
                        new EntityData<>(0, EntityDataTypes.BYTE, owner.isInvisible() ? (byte) 0x20 : (byte) 0x00)
                )));
                if (!vid.equals(session.ownerId) && !copiedEquip.isEmpty()) {
                    cleanup.add(new WrapperPlayServerEntityEquipment(session.realEntityId, copiedEquip));
                }
                sendBundle(vid, cleanup);
            }
        }

        float bodyYaw = wrapDeg(270.0f - session.yaw);
        double yawRad = Math.toRadians(session.yaw);
        double bodyOffset = 1.50 * session.bodyScale;
        double bodyX = session.originX - Math.sin(yawRad) * bodyOffset;
        double bodyY = session.originY + 0.125;
        double bodyZ = session.originZ + Math.cos(yawRad) * bodyOffset;
        Vector3d bodyPos = new Vector3d(bodyX, bodyY, bodyZ);

        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                List<PacketWrapper<?>> spawn = new ArrayList<>(10);
                spawn.add(new WrapperPlayServerSpawnEntity(
                        session.bodyEntityId,
                        Optional.of(session.bodyUuid),
                        EntityTypes.MANNEQUIN,
                        bodyPos,
                        0.0f,
                        bodyYaw,
                        bodyYaw,
                        0,
                        Optional.empty()
                ));
                if (Math.abs(session.bodyScale - 1.0) > 1e-4) {
                    spawn.add(new WrapperPlayServerUpdateAttributes(
                            session.bodyEntityId,
                            List.of(new WrapperPlayServerUpdateAttributes.Property(Attributes.SCALE, session.bodyScale, List.of()))
                    ));
                }
                List<EntityData<?>> bodyData = new ArrayList<>(7);
                bodyData.add(new EntityData<>(4, EntityDataTypes.BOOLEAN, true));
                bodyData.add(new EntityData<>(5, EntityDataTypes.BOOLEAN, true));
                bodyData.add(new EntityData<>(6, EntityDataTypes.ENTITY_POSE, EntityPose.SLEEPING));
                bodyData.add(new EntityData<>(16, EntityDataTypes.BYTE, (byte) 0x7F));
                if (session.bodyProfile != null) {
                    bodyData.add(new EntityData<>(17, EntityDataTypes.RESOLVABLE_PROFILE, session.bodyProfile));
                }
                bodyData.add(new EntityData<>(18, EntityDataTypes.BOOLEAN, true));
                bodyData.add(new EntityData<>(19, EntityDataTypes.OPTIONAL_ADV_COMPONENT, Optional.empty()));
                spawn.add(new WrapperPlayServerEntityMetadata(session.bodyEntityId, bodyData));
                spawn.add(new WrapperPlayServerEntityHeadLook(session.bodyEntityId, bodyYaw));
                if (!copiedEquip.isEmpty()) {
                    spawn.add(new WrapperPlayServerEntityEquipment(session.bodyEntityId, copiedEquip));
                }
                spawn.add(new WrapperPlayServerSpawnEntity(
                        session.seatEntityId,
                        Optional.of(session.seatUuid),
                        EntityTypes.TEXT_DISPLAY,
                        new Vector3d(session.originX, session.originY, session.originZ),
                        0.0f,
                        session.yaw,
                        session.yaw,
                        0,
                        Optional.empty()
                ));
                spawn.add(createEmptySeatMetaPacket(session.seatEntityId));
                spawn.add(new WrapperPlayServerSetPassengers(session.seatEntityId, new int[]{session.realEntityId}));
                spawn.add(new WrapperPlayServerEntityMetadata(session.realEntityId, List.of(
                        new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x20)
                )));
                if (!vid.equals(session.ownerId)) {
                    spawn.add(new WrapperPlayServerEntityEquipment(session.realEntityId, emptyEquip));
                }
                sendBundle(vid, spawn);
            }
        }
    }

    private void syncPoseToViewers(Player owner, PoseSession session, EntityPose pose) {
        World world = owner.getWorld();
        Location loc = owner.getLocation();
        Set<UUID> inRange = collectViewers(world, owner.getUniqueId(), loc.getX(), loc.getY(), loc.getZ());

        PacketWrapper<?> metaPkt = new WrapperPlayServerEntityMetadata(
                session.realEntityId,
                List.of(new EntityData<>(6, EntityDataTypes.ENTITY_POSE, pose))
        );
        for (UUID vid : new ArrayList<>(session.viewers)) {
            if (!inRange.contains(vid)) {
                session.viewers.remove(vid);
            }
        }
        for (UUID vid : inRange) {
            if (session.viewers.add(vid)) {
                sendSingle(vid, metaPkt);
            }
        }
    }

    private void updateCrawlCeiling(Player player, PoseSession session) {
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return;
        }
        int headBy = (int) Math.floor(loc.getY()) + 1;
        Set<Long> desired = new HashSet<>(4);
        if (headBy >= world.getMinHeight() && headBy < world.getMaxHeight()) {
            int minBx = (int) Math.floor(loc.getX() - CRAWL_HALF_WIDTH);
            int maxBx = (int) Math.floor(loc.getX() + CRAWL_HALF_WIDTH);
            int minBz = (int) Math.floor(loc.getZ() - CRAWL_HALF_WIDTH);
            int maxBz = (int) Math.floor(loc.getZ() + CRAWL_HALF_WIDTH);
            for (int bx = minBx; bx <= maxBx; bx++) {
                for (int bz = minBz; bz <= maxBz; bz++) {
                    Block block = world.getBlockAt(bx, headBy, bz);
                    if (!block.isLiquid() && block.getCollisionShape().getBoundingBoxes().isEmpty()) {
                        desired.add(packCell(bx, headBy, bz));
                    }
                }
            }
        }

        List<PacketWrapper<?>> updates = new ArrayList<>();
        for (long oldCell : new ArrayList<>(session.crawlBarrierCells)) {
            if (!desired.contains(oldCell)) {
                session.crawlBarrierCells.remove(oldCell);
                int bx = unpackX(oldCell);
                int by = unpackY(oldCell);
                int bz = unpackZ(oldCell);
                WrappedBlockState realState = SpigotConversionUtil.fromBukkitBlockData(world.getBlockAt(bx, by, bz).getBlockData());
                updates.add(new WrapperPlayServerBlockChange(new Vector3i(bx, by, bz), realState));
            }
        }

        WrappedBlockState barrierState = null;
        for (long newCell : desired) {
            if (session.crawlBarrierCells.add(newCell)) {
                if (barrierState == null) {
                    barrierState = SpigotConversionUtil.fromBukkitBlockData(Material.BARRIER.createBlockData());
                }
                updates.add(new WrapperPlayServerBlockChange(
                        new Vector3i(unpackX(newCell), unpackY(newCell), unpackZ(newCell)),
                        barrierState
                ));
            }
        }

        if (!updates.isEmpty()) {
            sendBundle(player.getUniqueId(), updates);
        }
    }

    private void cleanupSit(Player owner, PoseSession session, boolean restorePosition) {
        List<PacketWrapper<?>> destroy = List.of(
                new WrapperPlayServerSetPassengers(session.seatEntityId, new int[0]),
                new WrapperPlayServerDestroyEntities(new int[]{session.seatEntityId})
        );
        for (UUID vid : session.viewers) {
            sendBundle(vid, destroy);
        }
        session.viewers.clear();
        if (restorePosition && owner.isOnline() && owner.getWorld().getUID().equals(session.worldUid)) {
            Location cur = owner.getLocation();
            double restoreY = session.originY + (session.hasSeatBlock ? 0.15 : 0.10);
            Location target = new Location(owner.getWorld(), session.originX, restoreY, session.originZ, cur.getYaw(), cur.getPitch());
            owner.teleportAsync(target);
        }
    }

    private void cleanupCrawl(Player owner, PoseSession session) {
        World world = owner.getWorld();
        List<PacketWrapper<?>> restoreBlocks = new ArrayList<>(session.crawlBarrierCells.size());
        for (long cell : session.crawlBarrierCells) {
            int bx = unpackX(cell);
            int by = unpackY(cell);
            int bz = unpackZ(cell);
            WrappedBlockState realState = SpigotConversionUtil.fromBukkitBlockData(world.getBlockAt(bx, by, bz).getBlockData());
            restoreBlocks.add(new WrapperPlayServerBlockChange(new Vector3i(bx, by, bz), realState));
        }
        session.crawlBarrierCells.clear();
        if (!restoreBlocks.isEmpty()) {
            sendBundle(owner.getUniqueId(), restoreBlocks);
        }

        PacketWrapper<?> standingMeta = new WrapperPlayServerEntityMetadata(
                session.realEntityId,
                List.of(new EntityData<>(6, EntityDataTypes.ENTITY_POSE, EntityPose.STANDING))
        );
        for (UUID vid : session.viewers) {
            sendSingle(vid, standingMeta);
        }
        sendSingle(owner.getUniqueId(), standingMeta);
        session.viewers.clear();
    }

    private void cleanupLay(Player owner, PoseSession session, boolean restorePosition) {
        List<Equipment> realEquip = copyPlayerEquipment(owner);
        PacketWrapper<?> restoreMeta = new WrapperPlayServerEntityMetadata(
                session.realEntityId,
                List.of(new EntityData<>(0, EntityDataTypes.BYTE, owner.isInvisible() ? (byte) 0x20 : (byte) 0x00))
        );

        for (UUID vid : session.viewers) {
            List<PacketWrapper<?>> cleanup = new ArrayList<>(4);
            cleanup.add(new WrapperPlayServerSetPassengers(session.seatEntityId, new int[0]));
            cleanup.add(new WrapperPlayServerDestroyEntities(new int[]{session.seatEntityId, session.bodyEntityId}));
            cleanup.add(restoreMeta);
            if (!vid.equals(session.ownerId) && !realEquip.isEmpty()) {
                cleanup.add(new WrapperPlayServerEntityEquipment(session.realEntityId, realEquip));
            }
            sendBundle(vid, cleanup);
        }
        session.viewers.clear();

        if (restorePosition && owner.isOnline() && owner.getWorld().getUID().equals(session.worldUid)) {
            Location cur = owner.getLocation();
            double restoreY = session.originY + (session.hasSeatBlock ? 0.15 : 0.10);
            Location target = new Location(owner.getWorld(), session.originX, restoreY, session.originZ, cur.getYaw(), cur.getPitch());
            owner.teleportAsync(target);
        }
    }

    private void handlePacketReceive(PacketReceiveEvent event) {
        Object playerObj = event.getPlayer();
        if (!(playerObj instanceof Player player)) {
            return;
        }
        UUID uuid = player.getUniqueId();
        PoseSession session = sessions.get(uuid);
        if (session == null) {
            return;
        }

        if (event.getPacketType() == PacketType.Play.Client.PLAYER_INPUT) {
            WrapperPlayClientPlayerInput input = new WrapperPlayClientPlayerInput(event);
            if (input.isShift() && session.ageTicks >= 3) {
                Bukkit.getScheduler().runTask(plugin, () -> stopPose(player, true));
            }
        } else if (event.getPacketType() == PacketType.Play.Client.STEER_VEHICLE) {
            WrapperPlayClientSteerVehicle steer = new WrapperPlayClientSteerVehicle(event);
            if (steer.isUnmount() && (session.mode == PlayerPoseMode.SIT || session.mode == PlayerPoseMode.LAY)) {
                Bukkit.getScheduler().runTask(plugin, () -> stopPose(player, true));
            }
        } else if (session.mode == PlayerPoseMode.CRAWL
                && (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING
                || event.getPacketType() == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                PoseSession active = sessions.get(uuid);
                if (active != null && active.mode == PlayerPoseMode.CRAWL && !active.crawlBarrierCells.isEmpty()) {
                    WrappedBlockState barrierState = SpigotConversionUtil.fromBukkitBlockData(Material.BARRIER.createBlockData());
                    List<PacketWrapper<?>> resend = new ArrayList<>(active.crawlBarrierCells.size());
                    for (long cell : active.crawlBarrierCells) {
                        resend.add(new WrapperPlayServerBlockChange(
                                new Vector3i(unpackX(cell), unpackY(cell), unpackZ(cell)),
                                barrierState
                        ));
                    }
                    sendBundle(uuid, resend);
                }
            });
        }
    }

    private void handlePacketSend(PacketSendEvent event) {
        if (event.getPacketType() == PacketType.Play.Server.ENTITY_METADATA) {
            WrapperPlayServerEntityMetadata meta = new WrapperPlayServerEntityMetadata(event);
            UUID ownerId = entityIdToOwner.get(meta.getEntityId());
            if (ownerId == null) {
                return;
            }
            PoseSession session = sessions.get(ownerId);
            if (session == null) {
                return;
            }
            if (session.mode == PlayerPoseMode.CRAWL) {
                List<EntityData<?>> list = new ArrayList<>(meta.getEntityMetadata());
                boolean modified = false;
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).getIndex() == 6) {
                        list.set(i, new EntityData<>(6, EntityDataTypes.ENTITY_POSE, EntityPose.SWIMMING));
                        modified = true;
                    }
                }
                if (modified) {
                    meta.setEntityMetadata(list);
                }
            } else if (session.mode == PlayerPoseMode.LAY) {
                List<EntityData<?>> list = new ArrayList<>(meta.getEntityMetadata());
                boolean modified = false;
                for (int i = 0; i < list.size(); i++) {
                    EntityData<?> ed = list.get(i);
                    if (ed.getIndex() == 0 && ed.getValue() instanceof Byte b) {
                        list.set(i, new EntityData<>(0, EntityDataTypes.BYTE, (byte) (b | 0x20)));
                        modified = true;
                    }
                }
                if (modified) {
                    meta.setEntityMetadata(list);
                }
            }
        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_EQUIPMENT) {
            WrapperPlayServerEntityEquipment equip = new WrapperPlayServerEntityEquipment(event);
            UUID ownerId = entityIdToOwner.get(equip.getEntityId());
            if (ownerId == null) {
                return;
            }
            PoseSession session = sessions.get(ownerId);
            if (session != null && session.mode == PlayerPoseMode.LAY
                    && event.getPlayer() instanceof Player viewer
                    && !viewer.getUniqueId().equals(ownerId)) {
                event.setCancelled(true);
            }
        } else if (event.getPacketType() == PacketType.Play.Server.SPAWN_ENTITY) {
            if (!(event.getPlayer() instanceof Player viewer)) {
                return;
            }
            WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
            UUID ownerId = entityIdToOwner.get(spawn.getEntityId());
            if (ownerId == null || viewer.getUniqueId().equals(ownerId)) {
                return;
            }
            PoseSession session = sessions.get(ownerId);
            if (session == null) {
                return;
            }
            UUID viewerId = viewer.getUniqueId();
            session.viewers.remove(viewerId);
            // Resync 1 tick later so SetPassengers / Lay / Crawl arrives AFTER SPAWN_ENTITY(owner)
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                PoseSession active = sessions.get(ownerId);
                if (active == null) return;
                Player owner = Bukkit.getPlayer(ownerId);
                if (owner == null || !owner.isOnline() || !owner.getWorld().getUID().equals(active.worldUid)) return;
                active.viewers.remove(viewerId);
                switch (active.mode) {
                    case SIT -> syncSitViewers(owner, active);
                    case LAY -> syncLayViewers(owner, active);
                    case CRAWL -> syncPoseToViewers(owner, active, EntityPose.SWIMMING);
                }
            }, 1L);
        } else if (event.getPacketType() == PacketType.Play.Server.DESTROY_ENTITIES) {
            if (!(event.getPlayer() instanceof Player viewer)) {
                return;
            }
            WrapperPlayServerDestroyEntities destroy = new WrapperPlayServerDestroyEntities(event);
            UUID viewerId = viewer.getUniqueId();
            for (int eid : destroy.getEntityIds()) {
                UUID ownerId = entityIdToOwner.get(eid);
                if (ownerId == null || viewerId.equals(ownerId)) continue;
                PoseSession session = sessions.get(ownerId);
                if (session != null) {
                    session.viewers.remove(viewerId);
                }
            }
        }
    }

    private static Set<UUID> collectViewers(World world, UUID ownerId, double x, double y, double z) {
        Set<UUID> set = new HashSet<>();
        set.add(ownerId);
        for (Player p : world.getPlayers()) {
            if (!p.isOnline()) {
                continue;
            }
            Location l = p.getLocation();
            if (distSq(l.getX(), l.getY(), l.getZ(), x, y, z) <= VIEW_RANGE_SQ) {
                set.add(p.getUniqueId());
            }
        }
        return set;
    }

    private static boolean canStartPose(Player player) {
        if (player.isDead() || player.isFlying() || player.isGliding()
                || player.getVehicle() != null || player.isInWater()) {
            return false;
        }
        if (isEntityOnGround(player)) {
            return true;
        }
        Location loc = player.getLocation();
        World world = loc.getWorld();
        if (world == null) {
            return false;
        }
        double footY = loc.getY() - 0.15;
        int bx = (int) Math.floor(loc.getX());
        int bz = (int) Math.floor(loc.getZ());
        for (int dy = 0; dy >= -1; dy--) {
            Block b = world.getBlockAt(bx, (int) Math.floor(footY) + dy, bz);
            if (!b.isLiquid() && !b.getCollisionShape().getBoundingBoxes().isEmpty()) {
                double maxTop = 0.0;
                for (var box : b.getCollisionShape().getBoundingBoxes()) {
                    maxTop = Math.max(maxTop, b.getY() + box.getMaxY());
                }
                if (maxTop >= loc.getY() - 0.15 && maxTop <= loc.getY() + 0.05) {
                    return true;
                }
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private static boolean isEntityOnGround(Player player) {
        return player.isOnGround();
    }

    private static PacketWrapper<?> createEmptySeatMetaPacket(int entityId) {
        return new WrapperPlayServerEntityMetadata(entityId, List.of(
                new EntityData<>(IDX_POS_ROT_INTERP_DURATION, EntityDataTypes.INT, 1),
                new EntityData<>(IDX_VIEW_RANGE, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_WIDTH, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_HEIGHT, EntityDataTypes.FLOAT, 0.0f),
                new EntityData<>(IDX_TEXT, EntityDataTypes.ADV_COMPONENT, Component.empty()),
                new EntityData<>(IDX_BACKGROUND_COLOR, EntityDataTypes.INT, 0),
                new EntityData<>(IDX_TEXT_DISPLAY_FLAGS, EntityDataTypes.BYTE, (byte) 0)
        ));
    }

    private static List<Equipment> copyPlayerEquipment(Player player) {
        EntityEquipment eq = player.getEquipment();
        List<Equipment> list = new ArrayList<>(6);
        addEquip(list, EquipmentSlot.HELMET, eq.getHelmet());
        addEquip(list, EquipmentSlot.CHEST_PLATE, eq.getChestplate());
        addEquip(list, EquipmentSlot.LEGGINGS, eq.getLeggings());
        addEquip(list, EquipmentSlot.BOOTS, eq.getBoots());
        addEquip(list, EquipmentSlot.MAIN_HAND, eq.getItemInMainHand());
        addEquip(list, EquipmentSlot.OFF_HAND, eq.getItemInOffHand());
        return list;
    }

    private static void addEquip(List<Equipment> list, EquipmentSlot slot, @Nullable org.bukkit.inventory.ItemStack bukkit) {
        if (bukkit != null && bukkit.getType() != Material.AIR) {
            list.add(new Equipment(slot, SpigotConversionUtil.fromBukkitItemStack(bukkit)));
        } else {
            list.add(new Equipment(slot, ItemStack.EMPTY));
        }
    }

    private static List<Equipment> createEmptyEquipment() {
        return List.of(
                new Equipment(EquipmentSlot.HELMET, ItemStack.EMPTY),
                new Equipment(EquipmentSlot.CHEST_PLATE, ItemStack.EMPTY),
                new Equipment(EquipmentSlot.LEGGINGS, ItemStack.EMPTY),
                new Equipment(EquipmentSlot.BOOTS, ItemStack.EMPTY),
                new Equipment(EquipmentSlot.MAIN_HAND, ItemStack.EMPTY),
                new Equipment(EquipmentSlot.OFF_HAND, ItemStack.EMPTY)
        );
    }

    @SuppressWarnings("deprecation")
    private static int allocateEntityId() {
        try {
            return Bukkit.getUnsafe().nextEntityId();
        } catch (Throwable ignored) {
            return FALLBACK_ENTITY_ID.incrementAndGet();
        }
    }

    private static void sendBundle(UUID viewerId, List<PacketWrapper<?>> packets) {
        if (!isPacketEventsAvailable() || packets.isEmpty()) {
            return;
        }
        User user = resolveUser(viewerId);
        if (user == null) {
            return;
        }
        try {
            if (packets.size() == 1) {
                user.sendPacketSilently(packets.get(0));
                return;
            }
            user.writePacketSilently(new WrapperPlayServerBundle());
            for (PacketWrapper<?> wrapper : packets) {
                user.writePacketSilently(wrapper);
            }
            user.writePacketSilently(new WrapperPlayServerBundle());
            user.flushPackets();
        } catch (Throwable ignored) {
        }
    }

    private static void sendSingle(UUID viewerId, PacketWrapper<?> packet) {
        if (!isPacketEventsAvailable() || packet == null) {
            return;
        }
        User user = resolveUser(viewerId);
        if (user == null) {
            return;
        }
        try {
            user.sendPacketSilently(packet);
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
