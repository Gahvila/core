package net.gahvila.gahvilacore.velocity.music;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.music.MusicRecommendationEngine;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.model.SongMetadata;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.MusicStatsRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.particles.ParticleEffectType;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocitySpeakerSoundEmitter;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.node.types.PermissionNode;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Tracks live per-player music listening statistics on Velocity,
 * flushes batched deltas to MariaDB via {@link MusicStatsRepository}, and automatically
 * unlocks the {@code Visualisoija} cosmetic particle via LuckPerms once configured
 * listening milestones are reached.
 */
public class VelocityMusicStatsManager {

    private static final ZoneId FINLAND_ZONE = ZoneId.of("Europe/Helsinki");
    private static final long FLUSH_INTERVAL_SECONDS = 60L;

    public record VisualizerUnlockConfig(
            boolean enabled,
            long requiredListenSeconds,
            int requiredUniqueSongs,
            long requiredPlays,
            String permissionNode
    ) {}

    private static final class PendingSongDelta {
        final String songKey;
        String title;
        String author;
        String album;
        long deltaPlays = 0L;
        long deltaSeconds = 0L;
        long lastPlayedMs = 0L;

        PendingSongDelta(String songKey, String title, String author, String album) {
            this.songKey = songKey;
            this.title = title;
            this.author = author;
            this.album = album;
        }
    }

    private static final class PlayerStatsSession {
        final UUID uuid;
        volatile String username;
        boolean dbLoaded = false;

        // Baseline loaded from DB (updated on each flush)
        long basePersonalSeconds = 0L;
        long baseRadioSeconds = 0L;
        long baseSpeakerHostSeconds = 0L;
        long baseSpeakerListenerSeconds = 0L;
        long baseTotalPlays = 0L;
        int currentStreak = 0;
        int bestStreak = 0;
        int lastListenDay = 0;
        boolean visualizerUnlocked = false;
        boolean unlockGrantDispatched = false;
        final Set<String> heardSongKeys = new HashSet<>();
        final LinkedHashSet<String> likedSongKeys = new LinkedHashSet<>();
        final Deque<String> recentSongKeys = new ArrayDeque<>();
        final Map<String, Long> songPlayCounts = new HashMap<>();

        // Unflushed incremental deltas
        long pendingPersonalSeconds = 0L;
        long pendingRadioSeconds = 0L;
        long pendingSpeakerHostSeconds = 0L;
        long pendingSpeakerListenerSeconds = 0L;
        long pendingPlays = 0L;
        boolean pendingUnlockWrite = false;
        final Map<String, PendingSongDelta> pendingSongs = new HashMap<>();

        // Active track state for honest play-count thresholding
        @Nullable Song lastSongRef = null;
        @Nullable String activeSongKey = null;
        long lastSongTick = -1L;
        int activeSongElapsedSeconds = 0;
        boolean activeSongCounted = false;

        PlayerStatsSession(UUID uuid, String username) {
            this.uuid = uuid;
            this.username = username != null ? username : "";
        }

        synchronized long effectiveTotalSeconds() {
            return basePersonalSeconds + baseRadioSeconds + pendingPersonalSeconds + pendingRadioSeconds;
        }

        synchronized long effectiveTotalPlays() {
            return baseTotalPlays + pendingPlays;
        }

        synchronized int effectiveUniqueSongs() {
            return heardSongKeys.size();
        }

        synchronized boolean isDirty() {
            return pendingPersonalSeconds > 0
                    || pendingRadioSeconds > 0
                    || pendingSpeakerHostSeconds > 0
                    || pendingSpeakerListenerSeconds > 0
                    || pendingPlays > 0
                    || pendingUnlockWrite
                    || !pendingSongs.isEmpty();
        }

        synchronized @Nullable MusicStatsRepository.FlushBatch drainBatch() {
            if (!isDirty()) {
                return null;
            }
            Map<String, MusicStatsRepository.SongDelta> songSnapshot = new HashMap<>(pendingSongs.size());
            for (PendingSongDelta psd : pendingSongs.values()) {
                if (psd.deltaPlays > 0 || psd.deltaSeconds > 0) {
                    songSnapshot.put(psd.songKey, new MusicStatsRepository.SongDelta(
                            psd.songKey, psd.title, psd.author, psd.album,
                            psd.deltaPlays, psd.deltaSeconds, psd.lastPlayedMs
                    ));
                }
            }
            MusicStatsRepository.FlushBatch batch = new MusicStatsRepository.FlushBatch(
                    uuid,
                    username,
                    pendingPersonalSeconds,
                    pendingRadioSeconds,
                    pendingSpeakerHostSeconds,
                    pendingSpeakerListenerSeconds,
                    pendingPlays,
                    currentStreak,
                    bestStreak,
                    lastListenDay,
                    visualizerUnlocked,
                    songSnapshot
            );

            basePersonalSeconds += pendingPersonalSeconds;
            baseRadioSeconds += pendingRadioSeconds;
            baseSpeakerHostSeconds += pendingSpeakerHostSeconds;
            baseSpeakerListenerSeconds += pendingSpeakerListenerSeconds;
            baseTotalPlays += pendingPlays;

            pendingPersonalSeconds = 0L;
            pendingRadioSeconds = 0L;
            pendingSpeakerHostSeconds = 0L;
            pendingSpeakerListenerSeconds = 0L;
            pendingPlays = 0L;
            pendingUnlockWrite = false;
            pendingSongs.clear();

            return batch;
        }
    }

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final VelocityMusicManager musicManager;
    private final @Nullable MariaDbManager dbManager;
    private final @Nullable MusicStatsRepository repository;

    private final Map<UUID, PlayerStatsSession> sessions = new ConcurrentHashMap<>();

    private volatile VisualizerUnlockConfig unlockConfig = new VisualizerUnlockConfig(
            true, 1800L, 10, 15L, ParticleEffectType.VISUALISOIJA.getPermissionNode()
    );

    private ScheduledTask tickTask;
    private ScheduledTask flushTask;

    public VelocityMusicStatsManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            VelocityMusicManager musicManager,
            @Nullable MariaDbManager dbManager
    ) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.musicManager = musicManager;
        this.dbManager = dbManager;
        this.repository = (dbManager != null) ? new MusicStatsRepository(dbManager, logger) : null;
    }

    public void init() {
        reloadConfig();

        if (tickTask != null) tickTask.cancel();
        if (flushTask != null) flushTask.cancel();

        tickTask = server.getScheduler()
                .buildTask(plugin, this::tickOneSecond)
                .delay(1, TimeUnit.SECONDS)
                .repeat(1, TimeUnit.SECONDS)
                .schedule();

        flushTask = server.getScheduler()
                .buildTask(plugin, this::flushAllAsync)
                .delay(FLUSH_INTERVAL_SECONDS, TimeUnit.SECONDS)
                .repeat(FLUSH_INTERVAL_SECONDS, TimeUnit.SECONDS)
                .schedule();

        for (Player player : server.getAllPlayers()) {
            preloadPlayer(player);
        }
    }

    public void reloadConfig() {
        try {
            Yaml cfg = musicManager.getConfig();
            boolean enabled = cfg.getOrDefault("music-stats.visualizer-unlock.enabled", true);
            long reqSeconds = Math.max(0L, cfg.getOrDefault("music-stats.visualizer-unlock.required-listen-seconds", 1800));
            int reqUnique = Math.max(0, cfg.getOrDefault("music-stats.visualizer-unlock.required-unique-songs", 10));
            long reqPlays = Math.max(0L, cfg.getOrDefault("music-stats.visualizer-unlock.required-plays", 15));
            String perm = cfg.getOrDefault("music-stats.visualizer-unlock.permission", ParticleEffectType.VISUALISOIJA.getPermissionNode());
            if (perm == null || perm.isBlank()) {
                perm = ParticleEffectType.VISUALISOIJA.getPermissionNode();
            }
            this.unlockConfig = new VisualizerUnlockConfig(enabled, reqSeconds, reqUnique, reqPlays, perm.trim());
        } catch (Exception e) {
            logger.warn("Failed to load music-stats config, keeping defaults: {}", e.getMessage());
        }
    }

    public VisualizerUnlockConfig getUnlockConfig() {
        return unlockConfig;
    }

    public void preloadPlayer(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        String username = player.getUsername();
        PlayerStatsSession session = sessions.computeIfAbsent(uuid, k -> new PlayerStatsSession(uuid, username));
        session.username = username;

        if (repository == null || !repository.isAvailable() || dbManager == null) {
            synchronized (session) {
                session.dbLoaded = true;
            }
            return;
        }

        dbManager.getExecutor().execute(() -> {
            MusicStatsRepository.LoadedPlayerBaseline baseline = repository.loadBaselineSync(uuid, username);
            MusicStatsRepository.PlayerMusicStats s = baseline.summary();
            synchronized (session) {
                if (!session.dbLoaded) {
                    session.basePersonalSeconds = s.personalSeconds();
                    session.baseRadioSeconds = s.radioSeconds();
                    session.baseSpeakerHostSeconds = s.speakerHostSeconds();
                    session.baseSpeakerListenerSeconds = s.speakerListenerSeconds();
                    session.baseTotalPlays = s.totalPlays();
                    if (s.lastListenDay() >= session.lastListenDay) {
                        session.currentStreak = s.currentStreak();
                        session.lastListenDay = s.lastListenDay();
                    }
                    session.bestStreak = Math.max(session.bestStreak, s.bestStreak());
                    session.visualizerUnlocked = session.visualizerUnlocked || s.visualizerUnlocked();
                    session.heardSongKeys.addAll(baseline.heardSongKeys());
                    // Preserve any likes/recents toggled before DB finished loading
                    if (baseline.likedSongKeys() != null) {
                        for (String lk : baseline.likedSongKeys()) {
                            session.likedSongKeys.add(lk);
                        }
                    }
                    if (baseline.recentSongKeys() != null) {
                        for (String rk : baseline.recentSongKeys()) {
                            if (!session.recentSongKeys.contains(rk) && session.recentSongKeys.size() < 32) {
                                session.recentSongKeys.addLast(rk);
                            }
                        }
                    }
                    if (baseline.songPlayCounts() != null) {
                        for (Map.Entry<String, Long> pc : baseline.songPlayCounts().entrySet()) {
                            session.songPlayCounts.merge(pc.getKey(), pc.getValue(), Long::sum);
                        }
                    }
                    session.dbLoaded = true;
                }
            }
            checkVisualizerUnlock(player, session);
        });
    }

    public void onPlayerDisconnect(UUID uuid) {
        if (uuid == null) return;
        PlayerStatsSession session = sessions.remove(uuid);
        if (session == null || repository == null || !repository.isAvailable() || dbManager == null) {
            return;
        }
        MusicStatsRepository.FlushBatch batch = session.drainBatch();
        if (batch != null) {
            dbManager.getExecutor().execute(() -> repository.flushBatchSync(batch));
        }
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        flushAllSync();
        sessions.clear();
    }

    // =====================================================================
    // Live 1-second tracking loop
    // =====================================================================

    private void tickOneSecond() {
        int todayEpochDay = (int) LocalDate.now(FINLAND_ZONE).toEpochDay();
        long nowMs = System.currentTimeMillis();
        SongPlayer radioPlayer = musicManager.getRadioPlayer();
        boolean radioActive = radioPlayer != null && radioPlayer.isPlaying() && radioPlayer.getCurrentSong() != null;
        Song radioSong = radioActive ? radioPlayer.getCurrentSong() : null;

        for (Player player : server.getAllPlayers()) {
            if (!player.isActive()) continue;
            UUID uuid = player.getUniqueId();
            if (musicManager.isExternallyMuted(uuid)) {
                resetActiveTrack(uuid);
                continue;
            }

            SongPlayer personal = musicManager.getSongPlayer(player);
            boolean personalActive = personal != null && personal.isPlaying() && personal.getCurrentSong() != null;
            boolean usingRadio = !personalActive && radioActive && musicManager.getRadioEnabled(player) && radioSong != null;

            if (!personalActive && !usingRadio) {
                resetActiveTrack(uuid);
                continue;
            }

            PlayerStatsSession session = sessions.computeIfAbsent(uuid, k -> {
                PlayerStatsSession created = new PlayerStatsSession(uuid, player.getUsername());
                if (repository == null || !repository.isAvailable()) {
                    created.dbLoaded = true;
                }
                return created;
            });
            session.username = player.getUsername();

            Song activeSong = personalActive ? personal.getCurrentSong() : radioSong;
            long currentTick = personalActive ? personal.getTick() : radioPlayer.getTick();

            long speakerListenerIncrement = 0L;
            boolean hostingSpeaker = false;
            if (personalActive && personal.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter) {
                hostingSpeaker = true;
                for (AudioListener listener : personal.getListeners().values()) {
                    UUID lUuid = listener.uuid();
                    if (!uuid.equals(lUuid)
                            && !musicManager.isExternallyMuted(lUuid)
                            && speakerEmitter.isListenerInRange(lUuid)) {
                        speakerListenerIncrement++;
                    }
                }
            }

            boolean shouldCheckUnlock;
            synchronized (session) {
                if (personalActive) {
                    session.pendingPersonalSeconds++;
                } else {
                    session.pendingRadioSeconds++;
                }
                if (hostingSpeaker) {
                    session.pendingSpeakerHostSeconds++;
                    session.pendingSpeakerListenerSeconds += speakerListenerIncrement;
                }

                updateStreakLocked(session, todayEpochDay);
                recordActiveSongSecondLocked(session, activeSong, currentTick, nowMs);

                shouldCheckUnlock = session.dbLoaded
                        && !session.visualizerUnlocked
                        && !session.unlockGrantDispatched;
            }

            if (shouldCheckUnlock) {
                checkVisualizerUnlock(player, session);
            }
        }
    }

    private void resetActiveTrack(UUID uuid) {
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) return;
        synchronized (session) {
            session.lastSongRef = null;
            session.activeSongKey = null;
            session.lastSongTick = -1L;
            session.activeSongElapsedSeconds = 0;
            session.activeSongCounted = false;
        }
    }

    private void updateStreakLocked(PlayerStatsSession session, int todayEpochDay) {
        if (session.lastListenDay == todayEpochDay) {
            if (session.currentStreak <= 0) {
                session.currentStreak = 1;
                session.bestStreak = Math.max(session.bestStreak, 1);
            }
            return;
        }
        if (session.lastListenDay == todayEpochDay - 1) {
            session.currentStreak = Math.max(1, session.currentStreak) + 1;
        } else {
            session.currentStreak = 1;
        }
        session.lastListenDay = todayEpochDay;
        if (session.currentStreak > session.bestStreak) {
            session.bestStreak = session.currentStreak;
        }
    }

    private void recordActiveSongSecondLocked(PlayerStatsSession session, Song song, long currentTick, long nowMs) {
        if (song == null) return;
        String songKey = normalizeSongKey(song);
        if (songKey.isEmpty()) return;

        SongMetadata meta = song.getMetadata();
        String title = (meta != null && meta.getTitle() != null && !meta.getTitle().isBlank())
                ? meta.getTitle().trim()
                : songKey;
        String author = resolveArtistName(meta);
        String album = (meta != null && meta.getAlbum() != null) ? meta.getAlbum().trim() : "";

        boolean restarted = (session.lastSongRef != song)
                || !songKey.equals(session.activeSongKey)
                || (session.lastSongTick >= 0 && currentTick + 5 < session.lastSongTick);

        if (restarted) {
            session.lastSongRef = song;
            session.activeSongKey = songKey;
            session.activeSongElapsedSeconds = 0;
            session.activeSongCounted = false;
            pushRecentLocked(session, songKey);
        }
        session.lastSongTick = currentTick;
        session.activeSongElapsedSeconds++;

        session.heardSongKeys.add(songKey);
        PendingSongDelta psd = session.pendingSongs.computeIfAbsent(
                songKey, k -> new PendingSongDelta(songKey, title, author, album)
        );
        psd.title = title;
        if (!author.isEmpty()) psd.author = author;
        if (!album.isEmpty()) psd.album = album;
        psd.deltaSeconds++;
        psd.lastPlayedMs = nowMs;

        int durationSecs = getSongDurationSeconds(song);
        int thresholdSecs = durationSecs > 0 ? Math.min(25, Math.max(8, durationSecs / 2)) : 20;
        if (!session.activeSongCounted && session.activeSongElapsedSeconds >= thresholdSecs) {
            session.activeSongCounted = true;
            session.pendingPlays++;
            psd.deltaPlays++;
        }
    }

    // =====================================================================
    // Visualisoija particle milestone auto-unlock via LuckPerms
    // =====================================================================

    private void checkVisualizerUnlock(Player player, PlayerStatsSession session) {
        VisualizerUnlockConfig cfg = this.unlockConfig;
        if (!cfg.enabled()) return;

        long totalSecs;
        long totalPlays;
        int uniqueSongs;
        synchronized (session) {
            if (!session.dbLoaded || session.visualizerUnlocked || session.unlockGrantDispatched) {
                return;
            }
            totalSecs = session.effectiveTotalSeconds();
            totalPlays = session.effectiveTotalPlays();
            uniqueSongs = session.effectiveUniqueSongs();

            if (totalSecs < cfg.requiredListenSeconds()
                    || uniqueSongs < cfg.requiredUniqueSongs()
                    || totalPlays < cfg.requiredPlays()) {
                return;
            }
            session.unlockGrantDispatched = true;
        }

        UUID uuid = player.getUniqueId();
        boolean alreadyHasPerm = player.hasPermission(cfg.permissionNode());

        CompletableFuture<Boolean> grantFuture = alreadyHasPerm
                ? CompletableFuture.completedFuture(false)
                : grantLuckPermsPermission(uuid, cfg.permissionNode());

        grantFuture.whenComplete((newlyGranted, err) -> {
            if (err != null) {
                logger.warn("Failed to grant {} to {}: {}", cfg.permissionNode(), player.getUsername(), err.getMessage());
                synchronized (session) {
                    session.unlockGrantDispatched = false;
                }
                return;
            }
            synchronized (session) {
                session.visualizerUnlocked = true;
                session.pendingUnlockWrite = true;
            }
            flushSessionAsync(session);

            if (Boolean.TRUE.equals(newlyGranted) && player.isActive()) {
                Language lang = GahvilaLang.get(player.getUniqueId());
                player.sendMessage(toMM(lang.pick(
                        "Avasit uuden partikkelin: <yellow><b>Visualisoija</b></yellow>! "
                                + "Ota se käyttöön komennolla "
                                + "<hover:show_text:'<gray>Avaa partikkelivalikko</gray>'>"
                                + "<click:run_command:'/particles'><yellow>/particles</yellow></click></hover>.",
                        "You unlocked a new particle: <yellow><b>Visualizer</b></yellow>! "
                                + "Enable it with "
                                + "<hover:show_text:'<gray>Open particle menu</gray>'>"
                                + "<click:run_command:'/particles'><yellow>/particles</yellow></click></hover>."
                )));
                logger.info("Unlocked Visualisoija particle for {} ({}s, {} unique songs, {} plays).",
                        player.getUsername(), totalSecs, uniqueSongs, totalPlays);
            }
        });
    }

    private CompletableFuture<Boolean> grantLuckPermsPermission(UUID uuid, String permissionNode) {
        try {
            LuckPerms lp = LuckPermsProvider.get();
            return lp.getUserManager().modifyUser(uuid, user -> {
                PermissionNode node = PermissionNode.builder(permissionNode).value(true).build();
                user.data().add(node);
            }).thenApply(ignored -> true);
        } catch (Throwable t) {
            logger.warn("LuckPerms unavailable while unlocking '{}' for {}: {}", permissionNode, uuid, t.getMessage());
            return CompletableFuture.completedFuture(false);
        }
    }

    // =====================================================================
    // Queries for /music stats dialogs (flush pending deltas first for live accuracy)
    // =====================================================================

    public CompletableFuture<MusicStatsRepository.PlayerMusicStatsView> loadPlayerStatsAsync(Player player) {
        UUID uuid = player.getUniqueId();
        String name = player.getUsername();
        if (repository == null || !repository.isAvailable() || dbManager == null) {
            return CompletableFuture.completedFuture(buildInMemoryView(uuid, name));
        }
        return CompletableFuture.supplyAsync(() -> {
            PlayerStatsSession session = sessions.get(uuid);
            if (session != null) {
                MusicStatsRepository.FlushBatch batch = session.drainBatch();
                if (batch != null) {
                    repository.flushBatchSync(batch);
                }
            }
            return repository.loadPlayerStatsViewAsync(uuid, name).join();
        }, dbManager.getExecutor());
    }

    public CompletableFuture<Optional<MusicStatsRepository.PlayerMusicStatsView>> loadStatsByUsernameAsync(String targetName) {
        if (targetName == null || targetName.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        // If target is currently online, flush their pending session first
        Optional<Player> online = server.getPlayer(targetName.trim());
        if (online.isPresent()) {
            return loadPlayerStatsAsync(online.get()).thenApply(Optional::of);
        }
        if (repository == null || !repository.isAvailable()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return repository.loadPlayerStatsViewByUsernameAsync(targetName.trim());
    }

    private MusicStatsRepository.PlayerMusicStatsView buildInMemoryView(UUID uuid, String name) {
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) {
            return new MusicStatsRepository.PlayerMusicStatsView(
                    MusicStatsRepository.PlayerMusicStats.empty(uuid, name), List.of(), null, null
            );
        }
        synchronized (session) {
            MusicStatsRepository.PlayerMusicStats summary = new MusicStatsRepository.PlayerMusicStats(
                    uuid,
                    session.username,
                    session.effectiveTotalSeconds(),
                    session.basePersonalSeconds + session.pendingPersonalSeconds,
                    session.baseRadioSeconds + session.pendingRadioSeconds,
                    session.baseSpeakerHostSeconds + session.pendingSpeakerHostSeconds,
                    session.baseSpeakerListenerSeconds + session.pendingSpeakerListenerSeconds,
                    session.effectiveTotalPlays(),
                    session.effectiveUniqueSongs(),
                    session.currentStreak,
                    session.bestStreak,
                    session.lastListenDay,
                    session.visualizerUnlocked
            );
            List<MusicStatsRepository.SongStatEntry> top = new ArrayList<>();
            for (PendingSongDelta psd : session.pendingSongs.values()) {
                top.add(new MusicStatsRepository.SongStatEntry(
                        psd.songKey, psd.title, psd.author, psd.album, psd.deltaPlays, psd.deltaSeconds
                ));
            }
            top.sort((a, b) -> {
                int cmp = Long.compare(b.playCount(), a.playCount());
                return cmp != 0 ? cmp : Long.compare(b.listenSeconds(), a.listenSeconds());
            });
            if (top.size() > 5) {
                top = top.subList(0, 5);
            }
            return new MusicStatsRepository.PlayerMusicStatsView(summary, List.copyOf(top), null, null);
        }
    }

    // =====================================================================
    // Flushing & formatting helpers
    // =====================================================================

    private void flushSessionAsync(PlayerStatsSession session) {
        if (repository == null || !repository.isAvailable() || dbManager == null) return;
        MusicStatsRepository.FlushBatch batch = session.drainBatch();
        if (batch != null) {
            dbManager.getExecutor().execute(() -> repository.flushBatchSync(batch));
        }
    }

    private void flushAllAsync() {
        if (repository == null || !repository.isAvailable() || dbManager == null) return;
        List<MusicStatsRepository.FlushBatch> batches = drainAllBatches();
        if (batches.isEmpty()) return;
        dbManager.getExecutor().execute(() -> {
            for (MusicStatsRepository.FlushBatch batch : batches) {
                repository.flushBatchSync(batch);
            }
        });
    }

    private void flushAllSync() {
        if (repository == null || !repository.isAvailable()) return;
        for (MusicStatsRepository.FlushBatch batch : drainAllBatches()) {
            repository.flushBatchSync(batch);
        }
    }

    private List<MusicStatsRepository.FlushBatch> drainAllBatches() {
        List<MusicStatsRepository.FlushBatch> batches = new ArrayList<>();
        for (PlayerStatsSession session : sessions.values()) {
            MusicStatsRepository.FlushBatch batch = session.drainBatch();
            if (batch != null) {
                batches.add(batch);
            }
        }
        return batches;
    }

    private static void pushRecentLocked(PlayerStatsSession session, String songKey) {
        if (songKey == null || songKey.isEmpty()) return;
        session.recentSongKeys.remove(songKey);
        session.recentSongKeys.addFirst(songKey);
        while (session.recentSongKeys.size() > 32) {
            session.recentSongKeys.removeLast();
        }
    }

    public boolean isLiked(@Nullable UUID uuid, @Nullable Song song) {
        if (uuid == null || song == null) return false;
        String key = normalizeSongKey(song);
        if (key.isEmpty()) return false;
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) return false;
        synchronized (session) {
            return session.likedSongKeys.contains(key);
        }
    }

    /**
     * Toggles the player's like (heart) state for {@code song}, persists asynchronously to MariaDB,
     * and returns the new liked state ({@code true} = now liked).
     */
    public boolean toggleLike(@Nullable Player player, @Nullable Song song) {
        if (player == null || song == null) return false;
        String key = normalizeSongKey(song);
        if (key.isEmpty()) return false;
        UUID uuid = player.getUniqueId();
        PlayerStatsSession session = sessions.computeIfAbsent(uuid, k -> new PlayerStatsSession(uuid, player.getUsername()));
        boolean nowLiked;
        synchronized (session) {
            if (session.likedSongKeys.contains(key)) {
                session.likedSongKeys.remove(key);
                nowLiked = false;
            } else {
                // Re-insert at front so newest likes appear first
                List<String> existing = new ArrayList<>(session.likedSongKeys);
                session.likedSongKeys.clear();
                session.likedSongKeys.add(key);
                session.likedSongKeys.addAll(existing);
                nowLiked = true;
            }
        }
        if (repository != null && repository.isAvailable()) {
            repository.setLikedAsync(uuid, key, nowLiked);
        }
        return nowLiked;
    }

    public List<String> getLikedSongKeys(@Nullable UUID uuid) {
        if (uuid == null) return List.of();
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) return List.of();
        synchronized (session) {
            return List.copyOf(session.likedSongKeys);
        }
    }

    public List<String> getRecentSongKeys(@Nullable UUID uuid) {
        if (uuid == null) return List.of();
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) return List.of();
        synchronized (session) {
            return List.copyOf(session.recentSongKeys);
        }
    }

    public MusicRecommendationEngine.TasteContext getTasteContext(@Nullable UUID uuid, @Nullable Song currentSong) {
        if (uuid == null) return MusicRecommendationEngine.TasteContext.empty(currentSong);
        PlayerStatsSession session = sessions.get(uuid);
        if (session == null) return MusicRecommendationEngine.TasteContext.empty(currentSong);
        synchronized (session) {
            Map<String, Long> counts = new HashMap<>(session.songPlayCounts);
            for (PendingSongDelta psd : session.pendingSongs.values()) {
                if (psd.deltaPlays > 0) {
                    counts.merge(psd.songKey, psd.deltaPlays, Long::sum);
                }
            }
            return new MusicRecommendationEngine.TasteContext(
                    Set.copyOf(session.likedSongKeys),
                    List.copyOf(session.recentSongKeys),
                    counts,
                    currentSong
            );
        }
    }

    public static String normalizeSongKey(Song song) {
        if (song == null) return "";
        SongMetadata meta = song.getMetadata();
        if (meta != null && meta.getTitle() != null && !meta.getTitle().isBlank()) {
            return meta.getTitle().trim().toLowerCase(Locale.ROOT);
        }
        return "";
    }

    private static String resolveArtistName(@Nullable SongMetadata meta) {
        if (meta == null) return "";
        if (meta.getOriginalAuthor() != null && !meta.getOriginalAuthor().isBlank()) {
            return meta.getOriginalAuthor().trim();
        }
        if (meta.getAuthor() != null && !meta.getAuthor().isBlank()) {
            return meta.getAuthor().trim();
        }
        return "";
    }

    private static int getSongDurationSeconds(Song song) {
        if (song == null) return 0;
        return (int) Math.max(0L, Math.round(song.getSongLengthInSeconds()));
    }

    public static int getEffectiveCurrentStreak(int storedStreak, int lastListenDay) {
        if (storedStreak <= 0 || lastListenDay <= 0) return 0;
        int today = (int) LocalDate.now(FINLAND_ZONE).toEpochDay();
        return (today - lastListenDay <= 1) ? storedStreak : 0;
    }

    public static String formatDuration(long totalSeconds) {
        return formatDuration(totalSeconds, Language.FI);
    }

    public static String formatDuration(long totalSeconds, Language language) {
        boolean en = language == Language.EN;
        if (totalSeconds <= 0) return "0min";
        if (totalSeconds < 60) return totalSeconds + "s";
        long totalMinutes = totalSeconds / 60;
        long hours = totalMinutes / 60;
        long minutes = totalMinutes % 60;
        if (hours == 0) {
            return minutes + "min";
        }
        if (hours < 24) {
            return minutes > 0 ? (hours + "h " + minutes + "min") : (hours + "h");
        }
        long days = hours / 24;
        long remHours = hours % 24;
        String dayUnit = en ? "d" : "pv";
        return remHours > 0 ? (days + dayUnit + " " + remHours + "h") : (days + dayUnit);
    }
}
