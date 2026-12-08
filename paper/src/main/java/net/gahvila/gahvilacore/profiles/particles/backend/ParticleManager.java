package net.gahvila.gahvilacore.profiles.particles.backend;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.profiles.particles.backend.enums.ParticleEffect;
import net.gahvila.gahvilacore.profiles.particles.backend.packet.PaperParticleEmitter;
import net.gahvila.gahvilacore.profiles.particles.backend.packet.PaperVisualizerDisplayBackend;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.particles.ParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleManagerCore;
import net.gahvila.gahvilacore.particles.ParticlePlatform;
import net.gahvila.gahvilacore.particles.ParticlePlayerSnapshot;
import net.gahvila.gahvilacore.particles.VisualizerDisplayBackend;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Paper particle manager delegating state, DB persistence, and effect rendering to {@link ParticleManagerCore}.
 */
public class ParticleManager {

    private final GahvilaCore plugin;
    private final ParticleManagerCore core;
    private BukkitTask tickTask;

    public ParticleManager(GahvilaCore plugin, PlayerDataRepository repository, MariaDbManager dbManager) {
        this.plugin = plugin;
        this.core = new ParticleManagerCore(new PaperParticlePlatform(), repository, dbManager);
    }

    public ParticleManagerCore getCore() {
        return core;
    }

    public void startTask(GahvilaCore plugin) {
        if (tickTask != null && !tickTask.isCancelled()) {
            tickTask.cancel();
        }
        // Run every 1 tick (20 times a second - native Minecraft server tickrate)
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, core::tick, 20L, 1L);
    }

    public void stopTask() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.shutdown();
    }

    public ParticleEffect getParticle(Player player) {
        if (player == null) return ParticleEffect.NONE;
        return ParticleEffect.fromType(core.getParticle(player.getUniqueId()));
    }

    public void setParticle(Player player, ParticleEffect effect) {
        if (player == null) return;
        ParticleEffect resolved = effect != null ? effect : ParticleEffect.NONE;
        core.setParticle(player.getUniqueId(), player.getName(), resolved.toType());
    }

    public void removeParticle(Player player) {
        setParticle(player, ParticleEffect.NONE);
    }

    public boolean hasPermission(Player player, ParticleEffect effect) {
        if (player == null || effect == null || effect == ParticleEffect.NONE) {
            return true;
        }
        return player.hasPermission(effect.getPermissionNode());
    }

    public void loadPlayer(Player player) {
        if (player == null || !player.isOnline()) return;
        core.loadPlayer(player.getUniqueId());
    }

    public void invalidateCache(UUID uuid) {
        core.invalidateCache(uuid);
    }

    private static boolean isVanished(Player player) {
        if (player.hasMetadata("vanished")) {
            for (MetadataValue meta : player.getMetadata("vanished")) {
                if (meta.asBoolean()) return true;
            }
        }
        return false;
    }

    private final class PaperParticlePlatform implements ParticlePlatform {

        private final PaperVisualizerDisplayBackend displayBackend = new PaperVisualizerDisplayBackend();

        @Override
        public VisualizerDisplayBackend getVisualizerDisplayBackend() {
            return displayBackend;
        }

        @Override
        public void onAfterTick() {
            if (plugin.getMusicSyncManager() != null) {
                plugin.getMusicSyncManager().tick();
            }
        }

        @Override
        public boolean isPlayerOnline(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null && player.isOnline();
        }

        @Override
        public boolean isPlayerEligibleForRendering(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null
                    && player.isOnline()
                    && !player.isDead()
                    && player.getGameMode() != GameMode.SPECTATOR
                    && !player.isInvisible()
                    && !isVanished(player);
        }

        @Override
        public @Nullable ParticlePlayerSnapshot getPlayerSnapshot(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null ? PaperParticleEmitter.snapshotOf(player) : null;
        }

        @Override
        public @Nullable ParticleEmitter createEmitter(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) return null;
            World world = player.getWorld();
            return world != null ? new PaperParticleEmitter(world) : null;
        }

        @Override
        public @Nullable MusicSyncState getMusicSyncState(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || plugin.getMusicSyncManager() == null) {
                return null;
            }
            return plugin.getMusicSyncManager().getSyncState(player);
        }

        @Override
        public boolean hasPermission(UUID uuid, String permissionNode) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null && player.hasPermission(permissionNode);
        }

        @Override
        public void runOnMainThread(Runnable task) {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }
}
