package net.gahvila.gahvilacore.pets;

/**
 * Movement, following, and idle/nap/sleep timing profile for a companion pet.
 */
public record PetBehaviorProfile(
        double walkSpeed,
        double sprintSpeed,
        double followStartDist,
        double followStopDist,
        double sideOffset,
        double teleportDist,
        double maxStepUp,
        double maxDropDown,
        int idleLongAfterTicks,
        int napAfterTicks,
        int sleepAfterTicks,
        boolean allowBalloonNap,
        boolean syncWalkAnimToDistance,
        double rollCycleMeters
) {
    public PetBehaviorProfile(
            double walkSpeed,
            double sprintSpeed,
            double followStartDist,
            double followStopDist,
            double sideOffset,
            double teleportDist,
            double maxStepUp,
            double maxDropDown,
            int idleLongAfterTicks,
            int napAfterTicks,
            int sleepAfterTicks
    ) {
        this(
                walkSpeed, sprintSpeed, followStartDist, followStopDist, sideOffset, teleportDist,
                maxStepUp, maxDropDown, idleLongAfterTicks, napAfterTicks, sleepAfterTicks,
                true, false, 0.0
        );
    }

    public static PetBehaviorProfile defaultCompanion() {
        return new PetBehaviorProfile(
                3.8,
                6.4,
                2.6,
                1.6,
                1.35,
                18.0,
                1.25,
                3.0,
                140,
                280,
                700,
                true,
                false,
                0.0
        );
    }

    public static PetBehaviorProfile rollingCompanion() {
        return new PetBehaviorProfile(
                4.2,
                7.2,
                2.55,
                1.65,
                1.35,
                20.0,
                1.25,
                3.0,
                120,
                280,
                700,
                false,
                true,
                2.64
        );
    }

    public static PetBehaviorProfile playerNpcCompanion() {
        return new PetBehaviorProfile(
                4.0,
                6.6,
                2.6,
                1.6,
                1.35,
                18.0,
                1.25,
                3.0,
                140,
                320,
                700,
                false,
                false,
                0.0
        );
    }
}
