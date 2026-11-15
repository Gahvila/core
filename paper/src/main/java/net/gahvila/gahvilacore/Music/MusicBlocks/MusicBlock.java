package net.gahvila.gahvilacore.Music.MusicBlocks;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.MusicManager;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.BukkitSongPlayer;
import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.Music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.Music.engine.player.emitter.GlobalSoundEmitter;
import net.gahvila.gahvilacore.Music.engine.player.emitter.StaticSoundEmitter;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class MusicBlock {

    private static final Particle.DustOptions DUST_DIRECT = new Particle.DustOptions(Color.fromRGB(0, 255, 0), 1.5f);
    private static final Particle.DustOptions DUST_PORTAL = new Particle.DustOptions(Color.fromRGB(0, 220, 255), 1.5f);
    private static final Particle.DustOptions DUST_SHADOW = new Particle.DustOptions(Color.fromRGB(255, 170, 0), 1.5f);
    private static final Particle.DustOptions DUST_ISOLATED = new Particle.DustOptions(Color.fromRGB(255, 0, 0), 1.5f);
    private static final Particle.DustOptions DUST_BEAM = new Particle.DustOptions(Color.fromRGB(200, 220, 255), 0.8f);

    private record CachedAcousticProfile(
            MusicBlockAcoustics.AcousticProfile profile,
            double eyeX,
            double eyeY,
            double eyeZ,
            long timestamp
    ) {}

    private final Map<UUID, CachedAcousticProfile> acousticCache = new ConcurrentHashMap<>();

    private final GahvilaCore plugin;
    private final MusicManager musicManager;
    private final String name;
    private final Location location;
    private final List<String> songTitles;
    private final int maxRange;
    private final int maxVolume;
    private final boolean acoustics;
    private final boolean mutable;
    private final boolean directional;

    private final List<Integer> triggerTicks;

    private long lastTriggeredTotalTime = -1;
    private long lastCheckedTime = -1;
    private boolean isPlaying = false;

    private SongPlayer masterPlayer;

    private BukkitTask particleTask;
    private BukkitTask updateTask;
    private BukkitTask schedulerTask;
    private SoundLocation soundLocation;
    private StaticSoundEmitter sharedStaticEmitter;
    private GlobalSoundEmitter sharedGlobalEmitter;

    public MusicBlock(GahvilaCore plugin, MusicManager musicManager, String name, Location location,
                      List<String> songTitles, int range, int volume, List<Integer> triggerTicks,
                      boolean acoustics, boolean mutable, boolean directional) {
        this.plugin = plugin;
        this.musicManager = musicManager;
        this.name = name;
        this.location = location;
        this.songTitles = songTitles;
        this.maxRange = range;
        this.maxVolume = volume;
        this.triggerTicks = triggerTicks;
        this.acoustics = acoustics;
        this.mutable = mutable;
        this.directional = directional;
    }

    public MusicBlock(GahvilaCore plugin, MusicManager musicManager, String name, Location location,
                      List<String> songTitles, int range, int volume, List<Integer> triggerTicks,
                      boolean acoustics, boolean mutable) {
        this(plugin, musicManager, name, location, songTitles, range, volume, triggerTicks, acoustics, mutable, true);
    }

    public MusicBlock(GahvilaCore plugin, MusicManager musicManager, String name, Location location,
                      List<String> songTitles, int range, int volume, List<Integer> triggerTicks, boolean acoustics) {
        this(plugin, musicManager, name, location, songTitles, range, volume, triggerTicks, acoustics, true, true);
    }

    public MusicBlock(GahvilaCore plugin, MusicManager musicManager, String name, Location location,
                      List<String> songTitles, int range, int volume, List<Integer> triggerTicks) {
        this(plugin, musicManager, name, location, songTitles, range, volume, triggerTicks, false, true, true);
    }

    public void start() {
        if (songTitles.isEmpty()) {
            Bukkit.getLogger().warning("Music block '" + name + "' has no songs and will not be started.");
            return;
        }

        this.soundLocation = new SoundLocation(
                location.getWorld().getName(),
                location.getX(),
                location.getY(),
                location.getZ()
        );
        if (this.directional) {
            this.sharedStaticEmitter = new StaticSoundEmitter(this.soundLocation, this.maxRange);
            this.sharedGlobalEmitter = null;
        } else {
            this.sharedStaticEmitter = null;
            this.sharedGlobalEmitter = new GlobalSoundEmitter(false);
        }

        // Check if list contains -1 (Infinite Loop Mode)
        if (triggerTicks.contains(-1)) {
            setupMasterPlayer(true); // Loop = true
            setupTasks();
        } else {
            startSchedulerTask();
        }
    }

    private void setupMasterPlayer(boolean loop) {
        if (this.masterPlayer != null) return;

        this.masterPlayer = new BukkitSongPlayer.Builder()
                .soundEmitter(this.directional ? this.sharedStaticEmitter : this.sharedGlobalEmitter)
                .transposeNotes(false)
                .volume(this.maxVolume)
                .build();

        int validSongCount = 0;
        for (String title : songTitles) {
            Song song = musicManager.getUnlistedSong(title);
            if (song != null) {
                masterPlayer.queueSong(song);
                validSongCount++;
            }
        }

        if (validSongCount == 0) {
            Bukkit.getLogger().warning("Music block '" + name + "' found no valid songs.");
            masterPlayer = null;
            return;
        }

        this.masterPlayer.loopQueue(loop);
        this.masterPlayer.shuffleQueue();
        this.masterPlayer.play();

        this.isPlaying = true;
    }

    private void triggerPlayback() {
        if (this.isPlaying) return;
        setupMasterPlayer(false);
        setupTasks();
    }

    private void startSchedulerTask() {
        this.schedulerTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            World world = location.getWorld();
            if (world == null) return;

            long currentFullTime = world.getFullTime();
            long currentDayTime = world.getTime();

            if (lastCheckedTime != -1 && currentFullTime < lastCheckedTime) {
                this.lastTriggeredTotalTime = -1;
            }
            this.lastCheckedTime = currentFullTime;

            if (shouldTrigger(currentDayTime, currentFullTime)) {
                triggerPlayback();
                this.lastTriggeredTotalTime = currentFullTime;
            }
        }, 0L, 20L);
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

    public void stop() {
        if (schedulerTask != null) {
            schedulerTask.cancel();
            schedulerTask = null;
        }
        stopActivePlaybackTasks();
    }

    private void stopActivePlaybackTasks() {
        if (particleTask != null) {
            particleTask.cancel();
            particleTask = null;
        }
        if (updateTask != null) {
            updateTask.cancel();
            updateTask = null;
        }

        if (masterPlayer != null) {
            masterPlayer.stop();
            masterPlayer = null;
        }
        if (sharedStaticEmitter != null) {
            sharedStaticEmitter.clearAllVirtualLocations();
        }
        if (sharedGlobalEmitter != null) {
            sharedGlobalEmitter.clearAllStates();
        }
        this.acousticCache.clear();
        this.isPlaying = false;
    }

    private void setupTasks() {
        startParticleTask();
        startUpdateTask();
    }

    private void startParticleTask() {
        Location particleLoc = location.clone().add(0.5, 1.2, 0.5);
        this.particleTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (masterPlayer != null && masterPlayer.isPlaying() && !masterPlayer.getListeners().isEmpty()) {
                location.getWorld().spawnParticle(Particle.NOTE, particleLoc, 1, 0, 0, 0, 0);
            }
        }, 0L, 20L);
    }

    private void startUpdateTask() {
        final double maxRangeSquared = (double) this.maxRange * this.maxRange;
        final double removeRange = (double) this.maxRange + 4.0;
        final double removeRangeSquared = removeRange * removeRange;
        final World blockWorld = location.getWorld();

        if (blockWorld == null) return;

        this.updateTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (masterPlayer == null) return;

            if (!masterPlayer.isPlaying()) {
                stopActivePlaybackTasks();
                return;
            }

            Map<UUID, AudioListener> activeListeners = masterPlayer.getListeners();

            // 1. Remove players who disconnected, changed worlds, or moved out of range (+4 block hysteresis buffer for smooth fade); update volume and acoustics for active listeners
            for (UUID uuid : activeListeners.keySet()) {
                Player p = Bukkit.getPlayer(uuid);
                if (p == null || !p.isOnline() || !p.getWorld().equals(blockWorld)) {
                    removeListenerState(uuid);
                    continue;
                }

                double distanceSq = p.getLocation().distanceSquared(location);
                float curVol = getSmoothedEmitterVolume(uuid);
                if (distanceSq > removeRangeSquared && curVol <= 0.008f) {
                    removeListenerState(uuid);
                } else if (distanceSq > (removeRangeSquared + 400.0)) {
                    // Hard cutoff if player teleports far away (>20 blocks beyond range)
                    removeListenerState(uuid);
                } else {
                    AudioListener listener = activeListeners.get(uuid);
                    if (listener != null) {
                        updatePlayerAcoustics(p, listener, distanceSq);
                    }
                }
            }

            // 2. Add players who entered the range
            for (Player player : blockWorld.getPlayers()) {
                double distanceSq = player.getLocation().distanceSquared(location);
                if (distanceSq <= maxRangeSquared) {
                    if (!activeListeners.containsKey(player.getUniqueId())) {
                        AudioListener listener = new AudioListener(player.getEntityId(), player.getUniqueId(), 0.0f);
                        updatePlayerAcoustics(player, listener, distanceSq);
                        masterPlayer.addListener(listener);
                    }
                }
            }
        }, 0L, 5L);
    }

    private void removeListenerState(UUID uuid) {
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
        boolean velocityMuted = this.mutable && isListeningToVelocity(player);

        if (velocityMuted) {
            // Player is listening to personal music from Velocity; smoothly mute this block for this listener
            Location lastLoc = sharedStaticEmitter != null ? sharedStaticEmitter.getSmoothedLocation(uuid) : null;
            applyEmitterTarget(uuid, listener, lastLoc != null ? lastLoc : location, 0.0f, 1.0f);

            // Invalidate acoustic cache so it recalculates fresh once Velocity music ends
            acousticCache.remove(uuid);

            if (MusicBlockAcoustics.isDebugging(uuid)) {
                renderDebugMuted(player);
            }
            return;
        }

        if (!this.acoustics) {
            float volume = calculateClosenessVolume(distanceSq);
            if (directional) {
                listener.setVolume(volume);
                if (sharedStaticEmitter != null) {
                    sharedStaticEmitter.clearVirtualLocation(uuid);
                }
            } else {
                applyEmitterTarget(uuid, listener, location, volume, 1.0f);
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
                && distanceSquared(eyeX, eyeY, eyeZ, cached.eyeX(), cached.eyeY(), cached.eyeZ()) < 0.01) { // < 0.10 blocks movement
            profile = cached.profile();
        } else {
            profile = MusicBlockAcoustics.calculateAcoustics(location, player, this.maxRange);
            acousticCache.put(uuid, new CachedAcousticProfile(profile, eyeX, eyeY, eyeZ, now));
        }

        applyEmitterTarget(uuid, listener, profile.soundLocation(), profile.volumeMultiplier(), profile.pitchModifier());

        if (MusicBlockAcoustics.isDebugging(uuid)) {
            renderDebug(player, profile);
        }
    }

    private static double distanceSquared(double x1, double y1, double z1, double x2, double y2, double z2) {
        double dx = x1 - x2;
        double dy = y1 - y2;
        double dz = z1 - z2;
        return dx * dx + dy * dy + dz * dz;
    }

    private void renderDebug(Player player, MusicBlockAcoustics.AcousticProfile profile) {
        float smoothed = getSmoothedEmitterVolume(player.getUniqueId());
        float currentVol = (sharedStaticEmitter != null || sharedGlobalEmitter != null)
                ? smoothed
                : profile.volumeMultiplier();

        Location origin = (sharedStaticEmitter != null && sharedStaticEmitter.getSmoothedLocation(player.getUniqueId()) != null)
                ? sharedStaticEmitter.getSmoothedLocation(player.getUniqueId())
                : profile.soundLocation();

        Location blockCenter = location.clone().add(0.5, 0.5, 0.5);
        Location eye = player.getEyeLocation();

        // 1. Particle at original music block
        player.spawnParticle(Particle.NOTE, blockCenter, 1, 0, 0, 0, 0);

        // 2. Beacon at virtual sound origin
        Particle.DustOptions dustColor;
        String modeColor;
        switch (profile.mode()) {
            case DIRECT -> {
                dustColor = DUST_DIRECT; // Lime green
                modeColor = "<green>DIRECT</green>";
            }
            case PORTAL -> {
                dustColor = DUST_PORTAL; // Cyan
                modeColor = "<aqua>PORTAL</aqua>";
            }
            case SHADOW -> {
                dustColor = DUST_SHADOW; // Gold / Amber
                modeColor = "<gold>SHADOW (Diffracted)</gold>";
            }
            default -> {
                dustColor = DUST_ISOLATED; // Red
                if (currentVol > 0.008f) {
                    modeColor = "<red>ISOLATED (Fading)</red>";
                } else {
                    modeColor = "<red>ISOLATED (Silent)</red>";
                }
            }
        }

        player.spawnParticle(Particle.DUST, origin, 4, 0.1, 0.1, 0.1, dustColor);

        // 3. Beam of particles connecting virtual sound origin to listener's eye (only when audible)
        if (currentVol > 0.008f) {
            Vector ray = eye.toVector().subtract(origin.toVector());
            double rayLen = ray.length();
            if (rayLen > 0.5) {
                Vector step = ray.clone().normalize().multiply(1.2);
                int count = (int) Math.min(15, rayLen / 1.2);
                Location pLoc = origin.clone();
                for (int i = 0; i < count; i++) {
                    pLoc.add(step);
                    player.spawnParticle(Particle.DUST, pLoc, 1, 0, 0, 0, DUST_BEAM);
                }
            }
        }

        // 4. Real-time HUD action bar showing smoothed audible volume
        String msg = String.format(
                "<gray>[<yellow>%s</yellow>]</gray> %s <gray>|</gray> Vol: <white>%.0f%%</white> <gray>|</gray> Exp: <white>%.0f%%</white> <gray>|</gray> Origin: <aqua>%.1f, %.1f, %.1f</aqua>",
                this.name,
                modeColor,
                currentVol * 100.0f,
                profile.exposure() * 100.0f,
                origin.getX(), origin.getY(), origin.getZ()
        );
        player.sendActionBar(MiniMessage.miniMessage().deserialize(msg));
    }

    private void renderDebugMuted(Player player) {
        float currentVol = getSmoothedEmitterVolume(player.getUniqueId());

        Location blockCenter = location.clone().add(0.5, 0.5, 0.5);
        player.spawnParticle(Particle.NOTE, blockCenter, 1, 0, 0, 0, 0);

        String msg = String.format(
                "<gray>[<yellow>%s</yellow>]</gray> <yellow>MUTED (Velocity Music Active)</yellow> <gray>|</gray> Vol: <white>%.0f%%</white>",
                this.name,
                currentVol * 100.0f
        );
        player.sendActionBar(MiniMessage.miniMessage().deserialize(msg));
    }

    private float calculateClosenessVolume(double distanceSq) {
        if (this.maxRange <= 0) return 1.0f;
        double distance = Math.sqrt(distanceSq);
        return (float) Math.max(0.0, 1.0 - (distance / this.maxRange));
    }

    public SongPlayer addPlayer(Player player) {
        if (player == null || masterPlayer == null) {
            return null;
        }
        if (!masterPlayer.getListeners().containsKey(player.getUniqueId())) {
            double distanceSq = player.getLocation().distanceSquared(location);
            AudioListener listener = new AudioListener(player.getEntityId(), player.getUniqueId(), 0.0f);
            updatePlayerAcoustics(player, listener, distanceSq);
            masterPlayer.addListener(listener);
        }
        return masterPlayer;
    }

    public void removePlayer(Player player) {
        if (player != null) {
            removeListenerState(player.getUniqueId());
        }
    }

    public String getName() { return name; }
    public Location getLocation() { return location; }
    public List<String> getSongTitles() { return songTitles; }
    public int getRange() { return maxRange; }
    public int getVolume() { return maxVolume; }
    public List<Integer> getTriggerTicks() { return triggerTicks; }
    public boolean isAcousticsEnabled() { return acoustics; }
    public boolean isMutable() { return mutable; }
    public boolean isDirectional() { return directional; }
}
