package net.gahvila.gahvilacore.Music.engine.player.emitter;

import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;

/**
 * Base abstract class for audio dispatch strategies.
 */
public abstract class SoundEmitter {

    public abstract void playSound(
            AudioListener listener,
            String sound,
            SoundCategory category,
            float volume,
            float pitch,
            float panning
    );

    public void stopSound(
            AudioListener listener,
            String sound,
            SoundCategory category
    ) {
    }

    public void stopAllSounds(AudioListener listener) {
        stopSound(listener, null, null);
    }
}
