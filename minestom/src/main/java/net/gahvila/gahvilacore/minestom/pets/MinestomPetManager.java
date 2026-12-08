package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.minestom.music.MinestomMusicSyncManager;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.pets.PetDefinition;
import net.gahvila.gahvilacore.pets.PetManagerCore;
import net.gahvila.gahvilacore.pets.PetOwnerSnapshot;
import net.gahvila.gahvilacore.pets.PetPlatform;
import net.gahvila.gahvilacore.pets.PetRegistry;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerHandAnimationEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Minestom companion pet manager backed by shared {@link PetManagerCore}.
 */
public class MinestomPetManager {

    private final PetManagerCore core;
    private final Path dataDirectory;
    private final MinestomImpostorApi impostorApi;
    private final MinestomPermissionProvider permissions;
    private final Map<String, Instance> instancesByKey = new ConcurrentHashMap<>();
    private volatile Predicate<Player> vanishPredicate;
    private volatile @Nullable MinestomMusicSyncManager musicSyncManager;
    private @Nullable Task tickTask;

    public MinestomPetManager(
            Path dataDirectory,
            MinestomImpostorApi impostorApi,
            @Nullable PlayerDataRepository repository,
            @Nullable MariaDbManager dbManager,
            MinestomPermissionProvider permissions,
            @Nullable Predicate<Player> vanishPredicate
    ) {
        this.dataDirectory = dataDirectory;
        this.impostorApi = impostorApi;
        this.permissions = permissions != null ? permissions : MinestomPermissionProvider.defaultProvider();
        this.vanishPredicate = vanishPredicate != null ? vanishPredicate : player -> false;
        this.core = new PetManagerCore(new MinestomPetPlatform(), PetRegistry.getDefault(), repository, dbManager);
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                loadPlayer(event.getPlayer());
            } else {
                core.onViewerTeleported(event.getPlayer().getUuid());
            }
        });

        eventNode.addListener(PlayerDisconnectEvent.class, event -> {
            UUID id = event.getPlayer().getUuid();
            core.invalidateCache(id);
            core.onViewerQuit(id);
        });

        eventNode.addListener(PlayerHandAnimationEvent.class, event -> {
            if (event.getHand() != PlayerHand.MAIN) {
                return;
            }
            Player player = event.getPlayer();
            Instance inst = player.getInstance();
            if (inst == null || player.getGameMode() == GameMode.SPECTATOR) {
                return;
            }
            Pos pos = player.getPosition();
            Vec dir = pos.direction();
            core.handlePlayerKick(
                    inst.getUuid().toString(),
                    player.getUuid(),
                    pos.x(), pos.y() + player.getEyeHeight(), pos.z(),
                    dir.x(), dir.y(), dir.z(),
                    player.isSprinting()
            );
        });

        if (tickTask != null) {
            tickTask.cancel();
        }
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
        instancesByKey.clear();
    }

    public PetManagerCore getCore() {
        return core;
    }

    public void setVanishPredicate(@Nullable Predicate<Player> vanishPredicate) {
        this.vanishPredicate = vanishPredicate != null ? vanishPredicate : player -> false;
    }

    public void setMusicSyncManager(@Nullable MinestomMusicSyncManager musicSyncManager) {
        this.musicSyncManager = musicSyncManager;
    }

    public @Nullable PetDefinition getPet(@Nullable Player player) {
        if (player == null) return null;
        return core.getPet(player.getUuid());
    }

    public void setPet(@Nullable Player player, @Nullable PetDefinition pet) {
        if (player == null) return;
        core.setPet(player.getUuid(), player.getUsername(), pet);
    }

    public void removePet(@Nullable Player player) {
        setPet(player, null);
    }

    public boolean hasPermission(@Nullable Player player, @Nullable PetDefinition pet) {
        if (player == null) return false;
        if (pet == null) return true;
        return permissions.hasPermission(player, pet.permissionNode());
    }

    public void loadPlayer(@Nullable Player player) {
        if (player == null || !player.isOnline()) return;
        core.loadPlayer(player.getUuid());
    }

    public void invalidateCache(@Nullable UUID uuid) {
        core.invalidateCache(uuid);
    }

    private final class MinestomPetPlatform implements PetPlatform {

        @Override
        public boolean isPlayerOnline(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            return player != null && player.isOnline();
        }

        @Override
        public boolean isPlayerEligibleForPet(UUID uuid) {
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
        public @Nullable PetOwnerSnapshot getOwnerSnapshot(UUID uuid) {
            Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (player == null || !player.isOnline()) return null;
            Instance inst = player.getInstance();
            if (inst == null) return null;
            String worldKey = inst.getUuid().toString();
            instancesByKey.put(worldKey, inst);
            Pos pos = player.getPosition();
            return new PetOwnerSnapshot(
                    player.getUuid(),
                    player.getUsername(),
                    worldKey,
                    pos.x(),
                    pos.y(),
                    pos.z(),
                    pos.yaw(),
                    player.isOnGround(),
                    player.isSneaking(),
                    player.isSprinting(),
                    player.isFlying()
            );
        }

        @Override
        public @Nullable ImpostorWorldView getWorldView(String worldKey) {
            Instance inst = instancesByKey.get(worldKey);
            if (inst == null) return null;
            return impostorApi.wrapInstance(inst);
        }

        @Override
        public ImpostorPacketBackend getPacketBackend() {
            return impostorApi.getPacketBackend();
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

        @Override
        public Path getDataDirectory() {
            return dataDirectory;
        }

        @Override
        public @Nullable MusicSyncState getMusicSyncState(UUID uuid) {
            if (uuid == null || musicSyncManager == null) {
                return null;
            }
            return musicSyncManager.getSyncState(uuid);
        }
    }
}
