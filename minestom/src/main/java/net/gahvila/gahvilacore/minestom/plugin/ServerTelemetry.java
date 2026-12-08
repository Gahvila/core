package net.gahvila.gahvilacore.minestom.plugin;

import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * Host server metrics, transfer logging, and custom status-line hooks exposed to {@link GahvilaPlugin}s.
 */
public interface ServerTelemetry {

    double getTps1m();

    double getTps5m();

    double getMsptAvg1m();

    double getMsptMax1m();

    int getPeakOnlinePlayers();

    long getUptimeMs();

    void logServerTransfer(Player player, String targetServer, String source);

    void registerStatusMetric(String label, Supplier<@Nullable String> supplier);

    void unregisterStatusMetric(String label);
}
