package net.gahvila.gahvilacore.minestom.permission;

import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Classloader-safe boundary between {@code gahvilacore-minestom} and the optional
 * {@code LuckPerms-Minestom} fork ({@code me.lucko.luckperms.minestom.LuckPermsMinestom}).
 *
 * <p>No {@code net.luckperms.*} or {@code me.lucko.luckperms.*} types appear in this interface,
 * allowing {@code GahvilaCoreMinestom} to run cleanly whether or not LuckPerms is installed.
 * When the LuckPerms API is present at runtime, {@link #createAttachOnly} and
 * {@link #createOrBootstrap} instantiate {@code MinestomLuckPermsHook}, which executes all
 * hot-path permission and metadata lookups directly against {@code net.luckperms.api.*}
 * with zero reflection.</p>
 */
public interface MinestomLuckPermsBridge {

    Logger LOGGER = LoggerFactory.getLogger(MinestomLuckPermsBridge.class);

    String LP_API_PROVIDER_CLASS = "net.luckperms.api.LuckPermsProvider";
    String LP_HOOK_CLASS = "net.gahvila.gahvilacore.minestom.permission.MinestomLuckPermsHook";

    boolean isAvailable();

    /**
     * Checks a permission node for an online {@link Player} using full LuckPerms active contexts
     * ({@code server}, {@code dimension_type}, {@code gamemode}, {@code world}, and custom providers).
     */
    PermissionResult checkPermission(Player player, String permission);

    /**
     * Checks a permission node by {@link UUID}. If the player is currently online, evaluates with
     * active player contexts; otherwise evaluates loaded/pre-login cached user data with static query options.
     */
    PermissionResult checkPermission(UUID uuid, String permission);

    /**
     * Returns all effective permissions evaluating to {@code true} for an online player in their active contexts.
     */
    Iterable<String> getEffectiveTruePermissions(Player player);

    /**
     * Returns all effective permissions evaluating to {@code true} for a loaded user by UUID.
     */
    Iterable<String> getEffectiveTruePermissions(UUID uuid);

    @Nullable String getPrefix(Player player);

    @Nullable String getSuffix(Player player);

    @Nullable String getPrimaryGroup(Player player);

    @Nullable String getMetaValue(Player player, String key);

    boolean isInGroup(Player player, String groupName);

    /**
     * Releases a pre-login cached LuckPerms {@code User} when a connection is rejected before
     * {@code PlayerDisconnectEvent} can fire.
     */
    void cleanupPreLoginUser(UUID uuid);

    /**
     * Signals LuckPerms to recalculate active contexts for {@code player}.
     */
    void signalContextUpdate(Player player);

    /**
     * Signals LuckPerms to recalculate active contexts for all given players.
     */
    default void signalContextUpdateForPlayers(Iterable<Player> players) {
        if (players == null) {
            return;
        }
        for (Player player : players) {
            if (player != null) {
                signalContextUpdate(player);
            }
        }
    }

    /**
     * Offers additional permission nodes to LuckPerms's permission suggestion registry for {@code /lp}.
     */
    void registerPermissionSuggestions(Iterable<String> permissions);

    /**
     * Registers a listener notified with a user's {@link UUID} whenever LuckPerms recalculates their cached data.
     */
    void addRecalculateListener(Consumer<UUID> listener);

    void shutdown();

    static MinestomLuckPermsBridge noop() {
        return Noop.INSTANCE;
    }

    /**
     * Checks whether the LuckPerms API classes are visible on this classloader without initializing them.
     */
    static boolean isLuckPermsApiPresent() {
        return isLuckPermsApiPresent(null);
    }

    /**
     * Checks whether the LuckPerms API classes are visible on {@code loader} (or this interface's
     * classloader when {@code null}) without initializing them.
     */
    static boolean isLuckPermsApiPresent(@Nullable ClassLoader loader) {
        ClassLoader effective = loader != null ? loader : MinestomLuckPermsBridge.class.getClassLoader();
        try {
            Class.forName(LP_API_PROVIDER_CLASS, false, effective);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Creates a bridge that attaches to an existing (or lazily initialized) LuckPerms instance
     * without ever bootstrapping or shutting down LuckPerms itself.
     */
    static MinestomLuckPermsBridge createAttachOnly(
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean refreshClientCommands,
            @Nullable Logger logger
    ) {
        return createAttachOnly(worldResolver, eventNode, refreshClientCommands, logger, null);
    }

    static MinestomLuckPermsBridge createAttachOnly(
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean refreshClientCommands,
            @Nullable Logger logger,
            @Nullable ClassLoader loader
    ) {
        ClassLoader effective = loader != null ? loader : MinestomLuckPermsBridge.class.getClassLoader();
        if (!isLuckPermsApiPresent(effective)) {
            return Noop.INSTANCE;
        }
        Logger log = logger != null ? logger : LOGGER;
        try {
            Class<?> hookClass = Class.forName(LP_HOOK_CLASS, true, effective);
            Method attach = hookClass.getMethod(
                    "attach",
                    MinestomWorldResolver.class,
                    EventNode.class,
                    boolean.class,
                    Logger.class
            );
            return (MinestomLuckPermsBridge) attach.invoke(null, worldResolver, eventNode, refreshClientCommands, log);
        } catch (Throwable ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.warn("[LuckPerms] Failed to attach MinestomLuckPermsHook; falling back to Noop: {}", cause.getMessage());
            return Noop.INSTANCE;
        }
    }

    /**
     * Attaches to an already-running LuckPerms instance if present; otherwise bootstraps
     * {@code LuckPerms-Minestom} using {@code luckPermsDataDirectory} when the Minestom fork is on the classpath.
     */
    static MinestomLuckPermsBridge createOrBootstrap(
            Path luckPermsDataDirectory,
            String serverName,
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean registerCommands,
            boolean refreshClientCommands,
            @Nullable Collection<String> extraPermissionSuggestions,
            @Nullable Logger logger
    ) {
        return createOrBootstrap(
                luckPermsDataDirectory,
                serverName,
                worldResolver,
                eventNode,
                registerCommands,
                refreshClientCommands,
                extraPermissionSuggestions,
                logger,
                null
        );
    }

    static MinestomLuckPermsBridge createOrBootstrap(
            Path luckPermsDataDirectory,
            String serverName,
            @Nullable MinestomWorldResolver worldResolver,
            @Nullable EventNode<Event> eventNode,
            boolean registerCommands,
            boolean refreshClientCommands,
            @Nullable Collection<String> extraPermissionSuggestions,
            @Nullable Logger logger,
            @Nullable ClassLoader loader
    ) {
        ClassLoader effective = loader != null ? loader : MinestomLuckPermsBridge.class.getClassLoader();
        if (!isLuckPermsApiPresent(effective)) {
            return Noop.INSTANCE;
        }
        Logger log = logger != null ? logger : LOGGER;
        try {
            Class<?> hookClass = Class.forName(LP_HOOK_CLASS, true, effective);
            Method method = hookClass.getMethod(
                    "attachOrBootstrap",
                    Path.class,
                    String.class,
                    MinestomWorldResolver.class,
                    EventNode.class,
                    boolean.class,
                    boolean.class,
                    Collection.class,
                    Logger.class
            );
            return (MinestomLuckPermsBridge) method.invoke(
                    null,
                    luckPermsDataDirectory,
                    serverName,
                    worldResolver,
                    eventNode,
                    registerCommands,
                    refreshClientCommands,
                    extraPermissionSuggestions,
                    log
            );
        } catch (Throwable ex) {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            log.warn("[LuckPerms] Failed to initialize MinestomLuckPermsHook; falling back to Noop: {}", cause.getMessage());
            return Noop.INSTANCE;
        }
    }

    final class Noop implements MinestomLuckPermsBridge {

        public static final Noop INSTANCE = new Noop();

        private Noop() {}

        @Override public boolean isAvailable() { return false; }
        @Override public PermissionResult checkPermission(Player player, String permission) { return PermissionResult.UNDEFINED; }
        @Override public PermissionResult checkPermission(UUID uuid, String permission) { return PermissionResult.UNDEFINED; }
        @Override public Iterable<String> getEffectiveTruePermissions(Player player) { return Collections.emptyList(); }
        @Override public Iterable<String> getEffectiveTruePermissions(UUID uuid) { return Collections.emptyList(); }
        @Override public @Nullable String getPrefix(Player player) { return null; }
        @Override public @Nullable String getSuffix(Player player) { return null; }
        @Override public @Nullable String getPrimaryGroup(Player player) { return null; }
        @Override public @Nullable String getMetaValue(Player player, String key) { return null; }
        @Override public boolean isInGroup(Player player, String groupName) { return false; }
        @Override public void cleanupPreLoginUser(UUID uuid) {}
        @Override public void signalContextUpdate(Player player) {}
        @Override public void registerPermissionSuggestions(Iterable<String> permissions) {}
        @Override public void addRecalculateListener(Consumer<UUID> listener) {}
        @Override public void shutdown() {}
    }
}
