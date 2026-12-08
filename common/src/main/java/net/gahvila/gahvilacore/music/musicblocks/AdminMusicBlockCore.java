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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Platform-neutral Admin MusicBlock runtime supporting infinite loop or world-time triggered playback,
 * directional 3D / stereo emitters, Velocity personal music muting, and 3D raytraced acoustics.
 */
public class AdminMusicBlockCore {

    private record CachedAcousticProfile(
            MusicBlockAcousticsCore.AcousticProfile profile,
            double eyeX,
            double eyeY,
            double eyeZ,
            long timestamp
    ) {}

    private final MusicBlockPlatform platform;
    private final String name;
    private final SoundLocation location;
    private final List<String> songTitles;
    private final int maxRange;
    private final int maxVolume;
    private final List<Integer> triggerTicks;
    private final boolean acoustics;
    private final boolean mutable;
    private final boolean directional;

    private final Map<UUID, CachedAcousticProfile> acousticCache = new ConcurrentHashMap<>();

    private long lastTriggeredTotalTime = -1;
    private long lastCheckedTime = -1;
    private volatile boolean active = false;
    private volatile boolean isPlaying = false;

    private SongPlayer masterPlayer;
    private SoundEmitter emitter;
    private @Nullable AcousticControl acousticControl;

    public AdminMusicBlockCore(
            MusicBlockPlatform platform,
            String name,
            SoundLocation location,
            List<String> songTitles,
            int range,
            int volume,
            List<Integer> triggerTicks,
            boolean acoustics,
            boolean mutable,
            boolean directional
    ) {
        this.platform = platform;
        this.name = name;
        this.location = location;
        this.songTitles = List.copyOf(songTitles);
        this.maxRange = Math.max(1, range);
        this.maxVolume = Math.max(0, Math.min(100, volume));
        this.triggerTicks = List.copyOf(triggerTicks);
        this.acoustics = acoustics;
        this.mutable = mutable;
        this.directional = directional;
    }

    public synchronized void start() {
        if (songTitles.isEmpty()) {
            platform.getLogger().warn("Music block '{}' has no songs and will not be started.", name);
            return;
        }

        if (this.directional) {
            this.emitter = platform.createDirectionalEmitter(this.location, this.maxRange);
        } else {
            this.emitter = platform.createNonDirectionalEmitter();
        }
        this.acousticControl = (this.emitter instanceof AcousticControl ac) ? ac : null;
        this.active = true;

        if (triggerTicks.contains(-1)) {
            setupMasterPlayer(true);
        }
    }

    private void setupMasterPlayer(boolean loop) {
        if (this.masterPlayer != null) {
            return;
        }

        this.masterPlayer = new SongPlayer.Builder()
                .soundEmitter(this.emitter)
                .transposeNotes(false)
                .volume(this.maxVolume)
                .build();

        List<Song> resolvedSongs = new ArrayList<>();
        for (String title : songTitles) {
            Song song = platform.getSongCatalog().getUnlistedSong(title);
            if (song != null) {
                resolvedSongs.add(song);
            }
        }

        if (resolvedSongs.isEmpty()) {
            platform.getLogger().warn("Music block '{}' found no valid songs.", name);
            masterPlayer = null;
            return;
        }

        this.masterPlayer.loopQueue(loop);
        this.masterPlayer.queueSongsPrepared(resolvedSongs);
        this.masterPlayer.shuffleQueue();
        this.masterPlayer.play();
        this.isPlaying = true;
    }

    public synchronized void stop() {
        this.active = false;
        stopActivePlayback();
    }

    private void stopActivePlayback() {
        if (masterPlayer != null) {
            masterPlayer.stop();
            masterPlayer = null;
        }
        if (acousticControl != null) {
            acousticControl.clearAllListenerStates();
        }
        acousticCache.clear();
        isPlaying = false;
    }

    /**
     * Called on the main server loop every 5 ticks (250ms).
     * {@code checkScheduleAndParticles} is {@code true} every 20 ticks (1s).
     */
    public synchronized void tick(boolean checkScheduleAndParticles) {
        if (!active) {
            return;
        }
        String worldName = location.world();
        if (!platform.isWorldLoaded(worldName)) {
            return;
        }

        // 1. Time-based trigger check (when not infinite loop)
        if (checkScheduleAndParticles && !triggerTicks.contains(-1)) {
            long currentFullTime = platform.getWorldFullTime(worldName);
            long currentDayTime = platform.getWorldDayTime(worldName);
            if (lastCheckedTime != -1 && currentFullTime < lastCheckedTime) {
                lastTriggeredTotalTime = -1;
            }
            lastCheckedTime = currentFullTime;

            if (!isPlaying && shouldTrigger(currentDayTime, currentFullTime)) {
                setupMasterPlayer(false);
                lastTriggeredTotalTime = currentFullTime;
            }
        }

        if (masterPlayer == null) {
            return;
        }
        if (!masterPlayer.isPlaying()) {
            stopActivePlayback();
            return;
        }

        // 2. Note particle every 20 ticks when at least one listener is present
        if (checkScheduleAndParticles && !masterPlayer.getListeners().isEmpty()) {
            platform.spawnNoteParticle(worldName, location.x() + 0.5, location.y() + 1.2, location.z() + 0.5);
        }

        // 3. Listener updates
        double maxRangeSq = (double) maxRange * maxRange;
        double removeRange = (double) maxRange + 4.0;
        double removeRangeSq = removeRange * removeRange;

        Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

        for (UUID uuid : List.copyOf(activeListeners.keySet())) {
            MusicBlockPlatform.OnlinePlayerInfo player = platform.getOnlinePlayer(uuid);
            if (player == null || !platform.matchesWorld(worldName, player.worldName())) {
                removeListenerState(uuid);
                continue;
            }

            double distanceSq = player.distanceSquaredTo(location.x(), location.y(), location.z());
            float curVol = getSmoothedEmitterVolume(uuid);
            if ((distanceSq > removeRangeSq && curVol <= 0.008f) || distanceSq > (removeRangeSq + 400.0)) {
                removeListenerState(uuid);
            } else {
                AudioListener listener = activeListeners.get(uuid);
                if (listener != null) {
                    updatePlayerAcoustics(player, listener, distanceSq);
                }
            }
        }

        for (MusicBlockPlatform.OnlinePlayerInfo player : platform.getOnlinePlayersInWorld(worldName)) {
            double distanceSq = player.distanceSquaredTo(location.x(), location.y(), location.z());
            if (distanceSq <= maxRangeSq && !activeListeners.containsKey(player.uuid())) {
                AudioListener listener = new AudioListener(player.entityId(), player.uuid(), 0.0f);
                updatePlayerAcoustics(player, listener, distanceSq);
                masterPlayer.addListener(listener);
            }
        }
    }

    private boolean shouldTrigger(long currentDayTime, long currentFullTime) {
        if (lastTriggeredTotalTime != -1 && Math.abs(currentFullTime - lastTriggeredTotalTime) < 100) {
            return false;
        }
        for (int tick : triggerTicks) {
            if (Math.abs(currentDayTime - tick) <= 30) {
                return true;
            }
        }
        return false;
    }

    private void removeListenerState(UUID uuid) {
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
        boolean velocityMuted = this.mutable && platform.isListeningToVelocity(uuid);

        if (velocityMuted) {
            SoundLocation lastLoc = acousticControl != null ? acousticControl.getSmoothedLocation(uuid) : null;
            applyEmitterTarget(uuid, listener, lastLoc != null ? lastLoc : location, 0.0f, 1.0f);
            acousticCache.remove(uuid);

            if (MusicBlockAcousticsCore.isDebugging(uuid)) {
                platform.renderAcousticsDebugMuted(uuid, this.name, this.location, getSmoothedEmitterVolume(uuid));
            }
            return;
        }

        if (!this.acoustics) {
            float volume = calculateClosenessVolume(distanceSq);
            if (directional) {
                listener.setVolume(volume);
                if (acousticControl != null) {
                    acousticControl.clearListenerState(uuid);
                }
            } else {
                applyEmitterTarget(uuid, listener, location, volume, 1.0f);
            }
            return;
        }

        long now = System.currentTimeMillis();
        CachedAcousticProfile cached = acousticCache.get(uuid);
        MusicBlockAcousticsCore.AcousticProfile profile;

        if (cached != null
                && (now - cached.timestamp()) < 1000L
                && distanceSquared(player.eyeX(), player.eyeY(), player.eyeZ(), cached.eyeX(), cached.eyeY(), cached.eyeZ()) < 0.01) {
            profile = cached.profile();
        } else {
            AcousticWorldView worldView = platform.getAcousticWorldView(location.world());
            profile = MusicBlockAcousticsCore.calculateAcoustics(
                    worldView,
                    location.x(), location.y(), location.z(),
                    player.eyeX(), player.eyeY(), player.eyeZ(),
                    player.x(), player.y() + 1.0, player.z(),
                    this.maxRange
            );
            acousticCache.put(uuid, new CachedAcousticProfile(profile, player.eyeX(), player.eyeY(), player.eyeZ(), now));
        }

        applyEmitterTarget(uuid, listener, profile.soundLocation(), profile.volumeMultiplier(), profile.pitchModifier());

        if (MusicBlockAcousticsCore.isDebugging(uuid)) {
            float currentVol = acousticControl != null ? getSmoothedEmitterVolume(uuid) : profile.volumeMultiplier();
            SoundLocation smoothedOrigin = (directional && acousticControl != null && acousticControl.getSmoothedLocation(uuid) != null)
                    ? acousticControl.getSmoothedLocation(uuid)
                    : profile.soundLocation();
            platform.renderAcousticsDebug(uuid, this.name, this.location, profile, currentVol, smoothedOrigin);
        }
    }

    private float calculateClosenessVolume(double distanceSq) {
        if (this.maxRange <= 0) return 1.0f;
        double distance = Math.sqrt(distanceSq);
        return (float) Math.max(0.0, 1.0 - (distance / this.maxRange));
    }

    private static double distanceSquared(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }

    public synchronized @Nullable SongPlayer addPlayer(MusicBlockPlatform.OnlinePlayerInfo player) {
        if (player == null || masterPlayer == null) {
            return null;
        }
        if (!masterPlayer.getListeners().containsKey(player.uuid())) {
            double distanceSq = player.distanceSquaredTo(location.x(), location.y(), location.z());
            AudioListener listener = new AudioListener(player.entityId(), player.uuid(), 0.0f);
            updatePlayerAcoustics(player, listener, distanceSq);
            masterPlayer.addListener(listener);
        }
        return masterPlayer;
    }

    public synchronized void removePlayer(UUID uuid) {
        if (uuid != null) {
            removeListenerState(uuid);
        }
    }

    public String getName() { return name; }
    public SoundLocation getLocation() { return location; }
    public List<String> getSongTitles() { return songTitles; }
    public int getRange() { return maxRange; }
    public int getVolume() { return maxVolume; }
    public List<Integer> getTriggerTicks() { return triggerTicks; }
    public boolean isAcousticsEnabled() { return acoustics; }
    public boolean isMutable() { return mutable; }
    public boolean isDirectional() { return directional; }
    public boolean isPlaying() { return isPlaying; }
}
