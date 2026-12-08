package net.gahvila.gahvilacore.minestom.teleport;

import net.gahvila.gahvilacore.minestom.reconnect.MinestomReconnectHandler;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Predicate;

/**
 * Minestom equivalent of Paper's {@code SpawnTeleport}: sets the player's initial
 * {@link Player#setRespawnPoint(Pos)} during {@link AsyncPlayerConfigurationEvent} so players
 * never flash at {@code (0, 0, 0)}, and coordinates post-spawn restoration with
 * {@link MinestomReconnectHandler} (with a 4-tick delay for {@code reconnect_bypass}).
 */
public class MinestomSpawnHandler {

    private static final double ALREADY_AT_SPAWN_RADIUS_SQ = 2.5 * 2.5;
    private static final long PLAYER_POSITION_SYNC_TICKS = 20L;

    private final MinestomTeleportManager teleportManager;
    private final @Nullable MinestomReconnectHandler reconnectHandler;
    private final boolean spawnOnJoin;
    private final boolean spawnOnFirstJoin;
    private final @Nullable Predicate<Player> firstJoinPredicate;

    public MinestomSpawnHandler(
            MinestomTeleportManager teleportManager,
            @Nullable MinestomReconnectHandler reconnectHandler,
            boolean spawnOnJoin,
            boolean spawnOnFirstJoin,
            @Nullable Predicate<Player> firstJoinPredicate
    ) {
        this.teleportManager = teleportManager;
        this.reconnectHandler = reconnectHandler;
        this.spawnOnJoin = spawnOnJoin;
        this.spawnOnFirstJoin = spawnOnFirstJoin;
        this.firstJoinPredicate = firstJoinPredicate;
    }

    public void init(EventNode<Event> eventNode) {
        // Priority 500 runs AFTER world plugins assign spawningInstance (default 0) and BEFORE fallbackVoidWorld (1000)
        EventNode<Event> configNode = EventNode.all("gahvila-spawn-config").setPriority(500);
        configNode.addListener(AsyncPlayerConfigurationEvent.class, this::onConfigure);
        MinecraftServer.getGlobalEventHandler().addChild(configNode);

        eventNode.addListener(PlayerSpawnEvent.class, this::onSpawn);
    }

    private void onConfigure(AsyncPlayerConfigurationEvent event) {
        if (!spawnOnJoin && !spawnOnFirstJoin) {
            return;
        }
        MinestomTeleportManager.ResolvedLocation spawn = teleportManager.getSpawn();
        if (spawn == null || spawn.instance() == null) {
            return;
        }
        Instance currentInstance = event.getSpawningInstance();
        if (currentInstance == null) {
            event.setSpawningInstance(spawn.instance());
            event.getPlayer().setRespawnPoint(spawn.pos());
        } else if (currentInstance.equals(spawn.instance())) {
            event.getPlayer().setRespawnPoint(spawn.pos());
        }
    }

    private void onSpawn(PlayerSpawnEvent event) {
        if (!event.isFirstSpawn()) {
            return;
        }
        Player player = event.getPlayer();
        // Keep player positions synced every 1s even when global entitySynchronizationTicks is high (e.g. 400)
        player.setSynchronizationTicks(PLAYER_POSITION_SYNC_TICKS);

        UUID uuid = player.getUuid();
        boolean firstJoin = firstJoinPredicate != null && firstJoinPredicate.test(player);

        // Delay 4 ticks so Velocity reconnect_bypass plugin message can arrive and be processed
        MinecraftServer.getSchedulerManager().buildTask(() -> {
            if (!player.isOnline()) {
                return;
            }

            if (reconnectHandler != null && reconnectHandler.isBypassed(uuid)) {
                MinestomReconnectHandler.ReconnectRestore restore = reconnectHandler.consumeRestore(uuid);
                if (restore != null && !reconnectHandler.isRestored(uuid)) {
                    if (restore.hasCoordinates()) {
                        reconnectHandler.applyRestore(player, restore);
                        return;
                    }
                } else if (reconnectHandler.isRestored(uuid)) {
                    return;
                }
                // Fallback to spawn if no valid pre-downtime coordinates were available
                MinestomTeleportManager.ResolvedLocation fallbackSpawn = teleportManager.getSpawn();
                if (fallbackSpawn != null && !isAlreadyNear(player, fallbackSpawn)) {
                    teleportManager.teleport(player, fallbackSpawn);
                }
                return;
            }

            if ((firstJoin && spawnOnFirstJoin) || (!firstJoin && spawnOnJoin)) {
                MinestomTeleportManager.ResolvedLocation spawn = teleportManager.getSpawn();
                if (spawn != null) {
                    // Skip redundant teleport when AsyncPlayerConfigurationEvent already spawned the player at spawn
                    if (!isAlreadyNear(player, spawn)) {
                        teleportManager.teleport(player, spawn);
                    }
                } else {
                    player.sendMessage("Spawn-sijaintia ei ole asetettu.");
                }
            }
        }).delay(TaskSchedule.tick(4)).executionType(ExecutionType.TICK_START).schedule();
    }

    private static boolean isAlreadyNear(Player player, MinestomTeleportManager.ResolvedLocation target) {
        Instance inst = player.getInstance();
        if (inst == null || !inst.equals(target.instance())) {
            return false;
        }
        Pos p = player.getPosition();
        Pos t = target.pos();
        double dx = p.x() - t.x();
        double dy = p.y() - t.y();
        double dz = p.z() - t.z();
        return (dx * dx + dy * dy + dz * dz) <= ALREADY_AT_SPAWN_RADIUS_SQ;
    }
}
