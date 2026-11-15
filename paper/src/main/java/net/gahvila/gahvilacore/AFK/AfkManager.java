package net.gahvila.gahvilacore.AFK;

import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeCache;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.GahvilaCore.instance;

public class AfkManager {

    private static final Set<UUID> isAfk = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, Location> lastLoc = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> lastAction = new ConcurrentHashMap<>();

    private static final long AFK_TIME_LIMIT = 60000; // AFK timeout (1 min) in milliseconds

    public void setPlayerAFK(Player player, boolean afk) {
        UUID uuid = player.getUniqueId();
        PlaytimeCache playtimeCache = PlaytimeManager.playtimeCache.get(uuid);

        if (playtimeCache != null) {
            playtimeCache.setAfk(afk);
        }

        lastAction.put(uuid, System.currentTimeMillis());

        if (afk) {
            isAfk.add(uuid);
            player.sendMessage("Olet nyt afk.");
        } else {
            isAfk.remove(uuid);
            player.sendMessage("Et ole enää afk.");
        }
    }

    public boolean isPlayerAfk(UUID uuid) {
        return uuid != null && isAfk.contains(uuid);
    }

    public boolean isPlayerAfk(Player player) {
        return player != null && isAfk.contains(player.getUniqueId());
    }

    public void startAfkScheduler() {
        Bukkit.getScheduler().runTaskTimer(instance, () -> {
            long currentTime = System.currentTimeMillis();
            for (Player player : Bukkit.getOnlinePlayers()) {
                UUID uuid = player.getUniqueId();
                if (isAfk.contains(uuid)) continue;

                Location currentLocation = player.getLocation();
                long lastMovedTime = lastAction.getOrDefault(uuid, currentTime);
                Location prevLoc = lastLoc.get(uuid);

                if (prevLoc != null && prevLoc.equals(currentLocation)) {
                    if (currentTime - lastMovedTime >= AFK_TIME_LIMIT) {
                        setPlayerAFK(player, true);
                    }
                } else {
                    lastLoc.put(uuid, currentLocation);
                    lastAction.put(uuid, currentTime);
                }
            }
        }, 0, 20);
    }

    public void cleanupPlayerData(UUID uuid) {
        isAfk.remove(uuid);
        lastLoc.remove(uuid);
        lastAction.remove(uuid);
    }
}
