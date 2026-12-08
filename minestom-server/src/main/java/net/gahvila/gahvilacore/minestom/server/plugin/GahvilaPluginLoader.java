package net.gahvila.gahvilacore.minestom.server.plugin;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.MinestomLuckPermsBridge;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.minestom.plugin.GahvilaPlugin;
import net.gahvila.gahvilacore.minestom.plugin.GahvilaPreInitContext;
import net.gahvila.gahvilacore.minestom.plugin.GahvilaServerContext;
import net.gahvila.gahvilacore.minestom.plugin.ServerTelemetry;
import net.gahvila.gahvilacore.minestom.server.GahvilaMinestomServer;
import net.gahvila.gahvilacore.minestom.server.logging.ServerActivityLogger;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Discovers and manages {@link GahvilaPlugin} ServiceLoader JARs and external runtime JARs (such as
 * {@code LuckPerms-Minestom*.jar}) from the server's {@code plugins/} directory.
 */
public final class GahvilaPluginLoader {

    private static final Logger LOGGER = LoggerFactory.getLogger(GahvilaPluginLoader.class);
    private static final String LP_HOOK_CLASS = "net.gahvila.gahvilacore.minestom.permission.MinestomLuckPermsHook";
    private static final String CORE_MARKER_ENTRY = "net/gahvila/gahvilacore/minestom/GahvilaCoreMinestom.class";
    private static final String SERVER_MARKER_ENTRY = "net/gahvila/gahvilacore/minestom/server/GahvilaMinestomServer.class";

    private final Path pluginsDir;
    private final Path configDir;
    private final List<Path> loadedJarPaths = new ArrayList<>();
    private final List<GahvilaPlugin> discoveredPlugins = new ArrayList<>();
    private final List<GahvilaPlugin> enabledPlugins = new ArrayList<>();
    private @Nullable GahvilaPluginClassLoader pluginClassLoader;

    public GahvilaPluginLoader(Path pluginsDir, Path configDir) {
        this.pluginsDir = pluginsDir;
        this.configDir = configDir;
        scanAndCreateClassLoader();
    }

    public Path getPluginsDir() {
        return pluginsDir;
    }

    public Path getConfigDir() {
        return configDir;
    }

    private Path resolvePluginDataDir(String pluginName) {
        String folder = (pluginName != null && !pluginName.isBlank())
                ? pluginName.trim().toLowerCase(Locale.ROOT)
                : "plugin";
        return configDir.resolve(folder);
    }

    public @Nullable ClassLoader getPluginClassLoader() {
        return pluginClassLoader;
    }

    public List<Path> getLoadedJarPaths() {
        return Collections.unmodifiableList(loadedJarPaths);
    }

    public List<GahvilaPlugin> getLoadedPlugins() {
        return Collections.unmodifiableList(new ArrayList<>(enabledPlugins));
    }

    private void scanAndCreateClassLoader() {
        try {
            Files.createDirectories(pluginsDir);
        } catch (IOException ex) {
            LOGGER.warn("[Plugins] Could not create plugins directory {}: {}", pluginsDir, ex.getMessage());
            return;
        }

        Set<URL> urls = new LinkedHashSet<>();
        try (Stream<Path> stream = Files.list(pluginsDir)) {
            List<Path> jars = stream
                    .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .sorted()
                    .toList();
            for (Path jar : jars) {
                if (containsHostCoreClasses(jar)) {
                    LOGGER.warn("[Plugins] Skipping {} in {} because it bundles GahvilaCore/GahvilaMinestomServer classes already provided by the host.",
                            jar.getFileName(), pluginsDir);
                    continue;
                }
                urls.add(jar.toUri().toURL());
                loadedJarPaths.add(jar);
            }
        } catch (IOException ex) {
            LOGGER.warn("[Plugins] Failed scanning {}: {}", pluginsDir, ex.getMessage());
        }

        if (loadedJarPaths.isEmpty()) {
            LOGGER.info("[Plugins] No external plugin JARs found in {}", pluginsDir);
            return;
        }

        // Expose host code sources so child-first MinestomLuckPermsHook resolves cleanly
        // both when running from the shadow JAR and when running from exploded Gradle/IDE directories.
        addCodeSource(urls, GahvilaMinestomServer.class);
        addCodeSource(urls, MinestomLuckPermsBridge.class);

        this.pluginClassLoader = new GahvilaPluginClassLoader(
                urls.toArray(new URL[0]),
                GahvilaMinestomServer.class.getClassLoader()
        );
        LOGGER.info("[Plugins] Loaded {} external JAR(s) from {}: {}",
                loadedJarPaths.size(),
                pluginsDir,
                loadedJarPaths.stream().map(p -> p.getFileName().toString()).toList());
    }

    private static boolean containsHostCoreClasses(Path jarPath) {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            return jar.getEntry(CORE_MARKER_ENTRY) != null || jar.getEntry(SERVER_MARKER_ENTRY) != null;
        } catch (IOException ex) {
            LOGGER.warn("[Plugins] Could not inspect {}: {}", jarPath.getFileName(), ex.getMessage());
            return false;
        }
    }

    private static void addCodeSource(Set<URL> urls, Class<?> anchor) {
        var pd = anchor.getProtectionDomain();
        if (pd != null && pd.getCodeSource() != null && pd.getCodeSource().getLocation() != null) {
            urls.add(pd.getCodeSource().getLocation());
        }
    }

    public List<GahvilaPlugin> discoverPlugins() {
        discoveredPlugins.clear();
        if (pluginClassLoader == null) {
            return Collections.emptyList();
        }
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(pluginClassLoader);
            ServiceLoader<GahvilaPlugin> serviceLoader = ServiceLoader.load(GahvilaPlugin.class, pluginClassLoader);
            for (GahvilaPlugin plugin : serviceLoader) {
                discoveredPlugins.add(plugin);
            }
            discoveredPlugins.sort(Comparator.comparing(GahvilaPlugin::getName, String.CASE_INSENSITIVE_ORDER));
        } catch (Throwable ex) {
            LOGGER.error("[Plugins] Error discovering GahvilaPlugin services: {}", ex.getMessage(), ex);
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
        return Collections.unmodifiableList(discoveredPlugins);
    }

    public CompletableFuture<Void> runPreInitAsync(Path serverRoot, ExecutorService bootPool) {
        if (discoveredPlugins.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        List<CompletableFuture<Void>> futures = new ArrayList<>(discoveredPlugins.size());
        for (GahvilaPlugin plugin : discoveredPlugins) {
            String name = plugin.getName();
            Path dataDir = resolvePluginDataDir(name);
            Logger pluginLogger = LoggerFactory.getLogger(name);
            GahvilaPreInitContext preCtx = new GahvilaPreInitContext() {
                @Override public Path getServerRoot() { return serverRoot; }
                @Override public Path getPluginsDirectory() { return pluginsDir; }
                @Override public Path getDataDirectory() { return dataDir; }
                @Override public ExecutorService getBootExecutor() { return bootPool; }
                @Override public Logger getLogger() { return pluginLogger; }
            };
            futures.add(CompletableFuture.runAsync(() -> {
                ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
                try {
                    if (pluginClassLoader != null) {
                        Thread.currentThread().setContextClassLoader(pluginClassLoader);
                    }
                    Files.createDirectories(dataDir);
                    plugin.onPreInit(preCtx);
                } catch (Throwable ex) {
                    LOGGER.error("[Plugins] Failed during onPreInit for '{}': {}", name, ex.getMessage(), ex);
                } finally {
                    Thread.currentThread().setContextClassLoader(prevTccl);
                }
            }, bootPool));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    public void enablePlugins(Path serverRoot, GahvilaCoreMinestom core, ServerActivityLogger telemetry) {
        if (discoveredPlugins.isEmpty()) {
            return;
        }
        List<String> pluginNames = discoveredPlugins.stream().map(GahvilaPlugin::getName).toList();
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        try {
            if (pluginClassLoader != null) {
                Thread.currentThread().setContextClassLoader(pluginClassLoader);
            }
            for (GahvilaPlugin plugin : discoveredPlugins) {
                String name = plugin.getName();
                Path dataDir = resolvePluginDataDir(name);
                Logger pluginLogger = LoggerFactory.getLogger(name);
                GahvilaServerContext ctx = new GahvilaServerContext() {
                    @Override public Path getServerRoot() { return serverRoot; }
                    @Override public Path getPluginsDirectory() { return pluginsDir; }
                    @Override public Path getDataDirectory() { return dataDir; }
                    @Override public GahvilaCoreMinestom getCore() { return core; }
                    @Override public MinestomPermissionProvider getPermissions() { return core.getPermissionProvider(); }
                    @Override public ServerTelemetry getTelemetry() { return telemetry; }
                    @Override public Logger getLogger() { return pluginLogger; }
                    @Override public List<String> getLoadedPluginNames() { return pluginNames; }
                };
                try {
                    Files.createDirectories(dataDir);
                    plugin.onEnable(ctx);
                    enabledPlugins.add(plugin);
                    LOGGER.info("[Plugins] Enabled {} v{}", name, plugin.getVersion());
                } catch (Throwable ex) {
                    LOGGER.error("[Plugins] Failed enabling plugin '{}': {}", name, ex.getMessage(), ex);
                }
            }
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
    }

    public void disablePlugins() {
        ClassLoader prevTccl = Thread.currentThread().getContextClassLoader();
        try {
            if (pluginClassLoader != null) {
                Thread.currentThread().setContextClassLoader(pluginClassLoader);
            }
            for (int i = enabledPlugins.size() - 1; i >= 0; i--) {
                GahvilaPlugin plugin = enabledPlugins.get(i);
                try {
                    plugin.onDisable();
                } catch (Throwable ex) {
                    LOGGER.warn("[Plugins] Error disabling plugin '{}': {}", plugin.getName(), ex.getMessage(), ex);
                }
            }
            enabledPlugins.clear();
        } finally {
            Thread.currentThread().setContextClassLoader(prevTccl);
        }
    }

    public void close() {
        if (pluginClassLoader != null) {
            try {
                pluginClassLoader.close();
            } catch (IOException ex) {
                LOGGER.debug("[Plugins] Error closing GahvilaPluginClassLoader: {}", ex.getMessage());
            }
            pluginClassLoader = null;
        }
    }

    /**
     * Parent-first {@link URLClassLoader} except for {@code MinestomLuckPermsHook} (and its inner
     * classes), which are defined in this child loader so hot-path permission checks link directly
     * against {@code net.luckperms.api.*} from {@code plugins/LuckPerms-Minestom*.jar}.
     */
    private static final class GahvilaPluginClassLoader extends URLClassLoader {

        GahvilaPluginClassLoader(URL[] urls, ClassLoader parent) {
            super("Gahvila-Plugins", urls, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    if (resolve) resolveClass(loaded);
                    return loaded;
                }

                if (name.equals(LP_HOOK_CLASS) || name.startsWith(LP_HOOK_CLASS + "$")) {
                    Class<?> hook = findClass(name);
                    if (resolve) resolveClass(hook);
                    return hook;
                }

                return super.loadClass(name, resolve);
            }
        }
    }
}
