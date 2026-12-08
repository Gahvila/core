package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Modular species audio profile for companion pets.
 * Additional pets can provide custom implementations without changing {@link PetInstance}.
 */
public interface PetSoundProfile {

    PetSoundProfile NONE = new PetSoundProfile() {};

    PetSoundProfile REM = new RemSoundProfile();

    PetSoundProfile VERITY = new VeritySoundProfile();

    PetSoundProfile PLAYER_NPC = new PlayerNpcSoundProfile();

    default void playFootstep(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
    ) {}

    default void playSlideStart(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playSlideLoop(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playJump(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playLand(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
    ) {}

    default void playKick(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playEnterSleep(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playEnterNap(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playWake(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playSnoreOrPurr(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playCandleAmbient(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playIdleChirp(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    default void playYawn(
            ImpostorWorldView world, PetSoundScheduler sched,
            double x, double y, double z, float scale, ThreadLocalRandom rng
    ) {}

    final class RemSoundProfile implements PetSoundProfile {

        @Override
        public void playFootstep(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            if (onSnow) {
                sched.emit(world, "minecraft:block.snow.step", x, y, z, scale, 0.24f, 1.35f + rng.nextFloat() * 0.20f, 0.1);
                sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.14f, 1.28f + rng.nextFloat() * 0.15f, 0.2);
            } else {
                sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.22f, 1.22f + rng.nextFloat() * 0.20f, 0.1);
                sched.emit(world, "minecraft:entity.parrot.step", x, y, z, scale, 0.16f, 1.15f + rng.nextFloat() * 0.16f, 0.1);
            }
        }

        @Override
        public void playSlideStart(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.breeze.slide", x, y, z, scale, 0.30f, 1.50f + rng.nextFloat() * 0.12f, 0.3);
            sched.emit(world, "minecraft:block.powder_snow.step", x, y, z, scale, 0.40f, 1.32f + rng.nextFloat() * 0.16f, 0.1);
            sched.emit(world, "minecraft:entity.axolotl.idle_air", x, y, z, scale, 0.36f, 1.72f + rng.nextFloat() * 0.20f, 0.9);
        }

        @Override
        public void playSlideLoop(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.powder_snow.step", x, y, z, scale, 0.24f, 1.25f + rng.nextFloat() * 0.25f, 0.1);
            sched.emit(world, "minecraft:block.snow.fall", x, y, z, scale, 0.16f, 1.45f, 0.1);
        }

        @Override
        public void playJump(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.rabbit.jump", x, y, z, scale, 0.38f, 1.28f + rng.nextFloat() * 0.20f, 0.2);
            sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.24f, 1.38f, 0.2);
            sched.emit(world, "minecraft:block.amethyst_cluster.step", x, y, z, scale, 0.14f, 1.85f + rng.nextFloat() * 0.15f, 0.7);
            if (rng.nextDouble() < 0.45) {
                sched.emit(world, "minecraft:entity.fox.ambient", x, y, z, scale, 0.22f, 1.78f + rng.nextFloat() * 0.16f, 0.9);
            }
        }

        @Override
        public void playLand(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.wool.fall", x, y, z, scale, 0.34f, 1.10f + rng.nextFloat() * 0.15f, 0.1);
            if (onSnow) {
                sched.emit(world, "minecraft:block.snow.fall", x, y, z, scale, 0.26f, 1.30f, 0.1);
            }
        }

        @Override
        public void playEnterSleep(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.wool.place", x, y, z, scale, 0.40f, 0.90f + rng.nextFloat() * 0.10f, 0.4);
            sched.emit(world, "minecraft:item.bundle.insert", x, y, z, scale, 0.30f, 1.15f, 0.5);
            sched.schedule(5, "minecraft:entity.fox.sleep", 0.38f, 1.22f + rng.nextFloat() * 0.14f, 0.8);
            sched.schedule(6, "minecraft:entity.cat.purr", 0.28f, 1.22f, 0.8);
            sched.schedule(9, "minecraft:block.note_block.chime", 0.20f, 1.19f, 1.1);
            sched.schedule(14, "minecraft:block.note_block.chime", 0.16f, 0.94f, 1.1);
        }

        @Override
        public void playEnterNap(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.puffer_fish.blow_up", x, y, z, scale, 0.30f, 0.85f + rng.nextFloat() * 0.10f, 1.4);
            sched.emit(world, "minecraft:entity.breeze.inhale", x, y, z, scale, 0.20f, 1.45f, 1.5);
            sched.emit(world, "minecraft:block.wool.fall", x, y, z, scale, 0.34f, 0.88f, 1.2);
            sched.schedule(4, "minecraft:entity.allay.ambient_with_item", 0.30f, 1.20f + rng.nextFloat() * 0.15f, 1.8);
            sched.schedule(4, "minecraft:block.note_block.chime", 0.20f, 1.06f, 2.0);
            sched.schedule(8, "minecraft:block.note_block.chime", 0.20f, 1.33f, 2.2);
            sched.schedule(8, "minecraft:block.amethyst_block.chime", 0.22f, 1.45f, 2.2);
            sched.schedule(12, "minecraft:block.note_block.chime", 0.18f, 1.59f, 2.4);
        }

        @Override
        public void playWake(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.fox.ambient", x, y, z, scale, 0.34f, 1.74f + rng.nextFloat() * 0.18f, 1.0);
            sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.38f, 1.05f, 0.5);
            sched.schedule(4, "minecraft:entity.fox.sleep", 0.36f, 1.30f + rng.nextFloat() * 0.15f, 1.0);
            sched.schedule(9, "minecraft:entity.cat.purreow", 0.28f, 1.25f, 1.0);
            sched.schedule(10, "minecraft:block.amethyst_block.chime", 0.22f, 1.35f, 1.2);
        }

        @Override
        public void playSnoreOrPurr(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            if (rng.nextDouble() < 0.58) {
                sched.emit(world, "minecraft:entity.fox.sleep", x, y, z, scale, 0.32f, 1.12f + rng.nextFloat() * 0.20f, 0.8);
            } else {
                sched.emit(world, "minecraft:entity.cat.purr", x, y, z, scale, 0.28f, 1.16f + rng.nextFloat() * 0.18f, 0.8);
            }
            if (rng.nextDouble() < 0.40) {
                sched.schedule(4, "minecraft:block.amethyst_block.chime", 0.13f, 1.40f + rng.nextFloat() * 0.35f, 1.3);
            }
        }

        @Override
        public void playCandleAmbient(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.candle.ambient", x, y, z, scale, 0.24f, 1.10f + rng.nextFloat() * 0.15f, 0.85);
        }

        @Override
        public void playIdleChirp(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            if (rng.nextBoolean()) {
                sched.emit(world, "minecraft:entity.axolotl.idle_air", x, y, z, scale, 0.28f, 1.52f + rng.nextFloat() * 0.28f, 1.0);
            } else {
                sched.emit(world, "minecraft:entity.fox.ambient", x, y, z, scale, 0.24f, 1.65f + rng.nextFloat() * 0.22f, 1.0);
            }
            sched.schedule(3, "minecraft:entity.allay.ambient_without_item", 0.22f, 1.40f + rng.nextFloat() * 0.25f, 1.0);
        }

        @Override
        public void playYawn(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.fox.sleep", x, y, z, scale, 0.36f, 1.02f + rng.nextFloat() * 0.14f, 1.0);
            sched.schedule(6, "minecraft:entity.cat.purr", 0.26f, 1.14f, 0.9);
        }
    }

    final class VeritySoundProfile implements PetSoundProfile {

        @Override
        public void playFootstep(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            if (onSnow) {
                sched.emit(world, "minecraft:block.snow.step", x, y, z, scale, 0.22f, 1.32f + rng.nextFloat() * 0.18f, 0.1);
                sched.emit(world, "minecraft:block.slime_block.step", x, y, z, scale, 0.10f, 1.55f + rng.nextFloat() * 0.18f, 0.2);
            } else {
                sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.18f, 1.28f + rng.nextFloat() * 0.18f, 0.1);
                sched.emit(world, "minecraft:block.slime_block.step", x, y, z, scale, 0.10f, 1.48f + rng.nextFloat() * 0.20f, 0.15);
            }
        }

        @Override
        public void playSlideStart(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.breeze.slide", x, y, z, scale, 0.22f, 1.55f + rng.nextFloat() * 0.12f, 0.2);
            sched.emit(world, "minecraft:block.powder_snow.step", x, y, z, scale, 0.32f, 1.35f + rng.nextFloat() * 0.14f, 0.1);
        }

        @Override
        public void playSlideLoop(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.powder_snow.step", x, y, z, scale, 0.20f, 1.28f + rng.nextFloat() * 0.20f, 0.1);
            sched.emit(world, "minecraft:block.wool.step", x, y, z, scale, 0.12f, 1.45f, 0.1);
        }

        @Override
        public void playJump(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.slime.jump_small", x, y, z, scale, 0.26f, 1.25f + rng.nextFloat() * 0.20f, 0.2);
            sched.emit(world, "minecraft:block.note_block.harp", x, y, z, scale, 0.18f, 1.40f + rng.nextFloat() * 0.20f, 0.5);
        }

        @Override
        public void playLand(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.slime_block.fall", x, y, z, scale, 0.22f, 1.32f + rng.nextFloat() * 0.16f, 0.1);
            sched.emit(world, onSnow ? "minecraft:block.snow.fall" : "minecraft:block.wool.fall",
                    x, y, z, scale, 0.24f, 1.18f + rng.nextFloat() * 0.14f, 0.1);
        }

        @Override
        public void playKick(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.slime.jump", x, y, z, scale, 0.34f, 1.15f + rng.nextFloat() * 0.18f, 0.25);
            sched.emit(world, "minecraft:block.wool.break", x, y, z, scale, 0.30f, 0.85f + rng.nextFloat() * 0.18f, 0.25);
            sched.emit(world, "minecraft:block.note_block.harp", x, y, z, scale, 0.20f, 1.55f + rng.nextFloat() * 0.22f, 0.6);
        }

        @Override
        public void playEnterSleep(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.slime_block.place", x, y, z, scale, 0.20f, 1.05f, 0.3);
            sched.schedule(4, "minecraft:block.note_block.chime", 0.18f, 1.12f, 0.7);
            sched.schedule(9, "minecraft:block.note_block.chime", 0.14f, 0.88f, 0.7);
        }

        @Override
        public void playWake(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.slime_block.step", x, y, z, scale, 0.22f, 1.45f, 0.3);
            sched.schedule(3, "minecraft:block.amethyst_block.chime", 0.20f, 1.50f, 0.7);
        }

        @Override
        public void playSnoreOrPurr(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            if (rng.nextDouble() < 0.45) {
                sched.emit(world, "minecraft:block.amethyst_block.chime", x, y, z, scale, 0.12f, 1.35f + rng.nextFloat() * 0.25f, 0.6);
            }
        }

        @Override
        public void playIdleChirp(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:block.note_block.chime", x, y, z, scale, 0.18f, 1.50f + rng.nextFloat() * 0.25f, 0.7);
            sched.schedule(4, "minecraft:block.amethyst_block.chime", 0.16f, 1.78f, 0.8);
        }
    }

    final class PlayerNpcSoundProfile implements PetSoundProfile {

        @Override
        public void playFootstep(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            String key = onSnow ? "minecraft:block.snow.step" : "minecraft:block.stone.step";
            sched.emit(world, key, x, y, z, scale, 0.18f, 1.15f + rng.nextFloat() * 0.16f, 0.1);
        }

        @Override
        public void playJump(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:item.armor.equip_gold", x, y, z, scale, 0.16f, 1.32f + rng.nextFloat() * 0.14f, 0.2);
        }

        @Override
        public void playLand(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, boolean onSnow, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:entity.player.small_fall", x, y, z, scale, 0.22f, 1.25f + rng.nextFloat() * 0.14f, 0.1);
        }

        @Override
        public void playWake(
                ImpostorWorldView world, PetSoundScheduler sched,
                double x, double y, double z, float scale, ThreadLocalRandom rng
        ) {
            sched.emit(world, "minecraft:item.armor.equip_gold", x, y, z, scale, 0.20f, 1.25f, 0.2);
        }
    }
}
