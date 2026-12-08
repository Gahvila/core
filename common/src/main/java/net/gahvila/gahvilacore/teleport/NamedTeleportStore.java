package net.gahvila.gahvilacore.teleport;

import de.leonhard.storage.Json;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared JSON-backed storage for named teleport locations (such as {@code spawn})
 * persisted in {@code <dataDirectory>/data/teleportdata.json}.
 */
public class NamedTeleportStore {

    public record StoredLocation(
            String world,
            double x,
            double y,
            double z,
            float yaw,
            float pitch
    ) {}

    private final Path dataDir;
    private final Map<String, StoredLocation> cache = new ConcurrentHashMap<>();

    public NamedTeleportStore(Path dataDirectory) {
        this.dataDir = dataDirectory.resolve("data");
    }

    private Json openJson() {
        return new Json("teleportdata.json", dataDir.toString());
    }

    public void save(String name, StoredLocation location) {
        if (name == null || name.isBlank() || location == null || location.world() == null) {
            return;
        }
        Json tpData = openJson();
        tpData.getFileData().insert(name + ".world", location.world());
        tpData.getFileData().insert(name + ".x", location.x());
        tpData.getFileData().insert(name + ".y", location.y());
        tpData.getFileData().insert(name + ".z", location.z());
        tpData.getFileData().insert(name + ".yaw", location.yaw());
        tpData.set(name + ".pitch", location.pitch());
        cache.put(name, location);
    }

    public @Nullable StoredLocation get(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        StoredLocation cached = cache.get(name);
        if (cached != null) {
            return cached;
        }
        loadAllIntoCache();
        cached = cache.get(name);
        if (cached != null) {
            return cached;
        }
        return getFromStorage(name);
    }

    public @Nullable StoredLocation getFromStorage(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Json tpData = openJson();
        if (!tpData.getFileData().containsKey(name)) {
            return null;
        }
        String world = tpData.getString(name + ".world");
        if (world == null || world.isBlank()) {
            return null;
        }
        double x = tpData.getDouble(name + ".x");
        double y = tpData.getDouble(name + ".y");
        double z = tpData.getDouble(name + ".z");
        float yaw = (float) tpData.getDouble(name + ".yaw");
        float pitch = (float) tpData.getDouble(name + ".pitch");
        StoredLocation loc = new StoredLocation(world, x, y, z, yaw, pitch);
        cache.put(name, loc);
        return loc;
    }

    public List<String> getAllNames() {
        Json tpData = openJson();
        return new ArrayList<>(tpData.getFileData().singleLayerKeySet());
    }

    public void loadAllIntoCache() {
        for (String name : getAllNames()) {
            StoredLocation loc = getFromStorage(name);
            if (loc != null) {
                cache.put(name, loc);
            }
        }
    }

    public void clearCache() {
        cache.clear();
    }
}
