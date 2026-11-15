package net.gahvila.gahvilacore.Profiles.Particles.Backend.Effect;

import org.bukkit.entity.Player;

@FunctionalInterface
public interface ParticleSpawner {
    /**
     * Spawns particles for the given player on the current tick step.
     *
     * @param player the player to spawn particles around
     * @param tick   the rolling tick counter
     */
    void spawn(Player player, int tick);
}

