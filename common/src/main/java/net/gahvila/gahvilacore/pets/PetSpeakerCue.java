package net.gahvila.gahvilacore.pets;

import java.util.UUID;

/**
 * Snapshot of the closest nearby player actively broadcasting music in speaker mode.
 */
public record PetSpeakerCue(
        UUID speakerId,
        double speakerX,
        double speakerY,
        double speakerZ,
        float tempo,
        float energy,
        boolean bassKick,
        boolean highAccent,
        float avgPitch
) {}
