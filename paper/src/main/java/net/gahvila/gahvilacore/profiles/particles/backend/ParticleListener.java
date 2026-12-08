package net.gahvila.gahvilacore.profiles.particles.backend;

import net.gahvila.gahvilacore.GahvilaCore;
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
        particleManager.loadPlayer(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        particleManager.invalidateCache(event.getPlayer().getUniqueId());
    }
}

