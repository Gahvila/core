package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorAnimationCadence;

/**
 * Platform-neutral companion pet animation states.
 */
public enum PetAnimationState {
    IDLE("idle", ImpostorAnimationCadence.IDLE),
    IDLE_LONG("idle_long", ImpostorAnimationCadence.IDLE),
    WALK("walk", ImpostorAnimationCadence.FAST),
    SLIDE("slide", ImpostorAnimationCadence.FAST),
    JUMP("jump", ImpostorAnimationCadence.FAST),
    NAP("nap", ImpostorAnimationCadence.SLEEP),
    SLEEP("sleep", ImpostorAnimationCadence.SLEEP),
    EMOTE("emote", ImpostorAnimationCadence.FAST);

    private final String defaultClipName;
    private final ImpostorAnimationCadence cadence;

    PetAnimationState(String defaultClipName, ImpostorAnimationCadence cadence) {
        this.defaultClipName = defaultClipName;
        this.cadence = cadence;
    }

    public String defaultClipName() {
        return defaultClipName;
    }

    public ImpostorAnimationCadence cadence() {
        return cadence;
    }
}
