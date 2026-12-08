package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.AcousticControl;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Platform-neutral player-owned MusicBlock runtime supporting dynamic load/unload with a 10-second
 * grace period, persistent pause/resume/tick state, shuffle cycling, Velocity mute fading, and 3D acoustics.
 */
public class PlayerMusicBlockCore {

    public static final long UNLOAD_GRACE_PERIOD_MS = 10_000L;

    private record CachedAcousticProfile(
            MusicBlockAcousticsCore.AcousticProfile profile,
            double eyeX,
            double eyeY,
            double eyeZ,
            long timestamp
    ) {}

    private final MusicBlockPlatform platform;
    private final Runnable onDirtyCallback;

    private final UUID ownerUuid;
    private final int id;
    private volatile String ownerName;

    private volatile String worldName;
    private volatile int blockX;
    private volatile int blockY;
    private volatile int blockZ;

    private final CopyOnWriteArrayList<String> songTitles = new CopyOnWriteArrayList<>();
    private volatile List<String> missingSongs = List.of();

    private volatile int range;
    private volatile int volume;
    private volatile boolean acoustics;
    private volatile boolean shuffle;
    private volatile boolean particlesEnabled;
    private volatile boolean directional;

    private volatile boolean paused;
    private volatile @Nullable String currentSongTitle;
    private volatile long currentTick;

    private volatile boolean loaded = false;
    private volatile long lastActiveListenerMs = 0L;
    private volatile long lastStateSyncMs = 0L;

    private SongPlayer masterPlayer;
    private SoundEmitter emitter;
    private @Nullable AcousticControl acousticControl;
    private final Map<UUID, CachedAcousticProfile> acousticCache = new ConcurrentHashMap<>();
    private int shuffleCycleRemaining = 0;

    public PlayerMusicBlockCore(
            MusicBlockPlatform platform,
            Runnable onDirtyCallback,
            UUID ownerUuid,
            int id,
            String ownerName,
            String worldName,
            int blockX,
            int blockY,
            int blockZ,
            List<String> songTitles,
            int range,
            int volume,
            boolean acoustics,
            boolean shuffle,
            boolean particlesEnabled,
            boolean directional,
            boolean paused,
            @Nullable String currentSongTitle,
            long currentTick
    ) {
        this.platform = platform;
        this.onDirtyCallback = onDirtyCallback;
        this.ownerUuid = ownerUuid;
        this.id = id;
        this.ownerName = ownerName != null ? ownerName : "";
        this.worldName = worldName;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        if (songTitles != null) {
            this.songTitles.addAll(songTitles);
        }
        this.range = Math.max(1, range);
        this.volume = Math.max(0, Math.min(100, volume));
        this.acoustics = acoustics;
        this.shuffle = shuffle;
        this.particlesEnabled = particlesEnabled;
        this.directional = directional;
        this.paused = paused;
        this.currentSongTitle = currentSongTitle;
        this.currentTick = Math.max(0L, currentTick);
    }

    public MusicBlockPlatform.BlockPosition getPosition() {
        return new MusicBlockPlatform.BlockPosition(worldName, blockX, blockY, blockZ);
    }

    private void markDirty() {
        if (onDirtyCallback != null) {
            onDirtyCallback.run();
        }
    }

    public synchronized List<Song> resolvePlaylist() {
        if (!platform.getSongCatalog().isLoaded()) {
            return List.of();
        }

        List<Song> valid = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String title : songTitles) {
            Song song = platform.getSongCatalog().getSong(title);
            if (song != null) {
                valid.add(song);
            } else {
                missing.add(title);
            }
        }
        this.missingSongs = missing.isEmpty() ? List.of() : List.copyOf(missing);

        if (valid.isEmpty()) {
            if (currentSongTitle != null || currentTick != 0L) {
                currentSongTitle = null;
                currentTick = 0L;
                markDirty();
            }
            return List.of();
        }

        if (currentSongTitle != null && !currentSongTitle.isBlank()) {
            boolean found = false;
            for (Song s : valid) {
                if (s.getMetadata().getTitle().equals(currentSongTitle)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                currentSongTitle = valid.get(0).getMetadata().getTitle();
                currentTick = 0L;
                markDirty();
            }
        } else {
            currentSongTitle = valid.get(0).getMetadata().getTitle();
            currentTick = 0L;
            markDirty();
        }

        return valid;
    }

    public boolean canLoad() {
        return !paused
                && worldName != null
                && platform.isWorldLoaded(worldName)
                && platform.getSongCatalog().isLoaded()
                && !songTitles.isEmpty();
    }

    public synchronized boolean loadAndPlay() {
        if (loaded) {
            return true;
        }
        if (paused || worldName == null || !platform.isWorldLoaded(worldName)) {
            return false;
        }
        List<Song> validSongs = resolvePlaylist();
        if (validSongs.isEmpty()) {
            return false;
        }

        SoundLocation soundLoc = new SoundLocation(worldName, blockX + 0.5, blockY + 0.5, blockZ + 0.5);
        if (this.directional) {
            this.emitter = platform.createDirectionalEmitter(soundLoc, this.range);
        } else {
            this.emitter = platform.createNonDirectionalEmitter();
        }
        this.acousticControl = (this.emitter instanceof AcousticControl ac) ? ac : null;

        this.masterPlayer = new SongPlayer.Builder()
                .soundEmitter(this.emitter)
                .transposeNotes(false)
                .volume(this.volume)
                .build();

        setupQueueAtSavedPosition(validSongs);
        this.masterPlayer.setSongNextListener(event -> handleSongTransition(event.getSongPlayer().getCurrentSong()));

        if (platform.isPrimaryThread()) {
            attachNearbyListeners(platform.getOnlinePlayersInWorld(worldName));
        }

        this.masterPlayer.play();
        this.loaded = true;
        this.lastActiveListenerMs = System.currentTimeMillis();
        this.lastStateSyncMs = this.lastActiveListenerMs;
        return true;
    }

    private void attachNearbyListeners(List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers) {
        if (masterPlayer == null || worldPlayers == null || worldPlayers.isEmpty()) {
            return;
        }
        double maxRangeSq = (double) range * range;
        double centerX = blockX + 0.5;
        double centerY = blockY + 0.5;
        double centerZ = blockZ + 0.5;
        Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

        for (MusicBlockPlatform.OnlinePlayerInfo player : worldPlayers) {
            UUID uuid = player.uuid();
            if (activeListeners.containsKey(uuid)) {
                continue;
            }
            double distanceSq = player.distanceSquaredTo(centerX, centerY, centerZ);
            if (distanceSq <= maxRangeSq && isEligibleToLoadOrHear(player)) {
                AudioListener listener = new AudioListener(player.entityId(), uuid, 0.0f);
                updatePlayerAcoustics(player, listener, distanceSq);
                masterPlayer.addListener(listener);
            }
        }
    }

    private void setupQueueAtSavedPosition(List<Song> validSongs) {
        int startIndex = 0;
        if (currentSongTitle != null) {
            for (int i = 0; i < validSongs.size(); i++) {
                if (validSongs.get(i).getMetadata().getTitle().equals(currentSongTitle)) {
                    startIndex = i;
                    break;
                }
            }
        }

        Song startSong = validSongs.get(startIndex);
        long startTick = Math.max(0L, this.currentTick);
        if (startSong.getSongLength() > 0 && startTick >= startSong.getSongLength()) {
            if (validSongs.size() > 1) {
                startIndex = (startIndex + 1) % validSongs.size();
                startSong = validSongs.get(startIndex);
            }
            startTick = 0L;
        }

        this.currentSongTitle = startSong.getMetadata().getTitle();
        this.currentTick = startTick;

        populateUpcomingQueue(validSongs, startSong);
        this.masterPlayer.prepareSong(startSong, startTick);
    }

    private void populateUpcomingQueue(List<Song> validSongs, Song activeSong) {
        if (masterPlayer == null || validSongs.isEmpty() || activeSong == null) {
            return;
        }
        int activeIndex = 0;
        String activeTitle = activeSong.getMetadata().getTitle();
        for (int i = 0; i < validSongs.size(); i++) {
            if (validSongs.get(i).getMetadata().getTitle().equals(activeTitle)) {
                activeIndex = i;
                break;
            }
        }

        List<Song> upcoming = new ArrayList<>(validSongs.size());
        for (int offset = 1; offset < validSongs.size(); offset++) {
            upcoming.add(validSongs.get((activeIndex + offset) % validSongs.size()));
        }
        if (shuffle && upcoming.size() > 1) {
            Collections.shuffle(upcoming);
        }
        upcoming.add(activeSong);

        this.masterPlayer.getQueue().clearQueue();
        this.masterPlayer.loopQueue(true);
        this.masterPlayer.queueSongsPrepared(upcoming);
        this.shuffleCycleRemaining = upcoming.size();
    }

    private synchronized void handleSongTransition(@Nullable Song next) {
        if (next == null) {
            return;
        }
        this.currentSongTitle = next.getMetadata().getTitle();
        this.currentTick = 0L;
        markDirty();

        if (shuffle && masterPlayer != null && songTitles.size() > 2) {
            shuffleCycleRemaining--;
            if (shuffleCycleRemaining <= 0) {
                List<Song> valid = resolvePlaylist();
                if (valid.size() > 2) {
                    populateUpcomingQueue(valid, next);
                }
            }
        }
    }

    public synchronized void unload() {
        if (!loaded && masterPlayer == null) {
            return;
        }
        snapshotStateInternal();
        stopEngineInternal();
    }

    private void snapshotStateInternal() {
        if (masterPlayer != null) {
            Song current = masterPlayer.getCurrentSong();
            if (current != null) {
                this.currentSongTitle = current.getMetadata().getTitle();
                this.currentTick = Math.max(0L, masterPlayer.getTick());
                markDirty();
            }
        }
    }

    private void stopEngineInternal() {
        if (masterPlayer != null) {
            masterPlayer.stop();
            masterPlayer = null;
        }
        if (acousticControl != null) {
            acousticControl.clearAllListenerStates();
            acousticControl = null;
        }
        emitter = null;
        acousticCache.clear();
        loaded = false;
    }

    public synchronized void snapshotIfDue(long nowMs) {
        if (!loaded || masterPlayer == null) {
            return;
        }
        if (nowMs - lastStateSyncMs >= 5000L) {
            lastStateSyncMs = nowMs;
            snapshotStateInternal();
        }
    }

    public synchronized void updateListeners(
            List<MusicBlockPlatform.OnlinePlayerInfo> worldPlayers,
            long nowMs,
            boolean spawnNoteParticles
    ) {
        if (!loaded || masterPlayer == null) {
            return;
        }
        if (!masterPlayer.isPlaying() || worldName == null || !platform.isWorldLoaded(worldName)) {
            unload();
            return;
        }

        double removeRange = (double) range + 4.0;
        double removeRangeSq = removeRange * removeRange;
        double centerX = blockX + 0.5;
        double centerY = blockY + 0.5;
        double centerZ = blockZ + 0.5;
        MusicBlockPlatform.BlockPosition pos = getPosition();

        Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

        for (UUID uuid : List.copyOf(activeListeners.keySet())) {
            MusicBlockPlatform.OnlinePlayerInfo p = platform.getOnlinePlayer(uuid);
            if (p == null || !platform.matchesWorld(worldName, p.worldName())) {
                removeListenerInternal(uuid);
                continue;
            }
            if (!platform.canHearInPlot(p, pos)) {
                removeListenerInternal(uuid);
                continue;
            }

            double distanceSq = p.distanceSquaredTo(centerX, centerY, centerZ);
            float curVol = getSmoothedEmitterVolume(uuid);

            if ((distanceSq > removeRangeSq && curVol <= 0.008f) || distanceSq > (removeRangeSq + 400.0)) {
                removeListenerInternal(uuid);
            } else {
                AudioListener listener = activeListeners.get(uuid);
                if (listener != null) {
                    updatePlayerAcoustics(p, listener, distanceSq);
                }
            }
        }

        attachNearbyListeners(worldPlayers);

        boolean hasAudibleListener = false;
        for (UUID uuid : activeListeners.keySet()) {
            MusicBlockPlatform.OnlinePlayerInfo p = platform.getOnlinePlayer(uuid);
            if (p != null && !platform.isListeningToVelocity(uuid)) {
                hasAudibleListener = true;
                break;
            }
        }

        if (hasAudibleListener) {
            this.lastActiveListenerMs = nowMs;
            if (spawnNoteParticles && this.particlesEnabled) {
                platform.spawnNoteParticle(worldName, centerX, blockY + 1.2, centerZ);
            }
        } else if (nowMs - this.lastActiveListenerMs >= UNLOAD_GRACE_PERIOD_MS) {
            unload();
            return;
        }

        snapshotIfDue(nowMs);
    }

    public boolean isEligibleToLoadOrHear(@Nullable MusicBlockPlatform.OnlinePlayerInfo player) {
        if (player == null || worldName == null || !platform.matchesWorld(worldName, player.worldName())) {
            return false;
        }
        if (platform.isListeningToVelocity(player.uuid())) {
            return false;
        }
        return platform.canHearInPlot(player, getPosition());
    }

    private void removeListenerInternal(UUID uuid) {
        if (masterPlayer != null) {
            masterPlayer.removeListener(uuid);
        }
        if (acousticControl != null) {
            acousticControl.clearListenerState(uuid);
        }
        acousticCache.remove(uuid);
    }

    private float getSmoothedEmitterVolume(UUID uuid) {
        return acousticControl != null ? acousticControl.getSmoothedVolume(uuid) : 0.0f;
    }

    private void applyEmitterTarget(UUID uuid, AudioListener listener, SoundLocation targetLoc, float targetVol, float targetPitch) {
        if (directional) {
            if (acousticControl != null) {
                acousticControl.updateAcoustics(uuid, targetLoc, targetVol, targetPitch);
                listener.setVolume(acousticControl.getSmoothedVolume(uuid));
            } else {
                listener.setVolume(targetVol);
            }
        } else {
            if (acousticControl != null) {
                acousticControl.updateAcoustics(uuid, targetLoc, targetVol, targetPitch);
                float smoothed = acousticControl.getSmoothedVolume(uuid);
                listener.setVolume(smoothed * smoothed);
            } else {
                listener.setVolume(targetVol * targetVol);
            }
        }
    }

    private void updatePlayerAcoustics(MusicBlockPlatform.OnlinePlayerInfo player, AudioListener listener, double distanceSq) {
        UUID uuid = player.uuid();
        SoundLocation blockOrigin = new SoundLocation(worldName, blockX, blockY, blockZ);

        if (platform.isListeningToVelocity(uuid)) {
            SoundLocation lastLoc = acousticControl != null ? acousticControl.getSmoothedLocation(uuid) : null;
            applyEmitterTarget(uuid, listener, lastLoc != null ? lastLoc : blockOrigin, 0.0f, 1.0f);
            acousticCache.remove(uuid);
            return;
        }

        if (!this.acoustics) {
            float vol = calculateClosenessVolume(distanceSq);
            if (directional) {
                listener.setVolume(vol);
                if (acousticControl != null) {
                    acousticControl.clearListenerState(uuid);
                }
            } else {
                applyEmitterTarget(uuid, listener, blockOrigin, vol, 1.0f);
            }
            return;
        }

        long now = System.currentTimeMillis();
        CachedAcousticProfile cached = acousticCache.get(uuid);
        MusicBlockAcousticsCore.AcousticProfile profile;

        if (cached != null
                && (now - cached.timestamp()) < 1000L
                && distanceSq(player.eyeX(), player.eyeY(), player.eyeZ(), cached.eyeX(), cached.eyeY(), cached.eyeZ()) < 0.01) {
            profile = cached.profile();
        } else {
            AcousticWorldView worldView = platform.getAcousticWorldView(worldName);
            profile = MusicBlockAcousticsCore.calculateAcoustics(
                    worldView,
                    blockX, blockY, blockZ,
                    player.eyeX(), player.eyeY(), player.eyeZ(),
                    player.x(), player.y() + 1.0, player.z(),
                    this.range
            );
            acousticCache.put(uuid, new CachedAcousticProfile(profile, player.eyeX(), player.eyeY(), player.eyeZ(), now));
        }

        applyEmitterTarget(uuid, listener, profile.soundLocation(), profile.volumeMultiplier(), profile.pitchModifier());
    }

    private float calculateClosenessVolume(double distanceSq) {
        if (this.range <= 0) return 1.0f;
        double distance = Math.sqrt(distanceSq);
        return (float) Math.max(0.0, 1.0 - (distance / this.range));
    }

    private static double distanceSq(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }

    // =========================================================================
    // Controls & Mutators
    // =========================================================================

    public synchronized void setPaused(boolean paused) {
        if (this.paused == paused) {
            return;
        }
        this.paused = paused;
        if (paused) {
            unload();
        } else {
            resolvePlaylist();
        }
        markDirty();
    }

    public synchronized boolean skipSong() {
        List<Song> valid = resolvePlaylist();
        if (valid.isEmpty()) {
            return false;
        }
        if (loaded && masterPlayer != null) {
            masterPlayer.skip();
            handleSongTransition(masterPlayer.getCurrentSong());
            return true;
        }
        int curIdx = -1;
        String liveTitle = getEffectiveCurrentSongTitle();
        if (liveTitle != null) {
            for (int i = 0; i < valid.size(); i++) {
                if (valid.get(i).getMetadata().getTitle().equals(liveTitle)) {
                    curIdx = i;
                    break;
                }
            }
        }
        int nextIdx;
        if (shuffle && valid.size() > 1) {
            if (curIdx >= 0) {
                int rand = ThreadLocalRandom.current().nextInt(valid.size() - 1);
                nextIdx = rand >= curIdx ? rand + 1 : rand;
            } else {
                nextIdx = ThreadLocalRandom.current().nextInt(valid.size());
            }
        } else {
            nextIdx = (curIdx + 1) % valid.size();
        }
        Song nextSong = valid.get(nextIdx);
        this.currentSongTitle = nextSong.getMetadata().getTitle();
        this.currentTick = 0L;
        markDirty();
        return true;
    }

    public synchronized void playSongNow(String songTitle) {
        this.currentSongTitle = songTitle;
        this.currentTick = 0L;
        this.paused = false;
        if (loaded) {
            stopEngineInternal();
            loadAndPlay();
        }
        markDirty();
    }

    public synchronized void setPosition(String newWorldName, int newX, int newY, int newZ) {
        boolean wasLoaded = this.loaded;
        if (wasLoaded) {
            unload();
        }
        if (newWorldName != null && !newWorldName.isBlank()) {
            this.worldName = newWorldName;
            this.blockX = newX;
            this.blockY = newY;
            this.blockZ = newZ;
        }
        markDirty();
        if (wasLoaded && !paused) {
            loadAndPlay();
        }
    }

    public synchronized void setRange(int range) {
        int clamped = Math.max(1, range);
        if (this.range == clamped) return;
        this.range = clamped;
        markDirty();
        if (loaded) {
            unload();
            loadAndPlay();
        }
    }

    public synchronized void setVolume(int volume) {
        int clamped = Math.max(0, Math.min(100, volume));
        if (this.volume == clamped) return;
        this.volume = clamped;
        if (masterPlayer != null) {
            masterPlayer.setVolume(clamped);
        }
        markDirty();
    }

    public synchronized void setAcoustics(boolean acoustics) {
        if (this.acoustics == acoustics) return;
        this.acoustics = acoustics;
        acousticCache.clear();
        markDirty();
    }

    public synchronized void setParticlesEnabled(boolean particlesEnabled) {
        if (this.particlesEnabled == particlesEnabled) return;
        this.particlesEnabled = particlesEnabled;
        markDirty();
    }

    public synchronized void setDirectional(boolean directional) {
        if (this.directional == directional) return;
        this.directional = directional;
        markDirty();
        if (loaded) {
            unload();
            loadAndPlay();
        }
    }

    public synchronized void setShuffle(boolean shuffle) {
        if (this.shuffle == shuffle) return;
        this.shuffle = shuffle;
        markDirty();
        if (loaded && masterPlayer != null) {
            Song current = masterPlayer.getCurrentSong();
            List<Song> valid = resolvePlaylist();
            if (current != null && !valid.isEmpty()) {
                populateUpcomingQueue(valid, current);
            }
        }
    }

    public synchronized boolean addSong(String songTitle) {
        if (songTitle == null || songTitles.contains(songTitle)) {
            return false;
        }
        songTitles.add(songTitle);
        List<Song> valid = resolvePlaylist();
        if (loaded && !valid.isEmpty()) {
            unload();
            loadAndPlay();
        }
        markDirty();
        return true;
    }

    public synchronized boolean removeSong(String songTitle) {
        if (!songTitles.remove(songTitle)) {
            return false;
        }
        String activeBefore = getEffectiveCurrentSongTitle();
        boolean removingActive = songTitle.equals(activeBefore) || songTitle.equals(currentSongTitle);
        boolean wasLoaded = this.loaded;
        if (wasLoaded) {
            unload();
        }
        if (removingActive) {
            currentSongTitle = null;
            currentTick = 0L;
        }
        List<Song> valid = resolvePlaylist();
        if (wasLoaded && !paused && !valid.isEmpty()) {
            loadAndPlay();
        }
        markDirty();
        return true;
    }

    public synchronized void reloadAfterSongsRefresh() {
        boolean wasLoaded = this.loaded;
        if (wasLoaded) {
            unload();
        }
        resolvePlaylist();
        if (wasLoaded && !paused && canLoad()) {
            loadAndPlay();
        }
    }

    // =========================================================================
    // Getters & Setters
    // =========================================================================

    public UUID getOwnerUuid() { return ownerUuid; }
    public int getId() { return id; }
    public String getOwnerName() { return ownerName; }
    public void setOwnerName(String ownerName) {
        if (ownerName != null && !ownerName.isBlank() && !ownerName.equals(this.ownerName)) {
            this.ownerName = ownerName;
            markDirty();
        }
    }
    public String getDisplayLabel() { return "#" + id; }
    public String getWorldName() { return worldName; }
    public int getBlockX() { return blockX; }
    public int getBlockY() { return blockY; }
    public int getBlockZ() { return blockZ; }
    public List<String> getSongTitles() { return List.copyOf(songTitles); }
    public List<String> getMissingSongs() { return missingSongs; }
    public int getRange() { return range; }
    public int getVolume() { return volume; }
    public boolean isAcoustics() { return acoustics; }
    public boolean isShuffle() { return shuffle; }
    public boolean isParticlesEnabled() { return particlesEnabled; }
    public boolean isDirectional() { return directional; }
    public boolean isPaused() { return paused; }
    public boolean isLoaded() { return loaded; }

    public @Nullable String getEffectiveCurrentSongTitle() {
        if (masterPlayer != null) {
            Song cur = masterPlayer.getCurrentSong();
            if (cur != null) {
                return cur.getMetadata().getTitle();
            }
        }
        return currentSongTitle;
    }

    public long getEffectiveCurrentTick() {
        if (masterPlayer != null) {
            return Math.max(0L, masterPlayer.getTick());
        }
        return currentTick;
    }

    public @Nullable String getCurrentSongTitle() { return currentSongTitle; }
    public long getCurrentTick() { return currentTick; }
    public int getActiveListenerCount() {
        return masterPlayer != null ? masterPlayer.getListeners().size() : 0;
    }
}
