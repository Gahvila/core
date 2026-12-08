package net.gahvila.gahvilacore.velocity.playtime;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class VelocityPlaytimeManager {

    public record PlaytimeSnapshot(long totalSeconds, Map<String, Long> perServerSeconds) {}

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final VelocityPlayerDataService dataService;
    private final PlayerDataRepository repository;
    private final Map<UUID, ActiveSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Long>> preloadedPlaytime = new ConcurrentHashMap<>();
    private ScheduledTask flushTask;

    private static final class ActiveSession {
        final UUID uuid;
        volatile String username;
        final Map<String, Long> savedPerServer = new HashMap<>();
        final Map<String, Long> unsavedMsPerServer = new HashMap<>();
        final Map<String, Long> adminDeltaBeforeLoad = new HashMap<>();
        final Map<String, Long> adminOverrideBeforeLoad = new HashMap<>();
        final Set<String> dirtyServers = ConcurrentHashMap.newKeySet();

        volatile String currentServer;
        long segmentStartMs;
        boolean afk;
        boolean dbLoaded = false;

        ActiveSession(UUID uuid, String username, String initialServer, long nowMs, boolean afk) {
            this.uuid = uuid;
            this.username = username != null ? username : "";
            this.currentServer = normalizeServer(initialServer);
            this.segmentStartMs = nowMs;
            this.afk = afk;
        }

        synchronized void foldElapsedLocked(long nowMs) {
            if (!afk && currentServer != null && !currentServer.isEmpty() && nowMs > segmentStartMs) {
                long deltaMs = nowMs - segmentStartMs;
                long totalMs = unsavedMsPerServer.getOrDefault(currentServer, 0L) + deltaMs;
                long wholeSecs = totalMs / 1000L;
                long remMs = totalMs % 1000L;
                if (wholeSecs > 0) {
                    savedPerServer.merge(currentServer, wholeSecs, Long::sum);
                    dirtyServers.add(currentServer);
                }
                unsavedMsPerServer.put(currentServer, remMs);
            }
            segmentStartMs = nowMs;
        }

        synchronized void mergeLoadedFromDb(Map<String, Long> dbPerServer) {
            boolean alreadyLoaded = this.dbLoaded;
            if (dbPerServer != null) {
                for (Map.Entry<String, Long> entry : dbPerServer.entrySet()) {
                    String srv = normalizeServer(entry.getKey());
                    if (!srv.isEmpty() && (alreadyLoaded || !adminOverrideBeforeLoad.containsKey(srv))) {
                        savedPerServer.merge(srv, Math.max(0L, entry.getValue()), alreadyLoaded ? Math::max : Long::sum);
                    }
                }
            }
            if (!adminOverrideBeforeLoad.isEmpty()) {
                for (Map.Entry<String, Long> e : adminOverrideBeforeLoad.entrySet()) {
                    savedPerServer.put(e.getKey(), Math.max(0L, e.getValue()));
                    dirtyServers.add(e.getKey());
                }
                adminOverrideBeforeLoad.clear();
            }
            if (!adminDeltaBeforeLoad.isEmpty()) {
                for (Map.Entry<String, Long> e : adminDeltaBeforeLoad.entrySet()) {
                    savedPerServer.compute(e.getKey(), (k, cur) -> Math.max(0L, (cur != null ? cur : 0L) + e.getValue()));
                    dirtyServers.add(e.getKey());
                }
                adminDeltaBeforeLoad.clear();
            }
            dbLoaded = true;
        }

        synchronized long getServerSecondsLocked(String serverName, long nowMs) {
            String srv = normalizeServer(serverName);
            if (srv.isEmpty()) {
                return 0L;
            }
            long base = savedPerServer.getOrDefault(srv, 0L);
            long ms = unsavedMsPerServer.getOrDefault(srv, 0L);
            if (!afk && srv.equals(currentServer) && nowMs > segmentStartMs) {
                ms += (nowMs - segmentStartMs);
            }
            long pendingSecs = ms / 1000L;
            if (!dbLoaded) {
                if (adminOverrideBeforeLoad.containsKey(srv)) {
                    return Math.max(0L, adminOverrideBeforeLoad.get(srv) + pendingSecs);
                }
                long delta = adminDeltaBeforeLoad.getOrDefault(srv, 0L);
                return Math.max(0L, base + delta + pendingSecs);
            }
            return Math.max(0L, base + pendingSecs);
        }

        synchronized Map<String, Long> getAllServerSecondsLocked(long nowMs) {
            Map<String, Long> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            Set<String> allKeys = new java.util.HashSet<>(savedPerServer.keySet());
            allKeys.addAll(unsavedMsPerServer.keySet());
            allKeys.addAll(adminOverrideBeforeLoad.keySet());
            allKeys.addAll(adminDeltaBeforeLoad.keySet());
            if (currentServer != null && !currentServer.isEmpty()) {
                allKeys.add(currentServer);
            }
            for (String srv : allKeys) {
                long secs = getServerSecondsLocked(srv, nowMs);
                if (secs > 0 || srv.equals(currentServer)) {
                    map.put(srv, secs);
                }
            }
            return map;
        }

        synchronized long getTotalSecondsLocked(long nowMs) {
            long sum = 0L;
            for (long val : getAllServerSecondsLocked(nowMs).values()) {
                sum += val;
            }
            return sum;
        }
    }

    public VelocityPlaytimeManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            VelocityPlayerDataService dataService
    ) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataService = dataService;
        this.repository = dataService.getRepository();
        this.dataService.addLoadListener(this::onPlayerDataLoaded);
    }

    private void onPlayerDataLoaded(UUID uuid, PlayerDataRepository.LoadedFullPlayerData loaded) {
        if (uuid == null || loaded == null) {
            return;
        }
        Map<String, Long> perServer = loaded.perServerPlaytime() != null ? loaded.perServerPlaytime() : Map.of();
        preloadedPlaytime.put(uuid, perServer);
        ActiveSession session = sessions.get(uuid);
        if (session != null) {
            synchronized (session) {
                session.mergeLoadedFromDb(perServer);
            }
        }
    }

    public void init() {
        this.flushTask = server.getScheduler()
                .buildTask(plugin, this::flushDirtySessionsAsync)
                .repeat(60, TimeUnit.SECONDS)
                .schedule();
    }

    public void shutdown() {
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        flushAllSessionsSync();
        preloadedPlaytime.clear();
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        String newServer = normalizeServer(event.getServer().getServerInfo().getName());
        long now = System.currentTimeMillis();

        boolean currentlyAfk = plugin.getAfkManager() != null && plugin.getAfkManager().isPlayerAfk(uuid);

        ActiveSession existing = sessions.get(uuid);
        if (existing == null || event.getPreviousServer().isEmpty()) {
            ActiveSession created = new ActiveSession(uuid, player.getUsername(), newServer, now, currentlyAfk);
            ActiveSession prev = sessions.put(uuid, created);
            if (prev != null) {
                // Edge case: stale session existed; fold and flush it first
                List<PlayerDataRepository.PlaytimeEntry> prevEntries = new ArrayList<>();
                List<PlayerDataRepository.PlayerMetaUpdate> prevMetas = new ArrayList<>();
                synchronized (prev) {
                    prev.foldElapsedLocked(now);
                    collectDirtyLocked(prev, now, prevEntries, prevMetas, true);
                }
                if (!prevEntries.isEmpty() || !prevMetas.isEmpty()) {
                    repository.savePlaytimeBatch(prevEntries, prevMetas);
                }
            }

            Map<String, Long> preloaded = preloadedPlaytime.remove(uuid);
            if (preloaded != null) {
                synchronized (created) {
                    created.mergeLoadedFromDb(preloaded);
                }
            } else {
                repository.getAllServerPlaytime(uuid).thenAccept(dbPerServer -> {
                    ActiveSession current = sessions.get(uuid);
                    if (current == created) {
                        synchronized (current) {
                            current.mergeLoadedFromDb(dbPerServer);
                        }
                    }
                });
            }
            return;
        }

        // Switching backend servers
        List<PlayerDataRepository.PlaytimeEntry> entries = new ArrayList<>();
        List<PlayerDataRepository.PlayerMetaUpdate> metas = new ArrayList<>();
        synchronized (existing) {
            existing.username = player.getUsername();
            existing.foldElapsedLocked(now);
            existing.currentServer = newServer;
            existing.segmentStartMs = now;
            if (existing.dbLoaded) {
                collectDirtyLocked(existing, now, entries, metas, false);
            }
        }
        if (!entries.isEmpty() || !metas.isEmpty()) {
            repository.savePlaytimeBatch(entries, metas);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        preloadedPlaytime.remove(uuid);
        ActiveSession session = sessions.remove(uuid);
        if (session == null) {
            return;
        }
        long now = System.currentTimeMillis();
        List<PlayerDataRepository.PlaytimeEntry> entries = new ArrayList<>();
        List<PlayerDataRepository.PlayerMetaUpdate> metas = new ArrayList<>();
        synchronized (session) {
            session.foldElapsedLocked(now);
            if (session.dbLoaded) {
                collectDirtyLocked(session, now, entries, metas, true);
            } else {
                metas.add(new PlayerDataRepository.PlayerMetaUpdate(uuid, session.username, now, now));
            }
        }
        if (!entries.isEmpty() || !metas.isEmpty()) {
            repository.savePlaytimeBatch(entries, metas);
        }
    }

    public void setAfk(UUID uuid, boolean afk) {
        if (uuid == null) return;
        ActiveSession session = sessions.get(uuid);
        if (session == null) return;

        long now = System.currentTimeMillis();
        synchronized (session) {
            if (session.afk == afk) {
                return;
            }
            if (afk) {
                session.foldElapsedLocked(now);
                session.afk = true;
            } else {
                session.afk = false;
                session.segmentStartMs = now;
            }
        }
    }

    private void flushDirtySessionsAsync() {
        long now = System.currentTimeMillis();
        List<PlayerDataRepository.PlaytimeEntry> entries = new ArrayList<>();
        List<PlayerDataRepository.PlayerMetaUpdate> metas = new ArrayList<>();

        for (ActiveSession session : sessions.values()) {
            synchronized (session) {
                session.foldElapsedLocked(now);
                if (session.dbLoaded) {
                    collectDirtyLocked(session, now, entries, metas, false);
                }
            }
        }

        if (!entries.isEmpty() || !metas.isEmpty()) {
            repository.savePlaytimeBatch(entries, metas);
        }
    }

    private void flushAllSessionsSync() {
        long now = System.currentTimeMillis();
        List<PlayerDataRepository.PlaytimeEntry> entries = new ArrayList<>();
        List<PlayerDataRepository.PlayerMetaUpdate> metas = new ArrayList<>();

        for (ActiveSession session : sessions.values()) {
            synchronized (session) {
                session.foldElapsedLocked(now);
                if (session.dbLoaded) {
                    collectDirtyLocked(session, now, entries, metas, true);
                } else {
                    metas.add(new PlayerDataRepository.PlayerMetaUpdate(session.uuid, session.username, now, now));
                }
            }
        }
        sessions.clear();

        if (!entries.isEmpty() || !metas.isEmpty()) {
            try {
                repository.savePlaytimeBatch(entries, metas).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                logger.warn("Failed to flush final playtime batch on shutdown: {}", e.getMessage());
            }
        }
    }

    private static void collectDirtyLocked(
            ActiveSession session,
            long now,
            List<PlayerDataRepository.PlaytimeEntry> outEntries,
            List<PlayerDataRepository.PlayerMetaUpdate> outMetas,
            boolean includeMetaAlways
    ) {
        if (session.dirtyServers.isEmpty()) {
            if (includeMetaAlways) {
                outMetas.add(new PlayerDataRepository.PlayerMetaUpdate(session.uuid, session.username, now, now));
            }
            return;
        }
        for (String srv : session.dirtyServers) {
            long secs = session.savedPerServer.getOrDefault(srv, 0L);
            outEntries.add(new PlayerDataRepository.PlaytimeEntry(session.uuid, srv, secs, now));
        }
        session.dirtyServers.clear();
        outMetas.add(new PlayerDataRepository.PlayerMetaUpdate(session.uuid, session.username, now, now));
    }

    // -------------------------------------------------------------------------
    // Fast Synchronous Lookups (used by TAB Placeholders)
    // -------------------------------------------------------------------------

    public long getCurrentServerPlaytimeSync(Player player) {
        if (player == null) return 0L;
        ActiveSession session = sessions.get(player.getUniqueId());
        if (session == null) return 0L;
        String srv = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (srv.isEmpty()) {
            srv = session.currentServer;
        }
        long now = System.currentTimeMillis();
        synchronized (session) {
            return session.getServerSecondsLocked(srv, now);
        }
    }

    public long getTotalPlaytimeSync(UUID uuid) {
        if (uuid == null) return 0L;
        ActiveSession session = sessions.get(uuid);
        if (session == null) return 0L;
        long now = System.currentTimeMillis();
        synchronized (session) {
            return session.getTotalSecondsLocked(now);
        }
    }

    // -------------------------------------------------------------------------
    // Async Snapshot & Offline Lookups
    // -------------------------------------------------------------------------

    public CompletableFuture<PlaytimeSnapshot> getPlaytimeSnapshot(UUID uuid) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(new PlaytimeSnapshot(0L, Map.of()));
        }
        ActiveSession session = sessions.get(uuid);
        if (session != null) {
            long now = System.currentTimeMillis();
            synchronized (session) {
                if (session.dbLoaded) {
                    Map<String, Long> map = session.getAllServerSecondsLocked(now);
                    long total = 0L;
                    for (long v : map.values()) total += v;
                    return CompletableFuture.completedFuture(new PlaytimeSnapshot(total, map));
                }
            }
        }
        return repository.getAllServerPlaytime(uuid).thenApply(dbMap -> {
            Map<String, Long> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            sorted.putAll(dbMap);
            ActiveSession live = sessions.get(uuid);
            if (live != null) {
                long now = System.currentTimeMillis();
                synchronized (live) {
                    Map<String, Long> liveMap = live.getAllServerSecondsLocked(now);
                    liveMap.forEach((srv, secs) -> sorted.merge(srv, secs, Math::max));
                }
            }
            long total = 0L;
            for (long v : sorted.values()) total += v;
            return new PlaytimeSnapshot(total, sorted);
        });
    }

    public CompletableFuture<Optional<UUID>> resolveUuidByName(String username) {
        if (username == null || username.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        Optional<Player> online = server.getPlayer(username);
        if (online.isPresent()) {
            return CompletableFuture.completedFuture(Optional.of(online.get().getUniqueId()));
        }
        return repository.findUuidByUsername(username).thenCompose(dbOpt -> {
            if (dbOpt.isPresent()) {
                return CompletableFuture.completedFuture(dbOpt);
            }
            LuckPerms lp = getLuckPerms();
            if (lp == null) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            return lp.getUserManager().lookupUniqueId(username).thenApply(Optional::ofNullable);
        });
    }

    // -------------------------------------------------------------------------
    // Admin Mutations (/playtimeadmin)
    // -------------------------------------------------------------------------

    public CompletableFuture<Long> addPlaytime(UUID uuid, String username, String serverName, long deltaSeconds) {
        return mutatePlaytime(uuid, username, serverName, deltaSeconds, false);
    }

    public CompletableFuture<Long> subtractPlaytime(UUID uuid, String username, String serverName, long deltaSeconds) {
        return mutatePlaytime(uuid, username, serverName, -Math.abs(deltaSeconds), false);
    }

    public CompletableFuture<Long> setPlaytime(UUID uuid, String username, String serverName, long exactSeconds) {
        return mutatePlaytime(uuid, username, serverName, Math.max(0L, exactSeconds), true);
    }

    private CompletableFuture<Long> mutatePlaytime(
            UUID uuid,
            String username,
            String serverName,
            long amount,
            boolean exactSet
    ) {
        String srv = normalizeServer(serverName);
        if (uuid == null || srv.isEmpty()) {
            return CompletableFuture.completedFuture(0L);
        }

        ActiveSession session = sessions.get(uuid);
        if (session != null) {
            long now = System.currentTimeMillis();
            long newValue;
            boolean loaded;
            synchronized (session) {
                session.foldElapsedLocked(now);
                loaded = session.dbLoaded;
                if (loaded) {
                    long current = session.savedPerServer.getOrDefault(srv, 0L);
                    newValue = exactSet ? Math.max(0L, amount) : Math.max(0L, current + amount);
                    session.savedPerServer.put(srv, newValue);
                    session.dirtyServers.remove(srv);
                } else {
                    if (exactSet) {
                        newValue = Math.max(0L, amount);
                        session.adminOverrideBeforeLoad.put(srv, newValue);
                        session.adminDeltaBeforeLoad.remove(srv);
                    } else {
                        long curDelta = session.adminDeltaBeforeLoad.getOrDefault(srv, 0L);
                        session.adminDeltaBeforeLoad.put(srv, curDelta + amount);
                        newValue = Math.max(0L, session.getServerSecondsLocked(srv, now));
                    }
                }
            }
            if (loaded) {
                return repository.setExactServerPlaytime(uuid, srv, newValue, username).thenApply(v -> newValue);
            }
            return CompletableFuture.completedFuture(newValue);
        }

        if (exactSet) {
            long target = Math.max(0L, amount);
            return repository.setExactServerPlaytime(uuid, srv, target, username).thenApply(v -> target);
        }

        return repository.getServerPlaytime(uuid, srv).thenCompose(cur -> {
            long updated = Math.max(0L, cur + amount);
            return repository.setExactServerPlaytime(uuid, srv, updated, username).thenApply(v -> updated);
        });
    }

    public static String normalizeServer(String serverName) {
        return serverName == null ? "" : serverName.trim().toLowerCase(Locale.ROOT);
    }

    private LuckPerms getLuckPerms() {
        if (!server.getPluginManager().isLoaded("luckperms")) {
            return null;
        }
        try {
            return LuckPermsProvider.get();
        } catch (Throwable t) {
            return null;
        }
    }
}
