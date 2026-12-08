package net.gahvila.gahvilacore.minestom.util;

import net.minestom.server.MinecraftServer;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bidirectional mapping between human-friendly world names and Minestom {@link Instance} objects.
 * Supports explicit registration via {@link #registerWorld(String, Instance)}, UUID matching,
 * and dimension name matching (e.g. {@code "minecraft:overworld"} or {@code "overworld"}).
 */
public final class MinestomWorldResolver {

    private final Map<String, Instance> byName = new ConcurrentHashMap<>();
    private final Map<UUID, String> nameByInstanceUuid = new ConcurrentHashMap<>();

    public void registerWorld(String name, Instance instance) {
        if (name == null || name.isBlank() || instance == null) {
            return;
        }
        String trimmed = name.trim();
        byName.put(trimmed.toLowerCase(Locale.ROOT), instance);
        nameByInstanceUuid.put(instance.getUuid(), trimmed);
    }

    public void unregisterWorld(Instance instance) {
        if (instance == null) return;
        String name = nameByInstanceUuid.remove(instance.getUuid());
        if (name != null) {
            byName.remove(name.toLowerCase(Locale.ROOT), instance);
        }
    }

    public void clear() {
        byName.clear();
        nameByInstanceUuid.clear();
    }

    /**
     * Returns the explicitly registered friendly world name for {@code instance}, or {@code null}
     * if {@code instance} was not registered via {@link #registerWorld(String, Instance)}.
     */
    public @Nullable String getRegisteredWorldName(@Nullable Instance instance) {
        if (instance == null) {
            return null;
        }
        String custom = nameByInstanceUuid.get(instance.getUuid());
        return (custom != null && !custom.isBlank()) ? custom : null;
    }

    /**
     * Returns an immutable snapshot of all explicitly registered friendly world names.
     */
    public Set<String> getRegisteredWorldNames() {
        return Set.copyOf(nameByInstanceUuid.values());
    }

    public String getWorldName(@Nullable Instance instance) {
        if (instance == null) {
            return "";
        }
        String custom = nameByInstanceUuid.get(instance.getUuid());
        if (custom != null && !custom.isBlank()) {
            return custom;
        }
        String dim = instance.getDimensionName();
        if (dim != null && !dim.isBlank()) {
            // Use dimension name if unique across registered instances; otherwise fall back to UUID
            int matches = 0;
            for (Instance other : MinecraftServer.getInstanceManager().getInstances()) {
                if (dim.equalsIgnoreCase(other.getDimensionName())) {
                    matches++;
                }
            }
            if (matches <= 1) {
                return dim;
            }
        }
        return instance.getUuid().toString();
    }

    public @Nullable Instance resolve(@Nullable String worldKey) {
        if (worldKey == null || worldKey.isBlank()) {
            return null;
        }
        String trimmed = worldKey.trim();
        Instance named = byName.get(trimmed.toLowerCase(Locale.ROOT));
        if (named != null && named.isRegistered()) {
            return named;
        }

        // Try direct UUID lookup
        try {
            UUID uuid = UUID.fromString(trimmed);
            Instance byUuid = MinecraftServer.getInstanceManager().getInstance(uuid);
            if (byUuid != null) {
                return byUuid;
            }
        } catch (IllegalArgumentException ignored) {
        }

        Collection<Instance> instances = MinecraftServer.getInstanceManager().getInstances();
        // Exact dimension name match (e.g. "minecraft:overworld")
        for (Instance inst : instances) {
            if (trimmed.equalsIgnoreCase(inst.getDimensionName())) {
                return inst;
            }
        }
        // Suffix dimension name match (e.g. "overworld" -> "minecraft:overworld")
        String suffix = ":" + trimmed.toLowerCase(Locale.ROOT);
        for (Instance inst : instances) {
            String dim = inst.getDimensionName();
            if (dim != null && dim.toLowerCase(Locale.ROOT).endsWith(suffix)) {
                return inst;
            }
        }
        return null;
    }

    public @Nullable Instance resolveOrDefault(@Nullable String worldKey) {
        Instance exact = resolve(worldKey);
        if (exact != null) {
            return exact;
        }
        Collection<Instance> instances = MinecraftServer.getInstanceManager().getInstances();
        return instances.size() == 1 ? instances.iterator().next() : null;
    }

    public boolean matches(@Nullable Instance instance, @Nullable String worldKey) {
        if (instance == null) return false;
        if (worldKey == null || worldKey.isBlank()) return true;
        String trimmed = worldKey.trim();
        String custom = nameByInstanceUuid.get(instance.getUuid());
        if (custom != null && custom.equalsIgnoreCase(trimmed)) {
            return true;
        }
        if (instance.getUuid().toString().equalsIgnoreCase(trimmed)) {
            return true;
        }
        String dim = instance.getDimensionName();
        if (dim == null || dim.isBlank()) {
            return false;
        }
        if (trimmed.equalsIgnoreCase(dim)) {
            return true;
        }
        String suffix = ":" + trimmed.toLowerCase(Locale.ROOT);
        return dim.toLowerCase(Locale.ROOT).endsWith(suffix);
    }
}
