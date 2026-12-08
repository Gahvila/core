package net.gahvila.gahvilacore.minestom.teleport;

import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.gahvila.gahvilacore.teleport.NamedTeleportStore;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

/**
 * Minestom adapter around {@link NamedTeleportStore} for persistent named teleport points (such as {@code spawn}).
 */
public class MinestomTeleportManager {

    public record ResolvedLocation(Instance instance, Pos pos) {}

    private final NamedTeleportStore store;
    private final MinestomWorldResolver worldResolver;

    public MinestomTeleportManager(Path dataDirectory, MinestomWorldResolver worldResolver) {
        this.store = new NamedTeleportStore(dataDirectory);
        this.worldResolver = worldResolver;
    }

    public NamedTeleportStore getStore() {
        return store;
    }

    public void saveTeleport(String name, Instance instance, Pos pos) {
        if (name == null || name.isBlank() || instance == null || pos == null) {
            return;
        }
        String worldName = worldResolver.getWorldName(instance);
        store.save(name, new NamedTeleportStore.StoredLocation(
                worldName,
                pos.x(), pos.y(), pos.z(),
                pos.yaw(), pos.pitch()
        ));
    }

    public void saveSpawn(Instance instance, Pos pos) {
        saveTeleport("spawn", instance, pos);
    }

    public @Nullable ResolvedLocation getTeleport(String name) {
        NamedTeleportStore.StoredLocation stored = store.get(name);
        if (stored == null) {
            return null;
        }
        Instance instance = worldResolver.resolveOrDefault(stored.world());
        if (instance == null) {
            return null;
        }
        return new ResolvedLocation(instance, new Pos(stored.x(), stored.y(), stored.z(), stored.yaw(), stored.pitch()));
    }

    public @Nullable ResolvedLocation getSpawn() {
        return getTeleport("spawn");
    }

    public List<String> getAllNames() {
        return store.getAllNames();
    }

    public boolean teleport(Player player, @Nullable ResolvedLocation destination) {
        if (player == null || !player.isOnline() || destination == null || destination.instance() == null) {
            return false;
        }
        Instance targetInstance = destination.instance();
        Pos targetPos = destination.pos();
        if (targetInstance.equals(player.getInstance())) {
            if (targetInstance.isChunkLoaded(targetPos)) {
                player.teleport(targetPos);
            } else {
                targetInstance.loadChunk(targetPos).thenRun(() ->
                        MinecraftServer.getSchedulerManager().buildTask(() -> {
                            if (player.isOnline() && targetInstance.equals(player.getInstance())) {
                                player.teleport(targetPos);
                            }
                        }).executionType(ExecutionType.TICK_START).schedule()
                );
            }
        } else {
            if (targetInstance.isChunkLoaded(targetPos)) {
                player.setInstance(targetInstance, targetPos);
            } else {
                targetInstance.loadChunk(targetPos).thenRun(() ->
                        MinecraftServer.getSchedulerManager().buildTask(() -> {
                            if (player.isOnline()) {
                                player.setInstance(targetInstance, targetPos);
                            }
                        }).executionType(ExecutionType.TICK_START).schedule()
                );
            }
        }
        return true;
    }

    public boolean teleportToSpawn(Player player) {
        return teleport(player, getSpawn());
    }
}
