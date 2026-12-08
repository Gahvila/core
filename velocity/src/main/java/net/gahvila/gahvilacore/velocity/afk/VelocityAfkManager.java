package net.gahvila.gahvilacore.velocity.afk;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeManager;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.kyori.adventure.text.Component;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Network-wide AFK detection and state manager running on Velocity.
 * Monitors movement/interaction packets via PacketEvents and chat/command events via Velocity.
 */
public class VelocityAfkManager extends PacketListenerAbstract {

    private static final long ACTIVITY_UPDATE_THROTTLE_MS = 500L;

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Path dataDirectory;
    private final PlayerPositionTracker positionTracker;
    private final VelocityPlaytimeManager playtimeManager;

    private final Set<UUID> afkPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastActionMs = new ConcurrentHashMap<>();

    private volatile long timeoutMs = 60_000L;
    private volatile Consumer<UUID> onAfkChanged;
    private ScheduledTask checkTask;

    public VelocityAfkManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Path dataDirectory,
            PlayerPositionTracker positionTracker,
            VelocityPlaytimeManager playtimeManager
    ) {
        super(PacketListenerPriority.MONITOR);
        this.plugin = plugin;
        this.server = server;
        this.dataDirectory = dataDirectory;
        this.positionTracker = positionTracker;
        this.playtimeManager = playtimeManager;
    }

    public void init() {
        loadConfig();
        positionTracker.setOnPlayerMoved(this::onPlayerMovedFromTracker);
        PacketEvents.getAPI().getEventManager().registerListener(this);
        this.checkTask = server.getScheduler()
                .buildTask(plugin, this::checkIdlePlayers)
                .repeat(1, TimeUnit.SECONDS)
                .schedule();
    }

    public void shutdown() {
        if (checkTask != null) {
            checkTask.cancel();
            checkTask = null;
        }
        positionTracker.setOnPlayerMoved(null);
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        afkPlayers.clear();
        lastActionMs.clear();
    }

    private void onPlayerMovedFromTracker(Player player) {
        if (player != null && !isHeldInReconnect(player.getUniqueId())) {
            recordActivity(player);
        }
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            long seconds = config.getOrDefault("afk.timeout-seconds", 60);
            this.timeoutMs = Math.max(5L, seconds) * 1000L;
        } catch (Exception e) {
            this.timeoutMs = 60_000L;
        }
    }

    public void reload() {
        loadConfig();
    }

    public void setOnAfkChangeListener(Consumer<UUID> listener) {
        this.onAfkChanged = listener;
    }

    public boolean isPlayerAfk(UUID uuid) {
        return uuid != null && afkPlayers.contains(uuid);
    }

    public boolean isPlayerAfk(Player player) {
        return player != null && afkPlayers.contains(player.getUniqueId());
    }

    public void setPlayerAfk(Player player, boolean afk) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        lastActionMs.put(uuid, System.currentTimeMillis());

        boolean changed = afk ? afkPlayers.add(uuid) : afkPlayers.remove(uuid);
        if (!changed) {
            return;
        }

        if (playtimeManager != null) {
            playtimeManager.setAfk(uuid, afk);
        }
        player.sendMessage(GahvilaLang.mm(uuid, afk ? LangKey.AFK_ON : LangKey.AFK_OFF));

        Consumer<UUID> listener = this.onAfkChanged;
        if (listener != null) {
            listener.accept(uuid);
        }
    }

    public void recordActivity(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (afkPlayers.contains(uuid)) {
            setPlayerAfk(player, false);
            return;
        }
        Long prev = lastActionMs.get(uuid);
        if (prev == null || (now - prev) >= ACTIVITY_UPDATE_THROTTLE_MS) {
            lastActionMs.put(uuid, now);
        }
    }

    private void checkIdlePlayers() {
        long now = System.currentTimeMillis();
        long limit = this.timeoutMs;
        for (Player player : server.getAllPlayers()) {
            UUID uuid = player.getUniqueId();
            if (afkPlayers.contains(uuid) || isHeldInReconnect(uuid)) {
                continue;
            }
            long last = lastActionMs.computeIfAbsent(uuid, k -> now);
            if ((now - last) >= limit) {
                setPlayerAfk(player, true);
            }
        }
    }

    private boolean isHeldInReconnect(UUID uuid) {
        return plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        var type = event.getPacketType();
        if (type != PacketType.Play.Client.PLAYER_DIGGING
                && type != PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT
                && type != PacketType.Play.Client.USE_ITEM
                && type != PacketType.Play.Client.ANIMATION
                && type != PacketType.Play.Client.INTERACT_ENTITY
                && type != PacketType.Play.Client.CLICK_WINDOW
                && type != PacketType.Play.Client.CLICK_WINDOW_BUTTON) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (!isHeldInReconnect(player.getUniqueId())) {
            recordActivity(player);
        }
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPlayerChat(PlayerChatEvent event) {
        recordActivity(event.getPlayer());
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onCommandExecute(CommandExecuteEvent event) {
        if (!(event.getCommandSource() instanceof Player player)) {
            return;
        }
        String raw = event.getCommand().trim();
        if (raw.startsWith("/")) {
            raw = raw.substring(1).trim();
        }
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.equals("afk") || lower.startsWith("afk ")) {
            return;
        }
        recordActivity(player);
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (event.getPreviousServer().isEmpty()) {
            lastActionMs.put(uuid, System.currentTimeMillis());
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        afkPlayers.remove(uuid);
        lastActionMs.remove(uuid);
    }
}
