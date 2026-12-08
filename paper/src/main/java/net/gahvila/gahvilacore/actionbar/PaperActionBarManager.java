package net.gahvila.gahvilacore.actionbar;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paper ActionBar coordinator. Forwards slot updates to Velocity over {@code gahvila:actionbar}
 * when behind a proxy, and falls back to a local {@link ActionBarCore} when running standalone.
 */
public final class PaperActionBarManager implements PluginMessageListener, Listener {

    private final GahvilaCore plugin;
    private final Set<UUID> proxyManagedPlayers = ConcurrentHashMap.newKeySet();
    private final ActionBarCore localCore;
    private volatile @Nullable BukkitTask tickTask;

    public PaperActionBarManager(GahvilaCore plugin) {
        this.plugin = plugin;
        this.localCore = new ActionBarCore(
                InstrumentsPack::isPackActive,
                this::dispatchLocal
        );
    }

    public void start() {
        stop();
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!localCore.isEmpty()) {
                localCore.tick(System.currentTimeMillis());
            }
        }, 2L, 2L);
    }

    public void stop() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        proxyManagedPlayers.clear();
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!ChannelConstants.ACTIONBAR_CHANNEL.equals(channel) || player == null) {
            return;
        }
        ActionBarChannelProtocol.DecodedMessage msg = ActionBarChannelProtocol.decode(message);
        if (msg == null || msg.opcode() != ActionBarChannelProtocol.OP_PROXY_HELLO) {
            return;
        }
        UUID uuid = player.getUniqueId();
        proxyManagedPlayers.add(uuid);

        List<ActionBarCore.SlotSnapshot> pending = localCore.drainLocalSlots(uuid);
        for (ActionBarCore.SlotSnapshot slot : pending) {
            byte[] payload = ActionBarChannelProtocol.encodeSet(
                    slot.channelId(),
                    slot.priority(),
                    slot.remainingMs(),
                    slot.exclusive(),
                    slot.content()
            );
            if (payload.length > 0 && player.isOnline()) {
                try {
                    player.sendPluginMessage(plugin, ChannelConstants.ACTIONBAR_CHANNEL, payload);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        proxyManagedPlayers.remove(uuid);
        localCore.removePlayer(uuid);
    }

    public void show(Player player, String channelId, Component content, Duration duration) {
        show(player, channelId, ActionBarPriority.NORMAL, content, duration);
    }

    public void show(
            Player player,
            String channelId,
            ActionBarPriority priority,
            Component content,
            Duration duration
    ) {
        long ms = duration != null ? Math.max(0L, duration.toMillis()) : 0L;
        show(player, channelId, priority, content, ms);
    }

    public void show(
            Player player,
            String channelId,
            ActionBarPriority priority,
            Component content,
            long durationMs
    ) {
        sendSlot(player, channelId, priority, durationMs, false, content);
    }

    public void showExclusive(
            Player player,
            String channelId,
            ActionBarPriority priority,
            Component content,
            long durationMs
    ) {
        sendSlot(player, channelId, priority, durationMs, true, content);
    }

    public void setPersistent(
            Player player,
            String channelId,
            ActionBarPriority priority,
            Component content
    ) {
        sendSlot(player, channelId, priority, 0L, false, content);
    }

    public void clear(Player player, String channelId) {
        if (player == null || !player.isOnline() || channelId == null || channelId.isEmpty()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (proxyManagedPlayers.contains(uuid)) {
            byte[] payload = ActionBarChannelProtocol.encodeClear(channelId);
            if (payload.length > 0) {
                try {
                    player.sendPluginMessage(plugin, ChannelConstants.ACTIONBAR_CHANNEL, payload);
                } catch (Exception ignored) {
                }
            }
        } else {
            localCore.clear(uuid, channelId);
        }
    }

    public void clearAll(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (proxyManagedPlayers.contains(uuid)) {
            try {
                player.sendPluginMessage(
                        plugin,
                        ChannelConstants.ACTIONBAR_CHANNEL,
                        ActionBarChannelProtocol.encodeClearAllBackend()
                );
            } catch (Exception ignored) {
            }
        } else {
            localCore.clearAll(uuid);
        }
    }

    private void sendSlot(
            Player player,
            String channelId,
            ActionBarPriority priority,
            long durationMs,
            boolean exclusive,
            Component content
    ) {
        if (player == null || !player.isOnline() || channelId == null || channelId.isEmpty()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        long effDuration = Math.max(0L, durationMs);
        if (proxyManagedPlayers.contains(uuid)) {
            byte[] payload = ActionBarChannelProtocol.encodeSet(
                    channelId,
                    priority,
                    effDuration,
                    exclusive,
                    content
            );
            if (payload.length > 0) {
                try {
                    player.sendPluginMessage(plugin, ChannelConstants.ACTIONBAR_CHANNEL, payload);
                } catch (Exception ignored) {
                }
            }
        } else {
            localCore.set(
                    uuid,
                    channelId,
                    ActionBarScope.BACKEND,
                    priority,
                    content,
                    null,
                    effDuration,
                    exclusive
            );
        }
    }

    private void dispatchLocal(UUID uuid, Component component) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null && player.isOnline()) {
            player.sendActionBar(component);
        }
    }
}
