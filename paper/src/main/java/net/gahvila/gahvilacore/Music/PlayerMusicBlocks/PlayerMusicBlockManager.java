package net.gahvila.gahvilacore.Music.PlayerMusicBlocks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.MusicBlocks.MusicBlockManager;
import net.gahvila.gahvilacore.Music.MusicManager;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

/**
 * Manages player-owned MusicBlocks with efficient spatial/owner caching,
 * dynamic proximity-based loading/unloading (10s grace period), block lifecycle listeners,
 * and batched JSON persistence.
 */
public class PlayerMusicBlockManager implements Listener {

    public record BlockKey(String worldName, int x, int y, int z) {
        public static BlockKey of(Location loc) {
            if (loc == null || loc.getWorld() == null) return null;
            return new BlockKey(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        }

        public static BlockKey of(Block block) {
            if (block == null) return null;
            return new BlockKey(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        }
    }

    public record PendingSetSession(Integer targetBlockId, long expiresAtMs) {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final long SET_SESSION_TIMEOUT_MS = 30_000L;

    private final GahvilaCore plugin;
    private final MusicManager musicManager;
    private final MusicBlockManager adminMusicBlockManager;
    private final Path dataFile;

    private PlayerMusicBlockDialogMenu dialogMenu;

    // Fast in-memory caches
    private final Map<UUID, Map<Integer, PlayerMusicBlock>> blocksByOwner = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> nextIdByOwner = new ConcurrentHashMap<>();
    private final Map<BlockKey, PlayerMusicBlock> blocksByLocation = new ConcurrentHashMap<>();
    private final Map<String, Set<PlayerMusicBlock>> blocksByWorld = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, Set<PlayerMusicBlock>>> blocksByWorldChunk = new ConcurrentHashMap<>();
    private final Set<PlayerMusicBlock> loadedBlocks = ConcurrentHashMap.newKeySet();

    private final Map<UUID, PendingSetSession> pendingSetSessions = new ConcurrentHashMap<>();
    private final Object indexLock = new Object();
    private final Object fileSaveLock = new Object();
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);

    private volatile int maxConfiguredRangeInCache = PlayerMusicBlockPermissions.DEFAULT_MAX_RANGE;
    private BukkitTask mainTickTask;
    private BukkitTask periodicSaveTask;
    private long tickCounter = 0L;

    public PlayerMusicBlockManager(GahvilaCore plugin, MusicManager musicManager, MusicBlockManager adminMusicBlockManager) {
        this.plugin = plugin;
        this.musicManager = musicManager;
        this.adminMusicBlockManager = adminMusicBlockManager;
        this.dataFile = plugin.getDataFolder().toPath().resolve("data").resolve("playermusicblocks.json");

        loadFromDisk();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        startTasks();
    }

    public void setDialogMenu(PlayerMusicBlockDialogMenu dialogMenu) {
        this.dialogMenu = dialogMenu;
    }

    private static long chunkKey(int blockX, int blockZ) {
        return (((long) (blockX >> 4)) << 32) | ((blockZ >> 4) & 0xffffffffL);
    }

    private void startTasks() {
        this.mainTickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 5L, 5L);
        this.periodicSaveTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (dirty.compareAndSet(true, false)) {
                scheduleAsyncWrite();
            }
        }, 100L, 100L);
    }

    public void shutdown() {
        if (mainTickTask != null) {
            mainTickTask.cancel();
            mainTickTask = null;
        }
        if (periodicSaveTask != null) {
            periodicSaveTask.cancel();
            periodicSaveTask = null;
        }
        for (PlayerMusicBlock block : List.copyOf(loadedBlocks)) {
            block.unload();
        }
        loadedBlocks.clear();
        saveToDiskSync();
    }

    // =========================================================================
    // Main Tick: Loaded Blocks + Proximity Load Scanner
    // =========================================================================

    private void tickAll() {
        tickCounter++;
        long nowMs = System.currentTimeMillis();
        boolean spawnParticles = (tickCounter % 4 == 0); // every 20 ticks (1s)

        // Expire set-location sessions after 30s automatically
        if (!pendingSetSessions.isEmpty()) {
            pendingSetSessions.entrySet().removeIf(entry -> {
                if (nowMs >= entry.getValue().expiresAtMs()) {
                    Player p = Bukkit.getPlayer(entry.getKey());
                    if (p != null && p.isOnline()) {
                        p.sendMessage(toMM("<yellow>Musiikkipalikan sijainnin valinta aikakatkaistiin (30s).</yellow>"));
                    }
                    return true;
                }
                return false;
            });
        }

        Map<String, List<Player>> playersByWorld = groupOnlinePlayersByWorld();

        // 1. Update currently loaded musicblocks
        if (!loadedBlocks.isEmpty()) {
            for (PlayerMusicBlock block : List.copyOf(loadedBlocks)) {
                Location loc = block.resolveLocation();
                if (loc == null || loc.getWorld() == null) {
                    block.unload();
                    loadedBlocks.remove(block);
                    continue;
                }
                if (isBlockPhysicallyMissing(loc)) {
                    handlePhysicalRemoval(block, true);
                    continue;
                }
                List<Player> worldPlayers = playersByWorld.getOrDefault(loc.getWorld().getName(), List.of());
                block.updateListeners(worldPlayers, nowMs, spawnParticles);
                if (!block.isLoaded()) {
                    loadedBlocks.remove(block);
                }
            }
        }

        // 2. Every 10 ticks (0.5s), check whether unloaded blocks need to load for nearby listeners
        if (tickCounter % 2 == 0 && Boolean.TRUE.equals(musicManager.getLoadState()) && !playersByWorld.isEmpty()) {
            scanAndLoadNearbyBlocks(playersByWorld, nowMs);
        }
    }

    private Map<String, List<Player>> groupOnlinePlayersByWorld() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        if (online.isEmpty()) {
            return Map.of();
        }
        Map<String, List<Player>> byWorld = new HashMap<>();
        for (Player p : online) {
            if (p.isOnline()) {
                byWorld.computeIfAbsent(p.getWorld().getName(), k -> new ArrayList<>()).add(p);
            }
        }
        return byWorld;
    }

    private void scanAndLoadNearbyBlocks(Map<String, List<Player>> playersByWorld, long nowMs) {
        int chunkRadius = Math.max(1, (int) Math.ceil(maxConfiguredRangeInCache / 16.0));
        Set<PlayerMusicBlock> checked = null;
        List<PlayerMusicBlock> invalidPhysicalBlocks = null;

        for (Map.Entry<String, List<Player>> entry : playersByWorld.entrySet()) {
            String worldName = entry.getKey();
            Set<PlayerMusicBlock> worldSet = blocksByWorld.get(worldName);
            if (worldSet == null || worldSet.isEmpty()) {
                continue;
            }
            List<Player> worldPlayers = entry.getValue();

            if (worldSet.size() <= 32) {
                for (PlayerMusicBlock block : worldSet) {
                    if (block.isLoaded() || !block.canLoad()) continue;
                    Location loc = block.resolveLocation();
                    if (loc == null) continue;
                    if (isBlockPhysicallyMissing(loc)) {
                        if (invalidPhysicalBlocks == null) invalidPhysicalBlocks = new ArrayList<>();
                        invalidPhysicalBlocks.add(block);
                        continue;
                    }
                    if (hasEligiblePlayerInRange(block, loc, worldPlayers)) {
                        tryActivateBlock(block, worldPlayers, nowMs);
                    }
                }
            } else {
                Map<Long, Set<PlayerMusicBlock>> chunkMap = blocksByWorldChunk.get(worldName);
                if (chunkMap == null || chunkMap.isEmpty()) continue;

                if (checked == null) checked = new HashSet<>();
                for (Player p : worldPlayers) {
                    Location pLoc = p.getLocation();
                    int pChunkX = pLoc.getBlockX() >> 4;
                    int pChunkZ = pLoc.getBlockZ() >> 4;
                    for (int cx = pChunkX - chunkRadius; cx <= pChunkX + chunkRadius; cx++) {
                        for (int cz = pChunkZ - chunkRadius; cz <= pChunkZ + chunkRadius; cz++) {
                            long cKey = (((long) cx) << 32) | (cz & 0xffffffffL);
                            Set<PlayerMusicBlock> bucket = chunkMap.get(cKey);
                            if (bucket == null || bucket.isEmpty()) continue;

                            for (PlayerMusicBlock block : bucket) {
                                if (!checked.add(block) || block.isLoaded() || !block.canLoad()) {
                                    continue;
                                }
                                Location loc = block.resolveLocation();
                                if (loc == null) continue;
                                if (isBlockPhysicallyMissing(loc)) {
                                    if (invalidPhysicalBlocks == null) invalidPhysicalBlocks = new ArrayList<>();
                                    invalidPhysicalBlocks.add(block);
                                    continue;
                                }
                                if (hasEligiblePlayerInRange(block, loc, worldPlayers)) {
                                    tryActivateBlock(block, worldPlayers, nowMs);
                                }
                            }
                        }
                    }
                }
            }
        }

        if (invalidPhysicalBlocks != null) {
            for (PlayerMusicBlock broken : invalidPhysicalBlocks) {
                handlePhysicalRemoval(broken, true);
            }
        }
    }

    private boolean isBlockPhysicallyMissing(Location loc) {
        World world = loc.getWorld();
        if (world == null) return false;
        int cx = loc.getBlockX() >> 4;
        int cz = loc.getBlockZ() >> 4;
        if (!world.isChunkLoaded(cx, cz)) {
            return false;
        }
        return !world.getBlockAt(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ()).getType().isSolid();
    }

    private boolean hasEligiblePlayerInRange(PlayerMusicBlock block, Location loc, List<Player> worldPlayers) {
        double rangeSq = (double) block.getRange() * block.getRange();
        double cx = loc.getBlockX() + 0.5;
        double cy = loc.getBlockY() + 0.5;
        double cz = loc.getBlockZ() + 0.5;
        for (Player p : worldPlayers) {
            Location pl = p.getLocation();
            double dx = pl.getX() - cx;
            double dy = pl.getY() - cy;
            double dz = pl.getZ() - cz;
            if ((dx * dx + dy * dy + dz * dz) <= rangeSq && block.isEligibleToLoadOrHear(p, loc)) {
                return true;
            }
        }
        return false;
    }

    public void tryActivateIfNeeded(PlayerMusicBlock block) {
        if (block == null || block.isLoaded() || !block.canLoad()) {
            return;
        }
        Location loc = block.resolveLocation();
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        List<Player> worldPlayers = loc.getWorld().getPlayers();
        if (hasEligiblePlayerInRange(block, loc, worldPlayers)) {
            tryActivateBlock(block, worldPlayers, System.currentTimeMillis());
        }
    }

    private void tryActivateBlock(PlayerMusicBlock block, List<Player> worldPlayers, long nowMs) {
        if (block.loadAndPlay()) {
            loadedBlocks.add(block);
            block.updateListeners(worldPlayers, nowMs, false);
            if (!block.isLoaded()) {
                loadedBlocks.remove(block);
            }
        }
    }

    public void onSongsReloaded() {
        for (PlayerMusicBlock block : List.copyOf(blocksByLocation.values())) {
            block.reloadAfterSongsRefresh();
            if (block.isLoaded()) {
                loadedBlocks.add(block);
            } else {
                loadedBlocks.remove(block);
            }
        }
    }

    // =========================================================================
    // CRUD & Queries
    // =========================================================================

    public PlayerMusicBlock createBlock(Player owner, Location location) {
        if (owner == null || location == null || location.getWorld() == null) {
            return null;
        }
        UUID uuid = owner.getUniqueId();
        int defaultRange = Math.min(16, PlayerMusicBlockPermissions.getMaxRange(owner));
        int defaultVol = Math.min(100, PlayerMusicBlockPermissions.getMaxVolume(owner));

        PlayerMusicBlock block;
        synchronized (indexLock) {
            Map<Integer, PlayerMusicBlock> owned = blocksByOwner.computeIfAbsent(uuid, k -> new ConcurrentHashMap<>());
            int nextId = allocateNextIdLocked(uuid, owned);
            block = new PlayerMusicBlock(
                    plugin,
                    musicManager,
                    this::markDirty,
                    uuid,
                    nextId,
                    owner.getName(),
                    location.getWorld().getName(),
                    location.getBlockX(),
                    location.getBlockY(),
                    location.getBlockZ(),
                    List.of(),
                    defaultRange,
                    defaultVol,
                    false,
                    false,
                    true,
                    true,
                    false,
                    null,
                    0L
            );
            indexBlockLocked(block);
        }
        markDirtyAndFlushSoon();
        return block;
    }

    private int allocateNextIdLocked(UUID ownerUuid, Map<Integer, PlayerMusicBlock> owned) {
        if (owned.isEmpty()) {
            nextIdByOwner.put(ownerUuid, 1);
            return 0;
        }
        int id = nextIdByOwner.getOrDefault(ownerUuid, 0);
        while (owned.containsKey(id)) {
            id++;
        }
        nextIdByOwner.put(ownerUuid, id + 1);
        return id;
    }

    public boolean moveBlock(PlayerMusicBlock block, Location newLocation) {
        if (block == null || newLocation == null || newLocation.getWorld() == null) {
            return false;
        }
        synchronized (indexLock) {
            BlockKey oldKey = new BlockKey(block.getWorldName(), block.getBlockX(), block.getBlockY(), block.getBlockZ());
            deindexSpatialLocked(block, oldKey);
            block.setLocation(newLocation);
            indexSpatialLocked(block);
        }
        markDirtyAndFlushSoon();
        tryActivateIfNeeded(block);
        return true;
    }

    public boolean deleteBlock(PlayerMusicBlock block) {
        if (block == null) {
            return false;
        }
        block.unload();
        loadedBlocks.remove(block);
        synchronized (indexLock) {
            Map<Integer, PlayerMusicBlock> owned = blocksByOwner.get(block.getOwnerUuid());
            if (owned != null) {
                owned.remove(block.getId());
                if (owned.isEmpty()) {
                    blocksByOwner.remove(block.getOwnerUuid());
                    nextIdByOwner.remove(block.getOwnerUuid());
                }
            }
            BlockKey key = new BlockKey(block.getWorldName(), block.getBlockX(), block.getBlockY(), block.getBlockZ());
            deindexSpatialLocked(block, key);
            recomputeMaxRangeLocked();
        }
        markDirtyAndFlushSoon();
        return true;
    }

    private void indexBlockLocked(PlayerMusicBlock block) {
        blocksByOwner.computeIfAbsent(block.getOwnerUuid(), k -> new ConcurrentHashMap<>())
                .put(block.getId(), block);
        indexSpatialLocked(block);
        if (block.getRange() > maxConfiguredRangeInCache) {
            maxConfiguredRangeInCache = block.getRange();
        }
    }

    private void indexSpatialLocked(PlayerMusicBlock block) {
        if (block.getWorldName() == null) return;
        BlockKey key = new BlockKey(block.getWorldName(), block.getBlockX(), block.getBlockY(), block.getBlockZ());
        blocksByLocation.put(key, block);
        blocksByWorld.computeIfAbsent(block.getWorldName(), k -> ConcurrentHashMap.newKeySet()).add(block);
        long cKey = chunkKey(block.getBlockX(), block.getBlockZ());
        blocksByWorldChunk
                .computeIfAbsent(block.getWorldName(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(cKey, k -> ConcurrentHashMap.newKeySet())
                .add(block);
    }

    private void deindexSpatialLocked(PlayerMusicBlock block, BlockKey key) {
        blocksByLocation.remove(key, block);
        if (key.worldName() != null) {
            Set<PlayerMusicBlock> worldSet = blocksByWorld.get(key.worldName());
            if (worldSet != null) {
                worldSet.remove(block);
                if (worldSet.isEmpty()) {
                    blocksByWorld.remove(key.worldName());
                }
            }
            Map<Long, Set<PlayerMusicBlock>> chunkMap = blocksByWorldChunk.get(key.worldName());
            if (chunkMap != null) {
                long cKey = chunkKey(key.x(), key.z());
                Set<PlayerMusicBlock> bucket = chunkMap.get(cKey);
                if (bucket != null) {
                    bucket.remove(block);
                    if (bucket.isEmpty()) {
                        chunkMap.remove(cKey);
                    }
                }
                if (chunkMap.isEmpty()) {
                    blocksByWorldChunk.remove(key.worldName());
                }
            }
        }
    }

    private void recomputeMaxRangeLocked() {
        int max = PlayerMusicBlockPermissions.DEFAULT_MAX_RANGE;
        for (PlayerMusicBlock b : blocksByLocation.values()) {
            if (b.getRange() > max) {
                max = b.getRange();
            }
        }
        maxConfiguredRangeInCache = max;
    }

    public void notifyRangeUpdated(PlayerMusicBlock block) {
        if (block.getRange() > maxConfiguredRangeInCache) {
            maxConfiguredRangeInCache = block.getRange();
        }
        markDirtyAndFlushSoon();
    }

    public List<PlayerMusicBlock> getBlocksOwnedBy(UUID ownerUuid) {
        Map<Integer, PlayerMusicBlock> owned = blocksByOwner.get(ownerUuid);
        if (owned == null || owned.isEmpty()) {
            return List.of();
        }
        List<PlayerMusicBlock> sorted = new ArrayList<>(owned.values());
        sorted.sort(Comparator.comparingInt(PlayerMusicBlock::getId));
        return sorted;
    }

    public int getOwnedBlockCount(UUID ownerUuid) {
        Map<Integer, PlayerMusicBlock> owned = blocksByOwner.get(ownerUuid);
        return owned != null ? owned.size() : 0;
    }

    public PlayerMusicBlock getBlock(UUID ownerUuid, int id) {
        Map<Integer, PlayerMusicBlock> owned = blocksByOwner.get(ownerUuid);
        return owned != null ? owned.get(id) : null;
    }

    public PlayerMusicBlock getBlockAt(Location location) {
        BlockKey key = BlockKey.of(location);
        return key != null ? blocksByLocation.get(key) : null;
    }

    public boolean hasAnyMusicBlockAt(Location location) {
        if (getBlockAt(location) != null) {
            return true;
        }
        return adminMusicBlockManager != null && adminMusicBlockManager.hasBlockAt(location);
    }

    // =========================================================================
    // Set-Location Session & World Events
    // =========================================================================

    public void startSetSession(Player player, Integer targetBlockId) {
        startSetSession(player, targetBlockId, false);
    }

    public void startSetSession(Player player, Integer targetBlockId, boolean toggleIfActive) {
        if (player == null) return;
        if (!PlayerMusicBlockPermissions.canUse(player)) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta käyttää musiikkipalikoita.</red>"));
            return;
        }

        if (toggleIfActive && hasActiveSetSession(player.getUniqueId())) {
            pendingSetSessions.remove(player.getUniqueId());
            player.sendMessage(toMM("<yellow>Musiikkipalikan sijainnin valinta peruutettu.</yellow>"));
            return;
        }

        if (targetBlockId == null) {
            int max = PlayerMusicBlockPermissions.getMaxBlocks(player);
            int current = getOwnedBlockCount(player.getUniqueId());
            if (current >= max) {
                player.sendMessage(toMM("<red>Olet saavuttanut musiikkipalikoiden enimmäismäärän (<yellow>" + current + "/" + max + "</yellow>).</red>"));
                return;
            }
        } else {
            PlayerMusicBlock existing = getBlock(player.getUniqueId(), targetBlockId);
            if (existing == null) {
                player.sendMessage(toMM("<red>Musiikkipalikkaa #<yellow>" + targetBlockId + "</yellow> ei löytynyt.</red>"));
                return;
            }
            if (!MusicBlockProtectionHook.canManageBlock(player, existing.getOwnerUuid(), existing.resolveLocation())) {
                player.sendMessage(toMM("<red>Sinulla ei ole oikeutta muokata tätä musiikkipalikkaa.</red>"));
                return;
            }
        }

        pendingSetSessions.put(
                player.getUniqueId(),
                new PendingSetSession(targetBlockId, System.currentTimeMillis() + SET_SESSION_TIMEOUT_MS)
        );

        String cancelHint = "<click:run_command:'/musicblock set'><hover:show_text:'<gray>Klikkaa peruuttaaksesi valinnan</gray>'>"
                + "<gray>(Peruuta: <white>/musicblock set</white>)</gray></hover></click>";
        if (targetBlockId == null) {
            player.sendMessage(toMM("<yellow>Lyö tai klikkaa palikkaa asettaaksesi uuden musiikkipalikan sijainnin (30s)! " + cancelHint + "</yellow>"));
        } else {
            player.sendMessage(toMM("<yellow>Lyö tai klikkaa uutta palikkaa siirtääksesi musiikkipalikan <white>#" + targetBlockId + "</white> (30s)! " + cancelHint + "</yellow>"));
        }
    }

    public boolean cancelSetSession(Player player) {
        if (player == null) return false;
        return pendingSetSessions.remove(player.getUniqueId()) != null;
    }

    public boolean hasActiveSetSession(UUID uuid) {
        PendingSetSession session = pendingSetSessions.get(uuid);
        if (session == null) return false;
        if (System.currentTimeMillis() > session.expiresAtMs()) {
            pendingSetSessions.remove(uuid);
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            return;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        // 1. Pending /musicblock set selection
        PendingSetSession session = pendingSetSessions.get(uuid);
        if (session != null) {
            if (System.currentTimeMillis() > session.expiresAtMs()) {
                pendingSetSessions.remove(uuid);
            } else {
                event.setCancelled(true);
                handleSetSelection(player, clicked, session);
                return;
            }
        }

        // 2. Right-clicking an existing PlayerMusicBlock opens the Dialog UI
        if (action == Action.RIGHT_CLICK_BLOCK && player.getGameMode() != GameMode.SPECTATOR) {
            if (player.isSneaking() && event.isBlockInHand()) {
                return; // Allow sneak-placing blocks against chests/solid blocks
            }
            PlayerMusicBlock mb = getBlockAt(clicked.getLocation());
            if (mb == null) {
                return;
            }
            if (!MusicBlockProtectionHook.canManageBlock(player, mb.getOwnerUuid(), clicked.getLocation())) {
                return;
            }
            event.setCancelled(true);
            if (mb.getOwnerUuid().equals(uuid)) {
                mb.setOwnerName(player.getName());
            }
            if (dialogMenu != null) {
                dialogMenu.openBlockMenuDirect(player, mb);
            }
        }
    }

    private void handleSetSelection(Player player, Block clicked, PendingSetSession session) {
        if (!clicked.getType().isSolid()) {
            player.sendMessage(toMM("<red>Tähän palikkaan ei voi asettaa musiikkipalikkaa! Valitse toinen tai "
                    + "<click:run_command:'/musicblock set'><hover:show_text:'<gray>Klikkaa peruuttaaksesi</gray>'><white>peruuta (/musicblock set)</white></hover></click>.</red>"));
            return;
        }

        Location targetLoc = clicked.getLocation();
        PlayerMusicBlock existingAtLoc = getBlockAt(targetLoc);
        boolean sameBlockMove = session.targetBlockId() != null
                && existingAtLoc != null
                && existingAtLoc.getOwnerUuid().equals(player.getUniqueId())
                && existingAtLoc.getId() == session.targetBlockId();

        if (!sameBlockMove && hasAnyMusicBlockAt(targetLoc)) {
            player.sendMessage(toMM("<red>Tässä palikassa on jo musiikkipalikka!</red>"));
            return;
        }

        if (!MusicBlockProtectionHook.canBuildAt(player, targetLoc)) {
            pendingSetSessions.remove(player.getUniqueId());
            player.sendMessage(toMM("<red>Sinulla ei ole rakennusoikeutta tähän paikkaan.</red>"));
            return;
        }

        pendingSetSessions.remove(player.getUniqueId());

        if (session.targetBlockId() == null) {
            int max = PlayerMusicBlockPermissions.getMaxBlocks(player);
            int current = getOwnedBlockCount(player.getUniqueId());
            if (current >= max) {
                player.sendMessage(toMM("<red>Olet saavuttanut musiikkipalikoiden enimmäismäärän (<yellow>" + current + "/" + max + "</yellow>).</red>"));
                return;
            }
            PlayerMusicBlock created = createBlock(player, targetLoc);
            if (created != null) {
                player.sendMessage(toMM("<green>Musiikkipalikka <yellow>#" + created.getId() + "</yellow> luotu sijaintiin <white>"
                        + targetLoc.getBlockX() + ", " + targetLoc.getBlockY() + ", " + targetLoc.getBlockZ() + "</white>!</green>"));
                if (dialogMenu != null) {
                    dialogMenu.openBlockMenuDirect(player, created);
                }
            }
        } else {
            PlayerMusicBlock block = getBlock(player.getUniqueId(), session.targetBlockId());
            if (block == null) {
                player.sendMessage(toMM("<red>Musiikkipalikkaa #<yellow>" + session.targetBlockId() + "</yellow> ei löytynyt.</red>"));
                return;
            }
            moveBlock(block, targetLoc);
            player.sendMessage(toMM("<green>Musiikkipalikan <yellow>#" + block.getId() + "</yellow> sijainti päivitetty!</green>"));
            if (dialogMenu != null) {
                dialogMenu.openBlockMenuDirect(player, block);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        PlayerMusicBlock mb = getBlockAt(event.getBlock().getLocation());
        if (mb != null) {
            handlePhysicalRemoval(mb, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block b : event.blockList()) {
            PlayerMusicBlock mb = getBlockAt(b.getLocation());
            if (mb != null) {
                handlePhysicalRemoval(mb, true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block b : event.blockList()) {
            PlayerMusicBlock mb = getBlockAt(b.getLocation());
            if (mb != null) {
                handlePhysicalRemoval(mb, true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        PlayerMusicBlock mb = getBlockAt(event.getBlock().getLocation());
        if (mb != null) {
            handlePhysicalRemoval(mb, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        if (!event.getNewState().getType().isSolid()) {
            PlayerMusicBlock mb = getBlockAt(event.getBlock().getLocation());
            if (mb != null) {
                handlePhysicalRemoval(mb, true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            PlayerMusicBlock mb = getBlockAt(b.getLocation());
            if (mb != null) {
                handlePhysicalRemoval(mb, true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            PlayerMusicBlock mb = getBlockAt(b.getLocation());
            if (mb != null) {
                handlePhysicalRemoval(mb, true);
            }
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        Set<PlayerMusicBlock> worldBlocks = blocksByWorld.get(event.getWorld().getName());
        if (worldBlocks != null) {
            for (PlayerMusicBlock block : worldBlocks) {
                block.resolveLocation();
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        pendingSetSessions.remove(uuid);
        if (dialogMenu != null) {
            dialogMenu.clearPlayerState(uuid);
        }
    }

    private void handlePhysicalRemoval(PlayerMusicBlock mb, boolean notifyOwner) {
        if (deleteBlock(mb) && notifyOwner) {
            Player owner = Bukkit.getPlayer(mb.getOwnerUuid());
            if (owner != null && owner.isOnline()) {
                owner.sendMessage(toMM("<yellow>Musiikkipalikkasi <white>" + mb.getDisplayLabel() + "</white> poistettiin, koska palikka rikottiin.</yellow>"));
            }
        }
    }

    // =========================================================================
    // Batched JSON Persistence
    // =========================================================================

    public void markDirty() {
        dirty.set(true);
    }

    public void markDirtyAndFlushSoon() {
        dirty.set(true);
        if (saveScheduled.compareAndSet(false, true)) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> {
                saveScheduled.set(false);
                if (dirty.compareAndSet(true, false)) {
                    saveToDiskSync();
                }
            }, 10L);
        }
    }

    private void scheduleAsyncWrite() {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, this::saveToDiskSync);
    }

    private JsonObject buildSnapshotJson() {
        JsonObject root = new JsonObject();
        JsonObject playersObj = new JsonObject();

        List<Map.Entry<UUID, Map<Integer, PlayerMusicBlock>>> entries = new ArrayList<>(blocksByOwner.entrySet());
        for (Map.Entry<UUID, Map<Integer, PlayerMusicBlock>> entry : entries) {
            UUID ownerUuid = entry.getKey();
            Map<Integer, PlayerMusicBlock> owned = entry.getValue();
            if (owned == null || owned.isEmpty()) continue;

            JsonObject playerObj = new JsonObject();
            playerObj.addProperty("nextId", nextIdByOwner.getOrDefault(ownerUuid, 0));

            String ownerName = "";
            JsonObject blocksObj = new JsonObject();
            List<PlayerMusicBlock> sorted = new ArrayList<>(owned.values());
            sorted.sort(Comparator.comparingInt(PlayerMusicBlock::getId));

            for (PlayerMusicBlock mb : sorted) {
                if (!mb.getOwnerName().isBlank()) {
                    ownerName = mb.getOwnerName();
                }
                JsonObject bObj = new JsonObject();
                bObj.addProperty("world", mb.getWorldName());
                bObj.addProperty("x", mb.getBlockX());
                bObj.addProperty("y", mb.getBlockY());
                bObj.addProperty("z", mb.getBlockZ());

                JsonArray songsArr = new JsonArray();
                for (String title : mb.getSongTitles()) {
                    songsArr.add(title);
                }
                bObj.add("songs", songsArr);

                bObj.addProperty("range", mb.getRange());
                bObj.addProperty("volume", mb.getVolume());
                bObj.addProperty("acoustics", mb.isAcoustics());
                bObj.addProperty("shuffle", mb.isShuffle());
                bObj.addProperty("particles", mb.isParticlesEnabled());
                bObj.addProperty("directional", mb.isDirectional());
                bObj.addProperty("paused", mb.isPaused());
                bObj.addProperty("currentSong", mb.getEffectiveCurrentSongTitle() != null ? mb.getEffectiveCurrentSongTitle() : "");
                bObj.addProperty("currentTick", mb.getEffectiveCurrentTick());

                blocksObj.add(String.valueOf(mb.getId()), bObj);
            }

            playerObj.addProperty("ownerName", ownerName);
            playerObj.add("blocks", blocksObj);
            playersObj.add(ownerUuid.toString(), playerObj);
        }

        root.add("players", playersObj);
        return root;
    }

    public void saveToDiskSync() {
        JsonObject snapshot = buildSnapshotJson();
        synchronized (fileSaveLock) {
            try {
                Path parent = dataFile.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
                try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                    GSON.toJson(snapshot, writer);
                }
                Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException e) {
                plugin.getLogger().warning("Failed to save playermusicblocks.json: " + e.getMessage());
            }
        }
    }

    public void loadFromDisk() {
        synchronized (indexLock) {
            blocksByOwner.clear();
            nextIdByOwner.clear();
            blocksByLocation.clear();
            blocksByWorld.clear();
            blocksByWorldChunk.clear();
            loadedBlocks.clear();
        }

        if (!Files.exists(dataFile)) {
            return;
        }

        try (Reader reader = Files.newBufferedReader(dataFile, StandardCharsets.UTF_8)) {
            JsonElement parsed = JsonParser.parseReader(reader);
            if (parsed == null || !parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonObject playersObj = root.has("players") && root.get("players").isJsonObject()
                    ? root.getAsJsonObject("players")
                    : root;

            synchronized (indexLock) {
                for (Map.Entry<String, JsonElement> playerEntry : playersObj.entrySet()) {
                    UUID ownerUuid;
                    try {
                        ownerUuid = UUID.fromString(playerEntry.getKey());
                    } catch (IllegalArgumentException ignored) {
                        continue;
                    }
                    if (!playerEntry.getValue().isJsonObject()) continue;
                    JsonObject playerObj = playerEntry.getValue().getAsJsonObject();
                    String ownerName = getStringOrDefault(playerObj, "ownerName", "");
                    int nextId = getIntOrDefault(playerObj, "nextId", 0);
                    int highestId = -1;

                    JsonObject blocksObj = playerObj.has("blocks") && playerObj.get("blocks").isJsonObject()
                            ? playerObj.getAsJsonObject("blocks")
                            : new JsonObject();

                    for (Map.Entry<String, JsonElement> blockEntry : blocksObj.entrySet()) {
                        int id;
                        try {
                            id = Integer.parseInt(blockEntry.getKey());
                        } catch (NumberFormatException ignored) {
                            continue;
                        }
                        if (!blockEntry.getValue().isJsonObject()) continue;
                        JsonObject bObj = blockEntry.getValue().getAsJsonObject();

                        String worldName = getStringOrDefault(bObj, "world", null);
                        if (worldName == null || worldName.isBlank()) continue;

                        int x = getIntOrDefault(bObj, "x", 0);
                        int y = getIntOrDefault(bObj, "y", 0);
                        int z = getIntOrDefault(bObj, "z", 0);
                        int range = getIntOrDefault(bObj, "range", PlayerMusicBlockPermissions.DEFAULT_MAX_RANGE);
                        int volume = getIntOrDefault(bObj, "volume", PlayerMusicBlockPermissions.DEFAULT_MAX_VOLUME);
                        boolean acoustics = getBoolOrDefault(bObj, "acoustics", false);
                        boolean shuffle = getBoolOrDefault(bObj, "shuffle", false);
                        boolean particles = getBoolOrDefault(bObj, "particles", true);
                        boolean directional = getBoolOrDefault(bObj, "directional", true);
                        boolean paused = getBoolOrDefault(bObj, "paused", false);
                        String currentSong = getStringOrDefault(bObj, "currentSong", "");
                        long currentTick = getLongOrDefault(bObj, "currentTick", 0L);

                        List<String> songs = new ArrayList<>();
                        if (bObj.has("songs") && bObj.get("songs").isJsonArray()) {
                            for (JsonElement songEl : bObj.getAsJsonArray("songs")) {
                                if (songEl.isJsonPrimitive()) {
                                    String s = songEl.getAsString();
                                    if (!s.isBlank()) {
                                        songs.add(s);
                                    }
                                }
                            }
                        }

                        PlayerMusicBlock mb = new PlayerMusicBlock(
                                plugin,
                                musicManager,
                                this::markDirty,
                                ownerUuid,
                                id,
                                ownerName,
                                worldName,
                                x, y, z,
                                songs,
                                range,
                                volume,
                                acoustics,
                                shuffle,
                                particles,
                                directional,
                                paused,
                                currentSong.isBlank() ? null : currentSong,
                                currentTick
                        );
                        indexBlockLocked(mb);
                        if (id > highestId) {
                            highestId = id;
                        }
                    }

                    nextIdByOwner.put(ownerUuid, Math.max(nextId, highestId + 1));
                }
            }
            plugin.getLogger().info("Loaded " + blocksByLocation.size() + " player music blocks from disk.");
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to load playermusicblocks.json: " + e.getMessage());
        }
    }

    private static String getStringOrDefault(JsonObject obj, String key, String def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsString() : def;
    }

    private static int getIntOrDefault(JsonObject obj, String key, int def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsInt() : def;
    }

    private static long getLongOrDefault(JsonObject obj, String key, long def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsLong() : def;
    }

    private static boolean getBoolOrDefault(JsonObject obj, String key, boolean def) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() ? obj.get(key).getAsBoolean() : def;
    }
}

