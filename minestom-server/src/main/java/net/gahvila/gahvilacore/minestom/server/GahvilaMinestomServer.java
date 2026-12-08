package net.gahvila.gahvilacore.minestom.server;

import net.gahvila.gahvilacore.minestom.GahvilaCoreConfig;
import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.server.command.CommandFeedbackHandler;
import net.gahvila.gahvilacore.minestom.server.command.ServerInfoCommands;
import net.gahvila.gahvilacore.minestom.server.logging.ServerActivityLogger;
import net.gahvila.gahvilacore.minestom.server.plugin.GahvilaPluginLoader;
import net.gahvila.gahvilacore.minestom.server.whitelist.WhitelistCommand;
import net.gahvila.gahvilacore.minestom.server.whitelist.WhitelistManager;
import net.gahvila.gahvilacore.minestom.server.world.VanillaBlockHandlers;
import net.minestom.server.Auth;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.player.AsyncPlayerConfigurationEvent;
import net.minestom.server.instance.InstanceContainer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Executable Minestom 26.3 server host powered by {@link GahvilaCoreMinestom} and {@code GahvilaPlugin}s.
 */
public final class GahvilaMinestomServer {

    private static final Logger LOGGER = LoggerFactory.getLogger(GahvilaMinestomServer.class);

    public static void main(String[] args) {
        long bootStartNanos = System.nanoTime();
        ServerActivityLogger.installJulBridge();

        Path serverRoot = Path.of("").toAbsolutePath();
        GahvilaServerConfig config = GahvilaServerConfig.loadOrCreate(serverRoot.resolve("server.json"));
        ServerActivityLogger.applyLogLevel(config.logging != null ? config.logging.level : "INFO");

        ServerActivityLogger activityLogger = new ServerActivityLogger(config);
        activityLogger.logStartupBanner(config);

        applyMinestomProperties(config);

        ExecutorService bootPool = Executors.newFixedThreadPool(
                Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors())),
                r -> {
                    Thread t = new Thread(r, "Gahvila-Boot");
                    t.setDaemon(true);
                    return t;
                });

        GahvilaPluginLoader pluginLoader = new GahvilaPluginLoader(
                serverRoot.resolve(config.pluginsFolder),
                serverRoot.resolve(config.configFolder)
        );
        pluginLoader.discoverPlugins();
        CompletableFuture<Void> preInitFuture = pluginLoader.runPreInitAsync(serverRoot, bootPool);

        // 1. Initialize Minestom
        Auth auth = resolveAuth(config);
        MinecraftServer server = MinecraftServer.init(auth);
        int effectiveCompression = Math.max(0, config.compressionThreshold);
        MinecraftServer.setCompressionThreshold(effectiveCompression);
        if (effectiveCompression > 0 && "VELOCITY".equalsIgnoreCase(config.proxyMode)) {
            LOGGER.warn("[Network] compressionThreshold={} while proxyMode=VELOCITY; set compressionThreshold to 0 in server.json to skip redundant backend zlib compression.",
                    effectiveCompression);
        }
        MinecraftServer.getConnectionManager().setPlayerProvider(GahvilaPlayer::new);
        activityLogger.installExceptionHandlers();

        // 2. Register vanilla 26.3 BlockEntity NBT preservation handlers
        VanillaBlockHandlers.registerAll();

        // 3. Initialize GahvilaCoreMinestom (MariaDB, LuckPerms-Minestom if present, MusicSync, Currency, Particles, Spawn/Essentials)
        Path coreDir = serverRoot.resolve(config.gahvilaCoreFolder);
        Path coreConfigFile = coreDir.resolve("config.yml");
        GahvilaCoreConfig baseCoreConfig = GahvilaCoreConfig.fromDirectory(coreDir);
        GahvilaCoreConfig.Builder coreBuilder = baseCoreConfig.toBuilder()
                .externalPluginClassLoader(pluginLoader.getPluginClassLoader())
                .enableLuckPerms(config.enableLuckPerms)
                .autoBootstrapLuckPerms(config.enableLuckPerms)
                .luckPermsDataDirectory(serverRoot.resolve(config.luckPermsFolder));
        if (Files.notExists(coreConfigFile) || "minestom".equalsIgnoreCase(baseCoreConfig.serverName())) {
            coreBuilder.serverName(config.serverName);
        }
        if (!config.admins.isEmpty()) {
            Set<String> mergedAdmins = new LinkedHashSet<>(baseCoreConfig.admins());
            mergedAdmins.addAll(config.admins);
            coreBuilder.admins(mergedAdmins);
        }
        GahvilaCoreMinestom core = GahvilaCoreMinestom.init(coreDir, coreBuilder.build());
        activityLogger.setCore(core);

        // 4. Register host whitelist, info commands, feedback handler, and activity logger
        GlobalEventHandler events = MinecraftServer.getGlobalEventHandler();
        CommandManager commands = MinecraftServer.getCommandManager();

        WhitelistManager whitelistManager = new WhitelistManager(serverRoot.resolve(config.whitelistFile), core);
        whitelistManager.load();
        whitelistManager.register(events);

        commands.register(new WhitelistCommand(whitelistManager, core));
        ServerInfoCommands.registerAll(commands, core, activityLogger, pluginLoader::getLoadedPlugins);
        new CommandFeedbackHandler(config, activityLogger).register(commands, events);
        activityLogger.register(events);

        if (config.fallbackVoidWorld) {
            registerFallbackVoidWorld(events, core);
        }

        // 5. Wait for plugin async pre-init and enable all discovered GahvilaPlugins
        preInitFuture.join();
        pluginLoader.enablePlugins(serverRoot, core, activityLogger);
        bootPool.shutdown();

        // 6. Register graceful shutdown
        MinecraftServer.getSchedulerManager().buildShutdownTask(() -> {
            long stopStartNanos = System.nanoTime();
            int onlineCount = MinecraftServer.getConnectionManager().getOnlinePlayers().size();
            activityLogger.logShutdownStart(onlineCount);
            pluginLoader.disablePlugins();
            activityLogger.shutdown();
            core.shutdown();
            pluginLoader.close();
            activityLogger.logShutdownComplete(stopStartNanos);
            ServerActivityLogger.flushLogs();
        });

        // 7. Start console input thread
        startConsoleLoop(activityLogger);

        // 8. Bind and start server
        server.start(config.host, config.port);
        activityLogger.logServerReady(
                bootStartNanos,
                config,
                auth.getClass().getSimpleName(),
                pluginLoader.getLoadedPlugins().size()
        );
    }

    private static void registerFallbackVoidWorld(GlobalEventHandler events, GahvilaCoreMinestom core) {
        EventNode<Event> fallbackNode = EventNode.all("gahvila-fallback-world").setPriority(1000);
        AtomicReference<InstanceContainer> fallbackRef = new AtomicReference<>();
        fallbackNode.addListener(AsyncPlayerConfigurationEvent.class, event -> {
            if (event.getSpawningInstance() != null) {
                return;
            }
            InstanceContainer inst = fallbackRef.get();
            if (inst == null) {
                synchronized (fallbackRef) {
                    inst = fallbackRef.get();
                    if (inst == null) {
                        inst = MinecraftServer.getInstanceManager().createInstanceContainer();
                        core.registerWorld("world", inst);
                        fallbackRef.set(inst);
                        LOGGER.info("[World] Created fallback void world 'world' because no plugin assigned a spawning instance.");
                    }
                }
            }
            event.setSpawningInstance(inst);
            event.getPlayer().setRespawnPoint(new Pos(0.5, 65.0, 0.5));
        });
        events.addChild(fallbackNode);
    }

    private static void applyMinestomProperties(GahvilaServerConfig config) {
        if (System.getProperty("minestom.chunk-view-distance") == null) {
            int chunkDist = Math.max(2, Math.min(32, config.chunkViewDistance));
            System.setProperty("minestom.chunk-view-distance", Integer.toString(chunkDist));
        }
        if (System.getProperty("minestom.entity-view-distance") == null) {
            int entityDist = Math.max(2, Math.min(32, config.entityViewDistance));
            System.setProperty("minestom.entity-view-distance", Integer.toString(entityDist));
        }
        if (System.getProperty("minestom.entity-synchronization-ticks") == null) {
            int syncTicks = Math.max(20, config.entitySynchronizationTicks);
            System.setProperty("minestom.entity-synchronization-ticks", Integer.toString(syncTicks));
        }
        if (System.getProperty("minestom.keep-alive-kick") == null) {
            long kickMs = Math.max(10_000L, config.keepAliveKickMs);
            System.setProperty("minestom.keep-alive-kick", Long.toString(kickMs));
        }
        if (System.getProperty("minestom.socket-timeout") == null) {
            long timeoutMs = Math.max(15_000L, config.keepAliveKickMs);
            System.setProperty("minestom.socket-timeout", Long.toString(timeoutMs));
        }
        if (System.getProperty("minestom.new-socket-write-lock") == null) {
            System.setProperty("minestom.new-socket-write-lock", "true");
        }
        if (System.getProperty("minestom.dispatcher-threads") == null) {
            int threads = config.dispatcherThreads > 0
                    ? config.dispatcherThreads
                    : Math.min(4, Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
            System.setProperty("minestom.dispatcher-threads", Integer.toString(threads));
        }
        if (System.getProperty("minestom.send-buffer-size") == null) {
            System.setProperty("minestom.send-buffer-size", Integer.toString(Math.max(65_536, config.socketSendBufferSize)));
        }
        if (System.getProperty("minestom.chunk-queue.multiplier") == null) {
            System.setProperty("minestom.chunk-queue.multiplier", Float.toString(config.chunkQueueMultiplier));
        }
    }

    private static Auth resolveAuth(GahvilaServerConfig config) {
        String mode = config.proxyMode != null ? config.proxyMode.trim().toUpperCase(Locale.ROOT) : "NONE";
        return switch (mode) {
            case "VELOCITY" -> {
                if (config.velocitySecret == null || config.velocitySecret.isBlank()) {
                    LOGGER.warn("proxyMode=VELOCITY but velocitySecret is empty! Falling back to Auth.Offline().");
                    yield new Auth.Offline();
                }
                yield new Auth.Velocity(config.velocitySecret);
            }
            case "BUNGEECORD", "BUNGEE" -> new Auth.Bungee();
            default -> config.onlineMode ? new Auth.Online() : new Auth.Offline();
        };
    }

    private static void startConsoleLoop(ServerActivityLogger activityLogger) {
        Thread consoleThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty()) {
                        continue;
                    }
                    String cmd = trimmed.startsWith("/") ? trimmed.substring(1).trim() : trimmed;
                    if (cmd.isEmpty()) {
                        continue;
                    }
                    activityLogger.logConsoleCommand(cmd);
                    if (cmd.equalsIgnoreCase("stop") || cmd.equalsIgnoreCase("end")) {
                        MinecraftServer.stopCleanly();
                        return;
                    }
                    MinecraftServer.getCommandManager().execute(MinecraftServer.getCommandManager().getConsoleSender(), cmd);
                }
            } catch (Exception ex) {
                LOGGER.debug("Console input loop terminated: {}", ex.getMessage());
            }
        }, "Gahvila-Console");
        consoleThread.setDaemon(true);
        consoleThread.start();
    }
}
