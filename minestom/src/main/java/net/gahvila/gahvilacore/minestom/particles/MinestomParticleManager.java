package net.gahvila.gahvilacore.minestom.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicSyncManager;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.particles.ParticleEffectType;
import net.gahvila.gahvilacore.particles.ParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleManagerCore;
import net.gahvila.gahvilacore.particles.ParticlePlatform;
import net.gahvila.gahvilacore.particles.ParticlePlayerSnapshot;
import net.gahvila.gahvilacore.particles.VisualizerDisplayBackend;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * Minestom cosmetic particle manager backed by shared {@link ParticleManagerCore}.
 */
public class MinestomParticleManager {

    private final ParticleManagerCore core;
    private final @Nullable MinestomMusicSyncManager musicSyncManager;
    private final MinestomPermissionProvider permissions;
    private volatile Predicate<Player> vanishPredicate;
    private @Nullable Task tickTask;

    public MinestomParticleManager(
            @Nullable PlayerDataRepository repository,
            @Nullable MariaDbManager dbManager,
            @Nullable MinestomMusicSyncManager musicSyncManager,
            MinestomPermissionProvider permissions,
            @Nullable Predicate<Player> vanishPredicate
    ) {
        this.musicSyncManager = musicSyncManager;
        this.permissions = permissions != null ? permissions : MinestomPermissionProvider.defaultProvider();
        this.vanishPredicate = vanishPredicate != null ? vanishPredicate : player -> false;
        this.core = new ParticleManagerCore(new MinestomParticlePlatform(), repository, dbManager);
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                loadPlayer(event.getPlayer());
            }
        });

        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                invalidateCache(event.getPlayer().getUuid()));

        if (tickTask != null) {
            tickTask.cancel();
        }
        // Run every 1 tick (20 times/sec - matching Paper's ParticleManager)
        this.tickTask = MinecraftServer.getSchedulerManager().submitTask(() -> {
            core.tick();
            return TaskSchedule.tick(1);
        }, ExecutionType.TICK_START);

        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            loadPlayer(player);
        }
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.shutdown();
    }

    public ParticleManagerCore getCore() {
        return core;
    }

    public void setVanishPredicate(@Nullable Predicate<Player> vanishPredicate) {
        this.vanishPredicate = vanishPredicate != null ? vanishPredicate : player -> false;
    }

    public ParticleEffectType getParticle(@Nullable Player player) {
        if (player == null) return ParticleEffectType.NONE;
        return core.getParticle(player.getUuid());
    }

    public void setParticle(@Nullable Player player, @Nullable ParticleEffectType effect) {
        if (player == null) return;
        core.setParticle(player.getUuid(), player.getUsername(), effect);
    }

    public void removeParticle(@Nullable Player player) {
        setParticle(player, ParticleEffectType.NONE);
    }

    public boolean hasPermission(@Nullable Player player, @Nullable ParticleEffectType effect) {
        if (player == null) return false;
        if (effect == null || effect == ParticleEffectType.NONE) return true;
        return permissions.hasPermission(player, effect.getPermissionNode());
    }

    public void loadPlayer(@Nullable Player player) {
        if (player == null || !player.isOnline()) return;
        core.loadPlayer(player.getUuid());
    }

    public void invalidateCache(@Nullable UUID uuid) {
        core.invalidateCache(uuid);
    }

    private final class MinestomParticlePlatform implements ParticlePlatform {

        private final MinestomVisualizerDisplayBackend displayBackend = new MinestomVisualizerDisplayBackend();

        @Override
        public VisualizerDisplayBackend getVisualizerDisplayBackend() {
            return displayBackend;
        }

        @Override
        public boolean isPlayerOnline(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null && player.isOnline();
        }

        @Override
        public boolean isPlayerEligibleForRendering(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null
                    && player.isOnline()
                    && player.getInstance() != null
                    && !player.isDead()
                    && player.getGameMode() != GameMode.SPECTATOR
                    && !player.isInvisible()
                    && !vanishPredicate.test(player);
        }

        @Override
        public @Nullable ParticlePlayerSnapshot getPlayerSnapshot(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null ? MinestomParticleEmitter.snapshotOf(player) : null;
        }

        @Override
        public @Nullable ParticleEmitter createEmitter(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (player == null) return null;
            Instance instance = player.getInstance();
            return instance != null ? MinestomParticleEmitter.forOrigin(instance, player.getPosition()) : null;
        }

        @Override
        public @Nullable MusicSyncState getMusicSyncState(UUID uuid) {
            return musicSyncManager != null ? musicSyncManager.getSyncState(uuid) : null;
        }

        @Override
        public boolean hasPermission(UUID uuid, String permissionNode) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null
                    ? permissions.hasPermission(player, permissionNode)
                    : permissions.hasPermission(uuid, permissionNode);
        }

        @Override
        public void runOnMainThread(Runnable task) {
            if (MinecraftServer.isStarted()) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(task);
            } else {
                task.run();
            }
        }
    }
}
