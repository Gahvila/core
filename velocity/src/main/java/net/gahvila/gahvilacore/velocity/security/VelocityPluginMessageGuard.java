package net.gahvila.gahvilacore.velocity.security;

import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proxy-level firewall that blocks any client-originated plugin message targeting an internal
 * {@code gahvila:*} channel from being forwarded to backend servers (Paper or Minestom).
 */
public final class VelocityPluginMessageGuard {

    private static final String INTERNAL_PREFIX = "gahvila:";
    private static final long LOG_THROTTLE_MS = 10_000L;

    private final Logger logger;
    private final Map<UUID, Long> lastLogByPlayer = new ConcurrentHashMap<>();

    public VelocityPluginMessageGuard(Logger logger) {
        this.logger = logger;
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPluginMessage(PluginMessageEvent event) {
        if (!(event.getSource() instanceof Player player)) {
            return;
        }
        String channelId = event.getIdentifier().getId();
        if (channelId == null || !channelId.toLowerCase(Locale.ROOT).startsWith(INTERNAL_PREFIX)) {
            return;
        }

        event.setResult(PluginMessageEvent.ForwardResult.handled());

        long now = System.currentTimeMillis();
        UUID uuid = player.getUniqueId();
        Long last = lastLogByPlayer.get(uuid);
        if (last == null || (now - last) >= LOG_THROTTLE_MS) {
            lastLogByPlayer.put(uuid, now);
            logger.warn("[Security] Blocked client-spoofed plugin message on internal channel '{}' from {} ({}) ({} bytes).",
                    channelId, player.getUsername(), uuid, event.getData() != null ? event.getData().length : 0);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        lastLogByPlayer.remove(event.getPlayer().getUniqueId());
    }
}
