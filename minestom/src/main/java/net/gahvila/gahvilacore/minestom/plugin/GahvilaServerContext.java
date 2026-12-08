package net.gahvila.gahvilacore.minestom.plugin;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * Runtime context passed to {@link GahvilaPlugin#onEnable(GahvilaServerContext)}.
 */
public interface GahvilaServerContext {

    Path getServerRoot();

    Path getPluginsDirectory();

    Path getDataDirectory();

    GahvilaCoreMinestom getCore();

    MinestomPermissionProvider getPermissions();

    ServerTelemetry getTelemetry();

    Logger getLogger();

    List<String> getLoadedPluginNames();

    default void registerPermissionSuggestions(Collection<String> permissions) {
        if (permissions != null) {
            getCore().registerPermissionSuggestions(permissions);
        }
    }
}
