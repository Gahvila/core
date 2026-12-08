package net.gahvila.gahvilacore.minestom.server.command;

import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.permission.GahvilaCorePermissions;
import net.gahvila.gahvilacore.minestom.plugin.GahvilaPlugin;
import net.gahvila.gahvilacore.minestom.server.logging.ServerActivityLogger;
import net.gahvila.gahvilacore.minestom.server.logging.ServerActivityLogger.WorldTotals;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.builder.Command;
import net.minestom.server.entity.Player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Standard operational commands ({@code /list}, {@code /tps}/{@code /mspt}, {@code /help}, and
 * {@code /plugins}/{@code /pl}) for server console and network administrators.
 */
public final class ServerInfoCommands {

    private static final int LIST_DISPLAY_LIMIT = 50;

    private ServerInfoCommands() {
    }

    public static void registerAll(
            CommandManager commands,
            GahvilaCoreMinestom core,
            ServerActivityLogger activityLogger,
            Supplier<List<GahvilaPlugin>> pluginsSupplier
    ) {
        commands.register(new ListCommand(core, activityLogger));
        commands.register(new TpsCommand(core, activityLogger));
        commands.register(new HelpCommand(core));
        commands.register(new PluginsCommand(core, pluginsSupplier));
        commands.register(new PolarCommand(core));
    }

    private static boolean isServerAdmin(GahvilaCoreMinestom core, CommandSender sender) {
        return core.hasPermission(sender, GahvilaCorePermissions.SERVER_ADMIN)
                || core.hasPermission(sender, GahvilaCorePermissions.COMMAND_ADMIN);
    }

    private static final class ListCommand extends Command {
        ListCommand(GahvilaCoreMinestom core, ServerActivityLogger activityLogger) {
            super("list");
            setCondition((sender, commandString) -> isServerAdmin(core, sender));
            setDefaultExecutor((sender, ctx) -> {
                Collection<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers();
                int count = online.size();
                int peak = Math.max(count, activityLogger.getPeakOnlinePlayers());
                if (count == 0) {
                    sender.sendMessage(toMM("<aqua>Pelaajia paikalla:</aqua> <white>0</white> <gray>(huippu: " + peak + ")</gray>"));
                    return;
                }
                List<String> names = new ArrayList<>(count);
                for (Player p : online) {
                    names.add(p.getUsername());
                }
                names.sort(String.CASE_INSENSITIVE_ORDER);
                int shown = Math.min(LIST_DISPLAY_LIMIT, names.size());
                String joined = String.join(", ", names.subList(0, shown));
                String suffix = names.size() > shown ? " <gray>(+" + (names.size() - shown) + " muuta)</gray>" : "";
                sender.sendMessage(toMM("<aqua>Pelaajia paikalla (<white>" + count + "</white>, huippu <white>" + peak
                        + "</white>):</aqua> <white>" + joined + "</white>" + suffix));
            });
        }
    }

    private static final class TpsCommand extends Command {
        TpsCommand(GahvilaCoreMinestom core, ServerActivityLogger activityLogger) {
            super("tps", "mspt");
            setCondition((sender, commandString) -> isServerAdmin(core, sender));
            setDefaultExecutor((sender, ctx) -> {
                double tps1m = activityLogger.getTps1m();
                double tps5m = activityLogger.getTps5m();
                double msptAvg = activityLogger.getMsptAvg1m();
                double msptMax = activityLogger.getMsptMax1m();

                int online = MinecraftServer.getConnectionManager().getOnlinePlayers().size();
                int peak = Math.max(online, activityLogger.getPeakOnlinePlayers());
                WorldTotals totals = ServerActivityLogger.collectWorldTotals();

                Runtime rt = Runtime.getRuntime();
                long usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
                long allocMb = rt.totalMemory() / (1024L * 1024L);
                long maxMb = rt.maxMemory() / (1024L * 1024L);

                String tpsColor = tps1m >= 19.0 ? "<green>" : (tps1m >= 16.0 ? "<yellow>" : "<red>");
                String tpsClose = tps1m >= 19.0 ? "</green>" : (tps1m >= 16.0 ? "</yellow>" : "</red>");

                sender.sendMessage(toMM(String.format(Locale.ROOT,
                        "<aqua><b>%s Status</b></aqua> <gray>|</gray> TPS (1m/5m): %s%.1f%s / <white>%.1f</white>"
                                + " <gray>|</gray> MSPT (avg/max 1m): <white>%.2fms</white> / <white>%.1fms</white>",
                        core.getConfig().serverName(), tpsColor, tps1m, tpsClose, tps5m, msptAvg, msptMax)));

                StringBuilder metricsSuffix = new StringBuilder();
                for (Map.Entry<String, String> entry : activityLogger.getStatusMetricsSnapshot().entrySet()) {
                    metricsSuffix.append(" <gray>| ").append(entry.getKey()).append(":</gray> <white>")
                            .append(entry.getValue()).append("</white>");
                }

                sender.sendMessage(toMM(String.format(Locale.ROOT,
                        "  <gray>Online:</gray> <white>%d</white> <gray>(peak %d) | Worlds:</gray> <white>%d</white>"
                                + " <gray>| Chunks:</gray> <white>%d</white> <gray>| Entities:</gray> <white>%d</white>%s",
                        online, peak, totals.worlds(), totals.chunks(), totals.entities(), metricsSuffix)));
                sender.sendMessage(toMM(String.format(Locale.ROOT,
                        "  <gray>Heap:</gray> <white>%d</white>/<white>%d</white> MB <gray>(alloc %d MB, %d CPUs) | Uptime:</gray> <white>%s</white>",
                        usedMb, maxMb, allocMb, rt.availableProcessors(),
                        ServerActivityLogger.formatDuration(activityLogger.getUptimeMs()))));
            });
        }
    }

    private static final class HelpCommand extends Command {
        HelpCommand(GahvilaCoreMinestom core) {
            super("help");
            setCondition((sender, commandString) -> isServerAdmin(core, sender));
            setDefaultExecutor((sender, ctx) -> {
                List<String> names = MinecraftServer.getCommandManager().getCommands().stream()
                        .map(Command::getName)
                        .distinct()
                        .sorted(Comparator.naturalOrder())
                        .toList();
                sender.sendMessage(toMM("<aqua><b>Palvelimen komennot (<white>" + names.size() + "</white>):</b></aqua> <white>"
                        + String.join(", ", names) + "</white>"));
                sender.sendMessage(toMM("<gray>Konsolikomennot: <white>list</white>, <white>tps</white>, <white>plugins</white>, <white>whitelist</white>, <white>polar</white>, <white>stop</white></gray>"));
            });
        }
    }

    private static final class PluginsCommand extends Command {
        PluginsCommand(GahvilaCoreMinestom core, Supplier<List<GahvilaPlugin>> pluginsSupplier) {
            super("plugins", "pl");
            setCondition((sender, commandString) -> isServerAdmin(core, sender));
            setDefaultExecutor((sender, ctx) -> {
                List<GahvilaPlugin> plugins = pluginsSupplier != null ? pluginsSupplier.get() : List.of();
                List<String> modules = core.getActiveModuleNames();
                if (plugins.isEmpty()) {
                    sender.sendMessage(toMM("<aqua>Liitännäiset (<white>0</white>):</aqua> <gray>(ei ulkoisia liitännäisiä)</gray>"));
                } else {
                    List<String> formatted = new ArrayList<>(plugins.size());
                    for (GahvilaPlugin plugin : plugins) {
                        formatted.add("<green>" + plugin.getName() + "</green> <gray>(" + plugin.getVersion() + ")</gray>");
                    }
                    sender.sendMessage(toMM("<aqua>Liitännäiset (<white>" + plugins.size() + "</white>):</aqua> "
                            + String.join("<gray>, </gray>", formatted)));
                }
                sender.sendMessage(toMM("<gray>GahvilaCore-moduulit (" + modules.size() + "): <white>"
                        + String.join("<gray>, </gray><white>", modules) + "</white></gray>"));
            });
        }
    }
}
