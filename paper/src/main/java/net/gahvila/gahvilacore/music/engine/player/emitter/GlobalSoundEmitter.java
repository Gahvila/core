package net.gahvila.gahvilacore.music.engine.player.emitter;

import net.gahvila.gahvilacore.music.engine.audio.AcousticState;
import net.gahvila.gahvilacore.music.engine.audio.AudioMath;
import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global sound emitter that computes 3D stereo offset relative to the listener's head yaw
 * and supports smoothed per-listener acoustic state for non-directional MusicBlocks.
 */
public class GlobalSoundEmitter extends SoundEmitter implements AcousticControl {

    private final boolean allowBlanketStop;
    private final Map<UUID, AcousticState> listenerStates = new ConcurrentHashMap<>();

    public GlobalSoundEmitter() {
        this(true);
    }

    public GlobalSoundEmitter(boolean allowBlanketStop) {
        this.allowBlanketStop = allowBlanketStop;
    }

    @Override
    public void updateAcoustics(UUID uuid, @Nullable SoundLocation targetLoc, float targetVol, float targetPitch) {
        updateState(uuid, targetVol, targetPitch);
    }

    public void updateState(UUID uuid, float targetVol, float targetPitch) {
        if (uuid == null) return;
        listenerStates.computeIfAbsent(uuid, k -> new AcousticState())
                .updateVolumeAndPitch(targetVol, targetPitch);
    }

    @Override
    public float getSmoothedVolume(UUID uuid) {
        if (uuid == null) return 0.0f;
        AcousticState state = listenerStates.get(uuid);
        return state != null ? state.getVolume() : 0.0f;
    }

    @Override
    public @Nullable SoundLocation getSmoothedLocation(UUID uuid) {
        return null;
    }

    @Override
    public void clearListenerState(UUID uuid) {
        clearState(uuid);
    }

    @Override
    public void clearAllListenerStates() {
        clearAllStates();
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
        if (listener == null || volume <= 0.0001f) return;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        float effectivePitch = pitch;
        if (!allowBlanketStop) {
            AcousticState state = listenerStates.get(listener.uuid());
            if (state != null) {
                if (state.getVolume() <= 0.0001f) {
                    return;
                }
                effectivePitch *= state.getPitch();
            }
        }

        if (AudioMath.isCentered(panning)) {
            if (tryPlayCenteredEntitySound(player, sound, category, volume, effectivePitch, seed)) {
                return;
            }
        }

        Location eyeLoc = player.getEyeLocation();
        AudioMath.StereoOffset offset = AudioMath.computeStereoOffset(eyeLoc.getYaw(), panning);
        dispatchPositionalSound(player, eyeLoc, offset, sound, category, volume, effectivePitch, seed);
    }

    @Override
    public void playSound3D(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            @Nullable SpatialPosition3D pos3D,
            float referenceYawDeg,
            @Nullable Long seed
    ) {
        if (listener == null || sound == null || sound.isBlank() || volume <= 0.0001f) return;
        if (pos3D == null) {
            playSound(listener, sound, category, volume, pitch, 100.0f, seed);
            return;
        }
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return;

        float effectivePitch = pitch;
        if (!allowBlanketStop) {
            AcousticState state = listenerStates.get(listener.uuid());
            if (state != null) {
                if (state.getVolume() <= 0.0001f) {
                    return;
                }
                effectivePitch *= state.getPitch();
            }
        }

        if (pos3D.distance() < SpatialPosition3D.CENTER_DISTANCE_EPSILON) {
            if (tryPlayCenteredEntitySound(player, sound, category, volume, effectivePitch, seed)) {
                return;
            }
        }

        Location eyeLoc = player.getEyeLocation();
        float yawToUse = pos3D.worldLocked() ? referenceYawDeg : eyeLoc.getYaw();
        AudioMath.StereoOffset offset = AudioMath.compute3DOffset(
                yawToUse,
                pos3D.azimuthDeg(),
                pos3D.elevationDeg(),
                pos3D.distance()
        );
        dispatchPositionalSound(player, eyeLoc, offset, sound, category, volume, effectivePitch, seed);
    }

    @Override
    public @Nullable Float getListenerYaw(AudioListener listener) {
        if (listener == null) return null;
        Player player = Bukkit.getPlayer(listener.uuid());
        if (player == null || !player.isValid()) return null;
        return player.getEyeLocation().getYaw();
    }

    private boolean tryPlayCenteredEntitySound(
            Player player,
            String sound,
            SoundCategory category,
            float volume,
            float effectivePitch,
            @Nullable Long seed
    ) {
        try {
            net.kyori.adventure.sound.Sound adventureSound = net.kyori.adventure.sound.Sound.sound(b -> {
                b.type(Key.key(sound))
                        .source(TetoSpeechOptions.toAdventureSource(category))
                        .volume(volume)
                        .pitch(effectivePitch);
                if (seed != null) {
                    b.seed(seed);
                }
            });
            player.playSound(adventureSound, net.kyori.adventure.sound.Sound.Emitter.self());
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void dispatchPositionalSound(
            Player player,
            Location eyeLoc,
            AudioMath.StereoOffset offset,
            String sound,
            SoundCategory category,
            float volume,
            float effectivePitch,
            @Nullable Long seed
    ) {
        Location targetLoc = eyeLoc.clone().add(offset.x(), offset.y(), offset.z());
        if (seed != null) {
            try {
                net.kyori.adventure.sound.Sound adventureSound = net.kyori.adventure.sound.Sound.sound(b ->
                        b.type(Key.key(sound))
                                .source(TetoSpeechOptions.toAdventureSource(category))
                                .volume(volume)
                                .pitch(effectivePitch)
                                .seed(seed)
                );
                player.playSound(adventureSound, targetLoc.getX(), targetLoc.getY(), targetLoc.getZ());
                return;
            } catch (Exception ignored) {
            }
        }
        org.bukkit.SoundCategory bukkitCategory = org.bukkit.SoundCategory.valueOf(category.name());
        player.playSound(targetLoc, sound, bukkitCategory, volume, effectivePitch);
    }

    @Override
    public boolean supportsBlanketStop() {
        return allowBlanketStop;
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
            return;
        } else if (bukkitCategory != null) {
            player.stopSound(bukkitCategory);
        } else {
            player.stopAllSounds();
        }
    }
}
