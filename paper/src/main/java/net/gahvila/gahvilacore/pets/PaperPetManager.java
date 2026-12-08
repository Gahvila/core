package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.metadata.MetadataValue;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paper companion pet manager delegating state, persistence, and rendering to {@link PetManagerCore}.
 */
public class PaperPetManager {

    private final GahvilaCore plugin;
    private final PetManagerCore core;
    private final PaperImpostorPacketBackend packetBackend = new PaperImpostorPacketBackend();
    private final Map<String, PaperImpostorWorldView> worldViewCache = new ConcurrentHashMap<>();
    private BukkitTask tickTask;

    public PaperPetManager(GahvilaCore plugin, PlayerDataRepository repository, MariaDbManager dbManager) {
        this.plugin = plugin;
        this.core = new PetManagerCore(new PaperPetPlatform(), PetRegistry.getDefault(), repository, dbManager);
    }

    public PetManagerCore getCore() {
        return core;
    }

    public void startTask(GahvilaCore plugin) {
        if (tickTask != null && !tickTask.isCancelled()) {
            tickTask.cancel();
        }
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, core::tick, 20L, 1L);
    }

    public void stopTask() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.shutdown();
        worldViewCache.clear();
    }

    public @Nullable PetDefinition getPet(Player player) {
        if (player == null) return null;
        return core.getPet(player.getUniqueId());
    }

    public void setPet(Player player, @Nullable PetDefinition pet) {
        if (player == null) return;
        core.setPet(player.getUniqueId(), player.getName(), pet);
    }

    public void removePet(Player player) {
        setPet(player, null);
    }

    public boolean hasPermission(Player player, @Nullable PetDefinition pet) {
        if (player == null || pet == null) return true;
        return player.hasPermission(pet.permissionNode());
    }

    public void loadPlayer(Player player) {
        if (player == null || !player.isOnline()) return;
        core.loadPlayer(player.getUniqueId());
    }

    public void invalidateCache(UUID uuid) {
        core.invalidateCache(uuid);
    }

    public void onPlayerQuit(UUID uuid) {
        core.invalidateCache(uuid);
        core.onViewerQuit(uuid);
    }

    private static boolean isVanished(Player player) {
        if (player.hasMetadata("vanished")) {
            for (MetadataValue meta : player.getMetadata("vanished")) {
                if (meta.asBoolean()) return true;
            }
        }
        return false;
    }

    private final class PaperPetPlatform implements PetPlatform {

        @Override
        public boolean isPlayerOnline(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null && player.isOnline();
        }

        @Override
        public boolean isPlayerEligibleForPet(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null
                    && player.isOnline()
                    && !player.isDead()
                    && player.getGameMode() != GameMode.SPECTATOR
                    && !player.isInvisible()
                    && !isVanished(player);
        }

        @Override
        public @Nullable PetOwnerSnapshot getOwnerSnapshot(UUID uuid) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) return null;
            World world = player.getWorld();
            String worldKey = world.getUID().toString();
            worldViewCache.computeIfAbsent(worldKey, k -> new PaperImpostorWorldView(world));
            Location loc = player.getLocation();
            return new PetOwnerSnapshot(
                    player.getUniqueId(),
                    player.getName(),
                    worldKey,
                    loc.getX(),
                    loc.getY(),
                    loc.getZ(),
                    loc.getYaw(),
                    player.isOnGround(),
                    player.isSneaking(),
                    player.isSprinting(),
                    player.isFlying()
            );
        }

        @Override
        public @Nullable ImpostorWorldView getWorldView(String worldKey) {
            PaperImpostorWorldView cached = worldViewCache.get(worldKey);
            if (cached != null) {
                return cached;
            }
            try {
                UUID uid = UUID.fromString(worldKey);
                World world = Bukkit.getWorld(uid);
                if (world != null) {
                    PaperImpostorWorldView created = new PaperImpostorWorldView(world);
                    worldViewCache.put(worldKey, created);
                    return created;
                }
            } catch (IllegalArgumentException ignored) {
            }
            return null;
        }

        @Override
        public ImpostorPacketBackend getPacketBackend() {
            return packetBackend;
        }

        @Override
        public boolean hasPermission(UUID uuid, String permissionNode) {
            Player player = Bukkit.getPlayer(uuid);
            return player != null && player.hasPermission(permissionNode);
        }

        @Override
        public void runOnMainThread(Runnable task) {
            if (!plugin.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTask(plugin, task);
        }

        @Override
        public Path getDataDirectory() {
            return plugin.getDataFolder().toPath();
        }

        @Override
        public @Nullable MusicSyncState getMusicSyncState(UUID uuid) {
            if (uuid == null || plugin.getMusicSyncManager() == null) {
                return null;
            }
            return plugin.getMusicSyncManager().getSyncState(uuid);
        }
    }
}
