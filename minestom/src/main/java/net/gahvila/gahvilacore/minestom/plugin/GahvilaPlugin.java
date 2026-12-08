package net.gahvila.gahvilacore.minestom.plugin;

/**
 * ServiceLoader SPI ({@code META-INF/services/net.gahvila.gahvilacore.minestom.plugin.GahvilaPlugin})
 * for feature plugins running inside {@code GahvilaCore-MinestomServer}.
 */
public interface GahvilaPlugin {

    default String getName() {
        return getClass().getSimpleName();
    }

    default String getVersion() {
        Package pkg = getClass().getPackage();
        String impl = pkg != null ? pkg.getImplementationVersion() : null;
        return impl != null && !impl.isBlank() ? impl : "unknown";
    }

    /**
     * Optional asynchronous pre-initialization hook executed while {@code MinecraftServer.init()} is
     * initializing registries. Implementations must NOT access {@code MinecraftServer} singletons here.
     */
    default void onPreInit(GahvilaPreInitContext context) throws Exception {
    }

    /**
     * Enables the plugin once Minestom, LuckPerms (if installed), and {@code GahvilaCoreMinestom} are ready.
     */
    void onEnable(GahvilaServerContext context) throws Exception;

    /**
     * Shuts down the plugin cleanly during server stop (before {@code GahvilaCoreMinestom} shuts down).
     */
    default void onDisable() throws Exception {
    }
}
