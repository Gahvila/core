package net.gahvila.gahvilacore.music.musicblocks;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Platform-neutral Player MusicBlock manager handling spatial/chunk indexing, dynamic proximity loading
 * and unloading (10s grace period), 30-second set/move block selection sessions, physical removal cleanup,
 * and batched atomic JSON persistence ({@code data/playermusicblocks.json}).
 */
public class PlayerMusicBlockManagerCore {

    public record PendingSetSession(@Nullable Integer targetBlockId, long expiresAtMs) {}

    private static final long SET_SESSION_TIMEOUT_MS = 30_000L;

    private final MusicBlockPlatform platform;
    private final @Nullable AdminMusicBlockManagerCore adminManager;
    private final Path dataFile;

    private final Map<UUID, Map<Integer, PlayerMusicBlockCore>> blocksByOwner = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> nextIdByOwner = new ConcurrentHashMap<>();
    private final Map<MusicBlockPlatform.BlockPosition, PlayerMusicBlockCore> blocksByLocation = new ConcurrentHashMap<>();
    private final Map<String, Set<PlayerMusicBlockCore>> blocksByWorld = new ConcurrentHashMap<>();
    private final Map<String, Map<Long, Set<PlayerMusicBlockCore>>> blocksByWorldChunk = new ConcurrentHashMap<>();
    private final Set<PlayerMusicBlockCore> loadedBlocks = ConcurrentHashMap.newKeySet();

    private final Map<UUID, PendingSetSession> pendingSetSessions = new ConcurrentHashMap<>();
    private final Object indexLock = new Object();
    private final Object fileSaveLock = new Object();
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean saveScheduled = new AtomicBoolean(false);

    private volatile int maxConfiguredRangeInCache = PlayerMusicBlockPermissionSpec.DEFAULT_MAX_RANGE;
    private long tickCounter = 0L;

    public PlayerMusicBlockManagerCore(
            MusicBlockPlatform platform,
            @Nullable AdminMusicBlockManagerCore adminManager,
            Path dataDirectory
    ) {
        this.platform = platform;
        this.adminManager = adminManager;
        this.dataFile = dataDirectory.resolve("data").resolve("playermusicblocks.json");
    }

    private static long chunkKey(int blockX, int blockZ) {
        return (((long) (blockX >> 4)) << 32) | ((blockZ >> 4) & 0xffffffffL);
    }

    public void shutdown() {
        for (PlayerMusicBlockCore block : List.copyOf(loadedBlocks)) {
            block.unload();
        }
        loadedBlocks.clear();
        pendingSetSessions.clear();
        saveToDiskSync();
    }

    // =========================================================================
    // Main Tick (every 5 ticks / 250ms)
    // =========================================================================

    public void tickAll() {
        tickCounter++;
        long nowMs = System.currentTimeMillis();
        boolean spawnParticles = (tickCounter % 4 == 0); // every 20 ticks (1s)

        if (tickCounter % 20 == 0 && dirty.compareAndSet(true, false)) { // every 100 ticks (5s)
            platform.runAsync(this::saveToDiskSync);
        }

        // Expire set-location sessions after 30s
        if (!pendingSetSessions.isEmpty()) {
            pendingSetSessions.entrySet().removeIf(entry -> {
                if (nowMs >= entry.getValue().expiresAtMs()) {
                    platform.sendMessage(
                            entry.getKey(),
                            toMM("<yellow>Musiikkipalikan sijainnin valinta aikakatkaistiin (30s).</yellow>")
                    );
                    return true;
                }
                return false;
            });
        }

        Map<String, List<MusicBlockPlatform.OnlinePlayerInfo>> playersByWorld = platform.getOnlinePlayersByWorld();

        // 1. Update currently loaded musicblocks
        if (!loadedBlocks.isEmpty()) {
            for (PlayerMusicBlockCore block : List.copyOf(loadedBlocks)) {
                String worldName = block.getWorldName();
                if (worldName == null || !platform.isWorldLoaded(worldName)) {
                    block.unload();
                    loadedBlocks.remove(block);
                    continue;
                }
                if (isBlockPhysicallyMissing(block.getPosition())) {
                    handlePhysicalRemoval(block, true);
                    continue;
                }
                List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers = findPlayersForWorld(playersByWorld, worldName);
                block.updateListeners(worldPlayers, nowMs, spawnParticles);
                if (!block.isLoaded()) {
                    loadedBlocks.remove(block);
                }
            }
        }

        // 2. Every 10 ticks (0.5s), check whether unloaded blocks need to load for nearby listeners
        if (tickCounter % 2 == 0 && platform.getSongCatalog().isLoaded() && !playersByWorld.isEmpty()) {
            scanAndLoadNearbyBlocks(playersByWorld, nowMs);
        }
    }

    private void scanAndLoadNearbyBlocks(
            Map<String, List<MusicBlockPlatform.OnlinePlayerInfo>> playersByWorld,
            long nowMs
    ) {
        int chunkRadius = Math.max(1, (int) Math.ceil(maxConfiguredRangeInCache / 16.0));
        Set<PlayerMusicBlockCore> checked = null;
        List<PlayerMusicBlockCore> invalidPhysicalBlocks = null;

        for (Map.Entry<String, List<MusicBlockPlatform.OnlinePlayerInfo>> entry : playersByWorld.entrySet()) {
            String playerWorldName = entry.getKey();
            List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers = entry.getValue();
            if (worldPlayers == null || worldPlayers.isEmpty()) {
                continue;
            }

            for (Map.Entry<String, Set<PlayerMusicBlockCore>> blockWorldEntry : blocksByWorld.entrySet()) {
                String storedWorldName = blockWorldEntry.getKey();
                if (!platform.matchesWorld(storedWorldName, playerWorldName)) {
                    continue;
                }
                Set<PlayerMusicBlockCore> worldSet = blockWorldEntry.getValue();
                if (worldSet == null || worldSet.isEmpty()) {
                    continue;
                }

                if (worldSet.size() <= 32) {
                    for (PlayerMusicBlockCore block : worldSet) {
                        if (block.isLoaded() || !block.canLoad()) continue;
                        if (isBlockPhysicallyMissing(block.getPosition())) {
                            if (invalidPhysicalBlocks == null) invalidPhysicalBlocks = new ArrayList<>();
                            invalidPhysicalBlocks.add(block);
                            continue;
                        }
                        if (hasEligiblePlayerInRange(block, worldPlayers)) {
                            tryActivateBlock(block, worldPlayers, nowMs);
                        }
                    }
                } else {
                    Map<Long, Set<PlayerMusicBlockCore>> chunkMap = blocksByWorldChunk.get(storedWorldName);
                    if (chunkMap == null || chunkMap.isEmpty()) continue;

                    if (checked == null) checked = new HashSet<>();
                    for (MusicBlockPlatform.OnlinePlayerInfo p : worldPlayers) {
                        int pChunkX = ((int) Math.floor(p.x())) >> 4;
                        int pChunkZ = ((int) Math.floor(p.z())) >> 4;
                        for (int cx = pChunkX - chunkRadius; cx <= pChunkX + chunkRadius; cx++) {
                            for (int cz = pChunkZ - chunkRadius; cz <= pChunkZ + chunkRadius; cz++) {
                                long cKey = (((long) cx) << 32) | (cz & 0xffffffffL);
                                Set<PlayerMusicBlockCore> bucket = chunkMap.get(cKey);
                                if (bucket == null || bucket.isEmpty()) continue;

                                for (PlayerMusicBlockCore block : bucket) {
                                    if (!checked.add(block) || block.isLoaded() || !block.canLoad()) {
                                        continue;
                                    }
                                    if (isBlockPhysicallyMissing(block.getPosition())) {
                                        if (invalidPhysicalBlocks == null) invalidPhysicalBlocks = new ArrayList<>();
                                        invalidPhysicalBlocks.add(block);
                                        continue;
                                    }
                                    if (hasEligiblePlayerInRange(block, worldPlayers)) {
                                        tryActivateBlock(block, worldPlayers, nowMs);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (invalidPhysicalBlocks != null) {
            for (PlayerMusicBlockCore broken : invalidPhysicalBlocks) {
                handlePhysicalRemoval(broken, true);
            }
        }
    }

    private List<MusicBlockPlatform.OnlinePlayerInfo> findPlayersForWorld(
            Map<String, List<MusicBlockPlatform.OnlinePlayerInfo>> playersByWorld,
            String worldName
    ) {
        List<MusicBlockPlatform.OnlinePlayerInfo> exact = playersByWorld.get(worldName);
        if (exact != null) {
            return exact;
        }
        String canonical = platform.canonicalWorldName(worldName);
        if (!canonical.isEmpty()) {
            List<MusicBlockPlatform.OnlinePlayerInfo> canonicalMatch = playersByWorld.get(canonical);
            if (canonicalMatch != null) {
                return canonicalMatch;
            }
        }
        for (Map.Entry<String, List<MusicBlockPlatform.OnlinePlayerInfo>> entry : playersByWorld.entrySet()) {
            if (platform.matchesWorld(entry.getKey(), worldName)) {
                return entry.getValue();
            }
        }
        return List.of();
    }

    private boolean isBlockPhysicallyMissing(MusicBlockPlatform.BlockPosition pos) {
        if (pos == null || pos.worldName() == null || !platform.isWorldLoaded(pos.worldName())) {
            return false;
        }
        int cx = pos.x() >> 4;
        int cz = pos.z() >> 4;
        if (!platform.isChunkLoaded(pos.worldName(), cx, cz)) {
            return false;
        }
        return !platform.isBlockSolid(pos.worldName(), pos.x(), pos.y(), pos.z());
    }

    private boolean hasEligiblePlayerInRange(
            PlayerMusicBlockCore block,
            List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers
    ) {
        double rangeSq = (double) block.getRange() * block.getRange();
        double cx = block.getBlockX() + 0.5;
        double cy = block.getBlockY() + 0.5;
        double cz = block.getBlockZ() + 0.5;
        for (MusicBlockPlatform.OnlinePlayerInfo p : worldPlayers) {
            if (p.distanceSquaredTo(cx, cy, cz) <= rangeSq && block.isEligibleToLoadOrHear(p)) {
                return true;
            }
        }
        return false;
    }

    public void tryActivateIfNeeded(@Nullable PlayerMusicBlockCore block) {
        if (block == null || block.isLoaded() || !block.canLoad()) {
            return;
        }
        String worldName = block.getWorldName();
        if (worldName == null || !platform.isWorldLoaded(worldName)) {
            return;
        }
        List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers = platform.getOnlinePlayersInWorld(worldName);
        if (hasEligiblePlayerInRange(block, worldPlayers)) {
            tryActivateBlock(block, worldPlayers, System.currentTimeMillis());
        }
    }

    private void tryActivateBlock(
            PlayerMusicBlockCore block,
            List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers,
            long nowMs
    ) {
        if (block.loadAndPlay()) {
            loadedBlocks.add(block);
            block.updateListeners(worldPlayers, nowMs, false);
            if (!block.isLoaded()) {
                loadedBlocks.remove(block);
            }
        }
    }

    public void onSongsReloaded() {
        for (PlayerMusicBlockCore block : List.copyOf(blocksByLocation.values())) {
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

    public @Nullable PlayerMusicBlockCore createBlock(
            UUID ownerUuid,
            String ownerName,
            @Nullable PermissionSubject subject,
            MusicBlockPlatform.BlockPosition position
    ) {
        if (ownerUuid == null || position == null || position.worldName() == null) {
            return null;
        }
        int defaultRange = Math.min(16, PlayerMusicBlockPermissionSpec.getMaxRange(subject));
        int defaultVol = Math.min(100, PlayerMusicBlockPermissionSpec.getMaxVolume(subject));

        PlayerMusicBlockCore block;
        synchronized (indexLock) {
            Map<Integer, PlayerMusicBlockCore> owned = blocksByOwner.computeIfAbsent(ownerUuid, k -> new ConcurrentHashMap<>());
            int nextId = allocateNextIdLocked(ownerUuid, owned);
            block = new PlayerMusicBlockCore(
                    platform,
                    this::markDirty,
                    ownerUuid,
                    nextId,
                    ownerName != null ? ownerName : "",
                    position.worldName(),
                    position.x(),
                    position.y(),
                    position.z(),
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

    private int allocateNextIdLocked(UUID ownerUuid, Map<Integer, PlayerMusicBlockCore> owned) {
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

    public boolean moveBlock(PlayerMusicBlockCore block, MusicBlockPlatform.BlockPosition newPosition) {
        if (block == null || newPosition == null || newPosition.worldName() == null) {
            return false;
        }
        synchronized (indexLock) {
            MusicBlockPlatform.BlockPosition oldKey = block.getPosition();
            deindexSpatialLocked(block, oldKey);
            block.setPosition(newPosition.worldName(), newPosition.x(), newPosition.y(), newPosition.z());
            indexSpatialLocked(block);
        }
        markDirtyAndFlushSoon();
        tryActivateIfNeeded(block);
        return true;
    }

    public boolean deleteBlock(@Nullable PlayerMusicBlockCore block) {
        if (block == null) {
            return false;
        }
        block.unload();
        loadedBlocks.remove(block);
        synchronized (indexLock) {
            Map<Integer, PlayerMusicBlockCore> owned = blocksByOwner.get(block.getOwnerUuid());
            if (owned != null) {
                owned.remove(block.getId());
                if (owned.isEmpty()) {
                    blocksByOwner.remove(block.getOwnerUuid());
                    nextIdByOwner.remove(block.getOwnerUuid());
                }
            }
            deindexSpatialLocked(block, block.getPosition());
            recomputeMaxRangeLocked();
        }
        markDirtyAndFlushSoon();
        return true;
    }

    private void indexBlockLocked(PlayerMusicBlockCore block) {
        blocksByOwner.computeIfAbsent(block.getOwnerUuid(), k -> new ConcurrentHashMap<>())
                .put(block.getId(), block);
        indexSpatialLocked(block);
        if (block.getRange() > maxConfiguredRangeInCache) {
            maxConfiguredRangeInCache = block.getRange();
        }
    }

    private void indexSpatialLocked(PlayerMusicBlockCore block) {
        if (block.getWorldName() == null) return;
        MusicBlockPlatform.BlockPosition key = block.getPosition();
        blocksByLocation.put(key, block);
        blocksByWorld.computeIfAbsent(block.getWorldName(), k -> ConcurrentHashMap.newKeySet()).add(block);
        long cKey = chunkKey(block.getBlockX(), block.getBlockZ());
        blocksByWorldChunk
                .computeIfAbsent(block.getWorldName(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(cKey, k -> ConcurrentHashMap.newKeySet())
                .add(block);
    }

    private void deindexSpatialLocked(PlayerMusicBlockCore block, MusicBlockPlatform.BlockPosition key) {
        blocksByLocation.remove(key, block);
        if (key.worldName() != null) {
            Set<PlayerMusicBlockCore> worldSet = blocksByWorld.get(key.worldName());
            if (worldSet != null) {
                worldSet.remove(block);
                if (worldSet.isEmpty()) {
                    blocksByWorld.remove(key.worldName());
                }
            }
            Map<Long, Set<PlayerMusicBlockCore>> chunkMap = blocksByWorldChunk.get(key.worldName());
            if (chunkMap != null) {
                long cKey = chunkKey(key.x(), key.z());
                Set<PlayerMusicBlockCore> bucket = chunkMap.get(cKey);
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
        int max = PlayerMusicBlockPermissionSpec.DEFAULT_MAX_RANGE;
        for (PlayerMusicBlockCore b : blocksByLocation.values()) {
            if (b.getRange() > max) {
                max = b.getRange();
            }
        }
        maxConfiguredRangeInCache = max;
    }

    public void notifyRangeUpdated(PlayerMusicBlockCore block) {
        if (block.getRange() > maxConfiguredRangeInCache) {
            maxConfiguredRangeInCache = block.getRange();
        }
        markDirtyAndFlushSoon();
    }

    public List<PlayerMusicBlockCore> getBlocksOwnedBy(UUID ownerUuid) {
        Map<Integer, PlayerMusicBlockCore> owned = blocksByOwner.get(ownerUuid);
        if (owned == null || owned.isEmpty()) {
            return List.of();
        }
        List<PlayerMusicBlockCore> sorted = new ArrayList<>(owned.values());
        sorted.sort(Comparator.comparingInt(PlayerMusicBlockCore::getId));
        return sorted;
    }

    public int getOwnedBlockCount(UUID ownerUuid) {
        Map<Integer, PlayerMusicBlockCore> owned = blocksByOwner.get(ownerUuid);
        return owned != null ? owned.size() : 0;
    }

    public @Nullable PlayerMusicBlockCore getBlock(UUID ownerUuid, int id) {
        Map<Integer, PlayerMusicBlockCore> owned = blocksByOwner.get(ownerUuid);
        return owned != null ? owned.get(id) : null;
    }

    public @Nullable PlayerMusicBlockCore getBlockAt(@Nullable MusicBlockPlatform.BlockPosition position) {
        if (position == null) {
            return null;
        }
        PlayerMusicBlockCore exact = blocksByLocation.get(position);
        if (exact != null) {
            return exact;
        }
        String canonical = platform.canonicalWorldName(position.worldName());
        if (!canonical.isEmpty() && !canonical.equals(position.worldName())) {
            PlayerMusicBlockCore canonicalMatch = blocksByLocation.get(
                    new MusicBlockPlatform.BlockPosition(canonical, position.x(), position.y(), position.z())
            );
            if (canonicalMatch != null) {
                return canonicalMatch;
            }
        }
        for (String key : blocksByWorld.keySet()) {
            if (platform.matchesWorld(key, position.worldName())) {
                PlayerMusicBlockCore match = blocksByLocation.get(
                        new MusicBlockPlatform.BlockPosition(key, position.x(), position.y(), position.z())
                );
                if (match != null) {
                    return match;
                }
            }
        }
        return null;
    }

    public boolean hasAnyMusicBlockAt(MusicBlockPlatform.BlockPosition pos) {
        if (getBlockAt(pos) != null) {
            return true;
        }
        return adminManager != null && adminManager.hasBlockAt(pos.worldName(), pos.x(), pos.y(), pos.z());
    }

    // =========================================================================
    // Set-Location Session & Block Interaction
    // =========================================================================

    public void startSetSession(UUID playerUuid, @Nullable Integer targetBlockId, boolean toggleIfActive) {
        if (playerUuid == null) return;
        PermissionSubject subject = platform.getPermissionSubject(playerUuid);
        if (!PlayerMusicBlockPermissionSpec.canUse(subject)) {
            platform.sendMessage(playerUuid, toMM("<red>Sinulla ei ole oikeutta käyttää musiikkipalikoita.</red>"));
            return;
        }

        if (toggleIfActive && hasActiveSetSession(playerUuid)) {
            pendingSetSessions.remove(playerUuid);
            platform.sendMessage(playerUuid, toMM("<yellow>Musiikkipalikan sijainnin valinta peruutettu.</yellow>"));
            return;
        }

        if (targetBlockId == null) {
            int max = PlayerMusicBlockPermissionSpec.getMaxBlocks(subject);
            int current = getOwnedBlockCount(playerUuid);
            if (current >= max) {
                platform.sendMessage(playerUuid, toMM("<red>Olet saavuttanut musiikkipalikoiden enimmäismäärän (<yellow>" + current + "/" + max + "</yellow>).</red>"));
                return;
            }
        } else {
            PlayerMusicBlockCore existing = getBlock(playerUuid, targetBlockId);
            if (existing == null) {
                platform.sendMessage(playerUuid, toMM("<red>Musiikkipalikkaa #<yellow>" + targetBlockId + "</yellow> ei löytynyt.</red>"));
                return;
            }
            if (!platform.canManageBlock(playerUuid, existing.getOwnerUuid(), existing.getPosition())) {
                platform.sendMessage(playerUuid, toMM("<red>Sinulla ei ole oikeutta muokata tätä musiikkipalikkaa.</red>"));
                return;
            }
        }

        pendingSetSessions.put(
                playerUuid,
                new PendingSetSession(targetBlockId, System.currentTimeMillis() + SET_SESSION_TIMEOUT_MS)
        );

        String cancelHint = "<click:run_command:'/musicblock set'><hover:show_text:'<gray>Klikkaa peruuttaaksesi valinnan</gray>'>"
                + "<gray>(Peruuta: <white>/musicblock set</white>)</gray></hover></click>";
        if (targetBlockId == null) {
            platform.sendMessage(playerUuid, toMM("<yellow>Lyö tai klikkaa palikkaa asettaaksesi uuden musiikkipalikan sijainnin (30s)! " + cancelHint + "</yellow>"));
        } else {
            platform.sendMessage(playerUuid, toMM("<yellow>Lyö tai klikkaa uutta palikkaa siirtääksesi musiikkipalikan <white>#" + targetBlockId + "</white> (30s)! " + cancelHint + "</yellow>"));
        }
    }

    public boolean cancelSetSession(UUID playerUuid) {
        return playerUuid != null && pendingSetSessions.remove(playerUuid) != null;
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

    /**
     * Attempts to consume a pending set/move session when a player clicks a block.
     *
     * @return {@code true} if the player had an active set session (caller should cancel the interaction event).
     */
    public boolean handleBlockClickForSetSession(
            UUID playerUuid,
            String playerName,
            MusicBlockPlatform.BlockPosition targetPos,
            boolean isSolid
    ) {
        PendingSetSession session = pendingSetSessions.get(playerUuid);
        if (session == null) {
            return false;
        }
        if (System.currentTimeMillis() > session.expiresAtMs()) {
            pendingSetSessions.remove(playerUuid);
            return false;
        }

        if (!isSolid) {
            platform.sendMessage(playerUuid, toMM("<red>Tähän palikkaan ei voi asettaa musiikkipalikkaa! Valitse toinen tai "
                    + "<click:run_command:'/musicblock set'><hover:show_text:'<gray>Klikkaa peruuttaaksesi</gray>'><white>peruuta (/musicblock set)</white></hover></click>.</red>"));
            return true;
        }

        PlayerMusicBlockCore existingAtLoc = getBlockAt(targetPos);
        boolean sameBlockMove = session.targetBlockId() != null
                && existingAtLoc != null
                && existingAtLoc.getOwnerUuid().equals(playerUuid)
                && existingAtLoc.getId() == session.targetBlockId();

        if (!sameBlockMove && hasAnyMusicBlockAt(targetPos)) {
            platform.sendMessage(playerUuid, toMM("<red>Tässä palikassa on jo musiikkipalikka!</red>"));
            return true;
        }

        if (!platform.canBuildAt(playerUuid, targetPos)) {
            pendingSetSessions.remove(playerUuid);
            platform.sendMessage(playerUuid, toMM("<red>Sinulla ei ole rakennusoikeutta tähän paikkaan.</red>"));
            return true;
        }

        pendingSetSessions.remove(playerUuid);
        PermissionSubject subject = platform.getPermissionSubject(playerUuid);

        if (session.targetBlockId() == null) {
            int max = PlayerMusicBlockPermissionSpec.getMaxBlocks(subject);
            int current = getOwnedBlockCount(playerUuid);
            if (current >= max) {
                platform.sendMessage(playerUuid, toMM("<red>Olet saavuttanut musiikkipalikoiden enimmäismäärän (<yellow>" + current + "/" + max + "</yellow>).</red>"));
                return true;
            }
            PlayerMusicBlockCore created = createBlock(playerUuid, playerName, subject, targetPos);
            if (created != null) {
                platform.sendMessage(playerUuid, toMM("<green>Musiikkipalikka <yellow>#" + created.getId() + "</yellow> luotu sijaintiin <white>"
                        + targetPos.x() + ", " + targetPos.y() + ", " + targetPos.z() + "</white>!</green>"));
                platform.openPlayerMusicBlockMenu(playerUuid, created);
            }
        } else {
            PlayerMusicBlockCore block = getBlock(playerUuid, session.targetBlockId());
            if (block == null) {
                platform.sendMessage(playerUuid, toMM("<red>Musiikkipalikkaa #<yellow>" + session.targetBlockId() + "</yellow> ei löytynyt.</red>"));
                return true;
            }
            moveBlock(block, targetPos);
            platform.sendMessage(playerUuid, toMM("<green>Musiikkipalikan <yellow>#" + block.getId() + "</yellow> sijainti päivitetty!</green>"));
            platform.openPlayerMusicBlockMenu(playerUuid, block);
        }
        return true;
    }

    /**
     * Handles right-clicking an existing PlayerMusicBlock to open its management dialog.
     *
     * @return {@code true} if a managed PlayerMusicBlock was opened (caller should cancel the interaction event).
     */
    public boolean handleRightClickBlock(UUID playerUuid, String playerName, MusicBlockPlatform.BlockPosition clickedPos) {
        PlayerMusicBlockCore mb = getBlockAt(clickedPos);
        if (mb == null) {
            return false;
        }
        if (!platform.canManageBlock(playerUuid, mb.getOwnerUuid(), clickedPos)) {
            return false;
        }
        if (mb.getOwnerUuid().equals(playerUuid)) {
            mb.setOwnerName(playerName);
        }
        platform.openPlayerMusicBlockMenu(playerUuid, mb);
        return true;
    }

    public void onBlockDestroyed(MusicBlockPlatform.BlockPosition pos) {
        PlayerMusicBlockCore mb = getBlockAt(pos);
        if (mb != null) {
            handlePhysicalRemoval(mb, true);
        }
    }

    public void handlePhysicalRemoval(PlayerMusicBlockCore mb, boolean notifyOwner) {
        if (deleteBlock(mb) && notifyOwner) {
            if (platform.getOnlinePlayer(mb.getOwnerUuid()) != null) {
                platform.sendMessage(
                        mb.getOwnerUuid(),
                        toMM("<yellow>Musiikkipalikkasi <white>" + mb.getDisplayLabel() + "</white> poistettiin, koska palikka rikottiin.</yellow>")
                );
            }
        }
    }

    public void onPlayerQuit(UUID uuid) {
        pendingSetSessions.remove(uuid);
    }

    // =========================================================================
    // Batched Atomic JSON Persistence (schema-compatible with Paper's playermusicblocks.json)
    // =========================================================================

    public void markDirty() {
        dirty.set(true);
    }

    public void markDirtyAndFlushSoon() {
        dirty.set(true);
        if (saveScheduled.compareAndSet(false, true)) {
            platform.runAsyncDelayed(() -> {
                saveScheduled.set(false);
                if (dirty.compareAndSet(true, false)) {
                    saveToDiskSync();
                }
            }, 10L);
        }
    }

    private JSONObject buildSnapshotJson() {
        JSONObject root = new JSONObject();
        JSONObject playersObj = new JSONObject();

        List<Map.Entry<UUID, Map<Integer, PlayerMusicBlockCore>>> entries = new ArrayList<>(blocksByOwner.entrySet());
        for (Map.Entry<UUID, Map<Integer, PlayerMusicBlockCore>> entry : entries) {
            UUID ownerUuid = entry.getKey();
            Map<Integer, PlayerMusicBlockCore> owned = entry.getValue();
            if (owned == null || owned.isEmpty()) continue;

            JSONObject playerObj = new JSONObject();
            playerObj.put("nextId", nextIdByOwner.getOrDefault(ownerUuid, 0));

            String ownerName = "";
            JSONObject blocksObj = new JSONObject();
            List<PlayerMusicBlockCore> sorted = new ArrayList<>(owned.values());
            sorted.sort(Comparator.comparingInt(PlayerMusicBlockCore::getId));

            for (PlayerMusicBlockCore mb : sorted) {
                if (!mb.getOwnerName().isBlank()) {
                    ownerName = mb.getOwnerName();
                }
                JSONObject bObj = new JSONObject();
                bObj.put("world", mb.getWorldName());
                bObj.put("x", mb.getBlockX());
                bObj.put("y", mb.getBlockY());
                bObj.put("z", mb.getBlockZ());

                JSONArray songsArr = new JSONArray();
                for (String title : mb.getSongTitles()) {
                    songsArr.put(title);
                }
                bObj.put("songs", songsArr);

                bObj.put("range", mb.getRange());
                bObj.put("volume", mb.getVolume());
                bObj.put("acoustics", mb.isAcoustics());
                bObj.put("shuffle", mb.isShuffle());
                bObj.put("particles", mb.isParticlesEnabled());
                bObj.put("directional", mb.isDirectional());
                bObj.put("paused", mb.isPaused());
                bObj.put("currentSong", mb.getEffectiveCurrentSongTitle() != null ? mb.getEffectiveCurrentSongTitle() : "");
                bObj.put("currentTick", mb.getEffectiveCurrentTick());

                blocksObj.put(String.valueOf(mb.getId()), bObj);
            }

            playerObj.put("ownerName", ownerName);
            playerObj.put("blocks", blocksObj);
            playersObj.put(ownerUuid.toString(), playerObj);
        }

        root.put("players", playersObj);
        return root;
    }

    public void saveToDiskSync() {
        JSONObject snapshot = buildSnapshotJson();
        synchronized (fileSaveLock) {
            try {
                Path parent = dataFile.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Path tmp = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
                Files.writeString(tmp, snapshot.toString(2), StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicFallback) {
                    Files.move(tmp, dataFile, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                platform.getLogger().warn("Failed to save playermusicblocks.json: {}", e.getMessage());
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

        try {
            String raw = Files.readString(dataFile, StandardCharsets.UTF_8).trim();
            if (raw.isEmpty() || !raw.startsWith("{")) {
                return;
            }
            JSONObject root = new JSONObject(raw);
            JSONObject playersObj = root.optJSONObject("players");
            if (playersObj == null) {
                playersObj = root;
            }

            synchronized (indexLock) {
                for (String ownerKey : playersObj.keySet()) {
                    UUID ownerUuid;
                    try {
                        ownerUuid = UUID.fromString(ownerKey);
                    } catch (IllegalArgumentException ignored) {
                        continue;
                    }
                    JSONObject playerObj = playersObj.optJSONObject(ownerKey);
                    if (playerObj == null) continue;

                    String ownerName = playerObj.optString("ownerName", "");
                    int nextId = playerObj.optInt("nextId", 0);
                    int highestId = -1;

                    JSONObject blocksObj = playerObj.optJSONObject("blocks");
                    if (blocksObj == null) {
                        blocksObj = new JSONObject();
                    }

                    for (String idKey : blocksObj.keySet()) {
                        int id;
                        try {
                            id = Integer.parseInt(idKey);
                        } catch (NumberFormatException ignored) {
                            continue;
                        }
                        JSONObject bObj = blocksObj.optJSONObject(idKey);
                        if (bObj == null) continue;

                        String worldName = bObj.optString("world", "");
                        if (worldName.isBlank()) continue;

                        int x = bObj.optInt("x", 0);
                        int y = bObj.optInt("y", 0);
                        int z = bObj.optInt("z", 0);
                        int range = bObj.optInt("range", PlayerMusicBlockPermissionSpec.DEFAULT_MAX_RANGE);
                        int volume = bObj.optInt("volume", PlayerMusicBlockPermissionSpec.DEFAULT_MAX_VOLUME);
                        boolean acoustics = bObj.optBoolean("acoustics", false);
                        boolean shuffle = bObj.optBoolean("shuffle", false);
                        boolean particles = bObj.optBoolean("particles", true);
                        boolean directional = bObj.optBoolean("directional", true);
                        boolean paused = bObj.optBoolean("paused", false);
                        String currentSong = bObj.optString("currentSong", "");
                        long currentTick = bObj.optLong("currentTick", 0L);

                        List<String> songs = new ArrayList<>();
                        JSONArray songsArr = bObj.optJSONArray("songs");
                        if (songsArr != null) {
                            for (int i = 0; i < songsArr.length(); i++) {
                                String s = songsArr.optString(i, "");
                                if (!s.isBlank()) {
                                    songs.add(s);
                                }
                            }
                        }

                        PlayerMusicBlockCore mb = new PlayerMusicBlockCore(
                                platform,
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
            platform.getLogger().info("Loaded {} player music blocks from disk.", blocksByLocation.size());
        } catch (Exception e) {
            platform.getLogger().warn("Failed to load playermusicblocks.json: {}", e.getMessage());
        }
    }
}
