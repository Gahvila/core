package net.gahvila.gahvilacore.velocity.music;

import de.leonhard.storage.Yaml;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.actionbar.DualLineActionBarComposer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.actionbar.VelocityActionBarManager;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.gahvila.gahvilacore.music.MusicLyricsMode;
import net.gahvila.gahvilacore.music.MusicSorting;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.SongLibraryLoader;
import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.music.engine.events.MusicBeatEvent;
import net.gahvila.gahvilacore.music.engine.events.MusicLyricEvent;
import net.gahvila.gahvilacore.music.engine.gmus.GmusLyricLine;
import net.gahvila.gahvilacore.music.engine.gmus.GmusLyricWord;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocityPacketSoundEmitter;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocitySpeakerSoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.object.ObjectContents;
import net.kyori.adventure.text.object.SpriteObjectContents;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityMusicManager {

    public static final MinecraftChannelIdentifier MUSIC_SYNC_CHANNEL = MinecraftChannelIdentifier.from("gahvila:music_sync");

    private static final int BOSSBAR_MAX_PX = 230;
    private static final int BOSSBAR_ALBUM_MAX_PX = 72;
    private static final Pattern TRAILING_PAREN_PATTERN = Pattern.compile("\\s*(?:\\([^)]*\\)|（[^）]*）)$");

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final PlayerPositionTracker positionTracker;
    private final VelocityPlayerDataService dataService;

    private volatile Yaml cachedConfig;
    private final VelocityPacketSoundEmitter sharedPacketEmitter;
    private final List<Song> songs = new CopyOnWriteArrayList<>();
    private volatile List<Song> listedSongs = List.of();
    private final Map<MusicSorting, List<Song>> sortedSongsCache = new ConcurrentHashMap<>();
    private final Map<String, Song> namedSong = new ConcurrentHashMap<>();
    private volatile List<SongCatalog.AlbumInfo> cachedAlbums = List.of();
    private volatile Map<String, SongCatalog.AlbumInfo> albumsByKey = Map.of();

    public enum QueueAlbumResult {
        STARTED,
        QUEUED,
        BLOCKED
    }

    private final Map<UUID, SongPlayer> playerSongPlayers = new ConcurrentHashMap<>();
    private final Set<UUID> pausedByExternalMute = ConcurrentHashMap.newKeySet();
    private final Set<UUID> radioMutedByExternal = ConcurrentHashMap.newKeySet();
    private final Set<UUID> externallyMutedPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BossBar> progressBars = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> radioBars = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveLyricDisplay> activeLyrics = new ConcurrentHashMap<>();
    private final Set<UUID> worldReadyPlayers = ConcurrentHashMap.newKeySet();

    private record ActiveLyricDisplay(
            SongPlayer sourcePlayer,
            GmusLyricLine line,
            long lineEndUs,
            Component rendered,
            @Nullable Component subtitle,
            long lastSentMs
    ) {}

    private record RenderedLyricFrame(
            GmusLyricLine line,
            long lineEndUs,
            Component actionBarLine1,
            @Nullable Component actionBarSubtitle
    ) {}

    private record BossBarTitleKey(
            Song song,
            long playtimeSec,
            long durationSec,
            boolean playing
    ) {}

    private record LyricFrameKey(
            GmusLyricLine line,
            int activeWordIndex,
            int activeWordBucket,
            int nextWordBucket,
            int secondaryNextBucket,
            int preCueBucket,
            int lineBucket
    ) {}

    private record CachedLyricBuild(
            LyricFrameKey key,
            Component actionBarLine1,
            @Nullable Component actionBarSubtitle
    ) {}

    private static final byte[] BEAT_UTF_PREFIX = {0, 4, 'b', 'e', 'a', 't'};

    private final Map<UUID, Boolean> radioEnabled = new ConcurrentHashMap<>();
    private final Map<UUID, MusicLyricsMode> lyricsModeCache = new ConcurrentHashMap<>();
    private final Map<UUID, BossBarTitleKey> lastProgressBarKeys = new ConcurrentHashMap<>();
    private volatile BossBarTitleKey lastRadioBarKey;
    private final Map<SongPlayer, CachedLyricBuild> lyricBuildCache = new ConcurrentHashMap<>();
    private final Object lyricLoopLock = new Object();
    private volatile ScheduledFuture<?> lyricAnimationTask;
    private final Map<UUID, Integer> lastMenuPage = new ConcurrentHashMap<>();
    private final Map<UUID, PendingBeatFrame> pendingBeatFrames = new ConcurrentHashMap<>();

    private static final class PendingBeatFrame {
        long lastSentMs = 0L;
        float tempo = 18.0f;
        float energy = 0.0f;
        boolean bassKick = false;
        boolean highAccent = false;
        float avgPitch = 1.0f;
        byte speakerSourceFlag = 0;
        boolean dirty = false;
        boolean flushScheduled = false;
        final float[] bands = new float[MusicBeatEvent.SPECTRUM_BANDS];

        synchronized boolean mergeAndShouldFlush(
                long now,
                float tempo,
                float energy,
                boolean bassKick,
                boolean highAccent,
                float avgPitch,
                byte speakerSourceFlag,
                float @Nullable [] incomingBands
        ) {
            this.tempo = tempo;
            if (energy > this.energy) this.energy = energy;
            this.bassKick |= bassKick;
            this.highAccent |= highAccent;
            this.avgPitch = avgPitch;
            this.speakerSourceFlag = speakerSourceFlag;
            this.dirty = true;
            if (incomingBands != null) {
                int len = Math.min(incomingBands.length, this.bands.length);
                for (int i = 0; i < len; i++) {
                    if (incomingBands[i] > this.bands[i]) {
                        this.bands[i] = incomingBands[i];
                    }
                }
            }
            long elapsed = now - lastSentMs;
            // Low-latency flush: 18ms normal ceiling, 10ms for bass kicks
            return elapsed >= 18L || (this.bassKick && elapsed >= 10L);
        }

        synchronized boolean tryScheduleDeferredFlush() {
            if (!dirty || flushScheduled) {
                return false;
            }
            flushScheduled = true;
            return true;
        }

        synchronized boolean snapshotIfDirty(long now, float[] outMeta, boolean[] outFlags, byte[] outBands, byte[] outSpeakerFlag) {
            flushScheduled = false;
            if (!dirty) {
                return false;
            }
            snapshotAndReset(now, outMeta, outFlags, outBands, outSpeakerFlag);
            return true;
        }

        synchronized void snapshotAndReset(long now, float[] outMeta, boolean[] outFlags, byte[] outBands, byte[] outSpeakerFlag) {
            lastSentMs = now;
            dirty = false;
            outMeta[0] = tempo;
            outMeta[1] = energy;
            outMeta[2] = avgPitch;
            outFlags[0] = bassKick;
            outFlags[1] = highAccent;
            outSpeakerFlag[0] = speakerSourceFlag;
            for (int i = 0; i < bands.length; i++) {
                float clamped = Math.max(0.0f, Math.min(1.0f, bands[i]));
                outBands[i] = (byte) Math.round(clamped * 255.0f);
                bands[i] = 0.0f;
            }
            energy = 0.0f;
            bassKick = false;
            highAccent = false;
        }
    }
    private final Map<UUID, PendingConfigPack> pendingConfigPacks = new ConcurrentHashMap<>();
    private final Map<UUID, String> pendingPackNotices = new ConcurrentHashMap<>();
    private final Set<UUID> failedPackThisSession = ConcurrentHashMap.newKeySet();

    private static final class PendingConfigPack {
        final UUID packId;
        final CompletableFuture<Void> future = new CompletableFuture<>();
        final long startedAtMs = System.currentTimeMillis();
        volatile long lastProgressAtMs = System.currentTimeMillis();

        PendingConfigPack(UUID packId) {
            this.packId = packId;
        }
    }

    private record CachedPackConfig(
            String url,
            @Nullable UUID packId,
            byte @Nullable [] hash,
            boolean required,
            long configTimeoutSeconds,
            @Nullable ResourcePackInfo offer
    ) {
        boolean hasUrl() {
            return url != null && !url.isBlank();
        }
    }

    private volatile @Nullable CachedPackConfig cachedPackConfig;

    private SongPlayer radioPlayer;
    private volatile boolean isLoading = false;
    private volatile boolean isLoaded = false;
    private volatile @Nullable VelocityActionBarManager actionBarManager;
    private volatile @Nullable VelocityMusicStatsManager statsManager;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public VelocityMusicManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            PlayerPositionTracker positionTracker,
            VelocityPlayerDataService dataService
    ) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.positionTracker = positionTracker;
        this.dataService = dataService;
        this.sharedPacketEmitter = new VelocityPacketSoundEmitter(server, positionTracker);

        try {
            Files.createDirectories(dataDirectory);
        } catch (IOException ignored) {}

        this.cachedConfig = new Yaml("config.yml", dataDirectory.toString());
        this.cachedPackConfig = buildPackConfig(this.cachedConfig);

        startProgressLoop();
    }

    public GahvilaCoreVelocity getPlugin() {
        return plugin;
    }

    public void setActionBarManager(@Nullable VelocityActionBarManager actionBarManager) {
        this.actionBarManager = actionBarManager;
    }

    public void setStatsManager(@Nullable VelocityMusicStatsManager statsManager) {
        this.statsManager = statsManager;
    }

    public @Nullable VelocityMusicStatsManager getStatsManager() {
        return statsManager;
    }

    public PlayerPositionTracker getPositionTracker() {
        return positionTracker;
    }

    public void registerChannel() {
        server.getChannelRegistrar().register(MUSIC_SYNC_CHANNEL);
    }

    public void onMusicBeat(MusicBeatEvent event) {
        if (event == null || event.player() == null || !event.player().isPlaying()) return;
        Collection<AudioListener> listeners = event.player().getListeners().values();
        if (listeners.isEmpty()) return;

        long now = System.currentTimeMillis();
        float tempo = event.tempo();
        float energy = event.energy();
        boolean bassKick = event.bassKick();
        boolean highAccent = event.highAccent();
        float avgPitch = event.averagePitch();
        float[] incomingBands = event.spectrumBands();
        VelocitySpeakerSoundEmitter speakerEmitter = (event.player().getSoundEmitter() instanceof VelocitySpeakerSoundEmitter se)
                ? se
                : null;
        UUID speakerOwner = speakerEmitter != null ? speakerEmitter.getSpeakerUuid() : null;

        float[] meta = new float[3];
        boolean[] flags = new boolean[2];
        byte[] bandBytes = new byte[MusicBeatEvent.SPECTRUM_BANDS];
        byte[] speakerFlagBuf = new byte[1];

        for (AudioListener listener : listeners) {
            UUID uuid = listener.uuid();
            if (externallyMutedPlayers.contains(uuid)) {
                continue;
            }
            if (speakerEmitter != null && !uuid.equals(speakerOwner) && !speakerEmitter.isListenerInRange(uuid)) {
                continue;
            }
            byte speakerSourceFlag = (byte) (uuid.equals(speakerOwner) ? 1 : 0);
            PendingBeatFrame frame = pendingBeatFrames.computeIfAbsent(uuid, k -> new PendingBeatFrame());
            if (!frame.mergeAndShouldFlush(now, tempo, energy, bassKick, highAccent, avgPitch, speakerSourceFlag, incomingBands)) {
                // Schedule a 1-shot 18ms deferred flush so coalesced beats are never stranded waiting for the next note
                if (frame.tryScheduleDeferredFlush()) {
                    server.getScheduler().buildTask(plugin, () -> flushDeferredBeatFrame(uuid, frame))
                            .delay(18L, TimeUnit.MILLISECONDS)
                            .schedule();
                }
                continue;
            }
            frame.snapshotAndReset(now, meta, flags, bandBytes, speakerFlagBuf);
            dispatchBeatPacket(uuid, meta[0], meta[1], flags[0], flags[1], meta[2], speakerFlagBuf[0], bandBytes);
        }
    }

    private void flushDeferredBeatFrame(UUID uuid, PendingBeatFrame frame) {
        if (externallyMutedPlayers.contains(uuid)) {
            return;
        }
        float[] meta = new float[3];
        boolean[] flags = new boolean[2];
        byte[] bandBytes = new byte[MusicBeatEvent.SPECTRUM_BANDS];
        byte[] speakerFlagBuf = new byte[1];
        if (!frame.snapshotIfDirty(System.currentTimeMillis(), meta, flags, bandBytes, speakerFlagBuf)) {
            return;
        }
        dispatchBeatPacket(uuid, meta[0], meta[1], flags[0], flags[1], meta[2], speakerFlagBuf[0], bandBytes);
    }

    private void dispatchBeatPacket(
            UUID uuid,
            float sendTempo,
            float sendEnergy,
            boolean bass,
            boolean treble,
            float sendPitch,
            byte speakerSourceFlag,
            byte[] bandBytes
    ) {
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null) return;

        byte sendBass = (byte) (bass ? 1 : 0);
        byte sendTreble = (byte) (treble ? 1 : 0);
        byte[] sendBands = bandBytes.clone();

        player.getCurrentServer().ifPresent(serverConn -> {
            byte[] data = new byte[37 + MusicBeatEvent.SPECTRUM_BANDS];
            ByteBuffer buf = ByteBuffer.wrap(data);
            buf.put(BEAT_UTF_PREFIX);
            buf.putLong(uuid.getMostSignificantBits());
            buf.putLong(uuid.getLeastSignificantBits());
            buf.putFloat(sendTempo);
            buf.putFloat(sendEnergy);
            buf.put(sendBass);
            buf.put(sendTreble);
            buf.putFloat(sendPitch);
            buf.put(speakerSourceFlag);
            buf.put(sendBands);

            boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
            if (!sent) {
                serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
            }
        });
    }

    private boolean isActiveSpeakerSource(UUID uuid) {
        if (uuid == null) {
            return false;
        }
        SongPlayer sp = playerSongPlayers.get(uuid);
        return sp != null && sp.isPlaying() && sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter;
    }

    public void sendMusicState(UUID uuid, boolean isPlaying, float tempo, String title) {
        if (uuid == null) return;
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null) return;

        final float clampedTempo = isPlaying ? Math.max(10.0f, Math.min(28.0f, tempo)) : 0.0f;
        final boolean speakerActive = isPlaying && isActiveSpeakerSource(uuid);

        player.getCurrentServer().ifPresent(serverConn -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF("state");
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                out.writeBoolean(isPlaying);
                out.writeFloat(clampedTempo);
                out.writeUTF(title != null ? title : "");
                out.writeBoolean(speakerActive);

                byte[] data = baos.toByteArray();
                boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                if (!sent) {
                    serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                }
            } catch (IOException ignored) {}
        });
    }

    public void syncPackStatus(Player player) {
        if (player == null) return;
        boolean active = InstrumentsPack.isPackActive(player.getUniqueId());
        sendPackStatus(player.getUniqueId(), active);
    }

    public void sendPackStatus(UUID uuid, boolean active) {
        if (uuid == null) return;
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null) return;

        player.getCurrentServer().ifPresent(serverConn -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF("pack_status");
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                out.writeBoolean(active);

                byte[] data = baos.toByteArray();
                boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                if (!sent) {
                    serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                }
            } catch (IOException ignored) {}
        });
    }

    public void stopAll() {
        if (radioPlayer != null) {
            radioPlayer.stop();
        }
        playerSongPlayers.values().forEach(SongPlayer::stop);
        playerSongPlayers.clear();
        activeLyrics.clear();
        lyricBuildCache.clear();
        lastProgressBarKeys.clear();
        lastRadioBarKey = null;
        lyricsModeCache.clear();
        synchronized (lyricLoopLock) {
            if (lyricAnimationTask != null) {
                lyricAnimationTask.cancel(false);
                lyricAnimationTask = null;
            }
        }
        scheduler.shutdownNow();
    }

    public Yaml getConfig() {
        Yaml cfg = this.cachedConfig;
        if (cfg == null) {
            cfg = new Yaml("config.yml", dataDirectory.toString());
            this.cachedConfig = cfg;
        }
        return cfg;
    }

    public void reloadConfig() {
        Yaml reloaded = new Yaml("config.yml", dataDirectory.toString());
        this.cachedConfig = reloaded;
        this.cachedPackConfig = buildPackConfig(reloaded);
        if (this.statsManager != null) {
            this.statsManager.reloadConfig();
        }
    }

    private CachedPackConfig getPackConfig() {
        CachedPackConfig cfg = this.cachedPackConfig;
        if (cfg == null) {
            cfg = buildPackConfig(getConfig());
            this.cachedPackConfig = cfg;
        }
        return cfg;
    }

    private CachedPackConfig buildPackConfig(Yaml config) {
        String packUrl = config.getOrDefault("gahvila-pack-url",
                config.getOrDefault("music-resource-pack-url", ""));
        String url;
        if (packUrl != null && !packUrl.isBlank()) {
            url = packUrl.trim();
        } else {
            String dlUrl = config.getOrDefault("download-server-url", "");
            if (dlUrl != null && !dlUrl.isBlank()) {
                url = dlUrl.endsWith("/") ? dlUrl + "Instruments.zip" : dlUrl + "/Instruments.zip";
            } else {
                url = "";
            }
        }

        boolean required = config.getOrDefault("gahvila-pack-required",
                config.getOrDefault("music-resource-pack-required", false));
        long timeoutSec = Math.max(15L, config.getOrDefault("gahvila-pack-config-timeout-seconds", 90));

        if (url.isBlank()) {
            return new CachedPackConfig("", null, null, required, timeoutSec, null);
        }

        UUID packId = getGahvilaPackId(url);
        String hashHex = config.getOrDefault("gahvila-pack-hash",
                config.getOrDefault("music-resource-pack-hash", ""));
        byte[] hash = parseHexHash(hashHex);
        String prompt = config.getOrDefault("gahvila-pack-prompt",
                config.getOrDefault("music-resource-pack-prompt", "<yellow>Gahvila:</yellow> Lataa Gahvila-paketti parasta pelikokemusta varten."));

        ResourcePackInfo offer = null;
        try {
            var builder = server.createResourcePackBuilder(url).setId(packId);
            if (hash != null) {
                builder.setHash(hash);
            }
            if (prompt != null && !prompt.isBlank()) {
                builder.setPrompt(toMM(prompt));
            }
            builder.setShouldForce(required);
            offer = builder.build();
        } catch (Exception e) {
            logger.warn("Failed to prebuild Gahvila resource pack offer for '{}': {}", url, e.getMessage());
        }
        return new CachedPackConfig(url, packId, hash, required, timeoutSec, offer);
    }

    public String getDownloadUrl() {
        return getConfig().getOrDefault("download-server-url", "");
    }

    public String getDownloadUsername() {
        return getConfig().getOrDefault("download-server-username", "admin");
    }

    public String getDownloadPassword() {
        return getConfig().getOrDefault("download-server-password", "1234");
    }

    public String getEffectiveGahvilaPackUrl() {
        return getPackConfig().url();
    }

    public String getEffectiveMusicResourcePackUrl() {
        return getEffectiveGahvilaPackUrl();
    }

    public boolean isPackRequired() {
        return getPackConfig().required();
    }

    public UUID getGahvilaPackId(String url) {
        return UUID.nameUUIDFromBytes(("gahvila-pack:" + url).getBytes(StandardCharsets.UTF_8));
    }

    public boolean hasAppliedGahvilaPack(Player player) {
        if (player == null) {
            return false;
        }
        CachedPackConfig pack = getPackConfig();
        if (!pack.hasUrl() || pack.packId() == null) {
            return false;
        }
        UUID expectedId = pack.packId();
        byte[] expectedHash = pack.hash();

        for (ResourcePackInfo applied : player.getAppliedResourcePacks()) {
            if (expectedId.equals(applied.getId()) || pack.url().equalsIgnoreCase(applied.getUrl())) {
                if (expectedHash == null || Arrays.equals(applied.getHash(), expectedHash)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean sendGahvilaPack(Player player) {
        if (player == null) {
            return false;
        }
        CachedPackConfig pack = getPackConfig();
        if (!pack.hasUrl() || pack.offer() == null) {
            return false;
        }

        try {
            player.sendResourcePackOffer(pack.offer());
            return true;
        } catch (Exception e) {
            logger.warn("Failed to send Gahvila pack to {}: {}", player.getUsername(), e.getMessage());
            return false;
        }
    }

    /**
     * Initiates resource pack loading during the Velocity configuration phase, holding
     * {@link com.velocitypowered.api.event.player.configuration.PlayerFinishConfigurationEvent}
     * until loading succeeds, fails, is declined, or times out.
     */
    public void beginConfigPackLoad(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        CachedPackConfig pack = getPackConfig();
        if (!pack.hasUrl() || pack.packId() == null) {
            return;
        }
        if (failedPackThisSession.contains(uuid)) {
            return;
        }

        if (hasAppliedGahvilaPack(player)) {
            InstrumentsPack.setPackActive(uuid, true);
            return;
        }

        PendingConfigPack pending = new PendingConfigPack(pack.packId());
        PendingConfigPack previous = pendingConfigPacks.put(uuid, pending);
        if (previous != null) {
            previous.future.complete(null);
        }

        if (!sendGahvilaPack(player)) {
            pendingConfigPacks.remove(uuid, pending);
            pending.future.complete(null);
            return;
        }

        long idleTimeoutMs = pack.configTimeoutSeconds() * 1000L;
        long hardCapMs = Math.max(idleTimeoutMs * 2L, 180_000L);

        AtomicReference<ScheduledTask> watchdogRef = new AtomicReference<>();
        ScheduledTask task = server.getScheduler().buildTask(plugin, () -> {
            if (pending.future.isDone() || !player.isActive()) {
                completeConfigPack(uuid, pending);
                ScheduledTask t = watchdogRef.get();
                if (t != null) t.cancel();
                return;
            }
            long now = System.currentTimeMillis();
            if ((now - pending.lastProgressAtMs) >= idleTimeoutMs || (now - pending.startedAtMs) >= hardCapMs) {
                logger.warn("Timed out waiting for Gahvila pack load during config phase for {}; letting player join.", player.getUsername());
                failedPackThisSession.add(uuid);
                InstrumentsPack.setPackActive(uuid, false);
                sendPackStatus(uuid, false);
                clearPlayerLyrics(uuid, player);
                pendingPackNotices.put(uuid, "<yellow>⚠ Resurssipaketin lataus aikakatkaistiin. Sinut päästettiin palvelimelle ilman pakettia.</yellow>");
                completeConfigPack(uuid, pending);
                ScheduledTask t = watchdogRef.get();
                if (t != null) t.cancel();
            }
        }).repeat(2, TimeUnit.SECONDS).schedule();
        watchdogRef.set(task);
        pending.future.whenComplete((v, ex) -> task.cancel());
    }

    public CompletableFuture<Void> getPendingConfigPackFuture(UUID uuid) {
        PendingConfigPack pending = pendingConfigPacks.get(uuid);
        return pending != null ? pending.future : null;
    }

    public void handleResourcePackStatus(PlayerResourcePackStatusEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        PendingConfigPack pending = pendingConfigPacks.get(uuid);

        if (!matchesGahvilaPack(pending, event.getPackId(), event.getPackInfo())) {
            return;
        }

        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        if (status.isIntermediate()) {
            if (pending != null) {
                pending.lastProgressAtMs = System.currentTimeMillis();
            }
            return;
        }

        if (status == PlayerResourcePackStatusEvent.Status.SUCCESSFUL) {
            failedPackThisSession.remove(uuid);
            pendingPackNotices.remove(uuid);
            InstrumentsPack.setPackActive(uuid, true);
            sendPackStatus(uuid, true);
            completeConfigPack(uuid, pending);
            refreshActiveLyricsForPlayer(player);
            return;
        }

        boolean isLoadFailure = (status != PlayerResourcePackStatusEvent.Status.DECLINED);

        failedPackThisSession.add(uuid);
        InstrumentsPack.setPackActive(uuid, false);
        sendPackStatus(uuid, false);
        clearPlayerLyrics(uuid, player);

        Language lang = GahvilaLang.get(uuid);
        String notice = isLoadFailure
                ? lang.pick(
                        "<yellow>⚠ Resurssipaketin lataus epäonnistui. Sinut päästettiin palvelimelle ilman pakettia.</yellow>",
                        "<yellow>⚠ Resource pack failed to load. You joined without the pack.</yellow>")
                : lang.pick(
                        "<gray>Resurssipaketti hylättiin. Jatkat palvelimella ilman pakettia.</gray>",
                        "<gray>Resource pack declined. Continuing without the pack.</gray>");

        if (pending != null) {
            pendingPackNotices.put(uuid, notice);
            completeConfigPack(uuid, pending);
        } else if (positionTracker.isReady(uuid) && player.isActive()) {
            player.sendMessage(toMM(notice));
        } else {
            pendingPackNotices.put(uuid, notice);
        }
    }

    public void flushPendingPackNotice(Player player) {
        if (player == null || !player.isActive()) {
            return;
        }
        String notice = pendingPackNotices.remove(player.getUniqueId());
        if (notice != null) {
            player.sendMessage(toMM(notice));
        }
    }

    public void clearPackFailure(UUID uuid) {
        if (uuid != null) {
            failedPackThisSession.remove(uuid);
        }
    }

    public void clearPackState(UUID uuid) {
        if (uuid == null) {
            return;
        }
        PendingConfigPack pending = pendingConfigPacks.remove(uuid);
        if (pending != null) {
            pending.future.complete(null);
        }
        pendingPackNotices.remove(uuid);
        failedPackThisSession.remove(uuid);
    }

    private void completeConfigPack(UUID uuid, PendingConfigPack pending) {
        if (pending == null) {
            return;
        }
        pendingConfigPacks.remove(uuid, pending);
        pending.future.complete(null);
    }

    private boolean matchesGahvilaPack(PendingConfigPack pending, UUID eventPackId, ResourcePackInfo packInfo) {
        if (pending != null && (eventPackId == null || pending.packId.equals(eventPackId))) {
            return true;
        }
        CachedPackConfig pack = getPackConfig();
        if (!pack.hasUrl() || pack.packId() == null) {
            return false;
        }
        if (eventPackId != null && pack.packId().equals(eventPackId)) {
            return true;
        }
        return packInfo != null && pack.url().equalsIgnoreCase(packInfo.getUrl());
    }

    public void sendMusicResourcePack(Player player) {
        sendGahvilaPack(player);
    }

    private static byte[] parseHexHash(String hex) {
        if (hex == null || hex.isBlank()) return null;
        String clean = hex.trim().toLowerCase(Locale.ROOT);
        if (clean.length() != 40) return null;
        try {
            byte[] bytes = new byte[20];
            for (int i = 0; i < 20; i++) {
                int index = i * 2;
                bytes[i] = (byte) Integer.parseInt(clean.substring(index, index + 2), 16);
            }
            return bytes;
        } catch (Exception e) {
            return null;
        }
    }

    public List<Song> getSongs() {
        return listedSongs;
    }

    public List<Song> getSongsSorted(Player player) {
        MusicSorting sorting = getSorting(player);
        return sortedSongsCache.getOrDefault(sorting, listedSongs);
    }

    private void rebuildSongCaches() {
        List<Song> listed = songs.stream().filter(this::isNotUnlisted).toList();
        this.listedSongs = listed;
        for (MusicSorting sorting : MusicSorting.values()) {
            Comparator<Song> comparator = switch (sorting) {
                case ALPHABETICAL -> Comparator.comparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
                case ARTIST -> Comparator.comparing(this::getSongArtist, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(s -> s.getMetadata().getAlbum(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparingInt(s -> {
                            int tn = s.getMetadata().getTrackNumber();
                            return tn > 0 ? tn : Integer.MAX_VALUE;
                        })
                        .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
                case LENGTH -> Comparator.comparingDouble(Song::getSongLengthInSeconds)
                        .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
                case DATE_ADDED -> Comparator.comparingLong((Song s) -> s.getMetadata().getFileTime()).reversed()
                        .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            };
            sortedSongsCache.put(sorting, listed.stream().sorted(comparator).toList());
        }
        List<SongCatalog.AlbumInfo> albums = SongCatalog.buildAlbums(listed);
        Map<String, SongCatalog.AlbumInfo> byKey = new HashMap<>(albums.size() * 2 + 1);
        for (SongCatalog.AlbumInfo album : albums) {
            byKey.put(album.key(), album);
        }
        this.cachedAlbums = albums;
        this.albumsByKey = Map.copyOf(byKey);
    }

    public List<SongCatalog.AlbumInfo> getAlbums() {
        return cachedAlbums;
    }

    public @Nullable SongCatalog.AlbumInfo getAlbumForSong(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) {
            return null;
        }
        String album = song.getMetadata().getAlbum();
        if (album == null || album.isBlank()) {
            return null;
        }
        return albumsByKey.get(album.trim().toLowerCase(Locale.ROOT));
    }

    public @Nullable SongCatalog.AlbumInfo findAlbum(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String clean = query.trim().toLowerCase(Locale.ROOT);
        SongCatalog.AlbumInfo exact = albumsByKey.get(clean);
        if (exact != null) {
            return exact;
        }
        for (SongCatalog.AlbumInfo album : cachedAlbums) {
            if (album.name().toLowerCase(Locale.ROOT).startsWith(clean)) {
                return album;
            }
        }
        for (SongCatalog.AlbumInfo album : cachedAlbums) {
            if (album.name().toLowerCase(Locale.ROOT).contains(clean)) {
                return album;
            }
        }
        for (SongCatalog.AlbumInfo album : cachedAlbums) {
            if (!album.primaryArtist().isBlank()
                    && album.primaryArtist().toLowerCase(Locale.ROOT).contains(clean)) {
                return album;
            }
        }
        return null;
    }

    public List<SongCatalog.AlbumInfo> searchAlbums(@Nullable String query) {
        List<SongCatalog.AlbumInfo> all = cachedAlbums;
        if (query == null || query.isBlank()) {
            return all;
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        record ScoredAlbum(SongCatalog.AlbumInfo album, int score) {}
        List<ScoredAlbum> matches = new ArrayList<>();
        for (SongCatalog.AlbumInfo album : all) {
            String lowerName = album.name().toLowerCase(Locale.ROOT);
            String lowerArtist = album.primaryArtist().toLowerCase(Locale.ROOT);
            int score;
            if (lowerName.equals(q)) {
                score = 0;
            } else if (lowerName.startsWith(q)) {
                score = 1;
            } else if (containsWordPrefix(lowerName, q)) {
                score = 2;
            } else if (lowerName.contains(q)) {
                score = 3;
            } else if (!lowerArtist.isBlank() && lowerArtist.startsWith(q)) {
                score = 4;
            } else if (!lowerArtist.isBlank() && lowerArtist.contains(q)) {
                score = 5;
            } else {
                continue;
            }
            matches.add(new ScoredAlbum(album, score));
        }
        matches.sort(Comparator.comparingInt(ScoredAlbum::score)
                .thenComparing(m -> m.album().name(), String.CASE_INSENSITIVE_ORDER));
        return matches.stream().map(ScoredAlbum::album).toList();
    }

    private static boolean containsWordPrefix(String text, String prefix) {
        int idx = 0;
        while ((idx = text.indexOf(prefix, idx)) != -1) {
            if (idx == 0 || !Character.isLetterOrDigit(text.charAt(idx - 1))) {
                return true;
            }
            idx++;
        }
        return false;
    }

    public String formatAlbumTrackFraction(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) {
            return "";
        }
        SongCatalog.AlbumInfo album = getAlbumForSong(song);
        if (album != null) {
            return album.formatTrackFraction(song);
        }
        int tn = song.getMetadata().getTrackNumber();
        return tn > 0 ? String.valueOf(tn) : "";
    }

    public String formatAlbumChatSuffix(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) {
            return "";
        }
        String albumName = song.getMetadata().getAlbum();
        if (albumName == null || albumName.isBlank()) {
            return "";
        }
        String fraction = formatAlbumTrackFraction(song);
        String fracPart = fraction.isEmpty() ? "" : " <dark_gray>#" + fraction + "</dark_gray>";
        return " <dark_gray>•</dark_gray> <gray>💿 " + escapeMm(albumName.trim()) + "</gray>" + fracPart;
    }

    public static String escapeMm(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return MiniMessage.miniMessage().escapeTags(text);
    }

    public String getSongArtist(Song song) {
        if (song == null) return "";
        String orig = song.getMetadata().getOriginalAuthor();
        if (orig != null && !orig.isBlank()) {
            return orig.trim();
        }
        String author = song.getMetadata().getAuthor();
        if (author != null && !author.isBlank()) {
            return author.trim();
        }
        return "";
    }

    public Song getSong(String title) {
        if (title == null) return null;
        Song song = namedSong.get(title);
        if (song != null && isNotUnlisted(song)) {
            return song;
        }
        return null;
    }

    public Song getUnlistedSong(String title) {
        if (title == null) return null;
        return namedSong.get(title);
    }

    public Song findSong(String query) {
        if (query == null || query.isBlank()) return null;
        String cleanQuery = query.trim();

        // 1. Direct exact title lookup (fast path, handles unlisted if exact title)
        Song exact = namedSong.get(cleanQuery);
        if (exact != null) {
            return exact;
        }

        // 2. Case-insensitive exact title match among listed songs
        for (Song song : getSongs()) {
            if (song.getMetadata().getTitle().equalsIgnoreCase(cleanQuery)) {
                return song;
            }
        }

        // 3. Ranked search taking artist and multi-word queries into account
        List<Song> ranked = searchSongs(cleanQuery);
        return ranked.isEmpty() ? null : ranked.get(0);
    }

    public List<Song> searchSongs(String query) {
        if (query == null || query.isBlank()) {
            return getSongs();
        }

        String q = query.trim().toLowerCase(Locale.ROOT);
        String[] tokens = q.split("[\\s\\-_]+");

        record ScoredSong(Song song, int score, int lengthDiff) implements Comparable<ScoredSong> {
            @Override
            public int compareTo(ScoredSong o) {
                int cmp = Integer.compare(o.score, this.score);
                if (cmp != 0) return cmp;
                String a1 = this.song.getMetadata().getAlbum();
                String a2 = o.song.getMetadata().getAlbum();
                if (!a1.isBlank() && a1.equalsIgnoreCase(a2)) {
                    int t1 = this.song.getMetadata().getTrackNumber();
                    int t2 = o.song.getMetadata().getTrackNumber();
                    int k1 = t1 > 0 ? t1 : Integer.MAX_VALUE;
                    int k2 = t2 > 0 ? t2 : Integer.MAX_VALUE;
                    int tCmp = Integer.compare(k1, k2);
                    if (tCmp != 0) return tCmp;
                }
                int diffCmp = Integer.compare(this.lengthDiff, o.lengthDiff);
                if (diffCmp != 0) return diffCmp;
                return this.song.getMetadata().getTitle().compareToIgnoreCase(o.song.getMetadata().getTitle());
            }
        }

        List<ScoredSong> matches = new ArrayList<>();

        for (Song song : getSongs()) {
            String title = song.getMetadata().getTitle().toLowerCase(Locale.ROOT);
            String origAuthor = song.getMetadata().getOriginalAuthor().toLowerCase(Locale.ROOT);
            String author = song.getMetadata().getAuthor().toLowerCase(Locale.ROOT);
            String album = song.getMetadata().getAlbum().toLowerCase(Locale.ROOT);
            String artist = getSongArtist(song).toLowerCase(Locale.ROOT);

            String combinedArtistTitle = (artist + " - " + title).trim();
            String combinedTitleArtist = (title + " - " + artist).trim();
            String combinedSpace = (artist + " " + title).trim();

            int score = 0;

            // Exact matches
            if (title.equals(q)) {
                score = 1000;
            } else if (combinedArtistTitle.equals(q) || combinedTitleArtist.equals(q) || combinedSpace.equals(q)) {
                score = 950;
            } else if (origAuthor.equals(q)) {
                score = 900;
            } else if (author.equals(q)) {
                score = 880;
            } else if (!album.isBlank() && album.equals(q)) {
                score = 860;
            }
            // Prefix matches
            else if (title.startsWith(q)) {
                score = 800;
            } else if (combinedArtistTitle.startsWith(q) || combinedSpace.startsWith(q)) {
                score = 780;
            } else if (origAuthor.startsWith(q)) {
                score = 750;
            } else if (author.startsWith(q)) {
                score = 720;
            } else if (!album.isBlank() && album.startsWith(q)) {
                score = 710;
            }
            // Word boundary matches
            else if (containsWordStartingWith(title, q)) {
                score = 700;
            } else if (containsWordStartingWith(origAuthor, q) || containsWordStartingWith(author, q) || containsWordStartingWith(album, q)) {
                score = 650;
            }
            // Substring matches
            else if (title.contains(q)) {
                score = 600;
            } else if (origAuthor.contains(q)) {
                score = 550;
            } else if (author.contains(q)) {
                score = 520;
            } else if (!album.isBlank() && album.contains(q)) {
                score = 510;
            } else if (combinedArtistTitle.contains(q)) {
                score = 500;
            }

            // Multi-token matching
            if (tokens.length > 1) {
                int tokenScore = calculateTokenScore(tokens, title, origAuthor, author);
                if (tokenScore > 0) {
                    score = Math.max(score, tokenScore);
                }
            } else if (score == 0 && q.length() >= 4) {
                // Fuzzy matching for slight typos
                int distTitle = minLevenshteinAgainstWords(title, q);
                int distArtist = minLevenshteinAgainstWords(origAuthor, q);
                int bestDist = Math.min(distTitle, distArtist);
                if (bestDist <= 2) {
                    score = 300 - (bestDist * 50);
                }
            }

            if (score > 0) {
                int lengthDiff = Math.abs(title.length() - q.length());
                matches.add(new ScoredSong(song, score, lengthDiff));
            }
        }

        Collections.sort(matches);
        return matches.stream().map(ScoredSong::song).collect(Collectors.toList());
    }

    private static boolean containsWordStartingWith(String text, String prefix) {
        if (text == null || text.isBlank() || prefix == null || prefix.isBlank()) return false;
        String[] words = text.split("[\\s\\-_,.]+");
        for (String w : words) {
            if (w.startsWith(prefix)) return true;
        }
        return false;
    }

    private static int calculateTokenScore(String[] tokens, String titleLower, String origLower, String authorLower) {
        if (tokens.length == 0) return 0;
        int matchedTokens = 0;
        int titleMatches = 0;
        int artistMatches = 0;

        for (String token : tokens) {
            if (token.isBlank()) continue;
            boolean inTitle = titleLower.contains(token);
            boolean inArtist = origLower.contains(token) || authorLower.contains(token);
            if (inTitle || inArtist) {
                matchedTokens++;
                if (inTitle) titleMatches++;
                if (inArtist) artistMatches++;
            }
        }

        if (matchedTokens == tokens.length) {
            int bonus = (titleMatches > 0 && artistMatches > 0) ? 100 : 0;
            return 500 + bonus + (titleMatches * 50) + (artistMatches * 30);
        }
        return 0;
    }

    private static int minLevenshteinAgainstWords(String target, String query) {
        if (target == null || target.isBlank()) return 999;
        int min = levenshteinDistance(target, query);
        String[] words = target.split("[\\s\\-_,.]+");
        for (String word : words) {
            if (!word.isBlank()) {
                min = Math.min(min, levenshteinDistance(word, query));
            }
        }
        return min;
    }

    private static int levenshteinDistance(String s1, String s2) {
        int[] costs = new int[s2.length() + 1];
        for (int j = 0; j <= s2.length(); j++) {
            costs[j] = j;
        }
        for (int i = 1; i <= s1.length(); i++) {
            costs[0] = i;
            int nw = i - 1;
            for (int j = 1; j <= s2.length(); j++) {
                int cj = Math.min(1 + Math.min(costs[j], costs[j - 1]),
                        s1.charAt(i - 1) == s2.charAt(j - 1) ? nw : nw + 1);
                nw = costs[j];
                costs[j] = cj;
            }
        }
        return costs[s2.length()];
    }

    public boolean isNotUnlisted(Song song) {
        return song != null && !song.isUnlisted();
    }

    public SongPlayer getSongPlayer(Player player) {
        return playerSongPlayers.get(player.getUniqueId());
    }

    public SongPlayer getRadioPlayer() {
        return radioPlayer;
    }

    public boolean getRadioEnabled(Player player) {
        return radioEnabled.getOrDefault(player.getUniqueId(), false);
    }

    public boolean isPackEnabled(UUID uuid) {
        if (uuid == null) return false;
        if (InstrumentsPack.isPackActive(uuid)) {
            return true;
        }
        if (plugin.getProfileManager() == null) {
            return true;
        }
        return plugin.getProfileManager().isGahvilaPackEnabled(uuid);
    }

    public boolean isPackActiveForLyrics(Player player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (plugin.getProfileManager() != null && !plugin.getProfileManager().isGahvilaPackEnabled(uuid)) {
            return false;
        }
        String packUrl = getEffectiveGahvilaPackUrl();
        if (packUrl != null && !packUrl.isBlank()) {
            if (InstrumentsPack.isPackActive(uuid)) {
                return true;
            }
            if (hasAppliedGahvilaPack(player)) {
                InstrumentsPack.setPackActive(uuid, true);
                return true;
            }
            return false;
        }
        return true;
    }

    public boolean getSavedRadio(Player player) {
        if (player == null) return false;
        return Boolean.TRUE.equals(dataService.getRecord(player.getUniqueId()).musicRadio());
    }

    public void setRadioEnabled(Player player, boolean enabled) {
        setRadioEnabled(player, enabled, true);
    }

    public void setRadioEnabled(Player player, boolean enabled, boolean notify) {
        UUID uuid = player.getUniqueId();
        boolean wasEnabled = getRadioEnabled(player);
        if (wasEnabled == enabled) {
            return;
        }

        Language lang = GahvilaLang.get(uuid);
        if (enabled && !isPackEnabled(uuid)) {
            if (notify) {
                player.sendMessage(toMM(lang.pick(
                        "<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi radiota.</red>",
                        "<red>You don't have the Gahvila pack enabled. Enable it in profile settings (<yellow>/profile</yellow>) to listen to the radio.</red>")));
            }
            return;
        }

        if (enabled && externallyMutedPlayers.contains(uuid)) {
            player.sendMessage(toMM(lang.pick(
                    "<red>Radio on mykistetty pelin aikana!</red>",
                    "<red>Radio is muted during the game!</red>")));
            return;
        }

        radioEnabled.put(uuid, enabled);
        dataService.setMusicRadio(uuid, player.getUsername(), enabled);

        if (enabled) {
            clearSongPlayer(player);
            if (radioPlayer != null) {
                radioPlayer.addListener(new AudioListener(0, uuid, volumeConverter(getVolume(player)) / 100.0f));
                if (radioPlayer.getCurrentSong() != null) {
                    Song rs = radioPlayer.getCurrentSong();
                    sendMusicState(uuid, true, rs.getTempo(radioPlayer.getTick()), rs.getMetadata().getTitle());
                }
            }
            showRadioBar(player);
            refreshActiveLyricsForPlayer(player);
            if (notify) {
                player.sendMessage(toMM(lang.pick("<green>Radio kytketty päälle.", "<green>Radio enabled.")));
            }
        } else {
            if (radioPlayer != null) {
                radioPlayer.removeListener(uuid);
            }
            hideRadioBar(player);
            clearPlayerLyricsForSource(uuid, radioPlayer);
            sendMusicState(uuid, false, 0.0f, "");
            if (notify) {
                player.sendMessage(toMM(lang.pick("<red>Radio sammutettu.", "<red>Radio disabled.")));
            }
        }
    }

    public void removeRadioPlayer(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        radioEnabled.put(uuid, false);
        if (radioPlayer != null) {
            radioPlayer.removeListener(uuid);
        }
        hideRadioBar(player);
        clearPlayerLyricsForSource(uuid, radioPlayer);
    }

    private synchronized void showRadioBar(Player player) {
        UUID uuid = player.getUniqueId();
        hideRadioBar(player);
        boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
        if ((!worldReadyPlayers.contains(uuid) && !isHeld) || !getRadioEnabled(player) || radioPlayer == null) {
            return;
        }
        Song current = radioPlayer.getCurrentSong();
        Component title = current != null
                ? formatSongBarTitle("Radio: ", NamedTextColor.YELLOW, current, radioPlayer.getSongPlaytime(), radioPlayer.getSongDuration(), getAlbumForSong(current))
                : Component.text(GahvilaLang.pick(uuid, "Ladataan radiota...", "Loading radio..."), NamedTextColor.GRAY);
        float progress = (current != null && current.getSongLength() > 0)
                ? Math.min(1.0f, Math.max(0.0f, (float) radioPlayer.getTick() / current.getSongLength()))
                : 0.0f;

        BossBar bar = BossBar.bossBar(title, progress, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        player.showBossBar(bar);
        radioBars.put(uuid, bar);
        if (current != null) {
            lastRadioBarKey = new BossBarTitleKey(current, radioPlayer.getSongPlaytime(), radioPlayer.getSongDuration(), true);
        }
    }

    private synchronized void hideRadioBar(Player player) {
        BossBar old = radioBars.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.hideBossBar(old);
            } catch (Exception ignored) {}
        }
        if (radioBars.isEmpty()) {
            lastRadioBarKey = null;
        }
    }

    private synchronized void showSongBar(Player player, Song song) {
        UUID uuid = player.getUniqueId();
        hideSongBar(player);
        boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
        if ((!worldReadyPlayers.contains(uuid) && !isHeld) || song == null) {
            return;
        }
        SongPlayer sp = playerSongPlayers.get(uuid);
        if (sp == null) {
            return;
        }
        long playtime = sp.getSongPlaytime();
        long duration = sp.getSongDuration();
        float progress = song.getSongLength() > 0
                ? Math.min(1.0f, Math.max(0.0f, (float) sp.getTick() / song.getSongLength()))
                : 0.0f;
        BossBar.Color color = sp.isPlaying() ? BossBar.Color.BLUE : BossBar.Color.RED;
        NamedTextColor prefixColor = sp.isPlaying() ? NamedTextColor.AQUA : NamedTextColor.RED;
        BossBar bar = BossBar.bossBar(
                formatSongBarTitle("♪ ", prefixColor, song, playtime, duration, getAlbumForSong(song)),
                progress,
                color,
                BossBar.Overlay.PROGRESS
        );
        player.showBossBar(bar);
        progressBars.put(uuid, bar);
        lastProgressBarKeys.put(uuid, new BossBarTitleKey(song, playtime, duration, sp.isPlaying()));
    }

    private synchronized void hideSongBar(Player player) {
        UUID uuid = player.getUniqueId();
        lastProgressBarKeys.remove(uuid);
        BossBar old = progressBars.remove(uuid);
        if (old != null) {
            try {
                player.hideBossBar(old);
            } catch (Exception ignored) {}
        }
    }

    public void onPlayerPreSwitch(Player player) {
        worldReadyPlayers.remove(player.getUniqueId());
        hideRadioBar(player);
        hideSongBar(player);
        activeLyrics.remove(player.getUniqueId());
    }

    public void onPlayerWorldReady(Player player) {
        if (player == null || !player.isActive() || player.getCurrentServer().isEmpty()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean newlyReady = worldReadyPlayers.add(uuid);

        if (getSavedRadio(player) && !getRadioEnabled(player) && !playerSongPlayers.containsKey(uuid)) {
            setRadioEnabled(player, true, true);
        } else if (getRadioEnabled(player)) {
            if (radioPlayer != null) {
                float radioVol = volumeConverter(getVolume(player)) / 100.0f;
                AudioListener existing = radioPlayer.getListeners().get(uuid);
                if (existing == null) {
                    radioPlayer.addListener(new AudioListener(0, uuid, radioVol));
                } else {
                    existing.setVolume(radioVol);
                }
            }
            if (newlyReady || !radioBars.containsKey(uuid)) {
                showRadioBar(player);
            }
            if (radioPlayer != null && radioPlayer.getCurrentSong() != null) {
                Song rs = radioPlayer.getCurrentSong();
                sendMusicState(uuid, radioPlayer.isPlaying(), rs.getTempo(radioPlayer.getTick()), rs.getMetadata().getTitle());
            }
        } else {
            SongPlayer sp = playerSongPlayers.get(uuid);
            if (sp != null && sp.getCurrentSong() != null) {
                if (newlyReady || !progressBars.containsKey(uuid)) {
                    showSongBar(player, sp.getCurrentSong());
                }
                sendMusicState(uuid, sp.isPlaying(), sp.getCurrentSong().getTempo(sp.getTick()), sp.getCurrentSong().getMetadata().getTitle());
            }
        }

        syncSpeakerListeners(player);
        addSpeakerListenerIfApplicable(player);
        refreshActiveLyricsForPlayer(player);
    }

    public void onPlayerDisconnect(Player player) {
        UUID uuid = player.getUniqueId();
        worldReadyPlayers.remove(uuid);
        pendingBeatFrames.remove(uuid);
        lastMenuPage.remove(uuid);
        lyricsModeCache.remove(uuid);
        lastProgressBarKeys.remove(uuid);
        activeLyrics.remove(uuid);
        clearSongPlayer(player);
        if (getRadioEnabled(player)) {
            radioEnabled.remove(uuid);
            if (radioPlayer != null) {
                radioPlayer.removeListener(uuid);
            }
        }
        radioBars.remove(uuid);
    }

    public boolean getSpeakerEnabled(Player player) {
        if (player == null) return false;
        return Boolean.TRUE.equals(dataService.getRecord(player.getUniqueId()).musicSpeaker());
    }

    public void setSpeakerEnabled(Player player, boolean enabled) {
        if (player == null) return;
        if (enabled) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            if (pm != null && !pm.isSpeakerEnabled(player.getUniqueId())) {
                dataService.setMusicSpeaker(player.getUniqueId(), player.getUsername(), false);
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Kaiutintila on poistettu käytöstä profiiliasetuksissasi (/profile -> Asetukset).</red>",
                        "<red>Speaker mode is disabled in your profile settings (/profile -> Settings).</red>")));
                return;
            }
        }

        dataService.setMusicSpeaker(player.getUniqueId(), player.getUsername(), enabled);

        SongPlayer sp = getSongPlayer(player);
        if (sp != null && sp.getCurrentSong() != null) {
            createSongPlayer(player, sp.getCurrentSong(), sp.getTick(), sp.isPlaying());
        }
    }

    public boolean toggleSpeakerEnabled(Player player) {
        boolean current = getSpeakerEnabled(player);
        boolean newVal = !current;
        if (newVal) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            if (pm != null && !pm.isSpeakerEnabled(player.getUniqueId())) {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Kaiutintila on poistettu käytöstä profiiliasetuksissasi (/profile -> Asetukset).</red>",
                        "<red>Speaker mode is disabled in your profile settings (/profile -> Settings).</red>")));
                return false;
            }
        }
        setSpeakerEnabled(player, newVal);
        return getSpeakerEnabled(player);
    }

    public void addSpeakerListenerIfApplicable(Player listenerPlayer) {
        if (listenerPlayer == null || externallyMutedPlayers.contains(listenerPlayer.getUniqueId())) return;
        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        if (pm != null && !pm.isSpeakerEnabled(listenerPlayer.getUniqueId())) return;

        String listenerServer = listenerPlayer.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (listenerServer.isBlank()) return;

        for (Map.Entry<UUID, SongPlayer> entry : playerSongPlayers.entrySet()) {
            UUID ownerUuid = entry.getKey();
            if (ownerUuid.equals(listenerPlayer.getUniqueId())) continue;

            Player owner = server.getPlayer(ownerUuid).orElse(null);
            if (owner == null || !owner.isActive()) continue;

            SongPlayer sp = entry.getValue();
            if (!(sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter)) continue;
            if (!getSpeakerEnabled(owner)) continue;

            String ownerServer = owner.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (listenerServer.equalsIgnoreCase(ownerServer) && speakerEmitter.isListenerInRange(listenerPlayer.getUniqueId())) {
                if (!sp.getListeners().containsKey(listenerPlayer.getUniqueId())) {
                    sp.addListener(new AudioListener(0, listenerPlayer.getUniqueId()));
                }
            }
        }
    }

    public void removeSpeakerListenerFromAll(UUID listenerUuid) {
        boolean removedAny = false;
        VelocitySpeakerSoundEmitter lastEmitter = null;
        for (Map.Entry<UUID, SongPlayer> entry : playerSongPlayers.entrySet()) {
            UUID ownerUuid = entry.getKey();
            // NEVER remove the song owner from their own player!
            if (ownerUuid.equals(listenerUuid)) {
                continue;
            }
            SongPlayer sp = entry.getValue();
            if (sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter) {
                if (sp.getListeners().containsKey(listenerUuid)) {
                    removedAny = true;
                    lastEmitter = speakerEmitter;
                }
                sp.removeListener(listenerUuid);
                clearPlayerLyricsForSource(listenerUuid, sp);
            }
        }
        if (removedAny) {
            if (lastEmitter != null && !isPlayerHearingAnyVelocityMusic(listenerUuid)) {
                lastEmitter.stopSound(new AudioListener(0, listenerUuid), null, SoundCategory.RECORDS);
            }
            syncListenerStoppedState(listenerUuid);
        }
    }

    public void syncSpeakerListeners(Player speakerPlayer) {
        UUID ownerUuid = speakerPlayer.getUniqueId();
        SongPlayer sp = getSongPlayer(speakerPlayer);
        if (sp == null || !(sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter)) {
            return;
        }

        // Ensure owner is always a listener in their own player
        if (!sp.getListeners().containsKey(ownerUuid)) {
            sp.addListener(new AudioListener(0, ownerUuid));
        }

        String currentServer = speakerPlayer.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (currentServer.isBlank()) {
            return;
        }

        // Remove listeners that left range, changed worlds/servers, muted, or disabled speaker hearing
        for (UUID listenerUuid : new ArrayList<>(sp.getListeners().keySet())) {
            if (listenerUuid.equals(ownerUuid)) continue;

            Player listener = server.getPlayer(listenerUuid).orElse(null);
            if (listener == null || !listener.isActive()) {
                detachSpeakerListener(sp, speakerEmitter, listenerUuid, false);
                continue;
            }
            String listenerServer = listener.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            boolean eligible = currentServer.equalsIgnoreCase(listenerServer)
                    && !externallyMutedPlayers.contains(listenerUuid)
                    && speakerEmitter.isListenerWithinExitRange(listenerUuid);

            if (!eligible) {
                detachSpeakerListener(sp, speakerEmitter, listenerUuid, true);
            } else if (!speakerEmitter.isListenerInLyricRange(listenerUuid)) {
                // Inside exit hysteresis band (15.0..16.5m) where audio is fading out: hide lyrics immediately
                clearPlayerLyricsForSource(listenerUuid, sp);
            }
        }

        // Add active players who are currently within audible speaker range (same server + same world)
        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        for (Player other : server.getAllPlayers()) {
            UUID otherUuid = other.getUniqueId();
            if (otherUuid.equals(ownerUuid)) continue;
            if (!other.isActive()) continue;
            if (externallyMutedPlayers.contains(otherUuid)) continue;
            if (pm != null && !pm.isSpeakerEnabled(otherUuid)) continue;
            String otherServer = other.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (currentServer.equalsIgnoreCase(otherServer) && speakerEmitter.isListenerInRange(otherUuid)) {
                if (!sp.getListeners().containsKey(otherUuid)) {
                    sp.addListener(new AudioListener(0, otherUuid));
                    if (sp.isPlaying() && speakerEmitter.isListenerInLyricRange(otherUuid)) {
                        refreshActiveLyricsForPlayer(other);
                    }
                }
            }
        }
    }

    private void detachSpeakerListener(
            SongPlayer sp,
            VelocitySpeakerSoundEmitter speakerEmitter,
            UUID listenerUuid,
            boolean stopClientSounds
    ) {
        sp.removeListener(listenerUuid);
        clearPlayerLyricsForSource(listenerUuid, sp);
        if (stopClientSounds && !isPlayerHearingAnyVelocityMusic(listenerUuid)) {
            // Also clear any fire-and-forget / one-shot sustained speaker notes still ringing on client
            speakerEmitter.stopSound(new AudioListener(0, listenerUuid), null, SoundCategory.RECORDS);
        }
        syncListenerStoppedState(listenerUuid);
    }

    private void syncAllSpeakerProximity() {
        if (playerSongPlayers.isEmpty()) return;
        for (Map.Entry<UUID, SongPlayer> entry : playerSongPlayers.entrySet()) {
            SongPlayer sp = entry.getValue();
            if (sp == null || !(sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter)) {
                continue;
            }
            Player owner = server.getPlayer(entry.getKey()).orElse(null);
            if (owner != null && owner.isActive()) {
                syncSpeakerListeners(owner);
            }
        }
    }

    public boolean getAutoEnabled(Player player) {
        if (player == null) return false;
        return Boolean.TRUE.equals(dataService.getRecord(player.getUniqueId()).musicAuto());
    }

    public void setAutoEnabled(Player player, boolean enabled) {
        if (player == null) return;
        dataService.setMusicAuto(player.getUniqueId(), player.getUsername(), enabled);

        SongPlayer sp = getSongPlayer(player);
        if (sp != null && !getSpeakerEnabled(player)) {
            if (enabled) {
                sp.setAlbumSequentialMode(false);
                sp.clearQueue();
                getSongs().forEach(sp::queueSong);
                sp.loopQueue(true);
                sp.shuffleQueue();
            } else {
                sp.setAlbumSequentialMode(false);
                sp.loopQueue(false);
                sp.clearQueue();
            }
        }
    }

    public boolean toggleAutoEnabled(Player player) {
        boolean newVal = !getAutoEnabled(player);
        setAutoEnabled(player, newVal);
        return newVal;
    }

    public boolean getCrossfadeEnabled(Player player) {
        if (player != null) {
            Boolean saved = dataService.getRecord(player.getUniqueId()).musicCrossfade();
            if (saved != null) {
                return saved;
            }
        }
        Yaml cfg = getConfig();
        return !cfg.contains("default-crossfade") || cfg.getBoolean("default-crossfade");
    }

    public void setCrossfadeEnabled(Player player, boolean enabled) {
        if (player == null) return;
        dataService.setMusicCrossfade(player.getUniqueId(), player.getUsername(), enabled);
        SongPlayer sp = getSongPlayer(player);
        if (sp != null) {
            sp.setCrossfade(enabled);
        }
    }

    public boolean toggleCrossfade(Player player) {
        boolean newVal = !getCrossfadeEnabled(player);
        setCrossfadeEnabled(player, newVal);
        return newVal;
    }

    public MusicSorting getSorting(Player player) {
        if (player == null) return MusicSorting.ALPHABETICAL;
        String saved = dataService.getRecord(player.getUniqueId()).musicSorting();
        if (saved == null || saved.isBlank()) {
            return MusicSorting.ALPHABETICAL;
        }
        try {
            return MusicSorting.valueOf(saved.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            return MusicSorting.ALPHABETICAL;
        }
    }

    public void setSorting(Player player, MusicSorting sorting) {
        if (player == null || sorting == null) return;
        dataService.setMusicSorting(player.getUniqueId(), player.getUsername(), sorting.name());
        lastMenuPage.put(player.getUniqueId(), 0);
    }

    public MusicSorting cycleSorting(Player player) {
        MusicSorting current = getSorting(player);
        MusicSorting next = switch (current) {
            case ALPHABETICAL -> MusicSorting.ARTIST;
            case ARTIST -> MusicSorting.LENGTH;
            case LENGTH -> MusicSorting.DATE_ADDED;
            case DATE_ADDED -> MusicSorting.ALPHABETICAL;
        };
        setSorting(player, next);
        return next;
    }

    // -------------------------------------------------------------------------
    // Synced Lyrics (GMUS) settings & live ActionBar renderer
    // -------------------------------------------------------------------------

    public MusicLyricsMode getLyricsMode(UUID uuid) {
        if (uuid == null) return MusicLyricsMode.OFF;
        MusicLyricsMode cached = lyricsModeCache.get(uuid);
        if (cached != null) {
            return cached;
        }
        return lyricsModeCache.computeIfAbsent(
                uuid,
                u -> MusicLyricsMode.fromString(dataService.getRecord(u).musicLyrics())
        );
    }

    public MusicLyricsMode getLyricsMode(Player player) {
        return player == null ? MusicLyricsMode.OFF : getLyricsMode(player.getUniqueId());
    }

    public void setLyricsMode(Player player, MusicLyricsMode mode) {
        if (player == null) return;
        MusicLyricsMode effective = mode != null ? mode : MusicLyricsMode.OFF;
        UUID uuid = player.getUniqueId();
        lyricsModeCache.put(uuid, effective);
        dataService.setMusicLyrics(uuid, player.getUsername(), effective.name());

        clearPlayerLyrics(uuid, player);
        if (effective != MusicLyricsMode.OFF) {
            refreshActiveLyricsForPlayer(player);
        }
    }

    public MusicLyricsMode cycleLyricsMode(Player player) {
        MusicLyricsMode next = getLyricsMode(player).next();
        setLyricsMode(player, next);
        return next;
    }

    public void onMusicLyric(MusicLyricEvent event) {
        if (event == null || event.player() == null) return;
        SongPlayer source = event.player();
        Collection<AudioListener> listeners = source.getListeners().values();
        if (listeners.isEmpty()) return;

        if (event.isClear()) {
            for (AudioListener listener : listeners) {
                clearPlayerLyricsForSource(listener.uuid(), source);
            }
            return;
        }

        GmusLyricLine line = event.line();
        if (line == null) return;

        boolean hasTranslation = line.translation() != null && !line.translation().isBlank();
        Component actionBarLine1 = hasTranslation
                ? formatLyricLine1Component(line, event.activeWordIndex(), event.positionUs(), event.lineEndUs())
                : formatLyricComponent(line, event.activeWordIndex(), event.positionUs(), event.lineEndUs(), false);
        Component actionBarSubtitle = hasTranslation ? formatLyricTranslationComponent(line) : null;

        for (AudioListener listener : listeners) {
            UUID uuid = listener.uuid();
            if (!getLyricsMode(uuid).isEnabled() || externallyMutedPlayers.contains(uuid)) {
                continue;
            }
            if (!isEligibleForLyricSource(uuid, source)) {
                clearPlayerLyricsForSource(uuid, source);
                continue;
            }
            Player player = server.getPlayer(uuid).orElse(null);
            if (player == null || !player.isActive()) {
                continue;
            }
            if (!isPackActiveForLyrics(player)) {
                clearPlayerLyricsForSource(uuid, source);
                continue;
            }
            renderLyricToPlayer(player, source, line, event.lineEndUs(), actionBarLine1, actionBarSubtitle, true);
        }
    }

    public void refreshActiveLyricsForPlayer(Player player) {
        if (player == null || !player.isActive()) return;
        UUID uuid = player.getUniqueId();
        if (!isPackActiveForLyrics(player)) {
            clearPlayerLyrics(uuid, player);
            return;
        }
        if (!getLyricsMode(uuid).isEnabled() || externallyMutedPlayers.contains(uuid)) {
            return;
        }

        SongPlayer activeSource = findPrimaryLyricSource(uuid);
        if (activeSource == null || !activeSource.isPlaying()) {
            return;
        }

        MusicLyricEvent snapshot = activeSource.getActiveLyricSnapshot();
        if (snapshot == null || snapshot.isClear() || snapshot.line() == null) {
            return;
        }

        boolean hasTranslation = snapshot.line().translation() != null && !snapshot.line().translation().isBlank();
        Component rendered = hasTranslation
                ? formatLyricLine1Component(snapshot.line(), snapshot.activeWordIndex(), snapshot.positionUs(), snapshot.lineEndUs())
                : formatLyricComponent(snapshot.line(), snapshot.activeWordIndex(), snapshot.positionUs(), snapshot.lineEndUs(), false);
        Component subtitle = hasTranslation ? formatLyricTranslationComponent(snapshot.line()) : null;
        renderLyricToPlayer(player, activeSource, snapshot.line(), snapshot.lineEndUs(), rendered, subtitle, true);
    }

    private SongPlayer findPrimaryLyricSource(UUID uuid) {
        SongPlayer personal = playerSongPlayers.get(uuid);
        if (personal != null) {
            return personal;
        }
        if (Boolean.TRUE.equals(radioEnabled.get(uuid)) && radioPlayer != null) {
            return radioPlayer;
        }
        for (SongPlayer sp : playerSongPlayers.values()) {
            if (sp.isPlaying()
                    && sp.getListeners().containsKey(uuid)
                    && sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter
                    && speakerEmitter.isListenerInLyricRange(uuid)) {
                return sp;
            }
        }
        return null;
    }

    private boolean isEligibleForLyricSource(UUID uuid, SongPlayer source) {
        if (uuid == null || source == null) return false;
        SongPlayer personal = playerSongPlayers.get(uuid);
        if (personal != null) {
            return source == personal;
        }
        if (Boolean.TRUE.equals(radioEnabled.get(uuid))) {
            return source == radioPlayer;
        }
        if (source == radioPlayer) {
            return false;
        }
        if (source.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter speakerEmitter) {
            return speakerEmitter.isListenerInLyricRange(uuid);
        }
        return true;
    }

    private void renderLyricToPlayer(
            Player player,
            SongPlayer source,
            GmusLyricLine line,
            long lineEndUs,
            Component rendered,
            @Nullable Component subtitle,
            boolean forceSend
    ) {
        UUID uuid = player.getUniqueId();
        if (!isPackActiveForLyrics(player)) {
            clearPlayerLyrics(uuid, player);
            return;
        }
        boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
        if (!worldReadyPlayers.contains(uuid) || isHeld) {
            return;
        }

        long nowMs = System.currentTimeMillis();
        ActiveLyricDisplay prev = activeLyrics.get(uuid);
        boolean textChanged = forceSend || prev == null
                || (rendered != prev.rendered() && !rendered.equals(prev.rendered()))
                || !Objects.equals(subtitle, prev.subtitle());

        if (actionBarManager != null) {
            if (textChanged) {
                actionBarManager.setPersistent(uuid, "music:lyrics", ActionBarPriority.LYRICS, rendered, subtitle);
            }
            activeLyrics.put(uuid, new ActiveLyricDisplay(source, line, lineEndUs, rendered, subtitle, textChanged ? nowMs : prev.lastSentMs()));
        } else {
            boolean keepAliveDue = prev == null || (nowMs - prev.lastSentMs()) >= 1000L;
            if (textChanged || keepAliveDue) {
                Component direct = subtitle != null
                        ? DualLineActionBarComposer.composeDualLine(rendered, subtitle)
                        : rendered;
                try {
                    player.sendActionBar(direct);
                } catch (Exception ignored) {}
                activeLyrics.put(uuid, new ActiveLyricDisplay(source, line, lineEndUs, rendered, subtitle, nowMs));
            } else {
                activeLyrics.put(uuid, new ActiveLyricDisplay(source, line, lineEndUs, prev.rendered(), prev.subtitle(), prev.lastSentMs()));
            }
        }
        ensureLyricAnimationRunning();
    }

    public void clearPlayerLyrics(UUID uuid, Player player) {
        if (uuid == null) return;
        ActiveLyricDisplay previous = activeLyrics.remove(uuid);
        if (actionBarManager != null) {
            actionBarManager.clear(uuid, "music:lyrics");
        }
        Player target = player != null ? player : server.getPlayer(uuid).orElse(null);
        if (target != null) {
            boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
            if (actionBarManager == null && previous != null && target.isActive() && !isHeld) {
                try {
                    target.sendActionBar(Component.empty());
                } catch (Exception ignored) {}
            }
        }
    }

    private void clearPlayerLyricsForSource(UUID uuid, SongPlayer source) {
        if (uuid == null) return;
        ActiveLyricDisplay current = activeLyrics.get(uuid);
        if (current == null) {
            return;
        }
        if (source != null && current.sourcePlayer() != source) {
            return;
        }
        clearPlayerLyrics(uuid, server.getPlayer(uuid).orElse(null));
    }

    // RGB palette for smooth animated karaoke & anticipation gradients
    private static final int VERSE_SUNG_RGB = 0x55F0FF;       // Vibrant aqua
    private static final int VERSE_GLOW_RGB = 0xC8F7FF;       // Bright pale cyan anticipation glow
    private static final int VERSE_IDLE_RGB = 0x7E8694;       // Clean muted slate gray
    private static final int CHORUS_SUNG_RGB = 0xFFD046;      // Warm gold
    private static final int CHORUS_GLOW_RGB = 0xFFF3B8;      // Soft pale gold anticipation glow
    private static final int CHORUS_IDLE_RGB = 0x8F8A82;      // Warm muted gray
    private static final int ACTIVE_WHITE_RGB = 0xFFFFFF;     // Crisp glowing white sweep head
    private static final int LINE_UNREAD_RGB = 0xB8C2D0;      // Crisp light gray ahead of line sweep
    private static final TextColor LYRIC_LINE2_COLOR = NamedTextColor.GRAY;

    private static final Pattern SPRITE_TAG_PATTERN = Pattern.compile(
            "<(?i:sprite):(?:\"([^\"]+)\"|'([^']+)'|([^:>\"'\\s]+))(?::(?:\"([^\"]+)\"|'([^']+)'|([^:>\"'\\s]+)))?>"
    );

    private sealed interface LyricToken permits TextCodePoint, SpriteToken {}

    private record TextCodePoint(int codePoint) implements LyricToken {}

    private record SpriteToken(SpriteObjectContents sprite) implements LyricToken {}

    private static boolean containsSpriteTag(String text) {
        return text != null && text.indexOf('<') >= 0 && text.toLowerCase(Locale.ROOT).contains("<sprite:");
    }

    private static @Nullable SpriteObjectContents parseSpriteMatch(Matcher m) {
        String first = m.group(1) != null ? m.group(1) : (m.group(2) != null ? m.group(2) : m.group(3));
        String second = m.group(4) != null ? m.group(4) : (m.group(5) != null ? m.group(5) : m.group(6));
        if (first == null || first.isEmpty()) {
            return null;
        }
        try {
            if (second != null && !second.isEmpty()) {
                return ObjectContents.sprite(Key.key(first), Key.key(second));
            }
            return ObjectContents.sprite(Key.key(first));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void appendSprite(TextComponent.Builder builder, SpriteObjectContents sprite) {
        builder.append(Component.object(sprite).color(NamedTextColor.WHITE));
    }

    private static void appendLyricSpan(
            TextComponent.Builder builder,
            String text,
            TextColor color,
            TextDecoration... decorations
    ) {
        if (text == null || text.isEmpty()) return;
        if (!containsSpriteTag(text)) {
            builder.append(Component.text(text, color, decorations));
            return;
        }
        Matcher m = SPRITE_TAG_PATTERN.matcher(text);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                builder.append(Component.text(text.substring(last, m.start()), color, decorations));
            }
            SpriteObjectContents sprite = parseSpriteMatch(m);
            if (sprite != null) {
                appendSprite(builder, sprite);
            } else {
                builder.append(Component.text(m.group(), color, decorations));
            }
            last = m.end();
        }
        if (last < text.length()) {
            builder.append(Component.text(text.substring(last), color, decorations));
        }
    }

    private static List<LyricToken> parseLyricTokens(String text) {
        List<LyricToken> tokens = new ArrayList<>();
        Matcher m = SPRITE_TAG_PATTERN.matcher(text);
        int last = 0;
        while (m.find()) {
            if (m.start() > last) {
                appendCodePointTokens(tokens, text, last, m.start());
            }
            SpriteObjectContents sprite = parseSpriteMatch(m);
            if (sprite != null) {
                tokens.add(new SpriteToken(sprite));
            } else {
                appendCodePointTokens(tokens, text, m.start(), m.end());
            }
            last = m.end();
        }
        if (last < text.length()) {
            appendCodePointTokens(tokens, text, last, text.length());
        }
        return tokens;
    }

    private static void appendCodePointTokens(List<LyricToken> tokens, String text, int start, int end) {
        for (int i = start; i < end; ) {
            int cp = text.codePointAt(i);
            tokens.add(new TextCodePoint(cp));
            i += Character.charCount(cp);
        }
    }

    private static int countVisibleTokens(List<LyricToken> tokens) {
        int count = 0;
        for (LyricToken token : tokens) {
            if (token instanceof SpriteToken) {
                count++;
            } else if (token instanceof TextCodePoint tcp && !Character.isWhitespace(tcp.codePoint())) {
                count++;
            }
        }
        return count;
    }

    public static Component formatLyricComponent(GmusLyricLine line, int activeWordIndex) {
        if (line == null) return Component.empty();
        long syntheticEndUs = line.effectiveEndUs(0L, 0L);
        long syntheticNowUs = (line.hasWords() && activeWordIndex >= 0 && activeWordIndex < line.words().size())
                ? line.wordStartUs(activeWordIndex)
                : line.timeUs();
        return formatLyricComponent(line, activeWordIndex, syntheticNowUs, syntheticEndUs);
    }

    /**
     * Renders a synced lyric line with smooth continuous gradient animation:
     * <ul>
     *   <li>Word-by-word karaoke: sweeps a luminous white-to-aqua/gold gradient smoothly across the active word
     *       and animates a directional anticipation pre-glow across the next upcoming word(s) so singers can
     *       visually feel when the next syllable is about to hit.</li>
     *   <li>Line-by-line lyrics: sweeps a smooth left-to-right progress gradient across the entire line.</li>
     * </ul>
     */
    public static Component formatLyricComponent(GmusLyricLine line, int activeWordIndex, long nowUs, long lineEndUs) {
        return formatLyricComponent(line, activeWordIndex, nowUs, lineEndUs, false);
    }

    public static Component formatLyricLine1Component(
            GmusLyricLine line,
            int activeWordIndex,
            long nowUs,
            long lineEndUs
    ) {
        if (line == null) {
            return Component.empty();
        }
        return buildLyricLine1(line, activeWordIndex, nowUs, lineEndUs);
    }

    public static @Nullable Component formatLyricTranslationComponent(GmusLyricLine line) {
        if (line == null || line.translation() == null || line.translation().isBlank()) {
            return null;
        }
        TextComponent.Builder b = Component.text();
        appendLyricSpan(b, line.translation().trim(), LYRIC_LINE2_COLOR, TextDecoration.ITALIC);
        return b.build();
    }

    public static Component formatLyricComponent(
            GmusLyricLine line,
            int activeWordIndex,
            long nowUs,
            long lineEndUs,
            boolean twoLineActionBar
    ) {
        if (line == null) {
            return Component.empty();
        }
        boolean hasTranslation = line.translation() != null && !line.translation().isBlank();
        Component line1 = buildLyricLine1(line, activeWordIndex, nowUs, lineEndUs);

        if (twoLineActionBar && hasTranslation) {
            Component line2 = formatLyricTranslationComponent(line);
            int line1Px = estimateLyricLine1Px(line, activeWordIndex);
            int line2Px = DualLineActionBarComposer.defaultFontStringPx(line.translation().trim(), false);
            return DualLineActionBarComposer.composeDualLine(line1, line1Px, line2, line2Px);
        }
        if (hasTranslation) {
            TextComponent.Builder builder = Component.text().append(line1);
            appendLyricSpan(builder, " (" + line.translation() + ")", NamedTextColor.GRAY, TextDecoration.ITALIC);
            return builder.build();
        }
        return line1;
    }

    private static Component buildLyricLine1(
            GmusLyricLine line,
            int activeWordIndex,
            long nowUs,
            long lineEndUs
    ) {
        TextComponent.Builder line1Builder = Component.text();

        boolean chorus = line.isChorus();
        boolean preCue = nowUs < line.timeUs();
        int sungRgb = chorus ? CHORUS_SUNG_RGB : VERSE_SUNG_RGB;
        int glowRgb = chorus ? CHORUS_GLOW_RGB : VERSE_GLOW_RGB;
        int idleRgb = chorus ? CHORUS_IDLE_RGB : VERSE_IDLE_RGB;

        if (line.speaker() != null && !line.speaker().isBlank()) {
            TextColor speakerColor = resolveSpeakerColor(line.speaker());
            line1Builder.append(Component.text("[" + line.speaker() + "] ", speakerColor));
        } else if (preCue) {
            long untilStartUs = line.timeUs() - nowUs;
            float prefixApproach = clamp01(1.0f - (untilStartUs / 650_000.0f));
            int noteRgb = quantizeRgb(lerpRgb(idleRgb, sungRgb, smoothstep(prefixApproach)));
            line1Builder.append(Component.text("♪ ", TextColor.color(noteRgb)));
        } else {
            line1Builder.append(Component.text("♪ ", TextColor.color(sungRgb)));
        }

        long safeEndUs = Math.max(line.timeUs() + 1L, lineEndUs);

        if (line.hasWords()) {
            List<GmusLyricWord> words = line.words();
            long activeDurUs = (activeWordIndex >= 0 && activeWordIndex < words.size())
                    ? Math.max(1L, line.wordEndUs(activeWordIndex, safeEndUs) - line.wordStartUs(activeWordIndex))
                    : 550_000L;
            long primaryLeadInUs = Math.max(220_000L, Math.min(650_000L, activeDurUs));

            StringBuilder sungBatch = new StringBuilder();
            StringBuilder idleBatch = new StringBuilder();

            for (int i = 0; i < words.size(); i++) {
                String wordText = words.get(i).text();
                if (wordText == null || wordText.isEmpty()) continue;

                if (activeWordIndex >= 0 && i < activeWordIndex) {
                    sungBatch.append(wordText);
                    continue;
                }

                if (!sungBatch.isEmpty()) {
                    appendLyricSpan(line1Builder, sungBatch.toString(), TextColor.color(sungRgb));
                    sungBatch.setLength(0);
                }

                if (i == activeWordIndex) {
                    if (!idleBatch.isEmpty()) {
                        appendLyricSpan(line1Builder, idleBatch.toString(), TextColor.color(idleRgb));
                        idleBatch.setLength(0);
                    }
                    long wStart = line.wordStartUs(i);
                    long wEnd = line.wordEndUs(i, safeEndUs);
                    float wProg = clamp01((nowUs - wStart) / (float) Math.max(1L, wEnd - wStart));
                    appendActiveWordGradient(line1Builder, wordText, wProg, sungRgb, glowRgb);
                    continue;
                }

                long wStart = line.wordStartUs(i);
                long timeUntilUs = wStart - nowUs;
                boolean isImmediateNext = (i == activeWordIndex + 1);
                boolean isSecondaryNext = (i == activeWordIndex + 2);
                long leadWindow = isImmediateNext ? primaryLeadInUs : 280_000L;

                if ((isImmediateNext || isSecondaryNext) && timeUntilUs < leadWindow) {
                    if (!idleBatch.isEmpty()) {
                        appendLyricSpan(line1Builder, idleBatch.toString(), TextColor.color(idleRgb));
                        idleBatch.setLength(0);
                    }
                    float rawApproach = timeUntilUs <= 0L ? 1.0f : clamp01(1.0f - (timeUntilUs / (float) leadWindow));
                    float approach = rawApproach * rawApproach;
                    if (isSecondaryNext) {
                        approach *= 0.45f;
                    }
                    appendAnticipationWordGradient(line1Builder, wordText, approach, idleRgb, glowRgb);
                } else {
                    idleBatch.append(wordText);
                }
            }

            if (!sungBatch.isEmpty()) {
                appendLyricSpan(line1Builder, sungBatch.toString(), TextColor.color(sungRgb));
            }
            if (!idleBatch.isEmpty()) {
                appendLyricSpan(line1Builder, idleBatch.toString(), TextColor.color(idleRgb));
            }
        } else if (line.text() != null && !line.text().isEmpty()) {
            if (preCue) {
                long timeUntilUs = line.timeUs() - nowUs;
                long leadWindow = 600_000L;
                if (timeUntilUs < leadWindow) {
                    float rawApproach = clamp01(1.0f - (timeUntilUs / (float) leadWindow));
                    appendAnticipationWordGradient(line1Builder, line.text(), rawApproach * rawApproach * 0.75f, idleRgb, glowRgb);
                } else {
                    appendLyricSpan(line1Builder, line.text(), TextColor.color(idleRgb));
                }
            } else {
                float lineProg = clamp01((nowUs - line.timeUs()) / (float) Math.max(1L, safeEndUs - line.timeUs()));
                appendLineSweepGradient(line1Builder, line.text(), lineProg, sungRgb, glowRgb, LINE_UNREAD_RGB);
            }
        }

        return line1Builder.build();
    }

    private static int estimateLyricLine1Px(GmusLyricLine line, int activeWordIndex) {
        int px = 0;
        if (line.speaker() != null && !line.speaker().isBlank()) {
            px += DualLineActionBarComposer.defaultFontStringPx("[" + line.speaker() + "] ", false);
        } else {
            px += DualLineActionBarComposer.defaultFontStringPx("♪ ", false);
        }
        if (line.hasWords()) {
            List<GmusLyricWord> words = line.words();
            for (int i = 0; i < words.size(); i++) {
                String w = words.get(i).text();
                if (w != null && !w.isEmpty()) {
                    px += DualLineActionBarComposer.defaultFontStringPx(w, false);
                }
            }
        } else if (line.text() != null && !line.text().isEmpty()) {
            px += DualLineActionBarComposer.defaultFontStringPx(line.text(), false);
        }
        return px;
    }

    private static void appendActiveWordGradient(
            TextComponent.Builder builder,
            String text,
            float progress,
            int sungRgb,
            int glowRgb
    ) {
        int start = 0;
        while (start < text.length()) {
            int cp = text.codePointAt(start);
            if (!Character.isWhitespace(cp)) {
                break;
            }
            start += Character.charCount(cp);
        }
        int end = text.length();
        while (end > start) {
            int cp = text.codePointBefore(end);
            if (!Character.isWhitespace(cp)) {
                break;
            }
            end -= Character.charCount(cp);
        }
        if (start >= end) {
            builder.append(Component.text(text, TextColor.color(sungRgb)));
            return;
        }
        if (start > 0) {
            builder.append(Component.text(text.substring(0, start), TextColor.color(sungRgb)));
        }
        String core = text.substring(start, end);

        if (containsSpriteTag(core)) {
            List<LyricToken> tokens = parseLyricTokens(core);
            int visLen = countVisibleTokens(tokens);
            if (visLen <= 1) {
                int rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(progress) * 0.65f));
                appendLyricSpan(builder, core, TextColor.color(rgb), TextDecoration.UNDERLINED);
            } else {
                int visIdx = 0;
                int runRgb = -1;
                StringBuilder run = new StringBuilder();
                for (LyricToken token : tokens) {
                    if (token instanceof SpriteToken(SpriteObjectContents sprite)) {
                        if (!run.isEmpty()) {
                            builder.append(Component.text(run.toString(), TextColor.color(runRgb), TextDecoration.UNDERLINED));
                            run.setLength(0);
                            runRgb = -1;
                        }
                        appendSprite(builder, sprite);
                        visIdx++;
                        continue;
                    }
                    int cp = ((TextCodePoint) token).codePoint();
                    int rgb;
                    if (Character.isWhitespace(cp)) {
                        rgb = runRgb != -1 ? runRgb : sungRgb;
                    } else {
                        float u = (visIdx + 0.5f) / (float) visLen;
                        visIdx++;
                        float d = u - progress;
                        if (d <= 0.0f) {
                            float trail = clamp01(-d / 0.48f);
                            rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(trail)));
                        } else {
                            float ahead = clamp01(d / 0.48f);
                            rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, glowRgb, smoothstep(ahead)));
                        }
                    }
                    if (runRgb != -1 && rgb != runRgb) {
                        builder.append(Component.text(run.toString(), TextColor.color(runRgb), TextDecoration.UNDERLINED));
                        run.setLength(0);
                    }
                    runRgb = rgb;
                    run.appendCodePoint(cp);
                }
                if (!run.isEmpty()) {
                    builder.append(Component.text(run.toString(), TextColor.color(runRgb), TextDecoration.UNDERLINED));
                }
            }
        } else {
            int[] cps = core.codePoints().toArray();
            int visLen = countVisibleGlyphs(cps);
            if (visLen <= 1) {
                int rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(progress) * 0.65f));
                builder.append(Component.text(core, TextColor.color(rgb), TextDecoration.UNDERLINED));
            } else {
                int visIdx = 0;
                int runRgb = -1;
                StringBuilder run = new StringBuilder();
                for (int cp : cps) {
                    int rgb;
                    if (Character.isWhitespace(cp)) {
                        rgb = runRgb != -1 ? runRgb : sungRgb;
                    } else {
                        float u = (visIdx + 0.5f) / (float) visLen;
                        visIdx++;
                        float d = u - progress;
                        if (d <= 0.0f) {
                            float trail = clamp01(-d / 0.48f);
                            rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(trail)));
                        } else {
                            float ahead = clamp01(d / 0.48f);
                            rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, glowRgb, smoothstep(ahead)));
                        }
                    }
                    if (runRgb != -1 && rgb != runRgb) {
                        builder.append(Component.text(run.toString(), TextColor.color(runRgb), TextDecoration.UNDERLINED));
                        run.setLength(0);
                    }
                    runRgb = rgb;
                    run.appendCodePoint(cp);
                }
                if (!run.isEmpty()) {
                    builder.append(Component.text(run.toString(), TextColor.color(runRgb), TextDecoration.UNDERLINED));
                }
            }
        }

        if (end < text.length()) {
            builder.append(Component.text(text.substring(end), TextColor.color(sungRgb)));
        }
    }

    private static void appendAnticipationWordGradient(
            TextComponent.Builder builder,
            String text,
            float approach,
            int idleRgb,
            int glowRgb
    ) {
        if (approach <= 0.02f) {
            appendLyricSpan(builder, text, TextColor.color(idleRgb));
            return;
        }
        if (containsSpriteTag(text)) {
            List<LyricToken> tokens = parseLyricTokens(text);
            int visLen = countVisibleTokens(tokens);
            if (visLen <= 1) {
                int rgb = quantizeRgb(lerpRgb(idleRgb, glowRgb, smoothstep(approach)));
                appendLyricSpan(builder, text, TextColor.color(rgb));
                return;
            }
            int visIdx = 0;
            int runRgb = -1;
            StringBuilder run = new StringBuilder();
            for (LyricToken token : tokens) {
                if (token instanceof SpriteToken(SpriteObjectContents sprite)) {
                    if (!run.isEmpty()) {
                        builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                        run.setLength(0);
                        runRgb = -1;
                    }
                    appendSprite(builder, sprite);
                    visIdx++;
                    continue;
                }
                int cp = ((TextCodePoint) token).codePoint();
                int rgb;
                if (Character.isWhitespace(cp)) {
                    rgb = runRgb != -1 ? runRgb : idleRgb;
                } else {
                    float u = visIdx / (float) Math.max(1, visLen - 1);
                    visIdx++;
                    // Directional anticipation wave creeping left-to-right across the upcoming word
                    float localGlow = clamp01(approach * 1.45f - u * 0.55f);
                    rgb = quantizeRgb(lerpRgb(idleRgb, glowRgb, smoothstep(localGlow)));
                }
                if (runRgb != -1 && rgb != runRgb) {
                    builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                    run.setLength(0);
                }
                runRgb = rgb;
                run.appendCodePoint(cp);
            }
            if (!run.isEmpty()) {
                builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
            }
            return;
        }

        int[] cps = text.codePoints().toArray();
        int visLen = countVisibleGlyphs(cps);
        if (visLen <= 1) {
            int rgb = quantizeRgb(lerpRgb(idleRgb, glowRgb, smoothstep(approach)));
            builder.append(Component.text(text, TextColor.color(rgb)));
            return;
        }

        int visIdx = 0;
        int runRgb = -1;
        StringBuilder run = new StringBuilder();
        for (int cp : cps) {
            int rgb;
            if (Character.isWhitespace(cp)) {
                rgb = runRgb != -1 ? runRgb : idleRgb;
            } else {
                float u = visIdx / (float) Math.max(1, visLen - 1);
                visIdx++;
                // Directional anticipation wave creeping left-to-right across the upcoming word
                float localGlow = clamp01(approach * 1.45f - u * 0.55f);
                rgb = quantizeRgb(lerpRgb(idleRgb, glowRgb, smoothstep(localGlow)));
            }
            if (runRgb != -1 && rgb != runRgb) {
                builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                run.setLength(0);
            }
            runRgb = rgb;
            run.appendCodePoint(cp);
        }
        if (!run.isEmpty()) {
            builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
        }
    }

    private static void appendLineSweepGradient(
            TextComponent.Builder builder,
            String text,
            float progress,
            int sungRgb,
            int glowRgb,
            int unreadRgb
    ) {
        if (containsSpriteTag(text)) {
            List<LyricToken> tokens = parseLyricTokens(text);
            int visLen = countVisibleTokens(tokens);
            if (visLen <= 1) {
                int rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(progress)));
                appendLyricSpan(builder, text, TextColor.color(rgb));
                return;
            }
            int visIdx = 0;
            int runRgb = -1;
            StringBuilder run = new StringBuilder();
            for (LyricToken token : tokens) {
                if (token instanceof SpriteToken(SpriteObjectContents sprite)) {
                    if (!run.isEmpty()) {
                        builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                        run.setLength(0);
                        runRgb = -1;
                    }
                    appendSprite(builder, sprite);
                    visIdx++;
                    continue;
                }
                int cp = ((TextCodePoint) token).codePoint();
                int rgb;
                if (Character.isWhitespace(cp)) {
                    rgb = runRgb != -1 ? runRgb : unreadRgb;
                } else {
                    float u = (visIdx + 0.5f) / (float) visLen;
                    visIdx++;
                    float d = u - progress;
                    if (d <= 0.0f) {
                        float trail = clamp01(-d / 0.16f);
                        rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(trail)));
                    } else if (d < 0.16f) {
                        float ahead = clamp01(d / 0.16f);
                        rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, glowRgb, smoothstep(ahead)));
                    } else if (d < 0.30f) {
                        float fade = clamp01((d - 0.16f) / 0.14f);
                        rgb = quantizeRgb(lerpRgb(glowRgb, unreadRgb, smoothstep(fade)));
                    } else {
                        rgb = unreadRgb;
                    }
                }
                if (runRgb != -1 && rgb != runRgb) {
                    builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                    run.setLength(0);
                }
                runRgb = rgb;
                run.appendCodePoint(cp);
            }
            if (!run.isEmpty()) {
                builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
            }
            return;
        }

        int[] cps = text.codePoints().toArray();
        int visLen = countVisibleGlyphs(cps);
        if (visLen <= 1) {
            int rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(progress)));
            builder.append(Component.text(text, TextColor.color(rgb)));
            return;
        }

        int visIdx = 0;
        int runRgb = -1;
        StringBuilder run = new StringBuilder();
        for (int cp : cps) {
            int rgb;
            if (Character.isWhitespace(cp)) {
                rgb = runRgb != -1 ? runRgb : unreadRgb;
            } else {
                float u = (visIdx + 0.5f) / (float) visLen;
                visIdx++;
                float d = u - progress;
                if (d <= 0.0f) {
                    float trail = clamp01(-d / 0.16f);
                    rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, sungRgb, smoothstep(trail)));
                } else if (d < 0.16f) {
                    float ahead = clamp01(d / 0.16f);
                    rgb = quantizeRgb(lerpRgb(ACTIVE_WHITE_RGB, glowRgb, smoothstep(ahead)));
                } else if (d < 0.30f) {
                    float fade = clamp01((d - 0.16f) / 0.14f);
                    rgb = quantizeRgb(lerpRgb(glowRgb, unreadRgb, smoothstep(fade)));
                } else {
                    rgb = unreadRgb;
                }
            }
            if (runRgb != -1 && rgb != runRgb) {
                builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
                run.setLength(0);
            }
            runRgb = rgb;
            run.appendCodePoint(cp);
        }
        if (!run.isEmpty()) {
            builder.append(Component.text(run.toString(), TextColor.color(runRgb)));
        }
    }

    private static int countVisibleGlyphs(int[] cps) {
        int count = 0;
        for (int cp : cps) {
            if (!Character.isWhitespace(cp)) count++;
        }
        return count;
    }

    private static float clamp01(float v) {
        return Math.min(1.0f, Math.max(0.0f, v));
    }

    private static float smoothstep(float t) {
        float c = clamp01(t);
        return c * c * (3.0f - 2.0f * c);
    }

    private static int lerpRgb(int rgbA, int rgbB, float t) {
        float c = clamp01(t);
        int rA = (rgbA >> 16) & 0xFF, gA = (rgbA >> 8) & 0xFF, bA = rgbA & 0xFF;
        int rB = (rgbB >> 16) & 0xFF, gB = (rgbB >> 8) & 0xFF, bB = rgbB & 0xFF;
        int r = Math.round(rA + (rB - rA) * c);
        int g = Math.round(gA + (gB - gA) * c);
        int b = Math.round(bA + (bB - bA) * c);
        return (r << 16) | (g << 8) | b;
    }

    private static int quantizeRgb(int rgb) {
        // 4-step channel quantization collapses adjacent identical colors to cut Adventure component count
        int r = Math.min(255, ((rgb >> 16) & 0xFF) + 2) & 0xFC;
        int g = Math.min(255, ((rgb >> 8) & 0xFF) + 2) & 0xFC;
        int b = Math.min(255, (rgb & 0xFF) + 2) & 0xFC;
        return (r << 16) | (g << 8) | b;
    }

    private static TextColor resolveSpeakerColor(String speaker) {
        String lower = speaker.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("miku")) return TextColor.color(0x39C5BB);
        if (lower.contains("teto")) return TextColor.color(0xE84A5F);
        if (lower.contains("rin") || lower.contains("len")) return TextColor.color(0xFFD54F);
        if (lower.contains("luka")) return TextColor.color(0xF48FB1);
        if (lower.contains("neru")) return TextColor.color(0xFFF176);
        if (lower.contains("kaito")) return TextColor.color(0x4FC3F7);
        if (lower.contains("meiko")) return TextColor.color(0xEF5350);
        if (lower.contains("gumi")) return TextColor.color(0x81C784);
        if (lower.equals("ia")) return TextColor.color(0xF8BBD0);
        float hue = (Math.abs(lower.hashCode()) % 360) / 360.0f;
        java.awt.Color rgb = java.awt.Color.getHSBColor(hue, 0.65f, 1.0f);
        return TextColor.color(quantizeRgb(rgb.getRGB() & 0xFFFFFF));
    }

    public int getVolume(Player player) {
        if (player != null) {
            Integer saved = dataService.getRecord(player.getUniqueId()).musicVolume();
            if (saved != null) {
                return Math.max(1, Math.min(10, saved));
            }
        }
        Yaml cfg = getConfig();
        int fallback = cfg.contains("default-volume") ? cfg.getInt("default-volume") : 5;
        return Math.max(1, Math.min(10, fallback));
    }

    public int getPage(Player player) {
        return lastMenuPage.getOrDefault(player.getUniqueId(), 0);
    }

    public void setPage(Player player, int page) {
        lastMenuPage.put(player.getUniqueId(), page);
    }

    public void setVolume(Player player, int vol) {
        if (player == null) return;
        vol = Math.max(1, Math.min(10, vol));
        dataService.setMusicVolume(player.getUniqueId(), player.getUsername(), vol);

        int scaled = volumeConverter(vol);
        SongPlayer sp = getSongPlayer(player);
        if (sp != null) {
            sp.setVolume(scaled);
        }
        if (radioPlayer != null) {
            AudioListener listener = radioPlayer.getListeners().get(player.getUniqueId());
            if (listener != null) {
                listener.setVolume(scaled / 100.0f);
            }
        }
    }

    public int volumeConverter(int volume) {
        return (int) Math.round(10.0 * Math.exp(0.2302585 * volume));
    }

    public void createSongPlayer(Player player, Song song, long tick, boolean playing) {
        boolean speaker = getSpeakerEnabled(player);
        boolean autoShuffle = !speaker && getAutoEnabled(player);
        List<Song> followUpQueue = List.of();
        boolean albumSequential = false;

        if (autoShuffle) {
            followUpQueue = getSongs();
        } else if (!getAutoEnabled(player)) {
            // Auto-continue the remainder of an album in track order (gapless) when Shuffle is OFF
            SongCatalog.AlbumInfo album = getAlbumForSong(song);
            if (album != null && album.trackCount() > 1) {
                int idx = album.indexOf(song);
                if (idx >= 0 && idx + 1 < album.trackCount()) {
                    followUpQueue = album.tracks().subList(idx + 1, album.trackCount());
                    albumSequential = true;
                }
            }
        }

        createSongPlayerInternal(player, song, followUpQueue, tick, playing, autoShuffle, autoShuffle, albumSequential);
    }

    /**
     * Plays an album starting from {@code startIndex} (ordered & gapless when {@code shuffle == false})
     * or plays the entire album in shuffled order when {@code shuffle == true}.
     *
     * @return {@code true} if playback started, {@code false} if blocked (no pack, muted, or empty album).
     */
    public boolean playAlbum(Player player, SongCatalog.AlbumInfo album, int startIndex, boolean shuffle) {
        if (player == null || album == null || album.tracks().isEmpty()) {
            return false;
        }
        List<Song> ordered;
        if (shuffle) {
            ordered = new ArrayList<>(album.tracks());
            Collections.shuffle(ordered);
        } else {
            int clamped = Math.max(0, Math.min(startIndex, album.tracks().size() - 1));
            ordered = album.tracks().subList(clamped, album.tracks().size());
        }
        Song first = ordered.get(0);
        List<Song> rest = ordered.size() > 1 ? ordered.subList(1, ordered.size()) : List.of();
        return createSongPlayerInternal(player, first, rest, 0L, true, false, false, !shuffle);
    }

    /**
     * Plays an arbitrary ordered or shuffled playlist of songs (e.g. Liked Songs or Recommendations).
     */
    public boolean playSongList(Player player, List<Song> tracks, int startIndex, boolean shuffle) {
        if (player == null || tracks == null || tracks.isEmpty()) {
            return false;
        }
        List<Song> ordered;
        if (shuffle) {
            ordered = new ArrayList<>(tracks);
            Collections.shuffle(ordered);
        } else {
            int clamped = Math.max(0, Math.min(startIndex, tracks.size() - 1));
            ordered = new ArrayList<>(tracks.subList(clamped, tracks.size()));
        }
        Song first = ordered.get(0);
        List<Song> rest = ordered.size() > 1 ? ordered.subList(1, ordered.size()) : List.of();
        return createSongPlayerInternal(player, first, rest, 0L, true, false, false, false);
    }

    /**
     * Appends all tracks of an album (in track order, gaplessly) to the player's active queue,
     * or starts playing the album immediately if nothing is currently playing.
     */
    public QueueAlbumResult queueAlbum(Player player, SongCatalog.AlbumInfo album) {
        if (player == null || album == null || album.tracks().isEmpty()) {
            return QueueAlbumResult.BLOCKED;
        }
        if (externallyMutedPlayers.contains(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Musiikkisoitin on mykistetty pelin aikana!</red>",
                    "<red>Music player is muted during the game!</red>")));
            return QueueAlbumResult.BLOCKED;
        }
        if (!isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>",
                    "<red>You don't have the Gahvila pack enabled. Enable it in profile settings (<yellow>/profile</yellow>) to listen to music.</red>")));
            return QueueAlbumResult.BLOCKED;
        }

        SongPlayer existing = getSongPlayer(player);
        if (existing == null || existing.getCurrentSong() == null) {
            return playAlbum(player, album, 0, false) ? QueueAlbumResult.STARTED : QueueAlbumResult.BLOCKED;
        }

        existing.queueSongsPrepared(album.tracks());
        existing.setAlbumSequentialMode(true);
        return QueueAlbumResult.QUEUED;
    }

    private boolean createSongPlayerInternal(
            Player player,
            Song song,
            List<Song> followUpQueue,
            long tick,
            boolean playing,
            boolean loopQueue,
            boolean shuffleQueue,
            boolean albumSequentialMode
    ) {
        if (playing && externallyMutedPlayers.contains(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Musiikkisoitin on mykistetty pelin aikana!</red>",
                    "<red>Music player is muted during the game!</red>")));
            return false;
        }
        if (!isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>",
                    "<red>You don't have the Gahvila pack enabled. Enable it in profile settings (<yellow>/profile</yellow>) to listen to music.</red>")));
            return false;
        }

        clearSongPlayer(player);
        if (getRadioEnabled(player)) {
            setRadioEnabled(player, false, false);
        }

        boolean speaker = getSpeakerEnabled(player);
        var emitter = speaker
                ? new VelocitySpeakerSoundEmitter(server, positionTracker, player.getUniqueId())
                : sharedPacketEmitter;

        SongPlayer songPlayer = new SongPlayer.Builder()
                .soundEmitter(emitter)
                .soundCategory(SoundCategory.RECORDS)
                .volume(volumeConverter(getVolume(player)))
                .transposeNotes(false)
                .build();

        songPlayer.addListener(new AudioListener(0, player.getUniqueId()));

        if (speaker && emitter instanceof VelocitySpeakerSoundEmitter speakerEmitter) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            String serverName = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (!serverName.isBlank()) {
                for (Player other : server.getAllPlayers()) {
                    UUID otherUuid = other.getUniqueId();
                    if (!otherUuid.equals(player.getUniqueId())) {
                        if (externallyMutedPlayers.contains(otherUuid)) continue;
                        if (pm != null && !pm.isSpeakerEnabled(otherUuid)) continue;
                        String otherServer = other.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
                        if (serverName.equalsIgnoreCase(otherServer) && speakerEmitter.isListenerInRange(otherUuid)) {
                            songPlayer.addListener(new AudioListener(0, otherUuid));
                        }
                    }
                }
            }
        }

        songPlayer.prepareSong(song, tick);
        songPlayer.setCrossfade(getCrossfadeEnabled(player));
        songPlayer.setAlbumSequentialMode(albumSequentialMode);
        songPlayer.setMusicBeatListener(this::onMusicBeat);
        songPlayer.setMusicLyricListener(this::onMusicLyric);

        if (followUpQueue != null && !followUpQueue.isEmpty()) {
            songPlayer.queueSongsPrepared(followUpQueue);
        }
        if (loopQueue) {
            songPlayer.loopQueue(true);
        }
        if (shuffleQueue) {
            songPlayer.shuffleQueue();
        }

        // Clean up immediately when song stops/completes
        songPlayer.setSongEndListener(event -> {
            clearSongPlayer(player);
        });

        // Update BossBar when next song in queue starts
        songPlayer.setSongNextListener(event -> {
            Song next = event.getSongPlayer().getCurrentSong();
            if (next != null) {
                UUID uuid = player.getUniqueId();
                if (worldReadyPlayers.contains(uuid)) {
                    BossBar bar = progressBars.get(uuid);
                    if (bar != null) {
                        bar.name(formatSongBarTitle(
                                "♪ ",
                                NamedTextColor.AQUA,
                                next,
                                0L,
                                (long) next.getSongLengthInSeconds(),
                                getAlbumForSong(next)
                        ));
                        bar.progress(0.0f);
                    }
                }
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<white>Nyt soi: ", "<white>Now playing: ")
                        + "<yellow>" + escapeMm(next.getMetadata().getTitle()) + "</yellow>" + formatAlbumChatSuffix(next)));
                sendMusicState(player.getUniqueId(), true, next.getTempo(0), next.getMetadata().getTitle());
            }
        });

        playerSongPlayers.put(player.getUniqueId(), songPlayer);
        if (playing) {
            songPlayer.play();
        }
        showSongBar(player, song);
        sendMusicState(player.getUniqueId(), playing, song.getTempo(tick), song.getMetadata().getTitle());
        return true;
    }

    public void clearSongPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        hideSongBar(player);
        clearPlayerLyrics(uuid, player);
        SongPlayer sp = playerSongPlayers.remove(uuid);
        List<UUID> otherListeners = sp != null ? collectOtherListeners(sp, uuid) : List.of();
        if (sp != null) {
            lyricBuildCache.remove(sp);
            sp.stop();
        }
        sendMusicState(uuid, false, 0.0f, "");
        VelocitySpeakerSoundEmitter speakerEmitter = (sp != null && sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter se) ? se : null;
        for (UUID otherUuid : otherListeners) {
            clearPlayerLyricsForSource(otherUuid, sp);
            if (speakerEmitter != null && !isPlayerHearingAnyVelocityMusic(otherUuid)) {
                speakerEmitter.stopSound(new AudioListener(0, otherUuid), null, SoundCategory.RECORDS);
            }
            syncListenerStoppedState(otherUuid);
        }
    }

    public boolean isExternallyMuted(UUID uuid) {
        return uuid != null && externallyMutedPlayers.contains(uuid);
    }

    private boolean isPlayerHearingAnyVelocityMusic(UUID uuid) {
        if (uuid == null) return false;
        if (radioPlayer != null && radioPlayer.isPlaying() && radioPlayer.getListeners().containsKey(uuid)) {
            return true;
        }
        for (SongPlayer sp : playerSongPlayers.values()) {
            if (sp.isPlaying() && sp.getListeners().containsKey(uuid)) {
                return true;
            }
        }
        return false;
    }

    private void syncListenerStoppedState(UUID listenerUuid) {
        if (listenerUuid != null && !isPlayerHearingAnyVelocityMusic(listenerUuid)) {
            sendMusicState(listenerUuid, false, 0.0f, "");
        }
    }

    private List<UUID> collectOtherListeners(SongPlayer sp, UUID ownerUuid) {
        List<UUID> others = new ArrayList<>();
        for (UUID id : sp.getListeners().keySet()) {
            if (!id.equals(ownerUuid)) {
                others.add(id);
            }
        }
        return others;
    }

    public void setExternalMute(UUID uuid, boolean muted) {
        if (uuid == null) return;
        Player player = server.getPlayer(uuid).orElse(null);
        if (muted) {
            externallyMutedPlayers.add(uuid);
            clearPlayerLyrics(uuid, player);
            SongPlayer sp = playerSongPlayers.get(uuid);
            if (sp != null && sp.isPlaying()) {
                pausedByExternalMute.add(uuid);
                if (player != null) {
                    pauseSong(player, sp);
                } else {
                    sp.pause();
                }
            }
            boolean removedListener = false;
            if (radioPlayer != null && radioPlayer.getListeners().containsKey(uuid)) {
                radioMutedByExternal.add(uuid);
                radioPlayer.removeListener(uuid);
                removedListener = true;
            }
            for (SongPlayer otherSp : playerSongPlayers.values()) {
                if (otherSp != sp && otherSp.getListeners().containsKey(uuid)) {
                    otherSp.removeListener(uuid);
                    removedListener = true;
                }
            }
            if (removedListener) {
                syncListenerStoppedState(uuid);
            }
        } else {
            externallyMutedPlayers.remove(uuid);
            if (pausedByExternalMute.remove(uuid)) {
                SongPlayer sp = playerSongPlayers.get(uuid);
                if (sp != null) {
                    if (!sp.getListeners().containsKey(uuid)) {
                        sp.addListener(new AudioListener(0, uuid));
                    }
                    if (!sp.isPlaying()) {
                        if (player != null) {
                            playSong(player, sp);
                        } else {
                            sp.play();
                        }
                    }
                }
            }
            if (radioMutedByExternal.remove(uuid) && radioPlayer != null && player != null && player.isActive()) {
                radioPlayer.addListener(new AudioListener(0, uuid));
            }
            if (player != null && player.isActive()) {
                onPlayerWorldReady(player);
            }
        }
    }

    public void playSong(Player player, SongPlayer songPlayer) {
        if (player != null && externallyMutedPlayers.contains(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Musiikkisoitin on mykistetty pelin aikana!</red>",
                    "<red>Music player is muted during the game!</red>")));
            return;
        }
        if (songPlayer != null) {
            songPlayer.play();
            BossBar bar = progressBars.get(player.getUniqueId());
            if (bar != null) {
                bar.color(BossBar.Color.BLUE);
            }
            Song s = songPlayer.getCurrentSong();
            sendMusicState(player.getUniqueId(), true, s != null ? s.getTempo(songPlayer.getTick()) : 20.0f, s != null ? s.getMetadata().getTitle() : "");
        }
    }

    public void pauseSong(Player player, SongPlayer songPlayer) {
        if (songPlayer != null) {
            UUID ownerUuid = player.getUniqueId();
            List<UUID> otherListeners = collectOtherListeners(songPlayer, ownerUuid);
            songPlayer.pause();
            clearPlayerLyrics(ownerUuid, player);
            BossBar bar = progressBars.get(ownerUuid);
            if (bar != null) {
                bar.color(BossBar.Color.RED);
            }
            Song s = songPlayer.getCurrentSong();
            sendMusicState(ownerUuid, false, s != null ? s.getTempo(songPlayer.getTick()) : 20.0f, s != null ? s.getMetadata().getTitle() : "");
            VelocitySpeakerSoundEmitter speakerEmitter = (songPlayer.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter se) ? se : null;
            for (UUID otherUuid : otherListeners) {
                clearPlayerLyricsForSource(otherUuid, songPlayer);
                if (speakerEmitter != null && !isPlayerHearingAnyVelocityMusic(otherUuid)) {
                    speakerEmitter.stopSound(new AudioListener(0, otherUuid), null, SoundCategory.RECORDS);
                }
                syncListenerStoppedState(otherUuid);
            }
        }
    }

    /**
     * Seeks the player's current personal song (or shared radio if the player has {@code music.admin.radioskip})
     * to {@code targetSeconds}, immediately syncing the BossBar and clearing stale lyrics.
     *
     * @return the resulting clamped position in seconds, or {@code -1} if nothing seekable is active.
     */
    public long seekSong(Player player, double targetSeconds) {
        if (player == null) {
            return -1L;
        }
        UUID uuid = player.getUniqueId();
        SongPlayer sp = getSongPlayer(player);
        boolean isRadioSeek = false;
        if (sp == null || sp.getCurrentSong() == null) {
            if (getRadioEnabled(player) && player.hasPermission("music.admin.radioskip")
                    && radioPlayer != null && radioPlayer.getCurrentSong() != null) {
                sp = radioPlayer;
                isRadioSeek = true;
            } else {
                return -1L;
            }
        }

        if (!sp.seekToSeconds(targetSeconds)) {
            return -1L;
        }

        Song current = sp.getCurrentSong();
        long playtime = sp.getSongPlaytime();
        long duration = sp.getSongDuration();
        float progress = (current != null && current.getSongLength() > 0)
                ? Math.min(1.0f, Math.max(0.0f, (float) sp.getTick() / current.getSongLength()))
                : 0.0f;

        if (isRadioSeek) {
            lastRadioBarKey = null;
            for (UUID listenerId : radioBars.keySet()) {
                server.getPlayer(listenerId).ifPresent(p -> clearPlayerLyricsForSource(listenerId, radioPlayer));
            }
            if (current != null) {
                Component title = formatSongBarTitle("Radio: ", NamedTextColor.YELLOW, current, playtime, duration, getAlbumForSong(current));
                for (BossBar bar : radioBars.values()) {
                    bar.progress(progress);
                    bar.name(title);
                }
                lastRadioBarKey = new BossBarTitleKey(current, playtime, duration, true);
            }
        } else {
            clearPlayerLyricsForSource(uuid, sp);
            for (UUID otherUuid : collectOtherListeners(sp, uuid)) {
                clearPlayerLyricsForSource(otherUuid, sp);
            }
            BossBar bar = progressBars.get(uuid);
            if (bar != null && current != null) {
                NamedTextColor prefixColor = sp.isPlaying() ? NamedTextColor.AQUA : NamedTextColor.RED;
                bar.progress(progress);
                bar.name(formatSongBarTitle("♪ ", prefixColor, current, playtime, duration, getAlbumForSong(current)));
                lastProgressBarKeys.put(uuid, new BossBarTitleKey(current, playtime, duration, sp.isPlaying()));
            }
        }

        return playtime;
    }

    public void createRadioPlayer() {
        if (radioPlayer != null) {
            radioPlayer.stop();
        }

        radioPlayer = new SongPlayer.Builder()
                .soundEmitter(sharedPacketEmitter)
                .soundCategory(SoundCategory.RECORDS)
                .volume(100)
                .transposeNotes(false)
                .build();

        List<Song> playableSongs = getSongs();
        if (!playableSongs.isEmpty()) {
            Song randomSong = playableSongs.get(ThreadLocalRandom.current().nextInt(playableSongs.size()));
            radioPlayer.prepareSong(randomSong, 0);
        }

        radioPlayer.queueSongsPrepared(playableSongs);
        radioPlayer.loopQueue(true);
        radioPlayer.shuffleQueue();
        radioPlayer.setCrossfade(true);
        radioPlayer.setMusicBeatListener(this::onMusicBeat);
        radioPlayer.setMusicLyricListener(this::onMusicLyric);
        if (!playableSongs.isEmpty()) {
            radioPlayer.play();
        }

        // Re-attach any online players who already have radio enabled
        for (Player p : server.getAllPlayers()) {
            if (getRadioEnabled(p)) {
                if (externallyMutedPlayers.contains(p.getUniqueId())) {
                    radioMutedByExternal.add(p.getUniqueId());
                } else {
                    radioPlayer.addListener(new AudioListener(0, p.getUniqueId(), volumeConverter(getVolume(p)) / 100.0f));
                    if (worldReadyPlayers.contains(p.getUniqueId())) {
                        showRadioBar(p);
                    }
                }
            }
        }
    }

    public void loadSongs(Consumer<Long> onComplete) {
        if (isLoading) return;
        isLoading = true;
        isLoaded = false;
        long startTime = System.currentTimeMillis();

        CompletableFuture.runAsync(() -> {
            try {
                Path songsDir = dataDirectory.resolve("songs");
                Files.createDirectories(songsDir);

                reloadConfig();
                Yaml config = getConfig();
                String remoteUrl = config.getOrDefault("download-server-url", "");
                String username = config.getOrDefault("download-server-username", "admin");
                String password = config.getOrDefault("download-server-password", "1234");

                SongLibraryLoader.LoadResult result = SongLibraryLoader.load(
                        songsDir,
                        remoteUrl,
                        username,
                        password,
                        true,
                        logger::info,
                        logger::warn
                );

                int localCount = result.localCount();
                int remoteCount = result.remoteCount();

                songs.clear();
                songs.addAll(result.songs());
                namedSong.clear();
                namedSong.putAll(result.namedSongs());
                rebuildSongCaches();

                isLoaded = true;
                isLoading = false;

                createRadioPlayer();

                long elapsed = System.currentTimeMillis() - startTime;
                logger.info("Loaded {} total song(s) into library ({} local, {} remote) in {} ms.",
                        songs.size(), localCount, remoteCount, elapsed);

                if (songs.isEmpty()) {
                    logger.warn("No songs loaded! Place .gmus / .nbs files into '{}' or configure 'download-server-url' in 'plugins/GahvilaCore/config.yml'.", songsDir);
                }

                if (onComplete != null) {
                    onComplete.accept(elapsed);
                }
            } catch (Exception e) {
                logger.error("Failed to load songs: {}", e.getMessage(), e);
                isLoading = false;
            }
        });
    }

    private void startProgressLoop() {
        scheduler.scheduleAtFixedRate(() -> {
            try {
                // Radio progress (only format and send bossbar updates when at least one listener bar is active)
                if (radioPlayer != null && !radioBars.isEmpty()) {
                    Song current = radioPlayer.getCurrentSong();
                    if (current != null && current.getSongLength() > 0) {
                        float progress = Math.min(1.0f, Math.max(0.0f, (float) radioPlayer.getTick() / current.getSongLength()));
                        long playtime = radioPlayer.getSongPlaytime();
                        long duration = radioPlayer.getSongDuration();
                        BossBarTitleKey key = new BossBarTitleKey(current, playtime, duration, radioPlayer.isPlaying());
                        Component updatedName = null;
                        if (!key.equals(lastRadioBarKey)) {
                            updatedName = formatSongBarTitle("Radio: ", NamedTextColor.YELLOW, current, playtime, duration, getAlbumForSong(current));
                            lastRadioBarKey = key;
                        }
                        final Component nameToApply = updatedName;
                        radioBars.forEach((uuid, bar) -> {
                            boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
                            if ((!worldReadyPlayers.contains(uuid) && !isHeld) || (!positionTracker.isReady(uuid) && !isHeld)) {
                                return;
                            }
                            if (Math.abs(bar.progress() - progress) >= 0.001f) {
                                bar.progress(progress);
                            }
                            if (nameToApply != null) {
                                bar.name(nameToApply);
                            }
                        });
                    }
                }

                // Player progress
                progressBars.forEach((uuid, bar) -> {
                    boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
                    if ((!worldReadyPlayers.contains(uuid) && !isHeld) || (!positionTracker.isReady(uuid) && !isHeld)) {
                        return;
                    }
                    SongPlayer sp = playerSongPlayers.get(uuid);
                    if (sp != null && sp.getCurrentSong() != null) {
                        Song current = sp.getCurrentSong();
                        if (!sp.isPlaying() && sp.getTick() >= current.getSongLength()) {
                            Player p = server.getPlayer(uuid).orElse(null);
                            if (p != null) {
                                clearSongPlayer(p);
                            }
                            return;
                        }
                        if (current.getSongLength() > 0) {
                            float progress = Math.min(1.0f, Math.max(0.0f, (float) sp.getTick() / current.getSongLength()));
                            if (Math.abs(bar.progress() - progress) >= 0.001f) {
                                bar.progress(progress);
                            }
                        }
                        BossBar.Color desiredColor = sp.isPlaying() ? BossBar.Color.BLUE : BossBar.Color.RED;
                        if (bar.color() != desiredColor) {
                            bar.color(desiredColor);
                        }
                        long playtime = sp.getSongPlaytime();
                        long duration = sp.getSongDuration();
                        BossBarTitleKey key = new BossBarTitleKey(current, playtime, duration, sp.isPlaying());
                        if (!key.equals(lastProgressBarKeys.get(uuid))) {
                            NamedTextColor prefixColor = sp.isPlaying() ? NamedTextColor.AQUA : NamedTextColor.RED;
                            bar.name(formatSongBarTitle("♪ ", prefixColor, current, playtime, duration, getAlbumForSong(current)));
                            lastProgressBarKeys.put(uuid, key);
                        }
                    }
                });
            } catch (Exception ignored) {}
        }, 1, 1, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(() -> {
            try {
                syncAllSpeakerProximity();
            } catch (Exception ignored) {}
        }, 250, 250, TimeUnit.MILLISECONDS);
    }

    /**
     * Ensures the 20 Hz (50 ms) lyric animation ticker is running while at least one player
     * has active lyrics; automatically stops itself with zero scheduler wakeups once empty.
     */
    private void ensureLyricAnimationRunning() {
        if (lyricAnimationTask != null || activeLyrics.isEmpty()) {
            return;
        }
        synchronized (lyricLoopLock) {
            if (lyricAnimationTask == null && !activeLyrics.isEmpty() && !scheduler.isShutdown()) {
                lyricAnimationTask = scheduler.scheduleAtFixedRate(
                        this::tickLyricAnimationLoop, 50, 50, TimeUnit.MILLISECONDS
                );
            }
        }
    }

    private void tickLyricAnimationLoop() {
        if (activeLyrics.isEmpty()) {
            synchronized (lyricLoopLock) {
                if (activeLyrics.isEmpty() && lyricAnimationTask != null) {
                    lyricAnimationTask.cancel(false);
                    lyricAnimationTask = null;
                    lyricBuildCache.clear();
                }
            }
            return;
        }
        try {
            Map<SongPlayer, RenderedLyricFrame> frameCache = new IdentityHashMap<>();
            activeLyrics.forEach((uuid, display) -> {
                SongPlayer src = display.sourcePlayer();
                if (!getLyricsMode(uuid).isEnabled()
                        || src == null
                        || !src.isPlaying()
                        || externallyMutedPlayers.contains(uuid)
                        || !isEligibleForLyricSource(uuid, src)) {
                    clearPlayerLyricsForSource(uuid, src);
                    return;
                }
                boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
                if (!worldReadyPlayers.contains(uuid) || isHeld) {
                    return;
                }
                Player p = server.getPlayer(uuid).orElse(null);
                if (p == null || !p.isActive()) {
                    activeLyrics.remove(uuid);
                    return;
                }
                if (!isPackActiveForLyrics(p)) {
                    clearPlayerLyricsForSource(uuid, src);
                    return;
                }

                RenderedLyricFrame frame;
                if (frameCache.containsKey(src)) {
                    frame = frameCache.get(src);
                } else {
                    MusicLyricEvent snap = src.getActiveLyricSnapshot();
                    if (snap == null || snap.isClear() || snap.line() == null) {
                        frame = null;
                        lyricBuildCache.remove(src);
                    } else {
                        GmusLyricLine line = snap.line();
                        int activeWordIdx = snap.activeWordIndex();
                        long posUs = snap.positionUs();
                        long lineEndUs = snap.lineEndUs();
                        LyricFrameKey key = computeLyricFrameKey(line, activeWordIdx, posUs, lineEndUs);

                        CachedLyricBuild cached = lyricBuildCache.get(src);
                        Component actionBarLine1;
                        Component actionBarSub;
                        if (cached != null && key.equals(cached.key())) {
                            actionBarLine1 = cached.actionBarLine1();
                            actionBarSub = cached.actionBarSubtitle();
                        } else {
                            boolean hasTranslation = line.translation() != null && !line.translation().isBlank();
                            actionBarLine1 = hasTranslation
                                    ? formatLyricLine1Component(line, activeWordIdx, posUs, lineEndUs)
                                    : formatLyricComponent(line, activeWordIdx, posUs, lineEndUs, false);
                            actionBarSub = hasTranslation ? formatLyricTranslationComponent(line) : null;
                            lyricBuildCache.put(src, new CachedLyricBuild(key, actionBarLine1, actionBarSub));
                        }
                        frame = new RenderedLyricFrame(line, lineEndUs, actionBarLine1, actionBarSub);
                    }
                    frameCache.put(src, frame);
                }

                if (frame == null) {
                    clearPlayerLyricsForSource(uuid, src);
                    return;
                }

                renderLyricToPlayer(p, src, frame.line(), frame.lineEndUs(), frame.actionBarLine1(), frame.actionBarSubtitle(), false);
            });
        } catch (Exception ignored) {}
    }

    private static LyricFrameKey computeLyricFrameKey(
            GmusLyricLine line,
            int activeWordIndex,
            long nowUs,
            long lineEndUs
    ) {
        long safeEndUs = Math.max(line.timeUs() + 1L, lineEndUs);
        int preCueBucket = -1;
        if (nowUs < line.timeUs()) {
            long untilStartUs = line.timeUs() - nowUs;
            preCueBucket = Math.round(clamp01(1.0f - (untilStartUs / 650_000.0f)) * 32.0f);
        }

        if (line.hasWords()) {
            List<GmusLyricWord> words = line.words();
            long activeDurUs = (activeWordIndex >= 0 && activeWordIndex < words.size())
                    ? Math.max(1L, line.wordEndUs(activeWordIndex, safeEndUs) - line.wordStartUs(activeWordIndex))
                    : 550_000L;
            long primaryLeadInUs = Math.max(220_000L, Math.min(650_000L, activeDurUs));

            int activeWordBucket = -1;
            if (activeWordIndex >= 0 && activeWordIndex < words.size()) {
                long wStart = line.wordStartUs(activeWordIndex);
                long wEnd = line.wordEndUs(activeWordIndex, safeEndUs);
                float wProg = clamp01((nowUs - wStart) / (float) Math.max(1L, wEnd - wStart));
                activeWordBucket = Math.round(wProg * 48.0f);
            }

            int nextWordBucket = -1;
            int nextIdx = activeWordIndex + 1;
            if (nextIdx >= 0 && nextIdx < words.size()) {
                long timeUntilUs = line.wordStartUs(nextIdx) - nowUs;
                if (timeUntilUs < primaryLeadInUs) {
                    float rawApproach = timeUntilUs <= 0L ? 1.0f : clamp01(1.0f - (timeUntilUs / (float) primaryLeadInUs));
                    nextWordBucket = Math.round((rawApproach * rawApproach) * 24.0f);
                }
            }

            int secondaryNextBucket = -1;
            int secIdx = activeWordIndex + 2;
            if (secIdx >= 0 && secIdx < words.size()) {
                long timeUntilUs = line.wordStartUs(secIdx) - nowUs;
                if (timeUntilUs < 280_000L) {
                    float rawApproach = timeUntilUs <= 0L ? 1.0f : clamp01(1.0f - (timeUntilUs / 280_000.0f));
                    secondaryNextBucket = Math.round((rawApproach * rawApproach * 0.45f) * 16.0f);
                }
            }

            return new LyricFrameKey(line, activeWordIndex, activeWordBucket, nextWordBucket, secondaryNextBucket, preCueBucket, -1);
        }

        int lineBucket = -1;
        if (nowUs < line.timeUs()) {
            long timeUntilUs = line.timeUs() - nowUs;
            if (timeUntilUs < 600_000L) {
                float rawApproach = clamp01(1.0f - (timeUntilUs / 600_000.0f));
                lineBucket = Math.round((rawApproach * rawApproach * 0.75f) * 24.0f);
            }
        } else {
            float lineProg = clamp01((nowUs - line.timeUs()) / (float) Math.max(1L, safeEndUs - line.timeUs()));
            lineBucket = 1000 + Math.round(lineProg * 64.0f);
        }
        return new LyricFrameKey(line, -1, -1, -1, -1, preCueBucket, lineBucket);
    }

    public static Component formatSongBarTitle(String prefix, NamedTextColor prefixColor, Song song, long playtimeSeconds, long durationSeconds) {
        return formatSongBarTitle(prefix, prefixColor, song, playtimeSeconds, durationSeconds, null);
    }

    public static Component formatSongBarTitle(
            String prefix,
            NamedTextColor prefixColor,
            Song song,
            long playtimeSeconds,
            long durationSeconds,
            @Nullable SongCatalog.AlbumInfo album
    ) {
        String rawTitle = (song != null && song.getMetadata() != null && song.getMetadata().getTitle() != null)
                ? song.getMetadata().getTitle()
                : "Tuntematon";
        String safePrefix = prefix != null ? prefix : "";
        String timeSuffix = " " + formatCompactTime(playtimeSeconds) + "/" + formatCompactTime(durationSeconds);

        String rawAlbumName = album != null
                ? album.name()
                : (song != null && song.getMetadata() != null ? song.getMetadata().getAlbum() : null);

        TextComponent.Builder builder = Component.text()
                .append(Component.text(safePrefix, prefixColor));

        if (rawAlbumName != null && !rawAlbumName.isBlank()) {
            String compactAlbum = fitDefaultPx(rawAlbumName.trim(), BOSSBAR_ALBUM_MAX_PX);
            String fraction = album != null
                    ? album.formatTrackFraction(song)
                    : (song != null && song.getMetadata() != null && song.getMetadata().getTrackNumber() > 0
                            ? String.valueOf(song.getMetadata().getTrackNumber())
                            : "");
            String fractionPart = (fraction != null && !fraction.isEmpty()) ? " " + fraction : "";
            int albumBlockPx = DualLineActionBarComposer.defaultFontStringPx(" · " + compactAlbum + fractionPart, false);
            int titleBudgetPx = Math.max(84, BOSSBAR_MAX_PX - DualLineActionBarComposer.defaultFontStringPx(safePrefix, false) - DualLineActionBarComposer.defaultFontStringPx(timeSuffix, false) - albumBlockPx);
            String displayTitle = clampBossBarTitle(rawTitle, titleBudgetPx);

            builder.append(Component.text(displayTitle, NamedTextColor.WHITE))
                    .append(Component.text(timeSuffix, NamedTextColor.GRAY))
                    .append(Component.text(" · ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(compactAlbum, NamedTextColor.GRAY));
            if (!fractionPart.isEmpty()) {
                builder.append(Component.text(fractionPart, NamedTextColor.DARK_GRAY));
            }
        } else {
            int titleBudgetPx = Math.max(84, BOSSBAR_MAX_PX - DualLineActionBarComposer.defaultFontStringPx(safePrefix, false) - DualLineActionBarComposer.defaultFontStringPx(timeSuffix, false));
            String displayTitle = clampBossBarTitle(rawTitle, titleBudgetPx);
            builder.append(Component.text(displayTitle, NamedTextColor.WHITE))
                    .append(Component.text(timeSuffix, NamedTextColor.GRAY));
        }

        return builder.build();
    }

    private static String clampBossBarTitle(String rawTitle, int maxPx) {
        String candidate = rawTitle != null ? rawTitle.trim() : "";
        if (candidate.isEmpty()) {
            candidate = "Tuntematon";
        }
        while (DualLineActionBarComposer.defaultFontStringPx(candidate, false) > maxPx) {
            Matcher matcher = TRAILING_PAREN_PATTERN.matcher(candidate);
            if (!matcher.find()) {
                break;
            }
            String stripped = candidate.substring(0, matcher.start()).trim();
            if (stripped.isEmpty()) {
                break;
            }
            candidate = stripped;
        }
        if (DualLineActionBarComposer.defaultFontStringPx(candidate, false) > maxPx) {
            return fitDefaultPx(candidate, maxPx);
        }
        return candidate;
    }

    private static String fitDefaultPx(String text, int maxPx) {
        if (DualLineActionBarComposer.defaultFontStringPx(text, false) <= maxPx) {
            return text;
        }
        int ellipsisPx = DualLineActionBarComposer.defaultFontStringPx("...", false);
        int budget = Math.max(0, maxPx - ellipsisPx);
        StringBuilder sb = new StringBuilder();
        int width = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int cpWidth = DualLineActionBarComposer.defaultFontCodePointPx(cp);
            if (width + cpWidth > budget) {
                break;
            }
            sb.appendCodePoint(cp);
            width += cpWidth;
            i += Character.charCount(cp);
        }
        return sb.toString().stripTrailing() + "...";
    }

    private static String formatCompactTime(long seconds) {
        long clamped = Math.max(0L, seconds);
        long hours = clamped / 3600;
        long mins = (clamped % 3600) / 60;
        long secs = clamped % 60;
        StringBuilder sb = new StringBuilder(8);
        if (hours > 0) {
            sb.append(hours).append(':');
            if (mins < 10) sb.append('0');
        }
        sb.append(mins).append(':');
        if (secs < 10) sb.append('0');
        sb.append(secs);
        return sb.toString();
    }

    public static String formatTime(long seconds) {
        long mins = seconds / 60;
        long secs = seconds % 60;
        StringBuilder sb = new StringBuilder(5);
        if (mins < 10) sb.append('0');
        sb.append(mins).append(':');
        if (secs < 10) sb.append('0');
        sb.append(secs);
        return sb.toString();
    }

    public static String songLength(Song song) {
        if (song == null) return "00:00";
        return formatTime((long) song.getSongLengthInSeconds());
    }
}
