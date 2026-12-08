package net.gahvila.gahvilacore.teleport;

import net.gahvila.gahvilacore.teleport.NamedTeleportStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.HashMap;

/**
 * Paper adapter around {@link NamedTeleportStore}.
 */
public class TeleportManager {

    public static HashMap<String, Location> teleportCache = new HashMap<>();

    private volatile NamedTeleportStore store;

    private NamedTeleportStore ensureStore(JavaPlugin instance) {
        NamedTeleportStore s = this.store;
        if (s == null) {
            s = new NamedTeleportStore(instance.getDataFolder().toPath());
            this.store = s;
        }
        return s;
    }

    public void saveTeleport(JavaPlugin instance, String type, Location location) {
        if (location == null || location.getWorld() == null) return;
        ensureStore(instance).save(type, new NamedTeleportStore.StoredLocation(
                location.getWorld().getName(),
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch()
        ));
        teleportCache.put(type, location);
    }

    public Location getTeleport(JavaPlugin instance, String type) {
        NamedTeleportStore.StoredLocation stored = ensureStore(instance).get(type);
        Location resolved = toBukkitLocation(stored);
        if (resolved != null) {
            teleportCache.put(type, resolved);
        }
        return resolved;
    }

    public Location getTeleportFromStorage(JavaPlugin instance, String type) {
        return toBukkitLocation(ensureStore(instance).getFromStorage(type));
    }

    public ArrayList<String> getTeleportsFromStorage(JavaPlugin instance) {
        return new ArrayList<>(ensureStore(instance).getAllNames());
    }

    public void putTeleportsIntoCache(JavaPlugin instance) {
        NamedTeleportStore s = ensureStore(instance);
        s.loadAllIntoCache();
        for (String type : s.getAllNames()) {
            Location loc = toBukkitLocation(s.get(type));
            if (loc != null) {
                teleportCache.put(type, loc);
            }
        }
    }

    private static Location toBukkitLocation(NamedTeleportStore.StoredLocation stored) {
        if (stored == null) return null;
        World world = Bukkit.getWorld(stored.world());
        return new Location(world, stored.x(), stored.y(), stored.z(), stored.yaw(), stored.pitch());
    }
}
