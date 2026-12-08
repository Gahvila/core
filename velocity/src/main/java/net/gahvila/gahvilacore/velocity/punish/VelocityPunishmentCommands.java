package net.gahvila.gahvilacore.velocity.punish;

import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.punish.DurationParser;
import net.gahvila.gahvilacore.punish.PunishmentEntry;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Registers proxy-wide punishment commands:
 * {@code /ban}, {@code /tempban}, {@code /unban}, {@code /mute}, {@code /tempmute},
 * {@code /unmute}, {@code /kick}, {@code /history}, {@code /alts}, {@code /banlist}, {@code /mutelist}.
 */
public class VelocityPunishmentCommands {

    private static final List<String> DURATION_SUGGESTIONS = List.of(
            "10m", "30m", "1h", "6h", "12h", "1d", "3d", "7d", "14d", "30d", "perm"
    );
    private static final List<String> TEMP_DURATION_SUGGESTIONS = List.of(
            "10m", "30m", "1h", "6h", "12h", "1d", "3d", "7d", "14d", "30d"
    );

    private static final int HISTORY_PER_PAGE = 10;
    private static final int BANLIST_PER_PAGE = 3;
    private static final int MUTELIST_PER_PAGE = 10;
    private static final int ALTS_PER_PAGE = 10;

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityPunishmentManager manager;

    public VelocityPunishmentCommands(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityPunishmentManager manager
    ) {
        this.plugin = plugin;
        this.server = server;
        this.manager = manager;
    }

    public void register() {
        if (!manager.isActiveEnforcement()) {
            return;
        }
        CommandManager cm = server.getCommandManager();
        register(cm, "ban", new BanCommand(false));
        register(cm, "tempban", new BanCommand(true));
        register(cm, "unban", new UnbanCommand());
        register(cm, "mute", new MuteCommand(false));
        register(cm, "tempmute", new MuteCommand(true));
        register(cm, "unmute", new UnmuteCommand());
        register(cm, "kick", new KickCommand());
        register(cm, "history", new HistoryCommand());
        register(cm, "alts", new AltsCommand());
        register(cm, "banlist", new BanListCommand());
        register(cm, "mutelist", new MuteListCommand());
    }

    private void register(CommandManager cm, String name, SimpleCommand command) {
        cm.register(cm.metaBuilder(name).plugin(plugin).build(), command);
    }

    // -------------------------------------------------------------------------
    // /ban & /tempban
    // -------------------------------------------------------------------------

    private final class BanCommand implements SimpleCommand {
        private final boolean tempOnly;

        BanCommand(boolean tempOnly) {
            this.tempOnly = tempOnly;
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "ban", "libertybans.ban.uuid", "libertybans.ban")) {
                src.sendMessage(PunishmentMessages.noPermission());
                return;
            }

            ParsedFlags parsed = stripSilentFlag(invocation.arguments(), src);
            List<String> args = parsed.args();
            if (args.size() < (tempOnly ? 3 : 2)) {
                src.sendMessage(PunishmentMessages.banUsage(tempOnly));
                return;
            }

            String targetArg = args.get(0);
            Long parsedDuration = DurationParser.parseMillis(args.get(1));
            long durationMs;
            int reasonStartIndex;

            if (tempOnly) {
                if (parsedDuration == null || parsedDuration <= 0L) {
                    src.sendMessage(PunishmentMessages.banUsage(true));
                    return;
                }
                durationMs = parsedDuration;
                reasonStartIndex = 2;
            } else if (parsedDuration != null) {
                durationMs = parsedDuration;
                reasonStartIndex = 2;
            } else {
                durationMs = DurationParser.PERMANENT;
                reasonStartIndex = 1;
            }

            if (reasonStartIndex >= args.size()) {
                src.sendMessage(PunishmentMessages.banUsage(tempOnly));
                return;
            }
            String reason = String.join(" ", args.subList(reasonStartIndex, args.size())).trim();
            if (reason.isEmpty()) {
                src.sendMessage(PunishmentMessages.banUsage(tempOnly));
                return;
            }

            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.playerNotFound(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.ban(src, resolved.uuid(), resolved.username(), durationMs, reason, parsed.silent());
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return suggestTargetAndDuration(invocation.arguments(), tempOnly ? TEMP_DURATION_SUGGESTIONS : DURATION_SUGGESTIONS);
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "ban", "libertybans.ban.uuid", "libertybans.ban");
        }
    }

    // -------------------------------------------------------------------------
    // /unban
    // -------------------------------------------------------------------------

    private final class UnbanCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "unban", "libertybans.unban.uuid", "libertybans.unban")) {
                src.sendMessage(PunishmentMessages.noPermission());
                return;
            }
            ParsedFlags parsed = stripSilentFlag(invocation.arguments(), src);
            if (parsed.args().size() != 1) {
                src.sendMessage(PunishmentMessages.unbanUsage());
                return;
            }
            String targetArg = parsed.args().get(0);
            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.notBanned(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.unban(src, resolved.uuid(), resolved.username(), parsed.silent());
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            String[] args = invocation.arguments();
            if (args.length <= 1) {
                String prefix = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
                return manager.getActiveBannedNames().stream()
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
            }
            return List.of();
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "unban", "libertybans.unban.uuid", "libertybans.unban");
        }
    }

    // -------------------------------------------------------------------------
    // /mute & /tempmute
    // -------------------------------------------------------------------------

    private final class MuteCommand implements SimpleCommand {
        private final boolean tempOnly;

        MuteCommand(boolean tempOnly) {
            this.tempOnly = tempOnly;
        }

        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "mute", "libertybans.mute.uuid", "libertybans.mute")) {
                src.sendMessage(PunishmentMessages.noPermission());
                return;
            }

            ParsedFlags parsed = stripSilentFlag(invocation.arguments(), src);
            List<String> args = parsed.args();
            if (args.size() < (tempOnly ? 3 : 2)) {
                src.sendMessage(PunishmentMessages.muteUsage(tempOnly));
                return;
            }

            String targetArg = args.get(0);
            Long parsedDuration = DurationParser.parseMillis(args.get(1));
            long durationMs;
            int reasonStartIndex;

            if (tempOnly) {
                if (parsedDuration == null || parsedDuration <= 0L) {
                    src.sendMessage(PunishmentMessages.muteUsage(true));
                    return;
                }
                durationMs = parsedDuration;
                reasonStartIndex = 2;
            } else if (parsedDuration != null) {
                durationMs = parsedDuration;
                reasonStartIndex = 2;
            } else {
                durationMs = DurationParser.PERMANENT;
                reasonStartIndex = 1;
            }

            if (reasonStartIndex >= args.size()) {
                src.sendMessage(PunishmentMessages.muteUsage(tempOnly));
                return;
            }
            String reason = String.join(" ", args.subList(reasonStartIndex, args.size())).trim();
            if (reason.isEmpty()) {
                src.sendMessage(PunishmentMessages.muteUsage(tempOnly));
                return;
            }

            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.playerNotFound(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.mute(src, resolved.uuid(), resolved.username(), durationMs, reason, parsed.silent());
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return suggestTargetAndDuration(invocation.arguments(), tempOnly ? TEMP_DURATION_SUGGESTIONS : DURATION_SUGGESTIONS);
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "mute", "libertybans.mute.uuid", "libertybans.mute");
        }
    }

    // -------------------------------------------------------------------------
    // /unmute
    // -------------------------------------------------------------------------

    private final class UnmuteCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "unmute", "libertybans.unmute.uuid", "libertybans.unmute")) {
                src.sendMessage(PunishmentMessages.noPermission());
                return;
            }
            ParsedFlags parsed = stripSilentFlag(invocation.arguments(), src);
            if (parsed.args().size() != 1) {
                src.sendMessage(PunishmentMessages.unmuteUsage());
                return;
            }
            String targetArg = parsed.args().get(0);
            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.notMuted(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.unmute(src, resolved.uuid(), resolved.username(), parsed.silent());
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            String[] args = invocation.arguments();
            if (args.length <= 1) {
                String prefix = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
                return manager.getActiveMutedNames().stream()
                        .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                        .toList();
            }
            return List.of();
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "unmute", "libertybans.unmute.uuid", "libertybans.unmute");
        }
    }

    // -------------------------------------------------------------------------
    // /kick
    // -------------------------------------------------------------------------

    private final class KickCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "kick", "libertybans.kick.uuid", "libertybans.kick")) {
                src.sendMessage(PunishmentMessages.noPermission());
                return;
            }
            ParsedFlags parsed = stripSilentFlag(invocation.arguments(), src);
            List<String> args = parsed.args();
            if (args.size() < 2) {
                src.sendMessage(PunishmentMessages.kickUsage());
                return;
            }
            String targetArg = args.get(0);
            String reason = String.join(" ", args.subList(1, args.size())).trim();
            if (reason.isEmpty()) {
                src.sendMessage(PunishmentMessages.kickUsage());
                return;
            }
            Player target = server.getPlayer(targetArg).orElse(null);
            if (target == null) {
                src.sendMessage(PunishmentMessages.kickMustBeOnline(targetArg));
                return;
            }
            manager.kick(src, target, reason, parsed.silent());
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return suggestOnlinePlayers(invocation.arguments());
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "kick", "libertybans.kick.uuid", "libertybans.kick");
        }
    }

    // -------------------------------------------------------------------------
    // /history <player> [page]
    // -------------------------------------------------------------------------

    private final class HistoryCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "history", "libertybans.history", "libertybans.lists.history")) {
                src.sendMessage(PunishmentMessages.historyNoPermission());
                return;
            }
            String[] args = invocation.arguments();
            if (args.length < 1 || args.length > 2) {
                src.sendMessage(PunishmentMessages.historyUsage());
                return;
            }
            String targetArg = args[0];
            int page = 1;
            if (args.length == 2) {
                page = parsePositivePage(args[1]);
                if (page <= 0) {
                    src.sendMessage(PunishmentMessages.historyUsage());
                    return;
                }
            }
            final int requestedPage = page;
            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.playerNotFound(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.getHistory(resolved.uuid()).whenComplete((entries, histErr) -> {
                    if (histErr != null) {
                        src.sendMessage(PunishmentMessages.unknownError());
                        return;
                    }
                    if (entries == null || entries.isEmpty()) {
                        src.sendMessage(PunishmentMessages.historyEmpty(resolved.username()));
                        return;
                    }
                    int start = (requestedPage - 1) * HISTORY_PER_PAGE;
                    if (start >= entries.size()) {
                        src.sendMessage(PunishmentMessages.pageDoesNotExist(requestedPage));
                        return;
                    }
                    int end = Math.min(entries.size(), start + HISTORY_PER_PAGE);
                    for (Component line : PunishmentMessages.historyHeader()) {
                        src.sendMessage(line);
                    }
                    for (int i = start; i < end; i++) {
                        for (Component line : PunishmentMessages.historyEntry(entries.get(i))) {
                            src.sendMessage(line);
                        }
                    }
                    src.sendMessage(PunishmentMessages.historyFooter(resolved.username(), requestedPage, end < entries.size()));
                });
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return suggestOnlinePlayers(invocation.arguments());
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "history", "libertybans.history", "libertybans.lists.history");
        }
    }

    // -------------------------------------------------------------------------
    // /alts <player> [page]
    // -------------------------------------------------------------------------

    private final class AltsCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "alts", "libertybans.alts", "libertybans.admin.alts")) {
                src.sendMessage(PunishmentMessages.altsNoPermission());
                return;
            }
            String[] args = invocation.arguments();
            if (args.length < 1 || args.length > 2) {
                src.sendMessage(PunishmentMessages.altsUsage());
                return;
            }
            String targetArg = args[0];
            int page = 1;
            if (args.length == 2) {
                page = parsePositivePage(args[1]);
                if (page <= 0) {
                    src.sendMessage(PunishmentMessages.altsUsage());
                    return;
                }
            }
            final int requestedPage = page;
            manager.resolvePlayer(targetArg).whenComplete((opt, err) -> {
                if (err != null) {
                    src.sendMessage(PunishmentMessages.unknownError());
                    return;
                }
                if (opt.isEmpty()) {
                    src.sendMessage(PunishmentMessages.playerNotFound(targetArg));
                    return;
                }
                var resolved = opt.get();
                manager.findAlts(resolved.uuid()).whenComplete((alts, altErr) -> {
                    if (altErr != null) {
                        src.sendMessage(PunishmentMessages.unknownError());
                        return;
                    }
                    if (alts == null || alts.isEmpty()) {
                        src.sendMessage(PunishmentMessages.altsEmpty());
                        return;
                    }
                    int start = (requestedPage - 1) * ALTS_PER_PAGE;
                    if (start >= alts.size()) {
                        src.sendMessage(PunishmentMessages.pageDoesNotExist(requestedPage));
                        return;
                    }
                    int end = Math.min(alts.size(), start + ALTS_PER_PAGE);
                    for (Component line : PunishmentMessages.altsHeader(resolved.username())) {
                        src.sendMessage(line);
                    }
                    for (int i = start; i < end; i++) {
                        VelocityPunishmentManager.AltEntry alt = alts.get(i);
                        src.sendMessage(PunishmentMessages.altsEntry(
                                alt.username(), alt.ip(), alt.recordedAt(),
                                alt.strongMatch(), alt.banned(), alt.muted()
                        ));
                    }
                    if (end < alts.size()) {
                        src.sendMessage(PunishmentMessages.altsFooter(resolved.username(), requestedPage, true));
                    }
                });
            });
        }

        @Override
        public List<String> suggest(Invocation invocation) {
            return suggestOnlinePlayers(invocation.arguments());
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "alts", "libertybans.alts", "libertybans.admin.alts");
        }
    }

    // -------------------------------------------------------------------------
    // /banlist [page] & /mutelist [page]
    // -------------------------------------------------------------------------

    private final class BanListCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "banlist", "libertybans.banlist", "libertybans.lists.banlist")) {
                src.sendMessage(PunishmentMessages.banListNoPermission());
                return;
            }
            String[] args = invocation.arguments();
            int page = 1;
            if (args.length > 1) {
                src.sendMessage(PunishmentMessages.banListUsage());
                return;
            }
            if (args.length == 1) {
                page = parsePositivePage(args[0]);
                if (page <= 0) {
                    src.sendMessage(PunishmentMessages.banListUsage());
                    return;
                }
            }
            List<PunishmentEntry> bans = manager.getActiveBansSnapshot();
            if (bans.isEmpty()) {
                src.sendMessage(PunishmentMessages.banListEmpty());
                return;
            }
            int start = (page - 1) * BANLIST_PER_PAGE;
            if (start >= bans.size()) {
                src.sendMessage(PunishmentMessages.banListPageMissing(page));
                return;
            }
            int end = Math.min(bans.size(), start + BANLIST_PER_PAGE);
            for (Component line : PunishmentMessages.banListHeader()) {
                src.sendMessage(line);
            }
            for (int i = start; i < end; i++) {
                for (Component line : PunishmentMessages.banListEntry(bans.get(i))) {
                    src.sendMessage(line);
                }
            }
            src.sendMessage(PunishmentMessages.banListFooter(page, end < bans.size()));
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "banlist", "libertybans.banlist", "libertybans.lists.banlist");
        }
    }

    private final class MuteListCommand implements SimpleCommand {
        @Override
        public void execute(Invocation invocation) {
            CommandSource src = invocation.source();
            if (!hasPerm(src, "mutelist", "libertybans.mutelist", "libertybans.lists.mutelist")) {
                src.sendMessage(PunishmentMessages.muteListNoPermission());
                return;
            }
            String[] args = invocation.arguments();
            int page = 1;
            if (args.length > 1) {
                src.sendMessage(PunishmentMessages.muteListUsage());
                return;
            }
            if (args.length == 1) {
                page = parsePositivePage(args[0]);
                if (page <= 0) {
                    src.sendMessage(PunishmentMessages.muteListUsage());
                    return;
                }
            }
            List<PunishmentEntry> mutes = manager.getActiveMutesSnapshot();
            if (mutes.isEmpty()) {
                src.sendMessage(PunishmentMessages.muteListEmpty());
                return;
            }
            int start = (page - 1) * MUTELIST_PER_PAGE;
            if (start >= mutes.size()) {
                src.sendMessage(PunishmentMessages.pageDoesNotExist(page));
                return;
            }
            int end = Math.min(mutes.size(), start + MUTELIST_PER_PAGE);
            for (Component line : PunishmentMessages.muteListHeader()) {
                src.sendMessage(line);
            }
            for (int i = start; i < end; i++) {
                for (Component line : PunishmentMessages.muteListEntry(mutes.get(i))) {
                    src.sendMessage(line);
                }
            }
            src.sendMessage(PunishmentMessages.muteListFooter(page, end < mutes.size()));
        }

        @Override
        public boolean hasPermission(Invocation invocation) {
            return hasPerm(invocation.source(), "mutelist", "libertybans.mutelist", "libertybans.lists.mutelist");
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private record ParsedFlags(List<String> args, boolean silent) {}

    private ParsedFlags stripSilentFlag(String[] rawArgs, CommandSource src) {
        List<String> cleaned = new ArrayList<>(rawArgs.length);
        boolean silent = false;
        boolean canSilent = !(src instanceof Player)
                || src.hasPermission("gahvilacore.punish.silent")
                || src.hasPermission("libertybans.silent");
        for (String arg : rawArgs) {
            if (canSilent && ("-s".equalsIgnoreCase(arg) || "--silent".equalsIgnoreCase(arg))) {
                silent = true;
            } else {
                cleaned.add(arg);
            }
        }
        return new ParsedFlags(cleaned, silent);
    }

    private boolean hasPerm(CommandSource src, String action, String... libertyBansFallbacks) {
        if (!(src instanceof Player)) {
            return true;
        }
        if (src.hasPermission("gahvilacore.punish." + action) || src.hasPermission("gahvilacore.punish.*")) {
            return true;
        }
        for (String fb : libertyBansFallbacks) {
            if (src.hasPermission(fb)) {
                return true;
            }
        }
        return false;
    }

    private List<String> suggestOnlinePlayers(String[] args) {
        if (args.length <= 1) {
            String prefix = args.length == 1 ? args[0].toLowerCase(Locale.ROOT) : "";
            return server.getAllPlayers().stream()
                    .map(Player::getUsername)
                    .filter(n -> n.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .toList();
        }
        return List.of();
    }

    private List<String> suggestTargetAndDuration(String[] args, List<String> durations) {
        if (args.length <= 1) {
            return suggestOnlinePlayers(args);
        }
        if (args.length == 2) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return durations.stream()
                    .filter(d -> d.startsWith(prefix))
                    .toList();
        }
        return List.of();
    }

    private static int parsePositivePage(String raw) {
        try {
            int p = Integer.parseInt(raw.trim());
            return p > 0 ? p : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
