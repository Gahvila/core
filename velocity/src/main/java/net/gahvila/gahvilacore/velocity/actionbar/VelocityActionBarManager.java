package net.gahvila.gahvilacore.velocity.actionbar;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.gahvila.gahvilacore.actionbar.ActionBarChannelProtocol;
import net.gahvila.gahvilacore.actionbar.ActionBarCore;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.actionbar.ActionBarScope;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Proxy-level ActionBar compositor on Velocity. Combines proxy channels (e.g. synced lyrics)
 * with backend channels received over {@code gahvila:actionbar}, taking advantage of GahvilaPack's
 * dual-line ActionBar shader when active for a player.
 */
public final class VelocityActionBarManager {

    public static final MinecraftChannelIdentifier ACTIONBAR_CHANNEL =
            MinecraftChannelIdentifier.from(ChannelConstants.ACTIONBAR_CHANNEL);

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final ActionBarCore core;
    private volatile @Nullable ScheduledTask tickTask;

    public VelocityActionBarManager(GahvilaCoreVelocity plugin, ProxyServer server) {
        this.plugin = plugin;
        this.server = server;
        this.core = new ActionBarCore(
                this::hasDualLinePack,
                this::dispatchActionBar
        );
    }

    public void init() {
        server.getChannelRegistrar().register(ACTIONBAR_CHANNEL);
        if (tickTask != null) {
            tickTask.cancel();
        }
        this.tickTask = server.getScheduler()
                .buildTask(plugin, () -> core.tick(System.currentTimeMillis()))
                .repeat(100L, TimeUnit.MILLISECONDS)
                .schedule();
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
    }

    public void show(
            UUID playerId,
            String channelId,
            ActionBarPriority priority,
            Component content,
            Duration duration
    ) {
        long ms = duration != null ? Math.max(0L, duration.toMillis()) : 0L;
        core.set(playerId, channelId, ActionBarScope.PROXY, priority, content, null, ms, false);
    }

    public void showExclusive(
            UUID playerId,
            String channelId,
            ActionBarPriority priority,
            Component content,
            long durationMs
    ) {
        core.set(playerId, channelId, ActionBarScope.PROXY, priority, content, null, Math.max(0L, durationMs), true);
    }

    public void setPersistent(
            UUID playerId,
            String channelId,
            ActionBarPriority priority,
            Component content,
            @Nullable Component subtitle
    ) {
        core.set(playerId, channelId, ActionBarScope.PROXY, priority, content, subtitle, 0L, false);
    }

    public void clear(UUID playerId, String channelId) {
        core.clear(playerId, channelId);
    }

    public void clearAll(UUID playerId) {
        core.clearAll(playerId);
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(ACTIONBAR_CHANNEL)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection conn)) {
            return;
        }
        ActionBarChannelProtocol.DecodedMessage msg = ActionBarChannelProtocol.decode(event.getData());
        if (msg == null) {
            return;
        }
        UUID playerId = conn.getPlayer().getUniqueId();
        switch (msg.opcode()) {
            case ActionBarChannelProtocol.OP_SET -> {
                if (msg.channelId() != null && msg.content() != null) {
                    core.set(
                            playerId,
                            msg.channelId(),
                            ActionBarScope.BACKEND,
                            msg.priority(),
                            msg.content(),
                            null,
                            msg.durationMs(),
                            msg.exclusive()
                    );
                }
            }
            case ActionBarChannelProtocol.OP_CLEAR -> {
                if (msg.channelId() != null) {
                    core.clear(playerId, msg.channelId());
                }
            }
            case ActionBarChannelProtocol.OP_CLEAR_ALL_BACKEND -> core.clearScope(playerId, ActionBarScope.BACKEND);
            default -> {
            }
        }
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        core.clearScope(player.getUniqueId(), ActionBarScope.BACKEND);
        player.getCurrentServer().ifPresent(serverConn -> {
            byte[] hello = ActionBarChannelProtocol.encodeProxyHello();
            if (!serverConn.sendPluginMessage(ACTIONBAR_CHANNEL, hello)) {
                serverConn.getServer().sendPluginMessage(ACTIONBAR_CHANNEL, hello);
            }
        });
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        core.removePlayer(event.getPlayer().getUniqueId());
    }

    private boolean hasDualLinePack(UUID uuid) {
        if (uuid == null || plugin.getMusicManager() == null) {
            return false;
        }
        Player player = server.getPlayer(uuid).orElse(null);
        return player != null && player.isActive() && plugin.getMusicManager().isPackActiveForLyrics(player);
    }

    private void dispatchActionBar(UUID uuid, Component component) {
        if (plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid)) {
            return;
        }
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null || !player.isActive()) {
            return;
        }
        try {
            player.sendActionBar(component);
        } catch (Exception ignored) {
        }
    }
}
