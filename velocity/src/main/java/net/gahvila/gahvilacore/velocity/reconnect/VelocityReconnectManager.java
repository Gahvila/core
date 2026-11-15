package net.gahvila.gahvilacore.velocity.reconnect;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPosition;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPositionAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerKeepAlive;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

/**
 * Manages player connection retention and automatic reconnection when a subserver goes down.
 * - Keeps players on the proxy in PLAY phase (preventing world/chunk unloads).
 * - Periodically transmits keepalives to prevent client/proxy timeouts.
 * - Displays an action bar notification with elapsed/remaining time.
 * - Locks the player in position to prevent falling or clipping while offline.
 * - Pings the backend server and reconnects players through the normal configuration phase when back online.
 * - Communicates with Paper via plugin messaging to suppress spawn teleports on reconnect.
 */
public class VelocityReconnectManager extends PacketListenerAbstract {

    public static final MinecraftChannelIdentifier RECONNECT_CHANNEL =
            MinecraftChannelIdentifier.from(ChannelConstants.RECONNECT_CHANNEL);

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final PlayerPositionTracker positionTracker;

    private final Map<UUID, ReconnectSession> activeSessions = new ConcurrentHashMap<>();
    private final Set<UUID> reconnectBypassPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, ReconnectSession> reconnectPendingRestores = new ConcurrentHashMap<>();

    private boolean enabled = true;
    private int timeoutSeconds = 60;
    private String actionbarMessage = "<gold><bold>Palvelin käynnistyy uudelleen...</bold></gold> <gray>Yhdistetään automaattisesti... (%seconds%s)</gray>";
    private boolean freezePlayer = true;
    private final Set<String> excludedServers = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public VelocityReconnectManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            PlayerPositionTracker positionTracker
    ) {
        super(PacketListenerPriority.HIGHEST);
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.positionTracker = positionTracker;
        loadConfig();
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("reconnect.enabled", true);
            this.timeoutSeconds = config.getOrDefault("reconnect.timeout-seconds", 60);
            this.actionbarMessage = config.getOrDefault("reconnect.actionbar-message",
                    "<gold><bold>Palvelin käynnistyy uudelleen...</bold></gold> <gray>Yhdistetään automaattisesti... (%seconds%s)</gray>");
            this.freezePlayer = config.getOrDefault("reconnect.freeze-player", true);

            this.excludedServers.clear();
            List<String> excluded = config.getStringList("reconnect.excluded-servers");
            if (excluded != null) {
                for (String s : excluded) {
                    if (s != null && !s.isBlank()) {
                        this.excludedServers.add(s.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Failed to load reconnect configuration: {}", e.getMessage(), e);
        }
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void shutdown() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        for (ReconnectSession session : activeSessions.values()) {
            if (session.markResumed()) {
                session.cancelTasks();
                session.getContinuation().resume();
            }
        }
        activeSessions.clear();
        reconnectBypassPlayers.clear();
        reconnectPendingRestores.clear();
    }

    public boolean isHolding(UUID uuid) {
        return uuid != null && activeSessions.containsKey(uuid);
    }

    public ReconnectSession getActiveSession(UUID uuid) {
        return uuid != null ? activeSessions.get(uuid) : null;
    }

    @Subscribe(order = PostOrder.FIRST)
    public EventTask onKickedFromServer(KickedFromServerEvent event) {
        if (!enabled) {
            return null;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        RegisteredServer kickedFrom = event.getServer();
        String serverName = kickedFrom.getServerInfo().getName();

        // If player was already in reconnect bypass and connection failed during connect,
        // it means the server is still finalizing world/plugin load. Wait and retry.
        if (event.kickedDuringServerConnect() && reconnectBypassPlayers.contains(uuid)) {
            logger.info("Reconnect attempt for {} to {} hit startup gate. Pausing before retry...", player.getUsername(), serverName);
            return EventTask.withContinuation(continuation -> {
                server.getScheduler().buildTask(plugin, () -> {
                    if (player.isActive()) {
                        event.setResult(KickedFromServerEvent.RedirectPlayer.create(kickedFrom));
                    }
                    continuation.resume();
                }).delay(2, TimeUnit.SECONDS).schedule();
            });
        }

        // Only hold if kicked while playing on the server (not during initial proxy login)
        if (event.kickedDuringServerConnect()) {
            return null;
        }

        // Check excluded servers
        if (excludedServers.contains(serverName.toLowerCase(Locale.ROOT))) {
            return null;
        }

        // Check if kick reason indicates server shutdown/restart rather than an intentional punishment
        if (!isServerShutdownKick(event)) {
            return null;
        }

        // Pause Velocity's kick handling using Continuation
        return EventTask.withContinuation(continuation -> {
            startHolding(player, kickedFrom, continuation, event);
        });
    }

    private void startHolding(
            Player player,
            RegisteredServer targetServer,
            com.velocitypowered.api.event.Continuation continuation,
            KickedFromServerEvent kickEvent
    ) {
        UUID uuid = player.getUniqueId();
        String serverName = targetServer.getServerInfo().getName();

        PlayerPositionTracker.TrackedPosition pos = positionTracker.getPosition(uuid);
        if (pos == null) {
            pos = positionTracker.getRawPosition(uuid);
        }
        double fx = pos != null ? pos.x() : 0.0;
        double fy = pos != null ? pos.y() : 0.0;
        double fz = pos != null ? pos.z() : 0.0;
        float fyaw = pos != null ? pos.yaw() : 0.0f;
        float fpitch = pos != null ? pos.pitch() : 0.0f;

        ReconnectSession session = new ReconnectSession(
                uuid, player, targetServer, continuation, kickEvent, fx, fy, fz, fyaw, fpitch
        );
        activeSessions.put(uuid, session);
        logger.info("Player {} held in place while server {} is down/restarting.", player.getUsername(), serverName);

        // Show initial action bar message
        int initialRemaining = timeoutSeconds;
        player.sendActionBar(toMM(actionbarMessage.replace("%seconds%", String.valueOf(initialRemaining))));

        // 1. Scheduled Heartbeat task (every 5 seconds) to keep client connection alive
        ScheduledTask heartbeatTask = server.getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !activeSessions.containsKey(uuid) || session.isResumed()) {
                return;
            }

            int remaining = (int) Math.max(0, timeoutSeconds - (System.currentTimeMillis() - session.getStartTime()) / 1000);
            player.sendActionBar(toMM(actionbarMessage.replace("%seconds%", String.valueOf(remaining))));

            long keepAliveId = ThreadLocalRandom.current().nextLong();
            session.setLastKeepAliveId(keepAliveId);
            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerKeepAlive(keepAliveId));
            } catch (Exception ignored) {}
        }).delay(2, TimeUnit.SECONDS).repeat(5, TimeUnit.SECONDS).schedule();
        session.setHeartbeatTask(heartbeatTask);

        // 2. Scheduled Ping task (every 1 second) to detect when subserver is back online
        ScheduledTask pingTask = server.getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !activeSessions.containsKey(uuid) || session.isResumed()) {
                return;
            }

            long elapsedMs = System.currentTimeMillis() - session.getStartTime();
            if (elapsedMs >= timeoutSeconds * 1000L) {
                // Timeout reached
                if (session.markResumed()) {
                    session.cancelTasks();
                    activeSessions.remove(uuid);
                    logger.info("Player {} timed out waiting for server {} ({}s). Resolving kick.", player.getUsername(), serverName, timeoutSeconds);

                    // Find fallback server (e.g. lobby/aula)
                    Optional<RegisteredServer> fallback = server.getServer("lobby")
                            .or(() -> server.getServer("aula"))
                            .filter(s -> !s.equals(targetServer));

                    if (fallback.isPresent()) {
                        kickEvent.setResult(KickedFromServerEvent.RedirectPlayer.create(fallback.get()));
                        player.sendMessage(toMM("<red>Palvelin ei käynnistynyt uudelleen aikarajan sisällä. Sinut siirrettiin aulaan.</red>"));
                    } else {
                        kickEvent.setResult(KickedFromServerEvent.DisconnectPlayer.create(toMM("<red>Palvelin ei käynnistynyt uudelleen " + timeoutSeconds + " sekunnin kuluessa.</red>")));
                    }
                    continuation.resume();
                }
                return;
            }

            // Ping target server
            targetServer.ping().whenComplete((serverPing, throwable) -> {
                if (throwable == null && serverPing != null) {
                    if (session.markResumed()) {
                        session.cancelTasks();
                        activeSessions.remove(uuid);
                        reconnectBypassPlayers.add(uuid);
                        reconnectPendingRestores.put(uuid, session);

                        logger.info("Server {} is back online! Reconnecting player {}.", serverName, player.getUsername());
                        kickEvent.setResult(KickedFromServerEvent.RedirectPlayer.create(targetServer));
                        continuation.resume();
                    }
                }
            });
        }).delay(1, TimeUnit.SECONDS).repeat(1, TimeUnit.SECONDS).schedule();
        session.setPingTask(pingTask);
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        reconnectBypassPlayers.remove(uuid);
        ReconnectSession session = reconnectPendingRestores.remove(uuid);
        if (session != null) {
            // Player successfully connected from held downtime! Send bypass & restore packet to Paper
            sendReconnectBypassMessage(player, session);
            // Send backup message 350ms later to ensure Paper finished processing channel init
            server.getScheduler().buildTask(plugin, () -> {
                if (player.isActive()) {
                    sendReconnectBypassMessage(player, session);
                }
            }).delay(350, TimeUnit.MILLISECONDS).schedule();
        }
    }

    @Subscribe
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        ReconnectSession session = activeSessions.get(uuid);
        if (session != null) {
            // If player voluntarily initiated a connection to a different server (e.g. /hub), cancel holding
            if (!event.getOriginalServer().equals(session.getTargetServer())) {
                if (session.markResumed()) {
                    session.cancelTasks();
                    activeSessions.remove(uuid);
                    session.getContinuation().resume();
                }
            }
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        ReconnectSession session = activeSessions.remove(uuid);
        if (session != null) {
            if (session.markResumed()) {
                session.cancelTasks();
                session.getContinuation().resume();
            }
        }
        reconnectBypassPlayers.remove(uuid);
        reconnectPendingRestores.remove(uuid);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) {
            return;
        }

        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }

        UUID uuid = player.getUniqueId();
        ReconnectSession session = activeSessions.get(uuid);
        if (session == null) {
            return;
        }

        var type = event.getPacketType();
        if (type == PacketType.Play.Client.PLAYER_POSITION) {
            if (freezePlayer) {
                WrapperPlayClientPlayerPosition p = new WrapperPlayClientPlayerPosition(event);
                checkAndFreeze(player, session, p.getPosition().getX(), p.getPosition().getY(), p.getPosition().getZ());
            }
        } else if (type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION) {
            if (freezePlayer) {
                WrapperPlayClientPlayerPositionAndRotation p = new WrapperPlayClientPlayerPositionAndRotation(event);
                checkAndFreeze(player, session, p.getPosition().getX(), p.getPosition().getY(), p.getPosition().getZ());
            }
        } else if (type == PacketType.Play.Client.CHAT_COMMAND) {
            try {
                com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand wrapper =
                        new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand(event);
                String cmd = wrapper.getCommand();
                if (cmd != null && !cmd.isBlank()) {
                    server.getCommandManager().executeImmediatelyAsync(player, cmd);
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CHAT_COMMAND_UNSIGNED) {
            try {
                com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned wrapper =
                        new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned(event);
                String cmd = wrapper.getCommand();
                if (cmd != null && !cmd.isBlank()) {
                    server.getCommandManager().executeImmediatelyAsync(player, cmd);
                }
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CHAT_MESSAGE) {
            player.sendMessage(toMM("<gray>Et voi lähettää viestejä palvelimen ollessa sammuksissa.</gray>"));
        }

        // Always cancel ALL inbound packets from the client while held in reconnect holding.
        // This completely prevents Velocity's ClientPlaySessionHandler from receiving ClientSettings,
        // ResourcePackStatus, Chat, or Actions and attempting to forward them to the severed backend connection,
        // which throws: java.lang.IllegalStateException: Not connected to server!
        event.setCancelled(true);
    }

    private void checkAndFreeze(Player player, ReconnectSession session, double x, double y, double z) {
        double dx = x - session.getFreezeX();
        double dy = y - session.getFreezeY();
        double dz = z - session.getFreezeZ();
        if (dx * dx + dy * dy + dz * dz > 0.09) { // Moved > 0.3 blocks (e.g. falling or walking)
            WrapperPlayServerPlayerPositionAndLook tp = new WrapperPlayServerPlayerPositionAndLook(
                    session.getFreezeX(), session.getFreezeY(), session.getFreezeZ(),
                    session.getFreezeYaw(), session.getFreezePitch(),
                    (byte) 0, session.nextTeleportId(), false
            );
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, tp);
        }
    }

    private boolean isServerShutdownKick(KickedFromServerEvent event) {
        var reasonOpt = event.getServerKickReason();
        if (reasonOpt.isEmpty()) {
            // Sudden socket closure without a kick packet -> server crash or reboot
            return true;
        }

        Component reasonComp = reasonOpt.get();
        String plain = PlainTextComponentSerializer.plainText().serialize(reasonComp).toLowerCase(Locale.ROOT).trim();

        if (plain.isEmpty()) {
            return true;
        }

        // Explicit kick/ban keywords -> do NOT intercept
        if (plain.contains("ban")
                || plain.contains("porttikielto")
                || plain.contains("kicked by")
                || plain.contains("potkittu")
                || plain.contains("whitelist")
                || plain.contains("white-list")
                || plain.contains("blacklisted")
                || plain.contains("flying is not enabled")
                || plain.contains("spam")
                || plain.contains("operator")) {
            return false;
        }

        // Explicit shutdown/reboot/connection drop keywords
        if (plain.contains("server closed")
                || plain.contains("server_shutdown")
                || plain.contains("disconnect.closed")
                || plain.contains("server is restarting")
                || plain.contains("server shutting down")
                || plain.contains("restarting")
                || plain.contains("palvelin suljetaan")
                || plain.contains("käynnistyy uudelleen")
                || plain.contains("connection reset")
                || plain.contains("end of stream")
                || plain.contains("closed")
                || plain.contains("timed out")
                || plain.contains("connection lost")) {
            return true;
        }

        // Default to true for connection drops, false if it contains custom words
        return !plain.contains("kick");
    }

    public void sendReconnectBypassMessage(Player player, ReconnectSession session) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF(ChannelConstants.RECONNECT_BYPASS_ACTION);
            out.writeLong(player.getUniqueId().getMostSignificantBits());
            out.writeLong(player.getUniqueId().getLeastSignificantBits());
            out.writeDouble(session.getFreezeX());
            out.writeDouble(session.getFreezeY());
            out.writeDouble(session.getFreezeZ());
            out.writeFloat(session.getFreezeYaw());
            out.writeFloat(session.getFreezePitch());
            byte[] bytes = baos.toByteArray();
            player.getCurrentServer().ifPresent(conn -> conn.sendPluginMessage(RECONNECT_CHANNEL, bytes));
        } catch (Exception e) {
            logger.warn("Failed to send reconnect bypass message for player {}: {}", player.getUsername(), e.getMessage());
        }
    }
}

