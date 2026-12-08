package net.gahvila.gahvilacore.minestom.permission;

import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.CachedPermissionData;
import net.luckperms.api.context.ContextCalculator;
import net.luckperms.api.context.ContextConsumer;
import net.luckperms.api.context.ContextSet;
import net.luckperms.api.context.DefaultContextKeys;
import net.luckperms.api.context.ImmutableContextSet;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import net.luckperms.api.model.user.User;
import net.luckperms.api.platform.PlayerAdapter;
import net.luckperms.api.query.QueryOptions;
import net.luckperms.api.util.Tristate;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerSpawnEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Live {@link MinestomLuckPermsBridge} implementation linking directly against {@code net.luckperms.api.*}.
 *
 * <p>This class is loaded dynamically by {@link MinestomLuckPermsBridge} only when the LuckPerms API
 * is present on the runtime classloader. All hot-path permission, numeric-limit, group, and metadata
 * lookups invoke {@link LuckPerms} and {@link PlayerAdapter} directly with zero reflection.</p>
 *
 * <p>Supports both attaching to a host-managed LuckPerms-Minestom instance (such as Aula's
 * {@code PluginLoader}, regardless of startup order) and optionally bootstrapping
 * {@code me.lucko.luckperms.minestom.LuckPermsMinestom} on standalone Minestom servers.</p>
 */
public final class MinestomLuckPermsHook implements MinestomLuckPermsBridge {

    private static final String LP_MINESTOM_CLASS = "me.lucko.luckperms.minestom.LuckPermsMinestom";
    private static final String LP_COMMAND_REGISTRY_CLASS = "me.lucko.luckperms.minestom.CommandRegistry";
    private static final String LP_PLUGIN_INTERFACE = "me.lucko.luckperms.common.plugin.LuckPermsPlugin";
    private static final String LP_CONFIG_ADAPTER_INTERFACE = "me.lucko.luckperms.common.config.generic.adapter.ConfigurationAdapter";
    private static final String LP_MULTI_ADAPTER_CLASS = "me.lucko.luckperms.common.config.generic.adapter.MultiConfigurationAdapter";
    private static final String LP_ENV_ADAPTER_CLASS = "me.lucko.luckperms.common.config.generic.adapter.EnvironmentVariableConfigAdapter";
    private static final String LP_SYSPROP_ADAPTER_CLASS = "me.lucko.luckperms.common.config.generic.adapter.SystemPropertyConfigAdapter";

    private static final String DEFAULT_CONFIG_YML_TEMPLATE = """
            # LuckPerms Minestom configuration (bootstrapped by GahvilaCore)
            # Standard LuckPerms config.yml keys are supported.
            # Environment variables (LUCKPERMS_*) and Java system properties (-Dluckperms.*) override values here.

            server: %s

            # Storage options: h2, sqlite, mariadb, mysql, postgresql, yaml, json, hocon, toml
            storage-method: h2

            data:
              address: localhost:3306
              database: minecraft
              username: root
              password: ''
              table-prefix: 'luckperms_'
              pool-settings:
                maximum-pool-size: 10
                minimum-idle: 10
                maximum-lifetime: 1800000
                keepalive-time: 0
                connection-timeout: 5000
                properties:
                  useUnicode: true
                  characterEncoding: utf8

            # Messaging options: auto, sql, pluginmsg (Velocity/Bungee), redis, rabbitmq, nats, none
            messaging-service: auto
            sync-minutes: -1
            auto-push-updates: true
            push-log-entries: true
            broadcast-received-log-entries: false
            """;

    private final @Nullable MinestomWorldResolver worldResolver;
    private final @Nullable EventNode<Event> eventNode;
    private final boolean refreshClientCommands;
    private final Logger logger;
    private final boolean ownedLifecycle;

    private final Object attachLock = new Object();
    private volatile @Nullable LuckPerms luckPerms;
    private volatile @Nullable PlayerAdapter<Player> playerAdapter;
    private volatile boolean closed = false;

    private @Nullable EventSubscription<UserDataRecalculateEvent> recalculateSubscription;
    private @Nullable ContextCalculator<Player> worldContextCalculator;

    private final CopyOnWriteArrayList<Consumer<UUID>> recalculateListeners = new CopyOnWriteArrayList<>();
    private final Set<String> pendingSuggestions = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingCommandRefreshes = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean refreshScheduled = new AtomicBoolean(false);

    private MinestomLuckPermsHook(
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean refreshClientCommands,
            Logger logger,
            @Nullable LuckPerms initialLuckPerms,
            boolean ownedLifecycle
    ) {
        this.worldResolver = worldResolver;
        this.eventNode = eventNode;
        this.refreshClientCommands = refreshClientCommands;
        this.logger = logger != null ? logger : LoggerFactory.getLogger(MinestomLuckPermsHook.class);
        this.ownedLifecycle = ownedLifecycle;
        this.pendingSuggestions.addAll(GahvilaCorePermissions.ALL_SUGGESTIONS);

        if (eventNode != null && worldResolver != null) {
            eventNode.addListener(PlayerSpawnEvent.class, event -> signalContextUpdate(event.getPlayer()));
        }

        if (initialLuckPerms != null) {
            attachInternal(initialLuckPerms);
        } else {
            // Try immediate attachment if LuckPerms is already ready; otherwise lazily attach on first use
            resolveLuckPerms();
        }
    }

    /**
     * Attaches to an already-running LuckPerms instance or waits lazily until one is registered with
     * {@link LuckPermsProvider}. Never bootstraps or disables LuckPerms itself.
     */
    public static MinestomLuckPermsBridge attach(
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean refreshClientCommands,
            Logger logger
    ) {
        return new MinestomLuckPermsHook(
                worldResolver,
                eventNode,
                refreshClientCommands,
                logger,
                tryGetExistingProvider(),
                false
        );
    }

    /**
     * Attaches to an already-running LuckPerms instance if present; otherwise bootstraps
     * {@code me.lucko.luckperms.minestom.LuckPermsMinestom} in {@code luckPermsDataDirectory}.
     */
    public static MinestomLuckPermsBridge attachOrBootstrap(
            Path luckPermsDataDirectory,
            String serverName,
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean registerCommands,
            boolean refreshClientCommands,
            @Nullable Collection<String> extraPermissionSuggestions,
            Logger logger
    ) {
        Logger log = logger != null ? logger : LoggerFactory.getLogger(MinestomLuckPermsHook.class);

        LuckPerms existing = tryGetExistingProvider();
        if (existing != null) {
            log.info("[LuckPerms] Attached to already-initialized LuckPerms instance (server='{}').", existing.getServerName());
            MinestomLuckPermsHook hook = new MinestomLuckPermsHook(
                    worldResolver, eventNode, refreshClientCommands, log, existing, false
            );
            if (extraPermissionSuggestions != null && !extraPermissionSuggestions.isEmpty()) {
                hook.registerPermissionSuggestions(extraPermissionSuggestions);
            }
            return hook;
        }

        ClassLoader loader = MinestomLuckPermsHook.class.getClassLoader();
        Class<?> lpMinestomClass;
        try {
            lpMinestomClass = Class.forName(LP_MINESTOM_CLASS, true, loader);
        } catch (ClassNotFoundException ignored) {
            log.info("[LuckPerms] LuckPerms API detected without LuckPermsMinestom bootstrap class; waiting to attach lazily.");
            MinestomLuckPermsHook hook = new MinestomLuckPermsHook(
                    worldResolver, eventNode, refreshClientCommands, log, null, false
            );
            if (extraPermissionSuggestions != null && !extraPermissionSuggestions.isEmpty()) {
                hook.registerPermissionSuggestions(extraPermissionSuggestions);
            }
            return hook;
        }

        try {
            Path lpDir = luckPermsDataDirectory != null ? luckPermsDataDirectory : Path.of("config/luckperms");
            String effectiveServer = (serverName != null && !serverName.isBlank()) ? serverName.trim() : "minestom";
            Files.createDirectories(lpDir);
            Path configFile = lpDir.resolve("config.yml");
            if (Files.notExists(configFile)) {
                Files.writeString(configFile, DEFAULT_CONFIG_YML_TEMPLATE.formatted(effectiveServer), StandardCharsets.UTF_8);
                log.info("[LuckPerms] Created default configuration at {}", configFile);
            }

            Class<?> builderInterface = Class.forName(LP_MINESTOM_CLASS + "$Builder", true, loader);
            Class<?> commandRegistryClass = Class.forName(LP_COMMAND_REGISTRY_CLASS, true, loader);

            Object builder = lpMinestomClass.getMethod("builder", Path.class).invoke(null, lpDir);

            Object registry = registerCommands
                    ? commandRegistryClass.getMethod("minestom").invoke(null)
                    : null;
            builderInterface.getMethod("commandRegistry", commandRegistryClass).invoke(builder, registry);

            builderInterface.getMethod("logger", Logger.class)
                    .invoke(builder, LoggerFactory.getLogger("LuckPerms"));

            Set<String> suggestions = new LinkedHashSet<>(GahvilaCorePermissions.ALL_SUGGESTIONS);
            if (extraPermissionSuggestions != null) {
                for (String s : extraPermissionSuggestions) {
                    if (s != null && !s.isBlank()) {
                        suggestions.add(s.trim());
                    }
                }
            }
            builderInterface.getMethod("permissionSuggestions", Iterable.class).invoke(builder, suggestions);

            Function<Object, Object> adapterFactory =
                    lpPlugin -> createConfigurationAdapter(loader, lpPlugin, configFile, effectiveServer, log);
            builderInterface.getMethod("configurationAdapter", Function.class).invoke(builder, adapterFactory);

            LuckPerms lp;
            ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
            try {
                Thread.currentThread().setContextClassLoader(loader);
                lp = (LuckPerms) builderInterface.getMethod("enable").invoke(builder);
            } finally {
                Thread.currentThread().setContextClassLoader(prevTccl);
            }
            log.info("[LuckPerms] Bootstrapped LuckPerms-Minestom (server='{}', dataDir={}, commands={}).",
                    lp.getServerName(), lpDir, registerCommands);

            return new MinestomLuckPermsHook(
                    worldResolver, eventNode, refreshClientCommands, log, lp, true
            );
        } catch (Throwable ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.error("[LuckPerms] Failed to bootstrap LuckPerms-Minestom: {}", cause.getMessage(), cause);
            return new MinestomLuckPermsHook(
                    worldResolver, eventNode, refreshClientCommands, log, tryGetExistingProvider(), false
            );
        }
    }

    private static @Nullable LuckPerms tryGetExistingProvider() {
        try {
            return LuckPermsProvider.get();
        } catch (IllegalStateException ignored) {
            return null;
        }
    }

    private @Nullable LuckPerms resolveLuckPerms() {
        LuckPerms lp = this.luckPerms;
        if (lp != null || this.closed) {
            return lp;
        }
        synchronized (attachLock) {
            lp = this.luckPerms;
            if (lp != null || this.closed) {
                return lp;
            }
            LuckPerms discovered = tryGetExistingProvider();
            if (discovered != null) {
                attachInternal(discovered);
                return discovered;
            }
            return null;
        }
    }

    private void attachInternal(LuckPerms lp) {
        synchronized (attachLock) {
            if (this.luckPerms != null || this.closed) {
                return;
            }
            this.playerAdapter = lp.getPlayerAdapter(Player.class);
            this.luckPerms = lp;

            // Subscribe to live permission recalculations to keep client command trees and listeners updated
            try {
                this.recalculateSubscription = lp.getEventBus().subscribe(
                        UserDataRecalculateEvent.class,
                        this::onUserDataRecalculate
                );
            } catch (Throwable ex) {
                logger.debug("[LuckPerms] Could not subscribe to UserDataRecalculateEvent: {}", ex.getMessage());
            }

            // Register a Minestom world ContextCalculator backed by MinestomWorldResolver
            if (this.worldResolver != null) {
                try {
                    ContextCalculator<Player> calculator = new WorldContextCalculator(this.worldResolver);
                    lp.getContextManager().registerCalculator(calculator);
                    this.worldContextCalculator = calculator;
                } catch (Throwable ex) {
                    logger.debug("[LuckPerms] Could not register world ContextCalculator: {}", ex.getMessage());
                }
            }

            // Offer GahvilaCore permission nodes to LuckPerms's permission suggestion registry
            if (!pendingSuggestions.isEmpty()) {
                offerPermissionsToRegistry(lp, pendingSuggestions);
            }

            if (!ownedLifecycle) {
                logger.info("[LuckPerms] Attached to LuckPerms (server='{}').", lp.getServerName());
            }
        }
    }

    private void onUserDataRecalculate(UserDataRecalculateEvent event) {
        if (this.closed) {
            return;
        }
        UUID uuid = event.getUser().getUniqueId();
        if (refreshClientCommands) {
            queueCommandRefresh(uuid);
        }
        for (Consumer<UUID> listener : recalculateListeners) {
            try {
                listener.accept(uuid);
            } catch (Throwable ignored) {
            }
        }
    }

    private void queueCommandRefresh(UUID uuid) {
        if (uuid == null || !MinecraftServer.isStarted()) {
            return;
        }
        pendingCommandRefreshes.add(uuid);
        if (refreshScheduled.compareAndSet(false, true)) {
            MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
                refreshScheduled.set(false);
                if (closed || pendingCommandRefreshes.isEmpty()) {
                    pendingCommandRefreshes.clear();
                    return;
                }
                List<UUID> batch = new ArrayList<>(pendingCommandRefreshes);
                pendingCommandRefreshes.removeAll(batch);
                for (UUID targetId : batch) {
                    Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(targetId);
                    if (player != null && player.isOnline()) {
                        try {
                            player.refreshCommands();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
        }
    }

    @Override
    public boolean isAvailable() {
        return resolveLuckPerms() != null;
    }

    /**
     * Returns the underlying {@link LuckPerms} API instance if attached, or {@code null} otherwise.
     */
    public @Nullable LuckPerms getLuckPermsApi() {
        return resolveLuckPerms();
    }

    @Override
    public PermissionResult checkPermission(Player player, String permission) {
        if (player == null || permission == null || permission.isBlank()) {
            return PermissionResult.UNDEFINED;
        }
        LuckPerms lp = resolveLuckPerms();
        PlayerAdapter<Player> adapter = this.playerAdapter;
        if (lp == null || adapter == null) {
            return PermissionResult.UNDEFINED;
        }
        try {
            Tristate result = adapter.getPermissionData(player).checkPermission(permission);
            return toPermissionResult(result);
        } catch (IllegalStateException notLoaded) {
            // Player user may not be loaded into the online adapter yet (early configuration/disconnect)
            return checkPermissionByStaticUser(lp, player.getUuid(), permission);
        } catch (Throwable ex) {
            logger.debug("[LuckPerms] Player permission lookup failed for {} ({}): {}",
                    player.getUsername(), permission, ex.getMessage());
            return PermissionResult.UNDEFINED;
        }
    }

    @Override
    public PermissionResult checkPermission(UUID uuid, String permission) {
        if (uuid == null || permission == null || permission.isBlank()) {
            return PermissionResult.UNDEFINED;
        }
        LuckPerms lp = resolveLuckPerms();
        if (lp == null) {
            return PermissionResult.UNDEFINED;
        }
        if (MinecraftServer.isStarted()) {
            Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (online != null && online.isOnline()) {
                return checkPermission(online, permission);
            }
        }
        return checkPermissionByStaticUser(lp, uuid, permission);
    }

    private PermissionResult checkPermissionByStaticUser(LuckPerms lp, UUID uuid, String permission) {
        try {
            User user = lp.getUserManager().getUser(uuid);
            if (user == null) {
                return PermissionResult.UNDEFINED;
            }
            QueryOptions queryOptions = lp.getContextManager().getStaticQueryOptions();
            Tristate result = user.getCachedData().getPermissionData(queryOptions).checkPermission(permission);
            return toPermissionResult(result);
        } catch (Throwable ex) {
            logger.debug("[LuckPerms] UUID permission lookup failed for {} ({}): {}",
                    uuid, permission, ex.getMessage());
            return PermissionResult.UNDEFINED;
        }
    }

    @Override
    public Iterable<String> getEffectiveTruePermissions(Player player) {
        if (player == null) {
            return Collections.emptyList();
        }
        LuckPerms lp = resolveLuckPerms();
        PlayerAdapter<Player> adapter = this.playerAdapter;
        if (lp == null || adapter == null) {
            return Collections.emptyList();
        }
        try {
            return extractTruePermissions(adapter.getPermissionData(player));
        } catch (IllegalStateException notLoaded) {
            return getEffectiveTruePermissionsByStaticUser(lp, player.getUuid());
        } catch (Throwable ex) {
            logger.debug("[LuckPerms] Effective permissions lookup failed for {}: {}",
                    player.getUsername(), ex.getMessage());
            return Collections.emptyList();
        }
    }

    @Override
    public Iterable<String> getEffectiveTruePermissions(UUID uuid) {
        if (uuid == null) {
            return Collections.emptyList();
        }
        LuckPerms lp = resolveLuckPerms();
        if (lp == null) {
            return Collections.emptyList();
        }
        if (MinecraftServer.isStarted()) {
            Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (online != null && online.isOnline()) {
                return getEffectiveTruePermissions(online);
            }
        }
        return getEffectiveTruePermissionsByStaticUser(lp, uuid);
    }

    private Iterable<String> getEffectiveTruePermissionsByStaticUser(LuckPerms lp, UUID uuid) {
        try {
            User user = lp.getUserManager().getUser(uuid);
            if (user == null) {
                return Collections.emptyList();
            }
            QueryOptions queryOptions = lp.getContextManager().getStaticQueryOptions();
            return extractTruePermissions(user.getCachedData().getPermissionData(queryOptions));
        } catch (Throwable ex) {
            logger.debug("[LuckPerms] Effective permissions lookup failed for {}: {}", uuid, ex.getMessage());
            return Collections.emptyList();
        }
    }

    private static List<String> extractTruePermissions(@Nullable CachedPermissionData permData) {
        if (permData == null) {
            return Collections.emptyList();
        }
        Map<String, Boolean> map = permData.getPermissionMap();
        if (map.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Boolean> entry : map.entrySet()) {
            if (Boolean.TRUE.equals(entry.getValue()) && entry.getKey() != null) {
                out.add(entry.getKey());
            }
        }
        return out;
    }

    @Override
    public @Nullable String getPrefix(Player player) {
        if (player == null) return null;
        if (resolveLuckPerms() == null || playerAdapter == null) return null;
        try {
            return playerAdapter.getMetaData(player).getPrefix();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public @Nullable String getSuffix(Player player) {
        if (player == null) return null;
        if (resolveLuckPerms() == null || playerAdapter == null) return null;
        try {
            return playerAdapter.getMetaData(player).getSuffix();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public @Nullable String getPrimaryGroup(Player player) {
        if (player == null) return null;
        if (resolveLuckPerms() == null || playerAdapter == null) return null;
        try {
            return playerAdapter.getUser(player).getPrimaryGroup();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public @Nullable String getMetaValue(Player player, String key) {
        if (player == null || key == null || key.isBlank()) return null;
        if (resolveLuckPerms() == null || playerAdapter == null) return null;
        try {
            return playerAdapter.getMetaData(player).getMetaValue(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public boolean isInGroup(Player player, String groupName) {
        if (player == null || groupName == null || groupName.isBlank()) {
            return false;
        }
        return checkPermission(player, "group." + groupName.trim().toLowerCase(Locale.ROOT)) == PermissionResult.TRUE;
    }

    @Override
    public void cleanupPreLoginUser(UUID uuid) {
        if (uuid == null) return;
        LuckPerms lp = resolveLuckPerms();
        if (lp == null) return;
        try {
            User user = lp.getUserManager().getUser(uuid);
            if (user != null) {
                lp.getUserManager().cleanupUser(user);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void signalContextUpdate(Player player) {
        if (player == null) return;
        LuckPerms lp = resolveLuckPerms();
        if (lp == null) return;
        try {
            lp.getContextManager().signalContextUpdate(player);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void registerPermissionSuggestions(Iterable<String> permissions) {
        if (permissions == null) return;
        List<String> added = new ArrayList<>();
        for (String perm : permissions) {
            if (perm != null && !perm.isBlank()) {
                String trimmed = perm.trim();
                pendingSuggestions.add(trimmed);
                added.add(trimmed);
            }
        }
        LuckPerms lp = this.luckPerms;
        if (lp != null && !added.isEmpty()) {
            offerPermissionsToRegistry(lp, added);
        }
    }

    @Override
    public void addRecalculateListener(Consumer<UUID> listener) {
        if (listener != null) {
            recalculateListeners.add(listener);
        }
    }

    @Override
    public void shutdown() {
        synchronized (attachLock) {
            if (closed) {
                return;
            }
            closed = true;

            if (recalculateSubscription != null) {
                try {
                    recalculateSubscription.close();
                } catch (Throwable ignored) {
                }
                recalculateSubscription = null;
            }

            LuckPerms lp = this.luckPerms;
            if (lp != null && worldContextCalculator != null) {
                try {
                    lp.getContextManager().unregisterCalculator(worldContextCalculator);
                } catch (Throwable ignored) {
                }
                worldContextCalculator = null;
            }

            this.luckPerms = null;
            this.playerAdapter = null;
            pendingCommandRefreshes.clear();
            recalculateListeners.clear();

            if (ownedLifecycle) {
                try {
                    Class<?> lpMinestomClass = Class.forName(LP_MINESTOM_CLASS, true, MinestomLuckPermsHook.class.getClassLoader());
                    lpMinestomClass.getMethod("disable").invoke(null);
                    logger.info("[LuckPerms] Disabled LuckPerms-Minestom.");
                } catch (Throwable ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    logger.warn("[LuckPerms] Error shutting down LuckPerms-Minestom: {}", cause.getMessage());
                }
            }
        }
    }

    private static PermissionResult toPermissionResult(Tristate tristate) {
        if (tristate == Tristate.TRUE) {
            return PermissionResult.TRUE;
        }
        if (tristate == Tristate.FALSE) {
            return PermissionResult.FALSE;
        }
        return PermissionResult.UNDEFINED;
    }

    /**
     * Best-effort registration of permission suggestions into an already-running LuckPerms
     * {@code PermissionRegistry} so {@code /lp} tab-completes GahvilaCore permissions immediately.
     */
    private static void offerPermissionsToRegistry(LuckPerms lp, Iterable<String> permissions) {
        try {
            Field pluginField = lp.getClass().getDeclaredField("plugin");
            pluginField.setAccessible(true);
            Object plugin = pluginField.get(lp);
            if (plugin == null) return;
            Method getRegistry = plugin.getClass().getMethod("getPermissionRegistry");
            Object registry = getRegistry.invoke(plugin);
            if (registry == null) return;
            Method offer = registry.getClass().getMethod("offer", String.class);
            for (String perm : permissions) {
                if (perm != null && !perm.isBlank()) {
                    offer.invoke(registry, perm);
                }
            }
        } catch (Throwable ignored) {
            // Optional enhancement only — LuckPerms also auto-observes permissions on first check
        }
    }

    private static Object createConfigurationAdapter(
            ClassLoader loader,
            Object lpPlugin,
            Path configFile,
            String serverName,
            Logger logger
    ) {
        try {
            Class<?> pluginInterface = Class.forName(LP_PLUGIN_INTERFACE, true, loader);
            Class<?> adapterInterface = Class.forName(LP_CONFIG_ADAPTER_INTERFACE, true, loader);
            Class<?> envAdapterClass = Class.forName(LP_ENV_ADAPTER_CLASS, true, loader);
            Class<?> sysPropAdapterClass = Class.forName(LP_SYSPROP_ADAPTER_CLASS, true, loader);
            Class<?> multiAdapterClass = Class.forName(LP_MULTI_ADAPTER_CLASS, true, loader);

            Object envAdapter = envAdapterClass.getConstructor(pluginInterface).newInstance(lpPlugin);
            Object sysPropAdapter = sysPropAdapterClass.getConstructor(pluginInterface).newInstance(lpPlugin);
            Object yamlAdapter = Proxy.newProxyInstance(
                    loader,
                    new Class<?>[]{adapterInterface},
                    new SimplixYamlConfigAdapterHandler(lpPlugin, configFile, serverName, logger)
            );

            Constructor<?> multiCtor = multiAdapterClass.getConstructor(pluginInterface, List.class);
            return multiCtor.newInstance(lpPlugin, List.of(envAdapter, sysPropAdapter, yamlAdapter));
        } catch (ReflectiveOperationException ex) {
            throw new RuntimeException("Failed to create LuckPerms configuration adapter", ex);
        }
    }

    /**
     * Registers Minestom's explicitly named worlds (via {@link MinestomWorldResolver}) as standard
     * LuckPerms {@code world=<name>} contexts.
     */
    private static final class WorldContextCalculator implements ContextCalculator<Player> {

        private final MinestomWorldResolver worldResolver;

        private WorldContextCalculator(MinestomWorldResolver worldResolver) {
            this.worldResolver = worldResolver;
        }

        @Override
        public void calculate(@NotNull Player target, @NotNull ContextConsumer consumer) {
            String worldName = worldResolver.getRegisteredWorldName(target.getInstance());
            if (worldName != null && !worldName.isBlank()) {
                consumer.accept(DefaultContextKeys.WORLD_KEY, worldName);
            }
        }

        @Override
        public @NotNull ContextSet estimatePotentialContexts() {
            ImmutableContextSet.Builder builder = ImmutableContextSet.builder();
            for (String name : worldResolver.getRegisteredWorldNames()) {
                builder.add(DefaultContextKeys.WORLD_KEY, name);
            }
            return builder.build();
        }
    }

    /**
     * SimplixStorage-backed implementation of LuckPerms's {@code ConfigurationAdapter} interface so
     * standard {@code config.yml} files work natively on Minestom (including {@code /lp reloadconfig})
     * with zero extra YAML library dependencies.
     */
    private static final class SimplixYamlConfigAdapterHandler implements InvocationHandler {

        private final Object plugin;
        private final Path configFile;
        private final String defaultServerName;
        private final Logger logger;
        private volatile Map<String, Object> root = Map.of();

        SimplixYamlConfigAdapterHandler(Object plugin, Path configFile, String defaultServerName, Logger logger) {
            this.plugin = plugin;
            this.configFile = configFile;
            this.defaultServerName = defaultServerName;
            this.logger = logger;
            reload();
        }

        private void reload() {
            try {
                if (Files.notExists(configFile)) {
                    if (configFile.getParent() != null) {
                        Files.createDirectories(configFile.getParent());
                    }
                    Files.writeString(
                            configFile,
                            DEFAULT_CONFIG_YML_TEMPLATE.formatted(defaultServerName),
                            StandardCharsets.UTF_8
                    );
                }
                Yaml yaml = new Yaml(configFile.toFile());
                yaml.forceReload();
                Map<String, Object> raw = yaml.getFileData().toMap();
                if (raw != null && !raw.isEmpty()) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> entry : raw.entrySet()) {
                        if (entry.getKey() != null) {
                            copy.put(entry.getKey(), entry.getValue());
                        }
                    }
                    this.root = copy;
                } else {
                    this.root = Map.of();
                }
            } catch (Throwable ex) {
                logger.error("[LuckPerms] Failed reading {}: {}", configFile, ex.getMessage());
                this.root = Map.of();
            }
        }

        private @Nullable Object resolve(String path) {
            if (path == null || path.isEmpty()) {
                return null;
            }
            Object current = this.root;
            String[] parts = path.split("\\.");
            for (int i = 0; i < parts.length; i++) {
                if (!(current instanceof Map<?, ?> map)) {
                    return null;
                }
                if (i < parts.length - 1) {
                    String remaining = String.join(".", Arrays.copyOfRange(parts, i, parts.length));
                    if (map.containsKey(remaining)) {
                        return map.get(remaining);
                    }
                }
                String key = parts[i];
                if (!map.containsKey(key)) {
                    return null;
                }
                current = map.get(key);
            }
            return current;
        }

        @Override
        @SuppressWarnings("unchecked")
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "getPlugin" -> plugin;
                case "reload" -> {
                    reload();
                    yield null;
                }
                case "getString" -> {
                    Object val = resolve((String) args[0]);
                    String def = (String) args[1];
                    yield val != null ? String.valueOf(val) : def;
                }
                case "getInteger" -> {
                    Object val = resolve((String) args[0]);
                    int def = (Integer) args[1];
                    if (val instanceof Number n) {
                        yield n.intValue();
                    }
                    if (val instanceof String s) {
                        try {
                            yield Integer.parseInt(s.trim());
                        } catch (NumberFormatException ignored) {
                        }
                    }
                    yield def;
                }
                case "getBoolean" -> {
                    Object val = resolve((String) args[0]);
                    boolean def = (Boolean) args[1];
                    if (val instanceof Boolean b) {
                        yield b;
                    }
                    if (val instanceof String s) {
                        String trimmed = s.trim();
                        if ("true".equalsIgnoreCase(trimmed)) yield true;
                        if ("false".equalsIgnoreCase(trimmed)) yield false;
                    }
                    yield def;
                }
                case "getStringList" -> {
                    Object val = resolve((String) args[0]);
                    List<String> def = (List<String>) args[1];
                    if (val instanceof Collection<?> col) {
                        List<String> out = new ArrayList<>(col.size());
                        for (Object item : col) {
                            if (item != null) {
                                out.add(String.valueOf(item));
                            }
                        }
                        yield out;
                    }
                    yield def;
                }
                case "getStringMap" -> {
                    Object val = resolve((String) args[0]);
                    Map<String, String> def = (Map<String, String>) args[1];
                    if (val instanceof Map<?, ?> map) {
                        Map<String, String> out = new LinkedHashMap<>();
                        for (Map.Entry<?, ?> entry : map.entrySet()) {
                            if (entry.getKey() != null && entry.getValue() != null) {
                                out.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                            }
                        }
                        yield out;
                    }
                    yield def;
                }
                case "toString" -> "GahvilaCoreLuckPermsYamlConfigAdapter(" + configFile + ")";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
            };
        }
    }
}
