package net.gahvila.gahvilacore.commandwhitelist;

import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.utils.MiniMessageUtils;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Shared YAML-backed command whitelist and subcommand blacklist evaluator for Velocity and Paper.
 * Reads configuration from the {@code command-whitelist:} section of {@code config.yml}.
 */
public class CommandWhitelistEngine {

    public static final String FILE_NAME = "config.yml";
    public static final String SECTION_KEY = "command-whitelist";
    private static final String SECTION_PREFIX = SECTION_KEY + ".";

    public static final String PERM_BYPASS = "commandwhitelist.bypass";
    public static final String PERM_BYPASS_ALT = "gahvilacore.commandwhitelist.bypass";
    public static final String PERM_GROUP_PREFIX = "commandwhitelist.group.";
    public static final String PERM_GROUP_ALT_PREFIX = "gahvilacore.commandwhitelist.group.";
    public static final String PERM_ADMIN = "commandwhitelist.admin";
    public static final String PERM_ADMIN_ALT = "gahvilacore.commandwhitelist.admin";

    public enum CheckOutcome {
        ALLOWED,
        DENIED_COMMAND,
        DENIED_SUBCOMMAND
    }

    public record CheckResult(CheckOutcome outcome, String rawMessage) {
        public boolean isAllowed() {
            return outcome == CheckOutcome.ALLOWED;
        }
    }

    public record ParsedCommand(String root, String normalizedFull, List<String> tokens) {}

    public record Messages(
            String prefix,
            String noPermission,
            String noSuchSubcommand,
            String configReloaded,
            String addedToWhitelist,
            String removedFromWhitelist,
            String groupDoesntExist
    ) {}

    public record State(
            boolean enabled,
            Messages messages,
            Map<String, CommandWhitelistGroup> groups
    ) {}

    private final Path dataDirectory;
    private final Logger logger;
    private final Yaml yaml;
    private volatile State state;

    public CommandWhitelistEngine(Path dataDirectory, Logger logger) {
        this.dataDirectory = dataDirectory;
        this.logger = logger;

        try {
            Files.createDirectories(dataDirectory);
        } catch (IOException e) {
            logger.error("Failed to create data directory {} for {}: {}", dataDirectory, FILE_NAME, e.getMessage(), e);
        }
        this.yaml = new Yaml(FILE_NAME, dataDirectory.toString());
        reload();
    }

    public synchronized void reload() {
        yaml.forceReload();

        boolean enabled;
        if (yaml.contains(SECTION_PREFIX + "enabled")) {
            enabled = yaml.getBoolean(SECTION_PREFIX + "enabled");
        } else {
            enabled = yaml.contains(SECTION_PREFIX + "groups");
        }

        Messages messages = new Messages(
                readMessage(SECTION_PREFIX + "messages.prefix", ""),
                readMessage(SECTION_PREFIX + "messages.no_permission", "Tuntematon komento."),
                readMessage(SECTION_PREFIX + "messages.no_such_subcommand", "Tuntematon komento."),
                readMessage(SECTION_PREFIX + "messages.config_reloaded", "<yellow>Configuration reloaded."),
                readMessage(SECTION_PREFIX + "messages.added_to_whitelist",
                        "<yellow>Whitelisted command <gold>%s <yellow>for permission <gold>%s"),
                readMessage(SECTION_PREFIX + "messages.removed_from_whitelist",
                        "<yellow>Removed command <gold>%s <yellow>from permission <gold>%s"),
                readMessage(SECTION_PREFIX + "messages.group_doesnt_exist", "<red>Group doesn't exist or error occured")
        );

        Map<String, CommandWhitelistGroup> loadedGroups = new LinkedHashMap<>();
        String groupsPath = SECTION_PREFIX + "groups";
        if (yaml.contains(groupsPath)) {
            Set<String> keys = yaml.singleLayerKeySet(groupsPath);
            if (keys != null) {
                for (String rawKey : keys) {
                    if (rawKey == null || rawKey.isBlank()) {
                        continue;
                    }
                    String basePath = groupsPath + "." + rawKey;
                    List<String> cmds = yaml.getStringList(basePath + ".commands");
                    List<String> subs = yaml.getStringList(basePath + ".subcommands");
                    String customDenied = yaml.contains(basePath + ".custom_command_denied_message")
                            ? yaml.getString(basePath + ".custom_command_denied_message")
                            : null;
                    String normId = CommandWhitelistGroup.normalizeGroupId(rawKey);
                    loadedGroups.put(normId, new CommandWhitelistGroup(normId, rawKey, cmds, subs, customDenied));
                }
            }
        }

        this.state = new State(enabled, messages, Collections.unmodifiableMap(loadedGroups));
    }

    private String readMessage(String path, String fallback) {
        if (!yaml.contains(path)) {
            return fallback;
        }
        String value = yaml.getString(path);
        return value != null ? value : fallback;
    }

    public State getState() {
        return state;
    }

    public boolean isEnabled() {
        return state.enabled();
    }

    public Messages getMessages() {
        return state.messages();
    }

    public Set<String> getGroupIds() {
        return state.groups().keySet();
    }

    public CommandWhitelistGroup getGroup(String id) {
        return state.groups().get(CommandWhitelistGroup.normalizeGroupId(id));
    }

    public boolean isBypass(Predicate<String> hasPermission) {
        if (hasPermission == null) {
            return false;
        }
        return hasPermission.test(PERM_BYPASS) || hasPermission.test(PERM_BYPASS_ALT);
    }

    public boolean isCommandBypass(Predicate<String> hasPermission, String rootCommand) {
        if (isBypass(hasPermission)) {
            return true;
        }
        if (hasPermission == null || rootCommand == null || rootCommand.isEmpty()) {
            return false;
        }
        String norm = CommandWhitelistGroup.normalizeCommand(rootCommand);
        return hasPermission.test(PERM_BYPASS + "." + norm) || hasPermission.test(PERM_BYPASS_ALT + "." + norm);
    }

    public List<CommandWhitelistGroup> getMatchingGroups(Predicate<String> hasPermission) {
        Map<String, CommandWhitelistGroup> groups = state.groups();
        if (groups.isEmpty()) {
            return List.of();
        }
        List<CommandWhitelistGroup> matched = new ArrayList<>();
        CommandWhitelistGroup def = groups.get("default");
        if (def != null) {
            matched.add(def);
        }
        if (hasPermission != null) {
            for (CommandWhitelistGroup group : groups.values()) {
                if ("default".equals(group.id())) {
                    continue;
                }
                if (hasPermission.test(PERM_GROUP_PREFIX + group.id())
                        || hasPermission.test(PERM_GROUP_ALT_PREFIX + group.id())) {
                    matched.add(group);
                }
            }
        }
        return matched;
    }

    public Set<String> getAllowedCommands(Predicate<String> hasPermission) {
        Set<String> allowed = new LinkedHashSet<>();
        for (CommandWhitelistGroup group : getMatchingGroups(hasPermission)) {
            allowed.addAll(group.commands());
        }
        return allowed;
    }

    public boolean isCommandAllowed(Predicate<String> hasPermission, String commandName) {
        State current = this.state;
        if (!current.enabled()) {
            return true;
        }
        String root = CommandWhitelistGroup.normalizeCommand(commandName);
        if (root.isEmpty()) {
            return true;
        }
        if (isCommandBypass(hasPermission, root)) {
            return true;
        }
        for (CommandWhitelistGroup group : getMatchingGroups(hasPermission)) {
            if (group.allowsCommand(root)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Computes banned subcommands for {@code rootCommand}: a subcommand ban applies only if every
     * matching group that grants {@code rootCommand} also retains that subcommand ban.
     */
    public Set<String> getEffectiveBannedSubcommands(Predicate<String> hasPermission, String rootCommand) {
        State current = this.state;
        if (!current.enabled()) {
            return Set.of();
        }
        String root = CommandWhitelistGroup.normalizeCommand(rootCommand);
        if (root.isEmpty() || isCommandBypass(hasPermission, root)) {
            return Set.of();
        }

        List<CommandWhitelistGroup> granting = new ArrayList<>();
        for (CommandWhitelistGroup group : getMatchingGroups(hasPermission)) {
            if (group.allowsCommand(root)) {
                granting.add(group);
            }
        }
        if (granting.isEmpty()) {
            return Set.of();
        }

        Set<String> effective = null;
        for (CommandWhitelistGroup group : granting) {
            Set<String> matchingSubs = new LinkedHashSet<>();
            for (String sub : group.subcommands()) {
                if (sub.equals(root) || sub.startsWith(root + " ")) {
                    matchingSubs.add(sub);
                }
            }
            if (effective == null) {
                effective = matchingSubs;
            } else {
                effective.retainAll(matchingSubs);
            }
            if (effective.isEmpty()) {
                return Set.of();
            }
        }
        return effective != null ? Collections.unmodifiableSet(effective) : Set.of();
    }

    public Set<String> getAllEffectiveBannedSubcommands(Predicate<String> hasPermission) {
        State current = this.state;
        if (!current.enabled() || isBypass(hasPermission)) {
            return Set.of();
        }
        Set<String> union = new LinkedHashSet<>();
        for (String cmd : getAllowedCommands(hasPermission)) {
            union.addAll(getEffectiveBannedSubcommands(hasPermission, cmd));
        }
        return Collections.unmodifiableSet(union);
    }

    public CheckResult checkExecution(Predicate<String> hasPermission, String rawCommandLine) {
        State current = this.state;
        if (!current.enabled()) {
            return new CheckResult(CheckOutcome.ALLOWED, null);
        }
        ParsedCommand parsed = parseCommand(rawCommandLine);
        if (parsed.root().isEmpty() || isCommandBypass(hasPermission, parsed.root())) {
            return new CheckResult(CheckOutcome.ALLOWED, null);
        }

        List<CommandWhitelistGroup> matching = getMatchingGroups(hasPermission);
        boolean allowedRoot = false;
        String customDenied = null;
        for (CommandWhitelistGroup group : matching) {
            if (group.allowsCommand(parsed.root())) {
                allowedRoot = true;
            }
            if (customDenied == null && group.customCommandDeniedMessage() != null) {
                customDenied = group.customCommandDeniedMessage();
            }
        }

        if (!allowedRoot) {
            String msg = customDenied != null ? customDenied : current.messages().noPermission();
            return new CheckResult(CheckOutcome.DENIED_COMMAND, msg);
        }

        for (String bannedSub : getEffectiveBannedSubcommands(hasPermission, parsed.root())) {
            if (CommandWhitelistGroup.matches(parsed.normalizedFull(), bannedSub)) {
                return new CheckResult(CheckOutcome.DENIED_SUBCOMMAND, current.messages().noSuchSubcommand());
            }
        }

        return new CheckResult(CheckOutcome.ALLOWED, null);
    }

    public boolean isTabCandidateBlocked(Predicate<String> hasPermission, String rawBuffer, String suggestion) {
        State current = this.state;
        if (!current.enabled() || isBypass(hasPermission)) {
            return false;
        }
        String buf = rawBuffer != null ? rawBuffer : "";
        while (buf.startsWith("/")) {
            buf = buf.substring(1);
        }
        buf = buf.replaceFirst("^\\s+", "");

        String sug = suggestion != null ? suggestion.trim() : "";
        while (sug.startsWith("/")) {
            sug = sug.substring(1).trim();
        }

        String candidateFull;
        if (buf.isEmpty()) {
            candidateFull = CommandWhitelistGroup.normalizeSubcommand(sug);
        } else if (Character.isWhitespace(buf.charAt(buf.length() - 1))) {
            candidateFull = CommandWhitelistGroup.normalizeSubcommand(buf + sug);
        } else {
            int lastSpace = buf.lastIndexOf(' ');
            if (lastSpace < 0) {
                candidateFull = CommandWhitelistGroup.normalizeSubcommand(sug.isEmpty() ? buf : sug);
            } else {
                candidateFull = CommandWhitelistGroup.normalizeSubcommand(buf.substring(0, lastSpace + 1) + sug);
            }
        }

        ParsedCommand parsed = parseCommand(candidateFull);
        if (parsed.root().isEmpty() || isCommandBypass(hasPermission, parsed.root())) {
            return false;
        }
        if (!isCommandAllowed(hasPermission, parsed.root())) {
            return true;
        }
        for (String bannedSub : getEffectiveBannedSubcommands(hasPermission, parsed.root())) {
            if (CommandWhitelistGroup.matches(parsed.normalizedFull(), bannedSub)) {
                return true;
            }
        }
        return false;
    }

    public static ParsedCommand parseCommand(String rawCommandLine) {
        if (rawCommandLine == null) {
            return new ParsedCommand("", "", List.of());
        }
        String clean = rawCommandLine.trim();
        while (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        if (clean.isEmpty()) {
            return new ParsedCommand("", "", List.of());
        }
        String[] rawTokens = clean.toLowerCase(Locale.ROOT).split("\\s+");
        List<String> tokens = new ArrayList<>(rawTokens.length);
        for (String token : rawTokens) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        if (tokens.isEmpty()) {
            return new ParsedCommand("", "", List.of());
        }
        return new ParsedCommand(tokens.get(0), String.join(" ", tokens), Collections.unmodifiableList(tokens));
    }

    public String formatMessage(String template, Object... args) {
        String base = template != null ? template : "";
        if (args != null && args.length > 0) {
            try {
                base = String.format(Locale.ROOT, base, args);
            } catch (Exception ignored) {
            }
        }
        String prefix = state.messages().prefix();
        return (prefix != null && !prefix.isEmpty()) ? prefix + base : base;
    }

    public Component toComponent(String template, Object... args) {
        return MiniMessageUtils.toMM(formatMessage(template, args));
    }

    public synchronized boolean addCommand(String groupId, String command) {
        String normCmd = CommandWhitelistGroup.normalizeCommand(command);
        CommandWhitelistGroup group = getGroup(groupId);
        if (group == null || normCmd.isEmpty()) {
            return false;
        }
        String path = SECTION_PREFIX + "groups." + group.yamlKey() + ".commands";
        List<String> list = new ArrayList<>(yaml.getStringList(path));
        if (list.stream().noneMatch(s -> CommandWhitelistGroup.normalizeCommand(s).equals(normCmd))) {
            list.add(normCmd);
            yaml.set(path, list);
            reload();
        }
        return true;
    }

    public synchronized boolean removeCommand(String groupId, String command) {
        String normCmd = CommandWhitelistGroup.normalizeCommand(command);
        CommandWhitelistGroup group = getGroup(groupId);
        if (group == null || normCmd.isEmpty()) {
            return false;
        }
        String path = SECTION_PREFIX + "groups." + group.yamlKey() + ".commands";
        List<String> list = new ArrayList<>(yaml.getStringList(path));
        boolean changed = list.removeIf(s -> CommandWhitelistGroup.normalizeCommand(s).equals(normCmd));
        if (changed) {
            yaml.set(path, list);
            reload();
        }
        return true;
    }

    public synchronized boolean addSubcommand(String groupId, String subcommand) {
        String normSub = CommandWhitelistGroup.normalizeSubcommand(subcommand);
        CommandWhitelistGroup group = getGroup(groupId);
        if (group == null || normSub.isEmpty()) {
            return false;
        }
        String path = SECTION_PREFIX + "groups." + group.yamlKey() + ".subcommands";
        List<String> list = new ArrayList<>(yaml.getStringList(path));
        if (list.stream().noneMatch(s -> CommandWhitelistGroup.normalizeSubcommand(s).equals(normSub))) {
            list.add(normSub);
            yaml.set(path, list);
            reload();
        }
        return true;
    }

    public synchronized boolean removeSubcommand(String groupId, String subcommand) {
        String normSub = CommandWhitelistGroup.normalizeSubcommand(subcommand);
        CommandWhitelistGroup group = getGroup(groupId);
        if (group == null || normSub.isEmpty()) {
            return false;
        }
        String path = SECTION_PREFIX + "groups." + group.yamlKey() + ".subcommands";
        List<String> list = new ArrayList<>(yaml.getStringList(path));
        boolean changed = list.removeIf(s -> CommandWhitelistGroup.normalizeSubcommand(s).equals(normSub));
        if (changed) {
            yaml.set(path, list);
            reload();
        }
        return true;
    }

    public String describeGroupPermission(String groupId) {
        CommandWhitelistGroup group = getGroup(groupId);
        String id = group != null ? group.id() : CommandWhitelistGroup.normalizeGroupId(groupId);
        return "default".equals(id) ? "default" : (PERM_GROUP_PREFIX + id);
    }

    public Collection<CommandWhitelistGroup> getAllGroups() {
        return state.groups().values();
    }
}
