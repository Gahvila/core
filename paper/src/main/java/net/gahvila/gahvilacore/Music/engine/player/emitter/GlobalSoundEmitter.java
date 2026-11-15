package net.gahvila.gahvilacore.Music.engine.player.emitter;

import net.gahvila.gahvilacore.Music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global sound emitter that computes 3D stereo offset relative to the listener's head yaw.
 */
public class GlobalSoundEmitter extends SoundEmitter {

    private final boolean allowBlanketStop;
    private final Map<UUID, StaticSoundEmitter.AcousticState> listenerStates = new ConcurrentHashMap<>();

    public GlobalSoundEmitter() {
        this(true);
    }

    public GlobalSoundEmitter(boolean allowBlanketStop) {
        this.allowBlanketStop = allowBlanketStop;
    }

    public void updateState(UUID uuid, float targetVol, float targetPitch) {
        if (uuid == null) return;
        listenerStates.computeIfAbsent(uuid, k -> new StaticSoundEmitter.AcousticState())
                .updateVolumeAndPitch(targetVol, targetPitch);
    }

    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        StaticSoundEmitter.AcousticState state = listenerStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    public void clearState(UUID uuid) {
        if (uuid != null) {
            listenerStates.remove(uuid);
        }
    }

    public void clearAllStates() {
        listenerStates.clear();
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
        if (listener == null || volume <= 0.0001f) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        float effectivePitch = pitch;
        if (!allowBlanketStop) {
            StaticSoundEmitter.AcousticState state = listenerStates.get(listener.uuid());
            if (state != null) {
                if (state.getVolume() <= 0.0001f) {
                    return;
                }
                effectivePitch *= state.getPitch();
            }
        }

        Location eyeLoc = player.getEyeLocation();
        AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(eyeLoc.getYaw(), panning);
        Location stereoLoc = eyeLoc.clone().add(offset.x(), offset.y(), offset.z());
        org.bukkit.SoundCategory bukkitCategory = org.bukkit.SoundCategory.valueOf(category.name());

        player.playSound(stereoLoc, sound, bukkitCategory, volume, effectivePitch);
    }

    @Override
    public void stopSound(AudioListener listener, String sound, SoundCategory category) {
        if (listener == null) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        org.bukkit.SoundCategory bukkitCategory = category != null ? org.bukkit.SoundCategory.valueOf(category.name()) : null;
        if (sound != null && !sound.isBlank()) {
            if (bukkitCategory != null) {
                player.stopSound(sound, bukkitCategory);
            } else {
                player.stopSound(sound);
            }
        } else if (!allowBlanketStop) {
            // MusicBlock-scoped emitters must not blanket-stop an entire category/all sounds
            return;
        } else if (bukkitCategory != null) {
            player.stopSound(bukkitCategory);
        } else {
            player.stopAllSounds();
        }
    }
}
