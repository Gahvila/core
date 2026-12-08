package net.gahvila.gahvilacore.minestom.actionbar;

import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.actionbar.ActionBarChannelProtocol;
import net.gahvila.gahvilacore.actionbar.ActionBarCore;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.actionbar.ActionBarScope;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.kyori.adventure.text.Component;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minestom ActionBar coordinator. Forwards slot updates to Velocity over {@code gahvila:actionbar}
 * when behind a proxy, and falls back to a local {@link ActionBarCore} when running standalone.
 */
public final class MinestomActionBarManager {

    private final Set<UUID> proxyManagedPlayers = ConcurrentHashMap.newKeySet();
    private final ActionBarCore localCore;
    private volatile @Nullable Task tickTask;

    public MinestomActionBarManager() {
        this.localCore = new ActionBarCore(
                InstrumentsPack::isPackActive,
                this::dispatchLocal
        );
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerPluginMessageEvent.class, event -> {
            if (!ChannelConstants.ACTIONBAR_CHANNEL.equals(event.getIdentifier())) {
                return;
            }
            ActionBarChannelProtocol.DecodedMessage msg = ActionBarChannelProtocol.decode(event.getMessage());
            if (msg == null || msg.opcode() != ActionBarChannelProtocol.OP_PROXY_HELLO) {
                return;
            }
            Player player = event.getPlayer();
            UUID uuid = player.getUuid();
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
                if (payload.length > 0) {
                    player.sendPluginMessage(ChannelConstants.ACTIONBAR_CHANNEL, payload);
                }
            }
        });

        eventNode.addListener(PlayerDisconnectEvent.class, event -> {
            UUID uuid = event.getPlayer().getUuid();
            proxyManagedPlayers.remove(uuid);
            localCore.removePlayer(uuid);
        });

        if (tickTask != null) {
            tickTask.cancel();
        }
        this.tickTask = MinecraftServer.getSchedulerManager().submitTask(() -> {
            if (!localCore.isEmpty()) {
                localCore.tick(System.currentTimeMillis());
            }
            return TaskSchedule.tick(2);
        });
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        proxyManagedPlayers.clear();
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
        UUID uuid = player.getUuid();
        if (proxyManagedPlayers.contains(uuid)) {
            byte[] payload = ActionBarChannelProtocol.encodeClear(channelId);
            if (payload.length > 0) {
                player.sendPluginMessage(ChannelConstants.ACTIONBAR_CHANNEL, payload);
            }
        } else {
            localCore.clear(uuid, channelId);
        }
    }

    public void clearAll(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUuid();
        if (proxyManagedPlayers.contains(uuid)) {
            player.sendPluginMessage(
                    ChannelConstants.ACTIONBAR_CHANNEL,
                    ActionBarChannelProtocol.encodeClearAllBackend()
            );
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
        UUID uuid = player.getUuid();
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
                player.sendPluginMessage(ChannelConstants.ACTIONBAR_CHANNEL, payload);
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
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
        if (player != null && player.isOnline()) {
            player.sendActionBar(component);
        }
    }
}
