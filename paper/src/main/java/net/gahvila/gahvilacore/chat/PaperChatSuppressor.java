package net.gahvila.gahvilacore.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.gahvila.gahvilacore.config.ConfigManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Suppresses leaked vanilla backend chat on Paper when global chat is owned by Velocity.
 * Acts as a safety net whenever SignedVelocity's proxy-to-backend cancel message races or desyncs.
 */
public class PaperChatSuppressor implements Listener {

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onAsyncChat(AsyncChatEvent event) {
        if (!ConfigManager.isSuppressVanillaChat()) {
            return;
        }
        event.viewers().clear();
        event.setCancelled(true);
    }
}
