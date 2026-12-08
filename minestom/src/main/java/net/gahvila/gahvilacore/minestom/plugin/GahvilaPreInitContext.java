package net.gahvila.gahvilacore.minestom.plugin;

import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.concurrent.ExecutorService;

/**
 * Context passed to {@link GahvilaPlugin#onPreInit(GahvilaPreInitContext)} before Minestom initializes.
 */
public interface GahvilaPreInitContext {

    Path getServerRoot();

    Path getPluginsDirectory();

    Path getDataDirectory();

    ExecutorService getBootExecutor();

    Logger getLogger();
}
