package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Platform adapter implemented by Paper and Minestom for {@link ParticleManagerCore}.
 */
public interface ParticlePlatform {

    boolean isPlayerOnline(UUID uuid);

    /**
     * Returns {@code true} if the player should currently emit particles
     * (e.g. online, alive, not in spectator mode, not invisible, and not vanished).
     */
    boolean isPlayerEligibleForRendering(UUID uuid);

    @Nullable ParticlePlayerSnapshot getPlayerSnapshot(UUID uuid);

    @Nullable ParticleEmitter createEmitter(UUID uuid);

    @Nullable MusicSyncState getMusicSyncState(UUID uuid);

    boolean hasPermission(UUID uuid, String permissionNode);

    void runOnMainThread(Runnable task);

    /**
     * Optional packet-display backend powering hybrid Display Entity + Particle effects
     * such as {@link ParticleEffectType#VISUALISOIJA}. When {@code null}, falls back to pure particles.
     */
    default @Nullable VisualizerDisplayBackend getVisualizerDisplayBackend() {
        return null;
    }

    /**
     * Optional hook invoked at the start of each tick before rendering particles.
     */
    default void onBeforeTick() {}

    /**
     * Optional hook invoked at the end of each tick after all particles have rendered
     * (e.g. Paper decays its {@code MusicSyncManager} here so beat flags are visible during rendering).
     */
    default void onAfterTick() {}
}
