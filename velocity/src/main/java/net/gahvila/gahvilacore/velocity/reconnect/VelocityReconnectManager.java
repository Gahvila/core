package net.gahvila.gahvilacore.velocity.reconnect;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatMessage;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPosition;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerPositionAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerKeepAlive;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.KickedFromServerEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Manages player connection retention, initial-server fallback when primary
 * server (e.g. Aula) is offline,
 * voluntary server switching while held, and automatic reconnection when a
 * subserver restarts.
 */
public class VelocityReconnectManager extends PacketListenerAbstract {

    public static final MinecraftChannelIdentifier RECONNECT_CHANNEL = MinecraftChannelIdentifier
            .from(ChannelConstants.RECONNECT_CHANNEL);

    private static final long INITIAL_PING_TIMEOUT_MS = 1500L;
    private static final long FALLBACK_PING_TIMEOUT_MS = 1500L;
    private static final long SWITCH_PING_TIMEOUT_MS = 2000L;
    private static final long HEALTH_POLL_INTERVAL_MS = 2500L;
    private static final long HEALTH_PING_TIMEOUT_MS = 1200L;
    private static final long HEALTH_CACHE_MAX_AGE_MS = 8000L;

    private record InitialFallbackNotice(String primaryServer, String connectedFallback) {
    }

    private record ServerHealth(boolean online, long checkedAtMs) {
    }

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final PlayerPositionTracker positionTracker;

    private final Map<UUID, ReconnectSession> activeSessions = new ConcurrentHashMap<>();
    private final Set<UUID> reconnectBypassPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, ReconnectSession> reconnectPendingRestores = new ConcurrentHashMap<>();
    private final Set<UUID> switchingInFlight = ConcurrentHashMap.newKeySet();
    private final Map<UUID, InitialFallbackNotice> initialFallbackNotices = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> triedServersDuringConnect = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ServerHealth> serverHealthCache = new ConcurrentHashMap<>();
    private final Set<String> healthPingsInFlight = ConcurrentHashMap.newKeySet();
    private volatile ScheduledTask healthPollTask;

    private volatile boolean enabled = true;
    private volatile boolean initialFallbackEnabled = true;
    private volatile int timeoutSeconds = 60;
    private volatile String actionbarMessage = "<gold><bold>Palvelin käynnistyy uudelleen...</bold></gold> <gray>Yhdistetään automaattisesti... (%seconds%s)</gray>";
    private volatile boolean freezePlayer = true;
    private final Set<String> excludedServers = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final List<String> fallbackServerOrder = new CopyOnWriteArrayList<>();
    private final Set<String> excludedFallbackServers = Collections.newSetFromMap(new ConcurrentHashMap<>());

    public VelocityReconnectManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            PlayerPositionTracker positionTracker) {
        super(PacketListenerPriority.HIGHEST);
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.positionTracker = positionTracker;
        loadConfig();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (event.getIdentifier().equals(RECONNECT_CHANNEL)) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
        }
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("reconnect.enabled", true);
            this.initialFallbackEnabled = config.getOrDefault("reconnect.initial-fallback-enabled", true);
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

            this.fallbackServerOrder.clear();
            List<String> configuredFallbacks = config.getStringList("reconnect.fallback-servers");
            if (configuredFallbacks != null && !configuredFallbacks.isEmpty()) {
                for (String s : configuredFallbacks) {
                    if (s != null && !s.isBlank()) {
                        this.fallbackServerOrder.add(s.trim().toLowerCase(Locale.ROOT));
                    }
                }
            } else {
                this.fallbackServerOrder.addAll(List.of("aula", "lobby", "survival", "luova"));
            }

            this.excludedFallbackServers.clear();
            List<String> excludedFallbacks = config.getStringList("reconnect.excluded-fallback-servers");
            if (excludedFallbacks != null) {
                for (String s : excludedFallbacks) {
                    if (s != null && !s.isBlank()) {
                        this.excludedFallbackServers.add(s.trim().toLowerCase(Locale.ROOT));
                    }
                }
            }
        } catch (Exception e) {
            logger.error("Failed to load reconnect configuration: {}", e.getMessage(), e);
        }
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
        startHealthPoller();
    }

    public void shutdown() {
        ScheduledTask poll = this.healthPollTask;
        this.healthPollTask = null;
        if (poll != null) {
            poll.cancel();
        }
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
        switchingInFlight.clear();
        initialFallbackNotices.clear();
        triedServersDuringConnect.clear();
        serverHealthCache.clear();
        healthPingsInFlight.clear();
    }

    private void startHealthPoller() {
        ScheduledTask existing = this.healthPollTask;
        if (existing != null) {
            existing.cancel();
        }
        this.healthPollTask = server.getScheduler()
                .buildTask(plugin, this::pollAllServersHealth)
                .delay(0, TimeUnit.MILLISECONDS)
                .repeat(HEALTH_POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)
                .schedule();
    }

    private void pollAllServersHealth() {
        for (RegisteredServer target : server.getAllServers()) {
            String lowerName = target.getServerInfo().getName().toLowerCase(Locale.ROOT);
            if (!healthPingsInFlight.add(lowerName)) {
                continue;
            }
            pingServerOnline(target, HEALTH_PING_TIMEOUT_MS)
                    .whenComplete((online, err) -> healthPingsInFlight.remove(lowerName));
        }
    }

    private void recordServerHealth(String serverName, boolean online) {
        if (serverName == null || serverName.isBlank()) {
            return;
        }
        serverHealthCache.put(serverName.toLowerCase(Locale.ROOT), new ServerHealth(online, System.currentTimeMillis()));
    }

    private Boolean getCachedServerOnline(RegisteredServer target) {
        if (target == null) {
            return null;
        }
        String lowerName = target.getServerInfo().getName().toLowerCase(Locale.ROOT);
        ServerHealth health = serverHealthCache.get(lowerName);
        if (health != null && (System.currentTimeMillis() - health.checkedAtMs()) <= HEALTH_CACHE_MAX_AGE_MS) {
            return health.online();
        }
        if (!target.getPlayersConnected().isEmpty()) {
            return Boolean.TRUE;
        }
        return null;
    }

    private Optional<RegisteredServer> findCachedOnlineFallback(Set<String> excludedLowercase) {
        for (RegisteredServer candidate : buildFallbackCandidates(excludedLowercase)) {
            if (Boolean.TRUE.equals(getCachedServerOnline(candidate))) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    public boolean isHolding(UUID uuid) {
        return uuid != null && activeSessions.containsKey(uuid);
    }

    public ReconnectSession getActiveSession(UUID uuid) {
        return uuid != null ? activeSessions.get(uuid) : null;
    }

    // -------------------------------------------------------------------------
    // Initial Server Fallback (allows joining even when Aula is offline)
    // -------------------------------------------------------------------------

    @Subscribe(order = PostOrder.LATE)
    public EventTask onChooseInitialServer(PlayerChooseInitialServerEvent event) {
        if (!initialFallbackEnabled) {
            return null;
        }

        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        RegisteredServer primary = event.getInitialServer().orElse(null);

        if (primary == null) {
            Optional<RegisteredServer> cachedFallback = findCachedOnlineFallback(Collections.emptySet());
            if (cachedFallback.isPresent()) {
                RegisteredServer chosen = cachedFallback.get();
                String chosenName = chosen.getServerInfo().getName();
                event.setInitialServer(chosen);
                logger.info("No default initial server available; routing {} to online server '{}'.",
                        player.getUsername(), chosenName);
                return null;
            }
            return EventTask.withContinuation(continuation -> {
                findFirstOnlineFallback(Collections.emptySet()).whenComplete((fallbackOpt, err) -> {
                    try {
                        if (err == null && fallbackOpt != null && fallbackOpt.isPresent()) {
                            RegisteredServer chosen = fallbackOpt.get();
                            String chosenName = chosen.getServerInfo().getName();
                            event.setInitialServer(chosen);
                            logger.info("No default initial server available; routing {} to online server '{}'.",
                                    player.getUsername(), chosenName);
                        }
                    } finally {
                        continuation.resume();
                    }
                });
            });
        }

        String primaryName = primary.getServerInfo().getName();
        Boolean cachedPrimaryOnline = getCachedServerOnline(primary);
        if (Boolean.TRUE.equals(cachedPrimaryOnline)) {
            // Fast 0 ms path: background health cache confirms primary server is online.
            // If it went down in the last <2.5s, onKickedFromServer catches the connect failure and redirects.
            return null;
        }

        if (Boolean.FALSE.equals(cachedPrimaryOnline)) {
            Set<String> excluded = Set.of(primaryName.toLowerCase(Locale.ROOT));
            Optional<RegisteredServer> cachedFallback = findCachedOnlineFallback(excluded);
            if (cachedFallback.isPresent()) {
                RegisteredServer chosen = cachedFallback.get();
                String chosenName = chosen.getServerInfo().getName();
                event.setInitialServer(chosen);
                initialFallbackNotices.put(uuid, new InitialFallbackNotice(primaryName, chosenName));
                logger.info(
                        "Initial server '{}' is offline (cached); routing joining player {} to fallback server '{}'.",
                        primaryName, player.getUsername(), chosenName);
                return null;
            }
            return EventTask.withContinuation(continuation -> {
                findFirstOnlineFallback(excluded).whenComplete((fallbackOpt, fbErr) -> {
                    try {
                        if (fbErr == null && fallbackOpt != null && fallbackOpt.isPresent()) {
                            RegisteredServer chosen = fallbackOpt.get();
                            String chosenName = chosen.getServerInfo().getName();
                            event.setInitialServer(chosen);
                            initialFallbackNotices.put(uuid, new InitialFallbackNotice(primaryName, chosenName));
                            logger.info(
                                    "Initial server '{}' is offline; routing joining player {} to fallback server '{}'.",
                                    primaryName, player.getUsername(), chosenName);
                        } else {
                            logger.warn(
                                    "Initial server '{}' is offline and no online fallback server was found for {}.",
                                    primaryName, player.getUsername());
                        }
                    } finally {
                        continuation.resume();
                    }
                });
            });
        }

        // Cold-cache fallback (only right after proxy boot before first background poll completes)
        return EventTask.withContinuation(continuation -> {
            pingServerOnline(primary, INITIAL_PING_TIMEOUT_MS).whenComplete((online, err) -> {
                if (Boolean.TRUE.equals(online)) {
                    continuation.resume();
                    return;
                }

                // Primary initial server (e.g. aula) is offline — find highest-priority online
                // fallback
                Set<String> excluded = Set.of(primaryName.toLowerCase(Locale.ROOT));
                findFirstOnlineFallback(excluded).whenComplete((fallbackOpt, fbErr) -> {
                    try {
                        if (fbErr == null && fallbackOpt != null && fallbackOpt.isPresent()) {
                            RegisteredServer chosen = fallbackOpt.get();
                            String chosenName = chosen.getServerInfo().getName();
                            event.setInitialServer(chosen);
                            initialFallbackNotices.put(uuid, new InitialFallbackNotice(primaryName, chosenName));
                            logger.info(
                                    "Initial server '{}' is offline; routing joining player {} to fallback server '{}'.",
                                    primaryName, player.getUsername(), chosenName);
                        } else {
                            logger.warn(
                                    "Initial server '{}' is offline and no online fallback server was found for {}.",
                                    primaryName, player.getUsername());
                        }
                    } finally {
                        continuation.resume();
                    }
                });
            });
        });
    }

    // -------------------------------------------------------------------------
    // Voluntary Server Switching While Held
    // -------------------------------------------------------------------------

    /**
     * Safely redirects a player who is currently being held during a server
     * shutdown
     * to another backend server by resolving their paused
     * {@link KickedFromServerEvent}
     * with {@link KickedFromServerEvent.RedirectPlayer}, after verifying the target
     * server is online.
     *
     * @return {@code true} if the player is currently held and this manager handled
     *         the switch request
     */
    public boolean switchHeldPlayer(Player player, RegisteredServer targetServer) {
        if (player == null || targetServer == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        ReconnectSession session = activeSessions.get(uuid);
        if (session == null || session.isResumed()) {
            return false;
        }

        String targetName = targetServer.getServerInfo().getName();
        if (targetServer.equals(session.getTargetServer())) {
            player.sendMessage(toMM(GahvilaLang.pick(uuid,
                    "<yellow>Odotat jo palvelimen <gold>" + targetName + "</gold> käynnistymistä...</yellow>",
                    "<yellow>You are already waiting for <gold>" + targetName + "</gold> to restart...</yellow>")));
            return true;
        }

        if (!switchingInFlight.add(uuid)) {
            player.sendMessage(toMM(GahvilaLang.pick(uuid,
                    "<gray>Yhteys palvelimelle on jo muodostumassa...</gray>",
                    "<gray>A server connection is already in progress...</gray>")));
            return true;
        }

        player.sendMessage(toMM(GahvilaLang.pick(uuid,
                "<gray>Yhdistetään palvelimelle <gold>" + targetName + "</gold>...</gray>",
                "<gray>Connecting to <gold>" + targetName + "</gold>...</gray>")));

        pingServerOnline(targetServer, SWITCH_PING_TIMEOUT_MS).whenComplete((online, err) -> {
            switchingInFlight.remove(uuid);
            if (!player.isActive()) {
                return;
            }
            if (!Boolean.TRUE.equals(online)) {
                player.sendMessage(toMM(GahvilaLang.pick(uuid,
                        "<red>Palvelin <gold>" + targetName + "</gold> on tällä hetkellä pois päältä. Jatketaan odottamista...</red>",
                        "<red>Server <gold>" + targetName + "</gold> is currently offline. Continuing to wait...</red>")));
                return;
            }

            if (session.markResumed()) {
                session.cancelTasks();
                activeSessions.remove(uuid, session);
                reconnectBypassPlayers.remove(uuid);
                reconnectPendingRestores.remove(uuid);
                player.sendActionBar(Component.empty());
                logger.info("Held player {} voluntarily switching from '{}' to online server '{}'.",
                        player.getUsername(), session.getTargetServer().getServerInfo().getName(), targetName);
                session.getKickEvent().setResult(
                        KickedFromServerEvent.RedirectPlayer.create(targetServer, Component.empty()));
                session.getContinuation().resume();
            }
        });
        return true;
    }

    // -------------------------------------------------------------------------
    // Server Kick / Shutdown Holding & Connect Fallback
    // -------------------------------------------------------------------------

    @Subscribe(order = PostOrder.FIRST)
    public EventTask onKickedFromServer(KickedFromServerEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        RegisteredServer kickedFrom = event.getServer();
        String serverName = kickedFrom.getServerInfo().getName();

        // 1. Reconnect attempt after holding hit a startup gate (e.g. Paper still
        // booting) -> wait and retry
        if (event.kickedDuringServerConnect() && reconnectBypassPlayers.contains(uuid)) {
            if (!isServerShutdownKick(event)) {
                reconnectBypassPlayers.remove(uuid);
                reconnectPendingRestores.remove(uuid);
                return null;
            }
            logger.info("Reconnect attempt for {} to {} hit startup gate. Pausing before retry...",
                    player.getUsername(), serverName);
            return EventTask.withContinuation(continuation -> {
                server.getScheduler().buildTask(plugin, () -> {
                    try {
                        if (player.isActive()) {
                            event.setResult(KickedFromServerEvent.RedirectPlayer.create(kickedFrom, Component.empty()));
                        }
                    } finally {
                        continuation.resume();
                    }
                }).delay(2, TimeUnit.SECONDS).schedule();
            });
        }

        // 2. Initial connect or redirect failed because target backend is
        // offline/starting -> redirect to online fallback
        if (event.kickedDuringServerConnect()) {
            if (!initialFallbackEnabled || player.getCurrentServer().isPresent() || !isServerShutdownKick(event)) {
                return null;
            }
            recordServerHealth(serverName, false);
            Set<String> tried = triedServersDuringConnect.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet());
            tried.add(serverName.toLowerCase(Locale.ROOT));

            return EventTask.withContinuation(continuation -> {
                findFirstOnlineFallback(tried).whenComplete((fallbackOpt, err) -> {
                    try {
                        if (err == null && fallbackOpt != null && fallbackOpt.isPresent() && player.isActive()) {
                            RegisteredServer fallback = fallbackOpt.get();
                            String fallbackName = fallback.getServerInfo().getName();
                            tried.add(fallbackName.toLowerCase(Locale.ROOT));
                            logger.info("Connect to '{}' failed for {}; redirecting to online fallback '{}'.",
                                    serverName, player.getUsername(), fallbackName);
                            event.setResult(KickedFromServerEvent.RedirectPlayer.create(
                                    fallback,
                                    toMM("<yellow>Palvelin <gold>" + serverName
                                            + "</gold> on tällä hetkellä pois päältä, joten sinut yhdistettiin palvelimelle <gold>"
                                            + fallbackName + "</gold>.</yellow>")));
                        }
                    } finally {
                        continuation.resume();
                    }
                });
            });
        }

        if (!enabled) {
            return null;
        }

        // Check excluded servers
        if (excludedServers.contains(serverName.toLowerCase(Locale.ROOT))) {
            return null;
        }

        // Check if kick reason indicates server shutdown/restart rather than an
        // intentional punishment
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
            KickedFromServerEvent kickEvent) {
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
                uuid, player, targetServer, continuation, kickEvent, fx, fy, fz, fyaw, fpitch);
        activeSessions.put(uuid, session);
        logger.info("Player {} held in place while server {} is down/restarting.", player.getUsername(), serverName);

        // Show initial action bar message
        int initialRemaining = timeoutSeconds;
        player.sendActionBar(toMM(formatHoldingActionBar(uuid, initialRemaining)));

        // 1. Scheduled Heartbeat task (every 5 seconds) to keep client connection alive
        ScheduledTask heartbeatTask = server.getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !activeSessions.containsKey(uuid) || session.isResumed()) {
                return;
            }

            int remaining = (int) Math.max(0,
                    timeoutSeconds - (System.currentTimeMillis() - session.getStartTime()) / 1000);
            player.sendActionBar(toMM(formatHoldingActionBar(uuid, remaining)));

            long keepAliveId = ThreadLocalRandom.current().nextLong();
            session.setLastKeepAliveId(keepAliveId);
            try {
                PacketEvents.getAPI().getPlayerManager().sendPacket(player,
                        new WrapperPlayServerKeepAlive(keepAliveId));
            } catch (Exception ignored) {
            }
        }).delay(2, TimeUnit.SECONDS).repeat(5, TimeUnit.SECONDS).schedule();
        session.setHeartbeatTask(heartbeatTask);

        // 2. Scheduled Ping task (every 1 second) to detect when subserver is back
        // online
        ScheduledTask pingTask = server.getScheduler().buildTask(plugin, () -> {
            if (!player.isActive() || !activeSessions.containsKey(uuid) || session.isResumed()) {
                return;
            }

            long elapsedMs = System.currentTimeMillis() - session.getStartTime();
            if (elapsedMs >= timeoutSeconds * 1000L) {
                // Timeout reached: claim session resume once, then pick the first
                // actually-online fallback server
                if (session.markResumed()) {
                    session.cancelTasks();
                    logger.info("Player {} timed out waiting for server {} ({}s). Searching for online fallback...",
                            player.getUsername(), serverName, timeoutSeconds);

                    Set<String> excluded = Set.of(serverName.toLowerCase(Locale.ROOT));
                    findFirstOnlineFallback(excluded).whenComplete((fallbackOpt, fbErr) -> {
                        try {
                            activeSessions.remove(uuid, session);
                            if (fbErr == null && fallbackOpt != null && fallbackOpt.isPresent()) {
                                RegisteredServer fallback = fallbackOpt.get();
                                String fallbackName = fallback.getServerInfo().getName();
                                kickEvent.setResult(KickedFromServerEvent.RedirectPlayer.create(
                                        fallback,
                                        toMM("<red>Palvelin ei käynnistynyt uudelleen aikarajan sisällä. Sinut siirrettiin palvelimelle <gold>"
                                                + fallbackName + "</gold>.</red>")));
                            } else {
                                kickEvent.setResult(KickedFromServerEvent.DisconnectPlayer
                                        .create(toMM("<red>Palvelin ei käynnistynyt uudelleen " + timeoutSeconds
                                                + " sekunnin kuluessa.</red>")));
                            }
                        } finally {
                            continuation.resume();
                        }
                    });
                }
                return;
            }

            // Ping target server
            targetServer.ping().whenComplete((serverPing, throwable) -> {
                if (throwable == null && serverPing != null) {
                    if (session.markResumed()) {
                        session.cancelTasks();
                        activeSessions.remove(uuid, session);
                        reconnectBypassPlayers.add(uuid);
                        reconnectPendingRestores.put(uuid, session);

                        logger.info("Server {} is back online! Reconnecting player {}.", serverName,
                                player.getUsername());
                        kickEvent.setResult(
                                KickedFromServerEvent.RedirectPlayer.create(targetServer, Component.empty()));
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
        player.getCurrentServer().ifPresent(conn -> recordServerHealth(conn.getServerInfo().getName(), true));
        reconnectBypassPlayers.remove(uuid);
        triedServersDuringConnect.remove(uuid);
        switchingInFlight.remove(uuid);

        InitialFallbackNotice notice = initialFallbackNotices.remove(uuid);
        if (notice != null) {
            server.getScheduler().buildTask(plugin, () -> {
                if (player.isActive()) {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<yellow>Palvelin <gold>" + notice.primaryServer()
                                    + "</gold> on tällä hetkellä pois päältä, joten sinut yhdistettiin palvelimelle <gold>"
                                    + notice.connectedFallback() + "</gold>.</yellow>",
                            "<yellow>Server <gold>" + notice.primaryServer()
                                    + "</gold> is currently offline, so you were connected to <gold>"
                                    + notice.connectedFallback() + "</gold>.</yellow>")));
                }
            }).delay(500, TimeUnit.MILLISECONDS).schedule();
        }

        ReconnectSession session = reconnectPendingRestores.remove(uuid);
        if (session != null) {
            // Player successfully connected from held downtime! Send bypass & restore
            // packet to Paper
            sendReconnectBypassMessage(player, session);
            // Send backup message 350ms later to ensure Paper finished processing channel
            // init
            server.getScheduler().buildTask(plugin, () -> {
                if (player.isActive()) {
                    sendReconnectBypassMessage(player, session);
                }
            }).delay(350, TimeUnit.MILLISECONDS).schedule();
        }
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        ReconnectSession session = activeSessions.get(uuid);
        if (session != null && !session.isResumed()) {
            // Never allow a competing createConnectionRequest while KickedFromServerEvent
            // is still paused,
            // and NEVER resume KickedFromServerEvent with its default DisconnectPlayer
            // result!
            // Instead, deny the redundant connection request and route the switch cleanly
            // through the paused KickEvent.
            RegisteredServer requested = event.getResult().getServer().orElse(event.getOriginalServer());
            event.setResult(ServerPreConnectEvent.ServerResult.denied());
            if (requested != null) {
                switchHeldPlayer(player, requested);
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
        switchingInFlight.remove(uuid);
        initialFallbackNotices.remove(uuid);
        triedServersDuringConnect.remove(uuid);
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
                com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand wrapper = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand(
                        event);
                String cmd = normalizeCommand(wrapper.getCommand());
                if (!cmd.isEmpty()) {
                    server.getCommandManager().executeImmediatelyAsync(player, cmd);
                }
            } catch (Exception ignored) {
            }
        } else if (type == PacketType.Play.Client.CHAT_COMMAND_UNSIGNED) {
            try {
                com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned wrapper = new com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned(
                        event);
                String cmd = normalizeCommand(wrapper.getCommand());
                if (!cmd.isEmpty()) {
                    server.getCommandManager().executeImmediatelyAsync(player, cmd);
                }
            } catch (Exception ignored) {
            }
        } else if (type == PacketType.Play.Client.CHAT_MESSAGE) {
            try {
                WrapperPlayClientChatMessage wrapper = new WrapperPlayClientChatMessage(event);
                String msg = wrapper.getMessage();
                if (msg != null && !msg.isBlank()) {
                    var chatManager = plugin.getChatManager();
                    if (chatManager != null && chatManager.isEnabled()) {
                        String targetServerName = session.getTargetServer().getServerInfo().getName();
                        server.getScheduler().buildTask(plugin, () -> {
                            if (player.isActive()) {
                                chatManager.handleHeldChat(player, msg, targetServerName);
                            }
                        }).schedule();
                    } else {
                        player.sendMessage(toMM(GahvilaLang.pick(uuid,
                                "<gray>Et voi lähettää viestejä palvelimen ollessa sammuksissa.</gray>",
                                "<gray>You cannot send messages while the server is offline.</gray>")));
                    }
                }
            } catch (Exception ignored) {
            }
        }

        // Always cancel ALL inbound packets from the client while held in reconnect
        // holding
        // so Velocity's ClientPlaySessionHandler never tries to forward them to the
        // severed backend.
        event.setCancelled(true);
    }

    private static String normalizeCommand(String raw) {
        if (raw == null)
            return "";
        String trimmed = raw.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed;
    }

    private void checkAndFreeze(Player player, ReconnectSession session, double x, double y, double z) {
        double dx = x - session.getFreezeX();
        double dy = y - session.getFreezeY();
        double dz = z - session.getFreezeZ();
        if (dx * dx + dy * dy + dz * dz > 0.09) { // Moved > 0.3 blocks (e.g. falling or walking)
            WrapperPlayServerPlayerPositionAndLook tp = new WrapperPlayServerPlayerPositionAndLook(
                    session.getFreezeX(), session.getFreezeY(), session.getFreezeZ(),
                    session.getFreezeYaw(), session.getFreezePitch(),
                    (byte) 0, session.nextTeleportId(), false);
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, tp);
        }
    }

    // -------------------------------------------------------------------------
    // Parallel Online Fallback Discovery
    // -------------------------------------------------------------------------

    private CompletableFuture<Boolean> pingServerOnline(RegisteredServer target, long timeoutMs) {
        if (target == null) {
            return CompletableFuture.completedFuture(false);
        }
        String serverName = target.getServerInfo().getName();
        try {
            return target.ping()
                    .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .handle((ping, throwable) -> {
                        boolean online = throwable == null && ping != null;
                        recordServerHealth(serverName, online);
                        return online;
                    });
        } catch (Throwable t) {
            recordServerHealth(serverName, false);
            return CompletableFuture.completedFuture(false);
        }
    }

    /**
     * Pings all fallback candidates in parallel and resolves as soon as the highest-priority
     * online candidate responds (without waiting for lower-priority offline servers to time out).
     */
    private CompletableFuture<Optional<RegisteredServer>> findFirstOnlineFallback(Set<String> excludedLowercase) {
        List<RegisteredServer> candidates = buildFallbackCandidates(excludedLowercase);
        if (candidates.isEmpty()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }

        int count = candidates.size();
        CompletableFuture<Optional<RegisteredServer>> resultFuture = new CompletableFuture<>();
        Boolean[] outcomes = new Boolean[count];
        Object lock = new Object();

        for (int i = 0; i < count; i++) {
            final int index = i;
            pingServerOnline(candidates.get(index), FALLBACK_PING_TIMEOUT_MS).whenComplete((online, ex) -> {
                Optional<RegisteredServer> resolved = null;
                boolean shouldComplete = false;
                synchronized (lock) {
                    if (resultFuture.isDone()) {
                        return;
                    }
                    outcomes[index] = Boolean.TRUE.equals(online);
                    boolean allPrecedingFalse = true;
                    for (int j = 0; j < count; j++) {
                        Boolean state = outcomes[j];
                        if (state == null) {
                            // A higher-priority candidate is still in flight; preserve priority order.
                            allPrecedingFalse = false;
                            break;
                        }
                        if (state) {
                            resolved = Optional.of(candidates.get(j));
                            shouldComplete = true;
                            allPrecedingFalse = false;
                            break;
                        }
                    }
                    if (!shouldComplete && allPrecedingFalse) {
                        resolved = Optional.empty();
                        shouldComplete = true;
                    }
                }
                if (shouldComplete) {
                    resultFuture.complete(resolved);
                }
            });
        }

        return resultFuture;
    }

    private List<RegisteredServer> buildFallbackCandidates(Set<String> excludedLowercase) {
        Map<String, RegisteredServer> byLowerName = new LinkedHashMap<>();
        for (RegisteredServer rs : server.getAllServers()) {
            byLowerName.put(rs.getServerInfo().getName().toLowerCase(Locale.ROOT), rs);
        }

        List<RegisteredServer> ordered = new ArrayList<>();
        Set<String> added = new HashSet<>();

        // 1. Configured fallback priority order first
        for (String name : fallbackServerOrder) {
            String lower = name.toLowerCase(Locale.ROOT);
            if (excludedLowercase.contains(lower) || excludedFallbackServers.contains(lower) || !added.add(lower)) {
                continue;
            }
            RegisteredServer rs = byLowerName.get(lower);
            if (rs != null) {
                ordered.add(rs);
            }
        }

        // 2. Any other registered Velocity servers after configured priority list
        for (Map.Entry<String, RegisteredServer> entry : byLowerName.entrySet()) {
            String lower = entry.getKey();
            if (excludedLowercase.contains(lower) || excludedFallbackServers.contains(lower) || !added.add(lower)) {
                continue;
            }
            ordered.add(entry.getValue());
        }

        return ordered;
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

        // Explicit shutdown/reboot/startup/connection drop keywords
        if (plain.contains("server closed")
                || plain.contains("server_shutdown")
                || plain.contains("disconnect.closed")
                || plain.contains("server is restarting")
                || plain.contains("server shutting down")
                || plain.contains("server is still starting")
                || plain.contains("starting")
                || plain.contains("restarting")
                || plain.contains("palvelin suljetaan")
                || plain.contains("käynnistyy")
                || plain.contains("connection reset")
                || plain.contains("connection refused")
                || plain.contains("unable to connect")
                || plain.contains("end of stream")
                || plain.contains("closed")
                || plain.contains("timed out")
                || plain.contains("connection lost")) {
            return true;
        }

        // Default to true for connection drops, false if it contains custom words
        return !plain.contains("kick");
    }

    private String formatHoldingActionBar(UUID uuid, int remainingSeconds) {
        String template = GahvilaLang.isEnglish(uuid)
                ? "<gold><bold>Server is restarting...</bold></gold> <gray>Reconnecting automatically... (%seconds%s)</gray>"
                : actionbarMessage;
        return template.replace("%seconds%", String.valueOf(remainingSeconds));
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
            logger.warn("Failed to send reconnect bypass message for player {}: {}", player.getUsername(),
                    e.getMessage());
        }
    }
}
