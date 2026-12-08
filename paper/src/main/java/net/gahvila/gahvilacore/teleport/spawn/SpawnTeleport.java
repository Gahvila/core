package net.gahvila.gahvilacore.teleport.spawn;

import net.gahvila.gahvilacore.config.ConfigManager;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.teleport.TeleportManager;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.reconnect.PaperReconnectListener;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.UUID;

public class SpawnTeleport implements Listener {

    private final TeleportManager teleportManager;

    public SpawnTeleport(TeleportManager teleportManager) {
        this.teleportManager = teleportManager;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        boolean firstJoin = !player.hasPlayedBefore();

        // Delay teleport check by 4 ticks to allow incoming proxy reconnect_bypass plugin message
        // to be processed, and avoid dimension/world loading race conditions.
        Bukkit.getScheduler().runTaskLater(GahvilaCore.instance, () -> {
            if (!player.isOnline()) {
                return;
            }

            // Suppress spawn teleport and restore exact location if reconnecting from held subserver downtime
            if (PaperReconnectListener.isBypassed(uuid)) {
                PaperReconnectListener.ReconnectRestore restore = PaperReconnectListener.consumeRestore(uuid);
                if (restore != null && !PaperReconnectListener.isRestored(uuid)) {
                    if (restore.hasCoordinates()) {
                        PaperReconnectListener.applyRestore(player, restore);
                        return;
                    }
                } else if (PaperReconnectListener.isRestored(uuid)) {
                    return;
                }
                // Fallback: If no valid pre-downtime coordinates, teleport safely to configured spawn so player isn't in floor
                Location spawnLoc = teleportManager.getTeleport(GahvilaCore.instance, "spawn");
                if (spawnLoc != null) {
                    player.teleportAsync(spawnLoc);
                }
                return;
            }

            if ((firstJoin && ConfigManager.getIfSpawnOnFirstJoin()) ||
                    (!firstJoin && ConfigManager.getIfSpawnOnJoin())) {
                Location spawnLoc = teleportManager.getTeleport(GahvilaCore.instance, "spawn");
                if (spawnLoc != null) {
                    player.teleportAsync(spawnLoc);
                } else {
                    player.sendMessage(GahvilaLang.mm(uuid, LangKey.SPAWN_NOT_SET));
                }
            }
        }, 4L);
    }
}
