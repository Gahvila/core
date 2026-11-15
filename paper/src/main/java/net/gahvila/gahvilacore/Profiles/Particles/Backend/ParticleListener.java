package net.gahvila.gahvilacore.Profiles.Particles.Backend;

import net.gahvila.gahvilacore.GahvilaCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class ParticleListener implements Listener {

    private final GahvilaCore plugin;
    private final ParticleManager particleManager;

    public ParticleListener(GahvilaCore plugin, ParticleManager particleManager) {
        this.plugin = plugin;
        this.particleManager = particleManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // Load active particle after LuckPerms is ready
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                particleManager.loadPlayer(player);
            }
        }, 20L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        particleManager.invalidateCache(event.getPlayer().getUniqueId());
    }
}

