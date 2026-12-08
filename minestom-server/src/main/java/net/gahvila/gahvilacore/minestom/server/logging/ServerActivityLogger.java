package net.gahvila.gahvilacore.minestom.server.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.plugin.ServerTelemetry;
import net.gahvila.gahvilacore.minestom.server.GahvilaServerConfig;
import net.gahvila.gahvilacore.minestom.server.GahvilaServerConfig.LoggingConfig;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.ExecutableCommand;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import net.minestom.server.event.server.ServerTickMonitorEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.property.ServerProperties;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;
import org.slf4j.ILoggerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.bridge.SLF4JBridgeHandler;

import java.net.SocketAddress;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Standard Minecraft server activity logger, TPS/MSPT lag watchdog, and Logback/JUL lifecycle helper.
 */
public final class ServerActivityLogger implements ServerTelemetry {

    private static final Logger LOGGER = LoggerFactory.getLogger("GahvilaServer");
    private static final Logger CHAT_LOGGER = LoggerFactory.getLogger("Chat");
    private static final Logger CMD_LOGGER = LoggerFactory.getLogger("Commands");
    private static final Logger WATCHDOG_LOGGER = LoggerFactory.getLogger("Watchdog");

    private static final int WINDOW_1M_TICKS = 1200; // 60s @ 20 TPS
    private static final int WINDOW_5M_TICKS = 6000; // 5m @ 20 TPS
    private static final long LAG_WARN_COOLDOWN_MS = 10_000L;

    private static final Set<String> SENSITIVE_COMMANDS = Set.of(
            "login", "l", "register", "reg", "changepassword", "cp", "password", "passwd", "2fa", "auth"
    );

    private final LoggingConfig config;
    private final long startedAtMs = System.currentTimeMillis();
    private volatile @Nullable GahvilaCoreMinestom core;

    private final Map<UUID, Long> joinTimestampsMs = new ConcurrentHashMap<>();
    private final Map<UUID, String> joinAddresses = new ConcurrentHashMap<>();
    private final AtomicInteger peakOnlinePlayers = new AtomicInteger(0);
    private final Map<String, Supplier<@Nullable String>> statusMetrics =
            Collections.synchronizedMap(new LinkedHashMap<>());

    // Zero-allocation rolling tick duration ring buffers (updated on tick thread)
    private final double[] tickTimes1m = new double[WINDOW_1M_TICKS];
    private final double[] tickTimes5m = new double[WINDOW_5M_TICKS];
    private int idx1m = 0;
    private int count1m = 0;
    private double sum1m = 0.0;
    private int idx5m = 0;
    private int count5m = 0;
    private double sum5m = 0.0;
    private volatile long lastLagWarnMs = 0L;
    private int suppressedLagTicks = 0;
    private double maxSuppressedLagMs = 0.0;

    private volatile @Nullable Task statusTask;

    public ServerActivityLogger(GahvilaServerConfig serverConfig) {
        this.config = serverConfig.logging != null ? serverConfig.logging : new LoggingConfig();
    }

    public void setCore(@Nullable GahvilaCoreMinestom core) {
        this.core = core;
    }

    // --- Static Logback / JUL Lifecycle Helpers ---

    public static void installJulBridge() {
        try {
            SLF4JBridgeHandler.removeHandlersForRootLogger();
            SLF4JBridgeHandler.install();
        } catch (Throwable ignored) {
        }
    }

    public static void applyLogLevel(@Nullable String configuredLevel) {
        if (System.getProperty("gahvila.log.level") != null
                || System.getProperty("aula.log.level") != null
                || configuredLevel == null
                || configuredLevel.isBlank()) {
            return;
        }
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        if (!(factory instanceof LoggerContext context)) {
            return;
        }
        Level parsed = Level.toLevel(configuredLevel.trim().toUpperCase(Locale.ROOT), null);
        if (parsed == null) {
            LOGGER.warn("Unknown logging.level '{}' in server.json; keeping INFO.", configuredLevel);
            return;
        }
        ch.qos.logback.classic.Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
        if (root != null && root.getLevel() != parsed) {
            root.setLevel(parsed);
        }
    }

    public static void flushLogs() {
        ILoggerFactory factory = LoggerFactory.getILoggerFactory();
        if (factory instanceof LoggerContext context) {
            context.stop();
        }
    }

    // --- Global Exception & Event Registration ---

    public void installExceptionHandlers() {
        MinecraftServer.getExceptionManager().setExceptionHandler(ex ->
                LOGGER.error("Unhandled Minestom exception: {}", ex.getMessage(), ex));
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) ->
                LOGGER.error("Uncaught exception on thread '{}': {}", thread.getName(), ex.getMessage(), ex));
    }

    public void register(GlobalEventHandler events) {
        // Low-priority node so plugins (e.g. GahvilaCore chat suppression) run before we log final state
        EventNode<Event> logNode = EventNode.all("gahvila-activity-logger").setPriority(1000);

        logNode.addListener(PlayerSpawnEvent.class, event -> {
            if (!event.isFirstSpawn()) {
                return;
            }
            Player player = event.getPlayer();
            UUID uuid = player.getUuid();
            if (joinTimestampsMs.putIfAbsent(uuid, System.currentTimeMillis()) != null) {
                return;
            }

            String addr = formatAddress(player.getPlayerConnection().getRemoteAddress());
            joinAddresses.put(uuid, addr);

            int online = Math.max(1, MinecraftServer.getConnectionManager().getOnlinePlayers().size());
            peakOnlinePlayers.accumulateAndGet(online, Math::max);

            if (!config.logJoinsAndQuits) {
                return;
            }
            Pos pos = player.getPosition();
            String worldName = resolveWorldLabel(player);
            String identity = config.logPlayerIps ? (player.getUsername() + "[" + addr + "]") : player.getUsername();
            LOGGER.info("{} logged in with entity id {} at ({}, {}, {}, {}) [uuid={}, online={}]",
                    identity,
                    player.getEntityId(),
                    worldName,
                    String.format(Locale.ROOT, "%.1f", pos.x()),
                    String.format(Locale.ROOT, "%.1f", pos.y()),
                    String.format(Locale.ROOT, "%.1f", pos.z()),
                    uuid,
                    online);
        });

        logNode.addListener(PlayerDisconnectEvent.class, event -> {
            Player player = event.getPlayer();
            UUID uuid = player.getUuid();
            Long joinedAt = joinTimestampsMs.remove(uuid);
            String addr = joinAddresses.remove(uuid);
            if (!config.logJoinsAndQuits) {
                return;
            }
            if (addr == null) {
                addr = formatAddress(player.getPlayerConnection().getRemoteAddress());
            }
            int remaining = countRemainingPlayers(uuid);
            String identity = config.logPlayerIps ? (player.getUsername() + "[" + addr + "]") : player.getUsername();
            if (joinedAt != null) {
                long sessionMs = Math.max(0L, System.currentTimeMillis() - joinedAt);
                LOGGER.info("{} left the server (session={}, online={})",
                        identity, formatDuration(sessionMs), remaining);
            } else {
                LOGGER.info("{} disconnected before completing login (online={})", identity, remaining);
            }
        });

        logNode.addListener(PlayerChatEvent.class, event -> {
            if (!config.logChat) {
                return;
            }
            Player player = event.getPlayer();
            if (event.isCancelled()) {
                CHAT_LOGGER.debug("[cancelled] <{}> {}", player.getUsername(), event.getRawMessage());
            } else {
                CHAT_LOGGER.info("<{}> {}", player.getUsername(), event.getRawMessage());
            }
        });

        logNode.addListener(ServerTickMonitorEvent.class, event -> onTickMonitor(event.getTickMonitor().getTickTime()));

        events.addChild(logNode);

        if (config.statusLogIntervalSeconds > 0) {
            statusTask = MinecraftServer.getSchedulerManager()
                    .buildTask(this::logPeriodicStatus)
                    .repeat(TaskSchedule.seconds(config.statusLogIntervalSeconds))
                    .schedule();
        }
    }

    public void shutdown() {
        if (statusTask != null) {
            statusTask.cancel();
            statusTask = null;
        }
        joinTimestampsMs.clear();
        joinAddresses.clear();
        statusMetrics.clear();
    }

    // --- Lifecycle & Feature Loggers ---

    public void logStartupBanner(GahvilaServerConfig serverConfig) {
        Runtime rt = Runtime.getRuntime();
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        LOGGER.info("Starting GahvilaCore Minestom (server='{}', Minecraft {}) | Java {} ({}) | {} {} | {} CPUs | maxHeap={} MB | logLevel={}",
                serverConfig.serverName,
                MinecraftServer.VERSION_NAME,
                System.getProperty("java.version"),
                System.getProperty("java.vendor"),
                System.getProperty("os.name"),
                System.getProperty("os.arch"),
                rt.availableProcessors(),
                maxMb,
                config.level);
    }

    public void logServerReady(long bootStartNanos, GahvilaServerConfig serverConfig, String authMode, int loadedPlugins) {
        double seconds = (System.nanoTime() - bootStartNanos) / 1_000_000_000.0;
        WorldTotals totals = collectWorldTotals();
        String extra = formatStatusMetricsInline();
        LOGGER.info("Done ({}s)! Listening on {}:{} (server={}, auth={}, plugins={}, worlds={}, chunks={}, entities={}, view={}/{}, syncTicks={}, keepAlive={}ms, dispatchers={}{}) - type \"help\", \"list\", \"plugins\", \"tps\", or \"stop\"",
                String.format(Locale.ROOT, "%.2f", seconds),
                serverConfig.host,
                serverConfig.port,
                serverConfig.serverName,
                authMode,
                loadedPlugins,
                totals.worlds(),
                totals.chunks(),
                totals.entities(),
                ServerProperties.CHUNK_VIEW_DISTANCE.get(),
                ServerProperties.ENTITY_VIEW_DISTANCE.get(),
                ServerProperties.ENTITY_SYNCHRONIZATION_TICKS.get(),
                ServerProperties.KEEP_ALIVE_KICK.get(),
                ServerProperties.DISPATCHER_THREADS.get(),
                extra.isEmpty() ? "" : ", " + extra);
    }

    public void logShutdownStart(int onlineCount) {
        LOGGER.info("Stopping GahvilaCore Minestom server ({} online player(s), uptime={})...",
                onlineCount, formatDuration(getUptimeMs()));
    }

    public void logShutdownComplete(long stopStartNanos) {
        double seconds = (System.nanoTime() - stopStartNanos) / 1_000_000_000.0;
        LOGGER.info("GahvilaCore Minestom server stopped cleanly in {}s.", String.format(Locale.ROOT, "%.2f", seconds));
    }

    public void logPlayerCommand(Player player, String rawCommand, ExecutableCommand.Result.Type resultType) {
        if (!config.logCommands) {
            return;
        }
        String safe = sanitizeCommandForLog(rawCommand);
        switch (resultType) {
            case PRECONDITION_FAILED ->
                    CMD_LOGGER.info("{} issued server command: /{} [DENIED: no permission]", player.getUsername(), safe);
            case UNKNOWN ->
                    CMD_LOGGER.info("{} issued server command: /{} [UNKNOWN]", player.getUsername(), safe);
            case INVALID_SYNTAX ->
                    CMD_LOGGER.info("{} issued server command: /{} [INVALID SYNTAX]", player.getUsername(), safe);
            default ->
                    CMD_LOGGER.info("{} issued server command: /{}", player.getUsername(), safe);
        }
    }

    public void logConsoleCommand(String rawCommand) {
        if (!config.logConsoleCommands) {
            return;
        }
        CMD_LOGGER.info("Console issued server command: /{}", sanitizeCommandForLog(rawCommand));
    }

    @Override
    public void logServerTransfer(Player player, String targetServer, String source) {
        if (!config.logServerTransfers || player == null) {
            return;
        }
        LOGGER.info("[Transfer] {} -> '{}' ({})", player.getUsername(), targetServer, source);
    }

    @Override
    public void registerStatusMetric(String label, Supplier<@Nullable String> supplier) {
        if (label == null || label.isBlank() || supplier == null) {
            return;
        }
        statusMetrics.put(label.trim(), supplier);
    }

    @Override
    public void unregisterStatusMetric(String label) {
        if (label != null && !label.isBlank()) {
            statusMetrics.remove(label.trim());
        }
    }

    public Map<String, String> getStatusMetricsSnapshot() {
        Map<String, String> snapshot = new LinkedHashMap<>();
        synchronized (statusMetrics) {
            for (Map.Entry<String, Supplier<@Nullable String>> entry : statusMetrics.entrySet()) {
                try {
                    String val = entry.getValue().get();
                    if (val != null && !val.isBlank()) {
                        snapshot.put(entry.getKey(), val);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return snapshot;
    }

    // --- Rolling TPS / MSPT Metrics & Lag Watchdog ---

    private synchronized void onTickMonitor(double tickMs) {
        if (count1m == WINDOW_1M_TICKS) {
            sum1m -= tickTimes1m[idx1m];
        } else {
            count1m++;
        }
        tickTimes1m[idx1m] = tickMs;
        sum1m += tickMs;
        idx1m = (idx1m + 1) % WINDOW_1M_TICKS;

        if (count5m == WINDOW_5M_TICKS) {
            sum5m -= tickTimes5m[idx5m];
        } else {
            count5m++;
        }
        tickTimes5m[idx5m] = tickMs;
        sum5m += tickMs;
        idx5m = (idx5m + 1) % WINDOW_5M_TICKS;

        if (!config.logLagWarnings || tickMs < config.lagWarningThresholdMs) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastLagWarnMs < LAG_WARN_COOLDOWN_MS) {
            suppressedLagTicks++;
            if (tickMs > maxSuppressedLagMs) {
                maxSuppressedLagMs = tickMs;
            }
            return;
        }

        int extraCount = suppressedLagTicks;
        double extraMax = maxSuppressedLagMs;
        suppressedLagTicks = 0;
        maxSuppressedLagMs = 0.0;
        lastLagWarnMs = now;

        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        int online = MinecraftServer.getConnectionManager().getOnlinePlayers().size();

        if (extraCount > 0) {
            WATCHDOG_LOGGER.warn("Can't keep up! Tick took {}ms (+{} lagged tick(s) in last 10s, peak {}ms) [tps={}, online={}, heap={}/{} MB]",
                    String.format(Locale.ROOT, "%.1f", tickMs),
                    extraCount,
                    String.format(Locale.ROOT, "%.1f", Math.max(tickMs, extraMax)),
                    String.format(Locale.ROOT, "%.1f", getTps1m()),
                    online,
                    usedMb,
                    maxMb);
        } else {
            WATCHDOG_LOGGER.warn("Can't keep up! Tick took {}ms [tps={}, online={}, heap={}/{} MB]",
                    String.format(Locale.ROOT, "%.1f", tickMs),
                    String.format(Locale.ROOT, "%.1f", getTps1m()),
                    online,
                    usedMb,
                    maxMb);
        }
    }

    private void logPeriodicStatus() {
        Runtime rt = Runtime.getRuntime();
        long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
        long maxMb = rt.maxMemory() / (1024L * 1024L);
        int online = MinecraftServer.getConnectionManager().getOnlinePlayers().size();
        WorldTotals totals = collectWorldTotals();
        String extra = formatStatusMetricsInline();
        LOGGER.info("[Status] online={} (peak={}) | tps={}/{} (1m/5m) | mspt={}ms (max={}ms) | worlds={} chunks={} entities={} | heap={}/{} MB | uptime={}{}",
                online,
                peakOnlinePlayers.get(),
                String.format(Locale.ROOT, "%.1f", getTps1m()),
                String.format(Locale.ROOT, "%.1f", getTps5m()),
                String.format(Locale.ROOT, "%.2f", getMsptAvg1m()),
                String.format(Locale.ROOT, "%.1f", getMsptMax1m()),
                totals.worlds(),
                totals.chunks(),
                totals.entities(),
                usedMb,
                maxMb,
                formatDuration(getUptimeMs()),
                extra.isEmpty() ? "" : " | " + extra);
    }

    @Override
    public synchronized double getMsptAvg1m() {
        return count1m == 0 ? 0.0 : sum1m / count1m;
    }

    @Override
    public synchronized double getMsptMax1m() {
        double max = 0.0;
        for (int i = 0; i < count1m; i++) {
            if (tickTimes1m[i] > max) {
                max = tickTimes1m[i];
            }
        }
        return max;
    }

    @Override
    public synchronized double getTps1m() {
        return computeTps(tickTimes1m, count1m);
    }

    @Override
    public synchronized double getTps5m() {
        return computeTps(tickTimes5m, count5m);
    }

    private static double computeTps(double[] window, int count) {
        if (count == 0) {
            return 20.0;
        }
        double totalTickMs = 0.0;
        for (int i = 0; i < count; i++) {
            totalTickMs += Math.max(50.0, window[i]);
        }
        double tps = (count * 1000.0) / totalTickMs;
        return Math.min(20.0, Math.max(0.0, tps));
    }

    @Override
    public int getPeakOnlinePlayers() {
        return peakOnlinePlayers.get();
    }

    @Override
    public long getUptimeMs() {
        return Math.max(0L, System.currentTimeMillis() - startedAtMs);
    }

    public record WorldTotals(int worlds, int chunks, int entities) {
    }

    public static WorldTotals collectWorldTotals() {
        int worlds = 0;
        int chunks = 0;
        int entities = 0;
        try {
            for (Instance inst : MinecraftServer.getInstanceManager().getInstances()) {
                worlds++;
                chunks += inst.getChunks().size();
                entities += inst.getEntities().size();
            }
        } catch (Throwable ignored) {
        }
        return new WorldTotals(worlds, chunks, entities);
    }

    // --- Formatting & Sanitization Helpers ---

    public static String sanitizeCommandForLog(@Nullable String rawCommand) {
        if (rawCommand == null) {
            return "";
        }
        String trimmed = rawCommand.trim();
        if (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        int space = trimmed.indexOf(' ');
        if (space <= 0) {
            return trimmed;
        }
        String label = trimmed.substring(0, space).toLowerCase(Locale.ROOT);
        if (SENSITIVE_COMMANDS.contains(label)) {
            return trimmed.substring(0, space) + " <redacted>";
        }
        return trimmed;
    }

    public static String formatDuration(long durationMs) {
        long totalSec = Math.max(0L, durationMs / 1000L);
        long days = totalSec / 86_400L;
        long hours = (totalSec % 86_400L) / 3_600L;
        long minutes = (totalSec % 3_600L) / 60L;
        long seconds = totalSec % 60L;
        if (days > 0) {
            return String.format(Locale.ROOT, "%dd %dh %dm", days, hours, minutes);
        }
        if (hours > 0) {
            return String.format(Locale.ROOT, "%dh %dm %ds", hours, minutes, seconds);
        }
        if (minutes > 0) {
            return String.format(Locale.ROOT, "%dm %ds", minutes, seconds);
        }
        return seconds + "s";
    }

    private static String formatAddress(@Nullable SocketAddress address) {
        if (address == null) {
            return "unknown";
        }
        return address.toString();
    }

    private String resolveWorldLabel(Player player) {
        Instance inst = player.getInstance();
        if (inst == null) {
            return "unknown";
        }
        GahvilaCoreMinestom c = this.core;
        if (c != null) {
            String name = c.getWorldResolver().getWorldName(inst);
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        String dim = inst.getDimensionName();
        return (dim != null && !dim.isBlank()) ? dim : inst.getUuid().toString();
    }

    private String formatStatusMetricsInline() {
        Map<String, String> snapshot = getStatusMetricsSnapshot();
        if (snapshot.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : snapshot.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return sb.toString();
    }

    private static int countRemainingPlayers(UUID leavingUuid) {
        int remaining = 0;
        for (Player p : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (!leavingUuid.equals(p.getUuid())) {
                remaining++;
            }
        }
        return remaining;
    }
}
