package net.gahvila.gahvilacore.Music.PlayerMusicBlocks;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.MusicBlocks.MusicBlockAcoustics;
import net.gahvila.gahvilacore.Music.MusicManager;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.BukkitSongPlayer;
import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.Music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.Music.engine.player.emitter.GlobalSoundEmitter;
import net.gahvila.gahvilacore.Music.engine.player.emitter.StaticSoundEmitter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Represents a personal, claim/plot-aware MusicBlock owned by a player.
 * Supports dynamic load/unload with a 10-second grace period and persistent pause/resume state.
 */
public class PlayerMusicBlock {

    public static final long UNLOAD_GRACE_PERIOD_MS = 10_000L;

    private record CachedAcousticProfile(
            MusicBlockAcoustics.AcousticProfile profile,
            double eyeX,
            double eyeY,
            double eyeZ,
            long timestamp
    ) {}

    private final GahvilaCore plugin;
    private final MusicManager musicManager;
    private final Runnable onDirtyCallback;

    private final UUID ownerUuid;
    private final int id;
    private volatile String ownerName;

    // Integer block coordinates in target world
    private volatile String worldName;
    private volatile int blockX;
    private volatile int blockY;
    private volatile int blockZ;
    private volatile Location blockLocation;

    private final CopyOnWriteArrayList<String> songTitles = new CopyOnWriteArrayList<>();
    private volatile List<String> missingSongs = List.of();

    private volatile int range;
    private volatile int volume;
    private volatile boolean acoustics;
    private volatile boolean shuffle;
    private volatile boolean particlesEnabled;
    private volatile boolean directional;

    // Persistent playback state
    private volatile boolean paused;
    private volatile String currentSongTitle;
    private volatile long currentTick;

    // Runtime state (active only when loaded)
    private volatile boolean loaded = false;
    private volatile long lastActiveListenerMs = 0L;
    private volatile long lastStateSyncMs = 0L;

    private SongPlayer masterPlayer;
    private StaticSoundEmitter sharedStaticEmitter;
    private GlobalSoundEmitter sharedGlobalEmitter;
    private final Map<UUID, CachedAcousticProfile> acousticCache = new ConcurrentHashMap<>();
    private int shuffleCycleRemaining = 0;

    public PlayerMusicBlock(
            GahvilaCore plugin,
            MusicManager musicManager,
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
            String currentSongTitle,
            long currentTick
    ) {
        this.plugin = plugin;
        this.musicManager = musicManager;
        this.onDirtyCallback = onDirtyCallback;
        this.ownerUuid = ownerUuid;
        this.id = id;
        this.ownerName = ownerName != null ? ownerName : "";
        this.worldName = worldName;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        World world = worldName != null ? Bukkit.getWorld(worldName) : null;
        this.blockLocation = world != null ? new Location(world, blockX, blockY, blockZ) : null;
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

    public synchronized Location resolveLocation() {
        Location loc = this.blockLocation;
        if (loc != null && loc.getWorld() != null) {
            return loc;
        }
        if (worldName == null) {
            return null;
        }
        World world = Bukkit.getWorld(worldName);
        if (world != null) {
            loc = new Location(world, blockX, blockY, blockZ);
            this.blockLocation = loc;
            return loc;
        }
        return null;
    }

    private void markDirty() {
        if (onDirtyCallback != null) {
            onDirtyCallback.run();
        }
    }

    /**
     * Resolves playlist against currently loaded songs in MusicManager and performs error recovery
     * if saved songs no longer exist.
     */
    public synchronized List<Song> resolvePlaylist() {
        if (!Boolean.TRUE.equals(musicManager.getLoadState())) {
            return List.of();
        }

        List<Song> valid = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String title : songTitles) {
            Song song = musicManager.getSong(title);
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

        // Verify saved currentSongTitle still resolves cleanly; recover to first valid song if missing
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
        Location loc = resolveLocation();
        return !paused
                && loc != null
                && loc.getWorld() != null
                && Boolean.TRUE.equals(musicManager.getLoadState())
                && !songTitles.isEmpty();
    }

    /**
     * Loads the audio engine for this MusicBlock and resumes from saved song/tick.
     */
    public synchronized boolean loadAndPlay() {
        if (loaded) {
            return true;
        }
        Location loc = resolveLocation();
        if (paused || loc == null || loc.getWorld() == null) {
            return false;
        }
        List<Song> validSongs = resolvePlaylist();
        if (validSongs.isEmpty()) {
            return false;
        }

        SoundLocation soundLoc = new SoundLocation(
                loc.getWorld().getName(),
                loc.getBlockX() + 0.5,
                loc.getBlockY() + 0.5,
                loc.getBlockZ() + 0.5
        );
        if (this.directional) {
            this.sharedStaticEmitter = new StaticSoundEmitter(soundLoc, this.range);
            this.sharedGlobalEmitter = null;
        } else {
            this.sharedStaticEmitter = null;
            this.sharedGlobalEmitter = new GlobalSoundEmitter(false);
        }
        this.masterPlayer = new BukkitSongPlayer.Builder()
                .soundEmitter(this.directional ? this.sharedStaticEmitter : this.sharedGlobalEmitter)
                .transposeNotes(false)
                .volume(this.volume)
                .build();

        setupQueueAtSavedPosition(validSongs);

        this.masterPlayer.setSongNextListener(event -> handleSongTransition(event.getSongPlayer().getCurrentSong()));

        if (Bukkit.isPrimaryThread()) {
            attachNearbyListeners(loc, loc.getWorld().getPlayers());
        }

        this.masterPlayer.play();
        this.loaded = true;
        this.lastActiveListenerMs = System.currentTimeMillis();
        this.lastStateSyncMs = this.lastActiveListenerMs;
        return true;
    }

    private void attachNearbyListeners(Location loc, List<Player> worldPlayers) {
        if (masterPlayer == null || loc == null || worldPlayers == null || worldPlayers.isEmpty()) {
            return;
        }
        double maxRangeSq = (double) range * range;
        double centerX = loc.getBlockX() + 0.5;
        double centerY = loc.getBlockY() + 0.5;
        double centerZ = loc.getBlockZ() + 0.5;
        Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

        for (Player player : worldPlayers) {
            UUID uuid = player.getUniqueId();
            if (activeListeners.containsKey(uuid)) {
                continue;
            }
            double distanceSq = distanceToCenterSq(player.getLocation(), centerX, centerY, centerZ);
            if (distanceSq <= maxRangeSq && isEligibleToLoadOrHear(player, loc)) {
                AudioListener listener = new AudioListener(player.getEntityId(), uuid, 0.0f);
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
            // Saved tick finished; advance cleanly to next song in playlist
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
        // Re-append active song at the back so loopQueue(true) cycles back cleanly without back-to-back repeats
        upcoming.add(activeSong);

        this.masterPlayer.getQueue().clearQueue();
        this.masterPlayer.loopQueue(true);
        this.masterPlayer.queueSongsPrepared(upcoming);
        this.shuffleCycleRemaining = upcoming.size();
    }

    private synchronized void handleSongTransition(Song next) {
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

    /**
     * Snapshots current song and tick into persistent fields and stops active audio tasks.
     */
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
        if (sharedStaticEmitter != null) {
            sharedStaticEmitter.clearAllVirtualLocations();
            sharedStaticEmitter = null;
        }
        if (sharedGlobalEmitter != null) {
            sharedGlobalEmitter.clearAllStates();
            sharedGlobalEmitter = null;
        }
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

    /**
     * Updates active listeners and checks whether this block should remain loaded.
     *
     * @return true if this block still has active listeners OR is still inside its 10s grace period;
     *         false if it has exceeded the 10s grace period and was unloaded.
     */
    public synchronized void updateListeners(List<Player> worldPlayers, long nowMs, boolean spawnNoteParticles) {
        if (!loaded || masterPlayer == null) {
            return;
        }

        if (!masterPlayer.isPlaying()) {
            // Engine unexpectedly stopped (e.g., all songs disappeared on reload)
            unload();
            return;
        }

        Location loc = this.blockLocation;
        if (loc == null || loc.getWorld() == null) {
            unload();
            return;
        }

        double maxRangeSq = (double) range * range;
        double removeRange = (double) range + 4.0;
        double removeRangeSq = removeRange * removeRange;
        double centerX = loc.getBlockX() + 0.5;
        double centerY = loc.getBlockY() + 0.5;
        double centerZ = loc.getBlockZ() + 0.5;

        Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

        // 1. Update or remove existing listeners
        for (UUID uuid : List.copyOf(activeListeners.keySet())) {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !p.isOnline() || !p.getWorld().equals(loc.getWorld())) {
                removeListenerInternal(uuid);
                continue;
            }

            if (!MusicBlockProtectionHook.canHearInPlot(p.getLocation(), loc)) {
                removeListenerInternal(uuid);
                continue;
            }

            double distanceSq = distanceToCenterSq(p.getLocation(), centerX, centerY, centerZ);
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

        // 2. Add new eligible listeners in range
        attachNearbyListeners(loc, worldPlayers);

        // Check active listeners & 10-second unload grace period
        boolean hasAudibleListener = false;
        for (UUID uuid : activeListeners.keySet()) {
            Player p = Bukkit.getPlayer(uuid);
            if (p != null && p.isOnline() && !isListeningToVelocity(p)) {
                hasAudibleListener = true;
                break;
            }
        }

        if (hasAudibleListener) {
            this.lastActiveListenerMs = nowMs;
            if (spawnNoteParticles && this.particlesEnabled) {
                loc.getWorld().spawnParticle(
                        Particle.NOTE,
                        centerX, loc.getBlockY() + 1.2, centerZ,
                        1, 0, 0, 0, 0
                );
            }
        } else if (nowMs - this.lastActiveListenerMs >= UNLOAD_GRACE_PERIOD_MS) {
            unload();
            return;
        }

        snapshotIfDue(nowMs);
    }

    public boolean isEligibleToLoadOrHear(Player player, Location loc) {
        if (player == null || !player.isOnline() || loc == null || loc.getWorld() == null) {
            return false;
        }
        if (!player.getWorld().equals(loc.getWorld())) {
            return false;
        }
        if (isListeningToVelocity(player)) {
            return false;
        }
        return MusicBlockProtectionHook.canHearInPlot(player.getLocation(), loc);
    }

    private void removeListenerInternal(UUID uuid) {
        if (masterPlayer != null) {
            masterPlayer.removeListener(uuid);
        }
        if (sharedStaticEmitter != null) {
            sharedStaticEmitter.clearVirtualLocation(uuid);
        }
        if (sharedGlobalEmitter != null) {
            sharedGlobalEmitter.clearState(uuid);
        }
        acousticCache.remove(uuid);
    }

    private float getSmoothedEmitterVolume(UUID uuid) {
        if (sharedStaticEmitter != null) {
            return sharedStaticEmitter.getSmoothedVolume(uuid);
        }
        if (sharedGlobalEmitter != null) {
            return sharedGlobalEmitter.getSmoothedVolume(uuid);
        }
        return 0.0f;
    }

    private void applyEmitterTarget(UUID uuid, AudioListener listener, Location targetLoc, float targetVol, float targetPitch) {
        if (directional) {
            if (sharedStaticEmitter != null) {
                sharedStaticEmitter.updateAcoustics(uuid, targetLoc, targetVol, targetPitch);
                listener.setVolume(sharedStaticEmitter.getSmoothedVolume(uuid));
            } else {
                listener.setVolume(targetVol);
            }
        } else {
            if (sharedGlobalEmitter != null) {
                sharedGlobalEmitter.updateState(uuid, targetVol, targetPitch);
                float smoothed = sharedGlobalEmitter.getSmoothedVolume(uuid);
                listener.setVolume(smoothed * smoothed);
            } else {
                listener.setVolume(targetVol * targetVol);
            }
        }
    }

    private boolean isListeningToVelocity(Player player) {
        if (player == null || plugin.getMusicSyncManager() == null) return false;
        return plugin.getMusicSyncManager().getSyncState(player.getUniqueId()).isPlaying();
    }

    private void updatePlayerAcoustics(Player player, AudioListener listener, double distanceSq) {
        UUID uuid = player.getUniqueId();
        boolean velocityMuted = isListeningToVelocity(player);

        if (velocityMuted) {
            Location lastLoc = sharedStaticEmitter != null ? sharedStaticEmitter.getSmoothedLocation(uuid) : null;
            applyEmitterTarget(uuid, listener, lastLoc != null ? lastLoc : blockLocation, 0.0f, 1.0f);
            acousticCache.remove(uuid);
            return;
        }

        if (!this.acoustics) {
            float vol = calculateClosenessVolume(distanceSq);
            if (directional) {
                listener.setVolume(vol);
                if (sharedStaticEmitter != null) {
                    sharedStaticEmitter.clearVirtualLocation(uuid);
                }
            } else {
                applyEmitterTarget(uuid, listener, blockLocation, vol, 1.0f);
            }
            return;
        }

        Location eye = player.getEyeLocation();
        double eyeX = eye.getX();
        double eyeY = eye.getY();
        double eyeZ = eye.getZ();
        long now = System.currentTimeMillis();

        CachedAcousticProfile cached = acousticCache.get(uuid);
        MusicBlockAcoustics.AcousticProfile profile;

        if (cached != null
                && (now - cached.timestamp()) < 1000L
                && distanceSq(eyeX, eyeY, eyeZ, cached.eyeX(), cached.eyeY(), cached.eyeZ()) < 0.01) {
            profile = cached.profile();
        } else {
            profile = MusicBlockAcoustics.calculateAcoustics(blockLocation, player, this.range);
            acousticCache.put(uuid, new CachedAcousticProfile(profile, eyeX, eyeY, eyeZ, now));
        }

        applyEmitterTarget(uuid, listener, profile.soundLocation(), profile.volumeMultiplier(), profile.pitchModifier());
    }

    private float calculateClosenessVolume(double distanceSq) {
        if (this.range <= 0) return 1.0f;
        double distance = Math.sqrt(distanceSq);
        return (float) Math.max(0.0, 1.0 - (distance / this.range));
    }

    private static double distanceToCenterSq(Location playerLoc, double cx, double cy, double cz) {
        double dx = playerLoc.getX() - cx;
        double dy = playerLoc.getY() - cy;
        double dz = playerLoc.getZ() - cz;
        return dx * dx + dy * dy + dz * dz;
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

    public synchronized void setLocation(Location newLocation) {
        boolean wasLoaded = this.loaded;
        if (wasLoaded) {
            unload();
        }
        if (newLocation != null && newLocation.getWorld() != null) {
            this.worldName = newLocation.getWorld().getName();
            this.blockX = newLocation.getBlockX();
            this.blockY = newLocation.getBlockY();
            this.blockZ = newLocation.getBlockZ();
            this.blockLocation = new Location(newLocation.getWorld(), this.blockX, this.blockY, this.blockZ);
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
            // Snapshot & stop before mutating currentSongTitle so unload() doesn't write the removed song back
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
    public String getDisplayLabel() {
        return "#" + id;
    }
    public String getWorldName() { return worldName; }
    public int getBlockX() { return blockX; }
    public int getBlockY() { return blockY; }
    public int getBlockZ() { return blockZ; }
    public Location getBlockLocation() {
        Location loc = resolveLocation();
        return loc != null ? loc.clone() : null;
    }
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

    public String getEffectiveCurrentSongTitle() {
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

    public String getCurrentSongTitle() { return currentSongTitle; }
    public long getCurrentTick() { return currentTick; }
    public int getActiveListenerCount() {
        return masterPlayer != null ? masterPlayer.getListeners().size() : 0;
    }
}
