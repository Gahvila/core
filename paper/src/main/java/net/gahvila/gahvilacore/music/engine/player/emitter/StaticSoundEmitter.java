package net.gahvila.gahvilacore.music.engine.player.emitter;

import net.gahvila.gahvilacore.music.engine.audio.AcousticState;
import net.gahvila.gahvilacore.music.engine.audio.SpatialPlaybackMath;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sound emitter bound to a static world coordinate, used by MusicBlocks.
 * Delegates acoustic smoothing to {@link AcousticState} and OpenAL distance mapping to {@link SpatialPlaybackMath}.
 */
public class StaticSoundEmitter extends SoundEmitter implements AcousticControl {

    private static final org.bukkit.SoundCategory[] BUKKIT_CATEGORIES;
    static {
        SoundCategory[] values = SoundCategory.values();
        BUKKIT_CATEGORIES = new org.bukkit.SoundCategory[values.length];
        for (int i = 0; i < values.length; i++) {
            BUKKIT_CATEGORIES[i] = org.bukkit.SoundCategory.valueOf(values[i].name());
        }
    }

    public final SoundLocation location;
    private volatile Location cachedLocation;
    private final Map<UUID, AcousticState> listenerAcousticStates = new ConcurrentHashMap<>();

    public StaticSoundEmitter(SoundLocation location) {
        this(location, 16);
    }

    public StaticSoundEmitter(SoundLocation location, int maxRange) {
        this.location = location;
    }

    @Override
    public void updateAcoustics(UUID uuid, @Nullable SoundLocation targetLoc, float targetVol, float targetPitch) {
        if (uuid == null || targetLoc == null) return;
        listenerAcousticStates.computeIfAbsent(uuid, k -> new AcousticState())
                .updateTarget(targetLoc, targetVol, targetPitch);
    }

    public void updateAcoustics(UUID uuid, Location targetLoc, float targetVol, float targetPitch) {
        if (uuid == null || targetLoc == null || targetLoc.getWorld() == null) return;
        updateAcoustics(
                uuid,
                new SoundLocation(targetLoc.getWorld().getName(), targetLoc.getX(), targetLoc.getY(), targetLoc.getZ()),
                targetVol,
                targetPitch
        );
    }

    @Override
    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    @Override
    public @Nullable SoundLocation getSmoothedLocation(UUID uuid) {
        if (uuid == null) return null;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getLocation() : null;
    }

    public @Nullable Location getSmoothedBukkitLocation(UUID uuid) {
        SoundLocation sl = getSmoothedLocation(uuid);
        if (sl == null) return null;
        World world = Bukkit.getWorld(sl.world());
        return world != null ? new Location(world, sl.x(), sl.y(), sl.z()) : null;
    }

    @Override
    public void clearListenerState(UUID uuid) {
        clearVirtualLocation(uuid);
    }

    @Override
    public void clearAllListenerStates() {
        clearAllVirtualLocations();
    }

    public void clearVirtualLocation(UUID uuid) {
        if (uuid != null) {
            listenerAcousticStates.remove(uuid);
        }
    }

    public void clearAllVirtualLocations() {
        listenerAcousticStates.clear();
    }

    public SoundLocation getLocation() {
        return location;
    }

    private Location resolveLocation() {
        Location loc = this.cachedLocation;
        if (loc != null && loc.getWorld() != null) {
            return loc;
        }
        World world = Bukkit.getWorld(location.world());
        if (world == null) {
            return null;
        }
        loc = new Location(world, location.x(), location.y(), location.z());
        this.cachedLocation = loc;
        return loc;
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    ) {
        playSound(listener, sound, category, volume, pitch, panning, null);
    }

    @Override
    public void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning,
            @Nullable Long seed
    ) {
        if (listener == null || location == null || volume <= 0.0001f) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        AcousticState state = listenerAcousticStates.get(listener.uuid());
        if (state != null && state.getVolume() <= 0.0001f) {
            return;
        }

        double soundX;
        double soundY;
        double soundZ;
        String targetWorld;
        SoundLocation virtualLoc = state != null ? state.getLocation() : null;
        if (virtualLoc != null) {
            targetWorld = virtualLoc.world();
            soundX = virtualLoc.x();
            soundY = virtualLoc.y();
            soundZ = virtualLoc.z();
        } else {
            Location resolved = resolveLocation();
            if (resolved == null || resolved.getWorld() == null) return;
            targetWorld = resolved.getWorld().getName();
            soundX = resolved.getX();
            soundY = resolved.getY();
            soundZ = resolved.getZ();
        }
        if (!player.getWorld().getName().equals(targetWorld)) return;

        float effectivePitch = pitch;
        if (state != null) {
            effectivePitch *= state.getPitch();
        }

        Location playerEye = player.getEyeLocation();
        SpatialPlaybackMath.PlaybackSpec spec = SpatialPlaybackMath.resolvePlayback(
                playerEye.getX(), playerEye.getY(), playerEye.getZ(),
                soundX, soundY, soundZ,
                volume
        );
        if (spec.packetVolume() <= 0.00005f) return;

        if (seed != null) {
            try {
                final float p = effectivePitch;
                net.kyori.adventure.sound.Sound adventureSound = net.kyori.adventure.sound.Sound.sound(b ->
                        b.type(Key.key(sound))
                                .source(TetoSpeechOptions.toAdventureSource(category))
                                .volume(spec.packetVolume())
                                .pitch(p)
                                .seed(seed)
                );
                player.playSound(adventureSound, spec.x(), spec.y(), spec.z());
                return;
            } catch (Exception ignored) {
            }
        }

        Location playLoc = new Location(player.getWorld(), spec.x(), spec.y(), spec.z());
        org.bukkit.SoundCategory bukkitCat = BUKKIT_CATEGORIES[category.ordinal()];
        player.playSound(playLoc, sound, bukkitCat, spec.packetVolume(), effectivePitch);
    }

    public static class PlaybackSpec {
        public final Location playLocation;
        public final float packetVolume;

        public PlaybackSpec(Location playLocation, float packetVolume) {
            this.playLocation = playLocation;
            this.packetVolume = packetVolume;
        }
    }

    public static PlaybackSpec resolvePlayback(Location playerEye, Location soundLoc, float targetVol) {
        if (playerEye == null || soundLoc == null || targetVol <= 0.0001f) {
            return new PlaybackSpec(soundLoc, 0.0f);
        }
        SpatialPlaybackMath.PlaybackSpec spec = SpatialPlaybackMath.resolvePlayback(
                playerEye.getX(), playerEye.getY(), playerEye.getZ(),
                soundLoc.getX(), soundLoc.getY(), soundLoc.getZ(),
                targetVol
        );
        return new PlaybackSpec(new Location(soundLoc.getWorld(), spec.x(), spec.y(), spec.z()), spec.packetVolume());
    }

    public static float calculatePacketVolume(double dist, float targetVol) {
        return SpatialPlaybackMath.calculatePacketVolume(dist, targetVol);
    }

    @Override
    public boolean supportsBlanketStop() {
        return false;
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        if (sound == null || sound.isBlank()) {
            listenerAcousticStates.remove(listener.uuid());
            return;
        }

        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        org.bukkit.SoundCategory bukkitCategory = category != null ? BUKKIT_CATEGORIES[category.ordinal()] : null;
        if (bukkitCategory != null) {
            player.stopSound(sound, bukkitCategory);
        } else {
            player.stopSound(sound);
        }
    }
}
