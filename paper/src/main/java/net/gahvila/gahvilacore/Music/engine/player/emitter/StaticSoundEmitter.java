package net.gahvila.gahvilacore.Music.engine.player.emitter;

import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.Music.engine.player.SoundLocation;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sound emitter bound to a static world coordinate, used by MusicBlocks.
 * Supports smooth 3D spatial acoustic interpolation (portals, stairwells, and muffling).
 */
public class StaticSoundEmitter extends SoundEmitter {

    private static final org.bukkit.SoundCategory[] BUKKIT_CATEGORIES;
    static {
        SoundCategory[] values = SoundCategory.values();
        BUKKIT_CATEGORIES = new org.bukkit.SoundCategory[values.length];
        for (int i = 0; i < values.length; i++) {
            BUKKIT_CATEGORIES[i] = org.bukkit.SoundCategory.valueOf(values[i].name());
        }
    }

    public static class AcousticState {
        private volatile Location smoothedLocation;
        private volatile float smoothedVolume = 0.0f;
        private volatile float smoothedPitch = 1.0f;
        private volatile boolean initialized = false;

        public synchronized void updateTarget(Location targetLoc, float targetVol, float targetPitch) {
            if (targetLoc == null) return;

            // First time initialization: adopt target state directly without fading from an imaginary past volume
            if (!initialized || smoothedLocation == null || !smoothedLocation.getWorld().equals(targetLoc.getWorld())) {
                initialized = true;
                smoothedLocation = targetLoc.clone();
                smoothedVolume = targetVol;
                smoothedPitch = targetPitch;
                return;
            }

            if (targetVol <= 0.0001f) {
                decayVolume();
                return;
            }

            // If transitioning out of silence/isolation, snap position to new portal and start gentle ramp
            if (smoothedVolume <= 0.0001f) {
                smoothedLocation = targetLoc.clone();
                smoothedVolume = (float) (targetVol * 0.35);
                smoothedPitch = targetPitch;
                return;
            }

            // Exponential smoothing (alpha = 0.35)
            // Smoothly glides virtual coordinates over ~0.7s to eliminate audio jumps
            double alpha = 0.35;
            double nx = smoothedLocation.getX() + (targetLoc.getX() - smoothedLocation.getX()) * alpha;
            double ny = smoothedLocation.getY() + (targetLoc.getY() - smoothedLocation.getY()) * alpha;
            double nz = smoothedLocation.getZ() + (targetLoc.getZ() - smoothedLocation.getZ()) * alpha;
            smoothedLocation = new Location(targetLoc.getWorld(), nx, ny, nz);

            smoothVolumeAndPitch(targetVol, targetPitch, alpha);
        }

        public synchronized void updateVolumeAndPitch(float targetVol, float targetPitch) {
            if (!initialized) {
                initialized = true;
                smoothedVolume = targetVol;
                smoothedPitch = targetPitch;
                return;
            }
            if (targetVol <= 0.0001f) {
                decayVolume();
                return;
            }
            if (smoothedVolume <= 0.0001f) {
                smoothedVolume = (float) (targetVol * 0.35);
                smoothedPitch = targetPitch;
                return;
            }
            smoothVolumeAndPitch(targetVol, targetPitch, 0.35);
        }

        private void decayVolume() {
            // Silky smooth acoustic decay to silence over ~1.5s
            // Decay factor 0.68 per 5 ticks (250ms) creates a natural ~6 dB/step studio fade
            smoothedVolume = (float) (smoothedVolume * 0.68);
            if (smoothedVolume <= 0.008f) {
                smoothedVolume = 0.0f;
            }
        }

        private void smoothVolumeAndPitch(float targetVol, float targetPitch, double alpha) {
            smoothedVolume = (float) (smoothedVolume + (targetVol - smoothedVolume) * alpha);
            smoothedPitch = (float) (smoothedPitch + (targetPitch - smoothedPitch) * alpha);
        }

        public synchronized Location getLocation() {
            return smoothedLocation;
        }

        public synchronized float getVolume() {
            return smoothedVolume;
        }

        public synchronized float getPitch() {
            return smoothedPitch;
        }
    }

    public final SoundLocation location;
    private final float rangeMultiplier;
    private volatile Location cachedLocation;
    private final Map<UUID, AcousticState> listenerAcousticStates = new ConcurrentHashMap<>();

    public StaticSoundEmitter(SoundLocation location) {
        this(location, 16);
    }

    public StaticSoundEmitter(SoundLocation location, int maxRange) {
        this.location = location;
        this.rangeMultiplier = Math.max(1.0f, (float) maxRange / 16.0f);
    }

    public void updateAcoustics(UUID uuid, Location targetLoc, float targetVol, float targetPitch) {
        if (uuid == null || targetLoc == null) return;
        listenerAcousticStates.computeIfAbsent(uuid, k -> new AcousticState())
                .updateTarget(targetLoc, targetVol, targetPitch);
    }

    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    public Location getSmoothedLocation(UUID uuid) {
        if (uuid == null) return null;
        AcousticState state = listenerAcousticStates.get(uuid);
        return state != null ? state.getLocation() : null;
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
        if (listener == null || location == null || volume <= 0.0001f) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        AcousticState state = listenerAcousticStates.get(listener.uuid());
        if (state != null && state.getVolume() <= 0.0001f) {
            return;
        }
        Location loc = state != null ? state.getLocation() : null;
        if (loc == null) {
            loc = resolveLocation();
        }
        if (loc == null) return;
        if (!player.getWorld().equals(loc.getWorld())) return;

        float effectivePitch = pitch;
        if (state != null) {
            effectivePitch *= state.getPitch();
        }

        Location playerEye = player.getEyeLocation();
        PlaybackSpec spec = resolvePlayback(playerEye, loc, volume);
        if (spec.packetVolume <= 0.00005f) return;

        org.bukkit.SoundCategory bukkitCat = BUKKIT_CATEGORIES[category.ordinal()];
        player.playSound(spec.playLocation, sound, bukkitCat, spec.packetVolume, effectivePitch);
    }

    public static class PlaybackSpec {
        public final Location playLocation;
        public final float packetVolume;

        public PlaybackSpec(Location playLocation, float packetVolume) {
            this.playLocation = playLocation;
            this.packetVolume = packetVolume;
        }
    }

    /**
     * Resolves the exact virtual playback location and packet volume to deliver the target perceived volume
     * to the player's ears, maintaining exact 3D spatial direction while staying strictly within OpenAL's
     * reliable <= 1.0 packet volume range (preventing Minecraft's broken > 1.0 reference distance full-blast bug).
     */
    public static PlaybackSpec resolvePlayback(Location playerEye, Location soundLoc, float targetVol) {
        if (playerEye == null || soundLoc == null || targetVol <= 0.0001f) {
            return new PlaybackSpec(soundLoc, 0.0f);
        }

        // Psychoacoustic square taper: aligns linear OpenAL gain with human ear perception
        // (Subjective Loudness ~ sqrt(Gain), so Gain = V^2 produces a perfectly linear perceived fade)
        float clamped = Math.min(1.0f, Math.max(0.0f, targetVol));
        float v = clamped * clamped;

        Vector toSound = soundLoc.toVector().subtract(playerEye.toVector());
        double dist = toSound.length();

        if (dist <= 0.1) {
            return new PlaybackSpec(playerEye, v);
        }

        Vector unitDir = toSound.clone().normalize();

        // Vanilla OpenAL heard gain = P * (1.0 - d / 16.0).
        // To guarantee P <= 1.0 (preventing OpenAL reference distance distortion where Minecraft clamps AL_GAIN to 1.0),
        // we require d <= 16.0 * (1.0 - v).
        double maxDistForGain = 16.0 * Math.max(0.05, 1.0 - v) * 0.90;
        double playDist = Math.min(dist, Math.max(0.5, maxDistForGain));

        double falloff = Math.max(0.02, 1.0 - (playDist / 16.0));
        float packetVol = (float) Math.min(1.0, v / falloff);

        Location playLoc = (dist <= playDist + 0.01)
                ? soundLoc
                : playerEye.clone().add(unitDir.multiply(playDist));

        return new PlaybackSpec(playLoc, packetVol);
    }

    /**
     * Calculates the exact OpenAL packet volume so that the client hears the true target volume.
     */
    public static float calculatePacketVolume(double dist, float targetVol) {
        if (targetVol <= 0.0001f) {
            return 0.0f;
        }

        float clamped = Math.min(1.0f, Math.max(0.0f, targetVol));
        float v = clamped * clamped;

        double maxDistForGain = 16.0 * Math.max(0.05, 1.0 - v) * 0.90;
        double playDist = Math.min(dist, Math.max(0.5, maxDistForGain));
        double falloff = Math.max(0.02, 1.0 - (playDist / 16.0));
        return (float) Math.min(1.0, v / falloff);
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        listenerAcousticStates.remove(listener.uuid());
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        // Static world emitters must NEVER stop the player's entire sound category or all sounds.
        // A blanket stopSound packet (category=RECORDS) stops all client audio in that category,
        // causing abrupt cut-offs in personal music (e.g. from Velocity) or other music blocks.
        if (sound == null || sound.isBlank()) {
            return;
        }

        org.bukkit.SoundCategory bukkitCategory = category != null ? BUKKIT_CATEGORIES[category.ordinal()] : null;
        if (bukkitCategory != null) {
            player.stopSound(sound, bukkitCategory);
        } else {
            player.stopSound(sound);
        }
    }
}
