package net.gahvila.gahvilacore.music.engine.player;

import org.jetbrains.annotations.NotNull;
import java.util.UUID;

public class AudioListener extends EntityReference {
    private volatile float volume;

    public AudioListener(int entityId, @NotNull UUID uuid, float volume) {
        super(entityId, uuid);
        this.volume = volume;
    }

    public AudioListener(int entityId, @NotNull UUID uuid) {
        this(entityId, uuid, 1.0f);
    }

    public float getVolume() {
        return volume;
    }

    public void setVolume(float volume) {
        this.volume = volume;
    }
}
