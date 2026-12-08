package net.gahvila.gahvilacore.commandwhitelist;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable representation of a CommandWhitelist permission group loaded from {@code command-whitelist.yml}.
 */
public record CommandWhitelistGroup(
        String id,
        String yamlKey,
        Set<String> commands,
        Set<String> subcommands,
        String customCommandDeniedMessage
) {

    public CommandWhitelistGroup(
            String id,
            String yamlKey,
            Collection<String> commands,
            Collection<String> subcommands,
            String customCommandDeniedMessage
    ) {
        this(
                normalizeGroupId(id),
                yamlKey != null ? yamlKey : normalizeGroupId(id),
                normalizeCommands(commands),
                normalizeSubcommands(subcommands),
                (customCommandDeniedMessage != null && !customCommandDeniedMessage.isBlank())
                        ? customCommandDeniedMessage
                        : null
        );
    }

    public boolean allowsCommand(String normalizedRoot) {
        return normalizedRoot != null && !normalizedRoot.isEmpty() && commands.contains(normalizedRoot);
    }

    public boolean matchesSubcommand(String normalizedFull) {
        if (normalizedFull == null || normalizedFull.isEmpty()) {
            return false;
        }
        for (String sub : subcommands) {
            if (matches(normalizedFull, sub)) {
                return true;
            }
        }
        return false;
    }

    public static boolean matches(String normalizedFull, String normalizedSub) {
        if (normalizedFull == null || normalizedSub == null || normalizedSub.isEmpty()) {
            return false;
        }
        return normalizedFull.equals(normalizedSub) || normalizedFull.startsWith(normalizedSub + " ");
    }

    public static String normalizeGroupId(String id) {
        return id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    }

    public static String normalizeCommand(String raw) {
        if (raw == null) {
            return "";
        }
        String clean = raw.trim();
        while (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        int space = clean.indexOf(' ');
        if (space >= 0) {
            clean = clean.substring(0, space);
        }
        return clean.toLowerCase(Locale.ROOT);
    }

    public static String normalizeSubcommand(String raw) {
        if (raw == null) {
            return "";
        }
        String clean = raw.trim();
        while (clean.startsWith("/")) {
            clean = clean.substring(1).trim();
        }
        if (clean.isEmpty()) {
            return "";
        }
        return String.join(" ", clean.toLowerCase(Locale.ROOT).split("\\s+"));
    }

    private static Set<String> normalizeCommands(Collection<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String s : raw) {
            String norm = normalizeCommand(s);
            if (!norm.isEmpty()) {
                set.add(norm);
            }
        }
        return Collections.unmodifiableSet(set);
    }

    private static Set<String> normalizeSubcommands(Collection<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Set.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String s : raw) {
            String norm = normalizeSubcommand(s);
            if (!norm.isEmpty()) {
                set.add(norm);
            }
        }
        return Collections.unmodifiableSet(set);
    }
}
