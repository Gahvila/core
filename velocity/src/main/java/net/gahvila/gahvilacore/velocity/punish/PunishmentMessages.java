package net.gahvila.gahvilacore.velocity.punish;

import net.gahvila.gahvilacore.punish.DurationParser;
import net.gahvila.gahvilacore.punish.PunishmentEntry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.List;
import java.util.Map;

/**
 * Renders punishment screens, broadcasts, and staff feedback with exact parity
 * to the server's LibertyBans messages configuration.
 */
public final class PunishmentMessages {

    public static final String CONSOLE_DISPLAY = "Turret defense";
    public static final String PERMANENT_DURATION = "ääretön";
    public static final String PERMANENT_END = "ei ikinä xdd";
    public static final String UNKNOWN_PLAYER = "-NameUnknown-";
    public static final String NO_TIME_REMAINING = "N/A";
    public static final String SILENT_TAG = "&7 [&f&oSilent&7]";

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexColors()
            .build();

    private PunishmentMessages() {}

    // -------------------------------------------------------------------------
    // Common & Error Messages
    // -------------------------------------------------------------------------

    public static Component noPermission() {
        return legacy("§8[§c§l!§8] §fTuota komentoa ei löytynyt.");
    }

    public static Component playerNotFound(String target) {
        return legacy("§c§lModeraatio §8> §fPelaajaa &e" + escapeLegacy(target) + " §fei löytynyt.");
    }

    public static Component unknownError() {
        return legacy("&cTuntematon virhe tapahtui. Ota yhteyttä labrapoikiin.");
    }

    // -------------------------------------------------------------------------
    // Bans
    // -------------------------------------------------------------------------

    public static Component banUsage(boolean tempOnly) {
        return legacy(tempOnly
                ? "&cUsage: /tempban &e<player> <time> <reason>&c."
                : "&cUsage: /ban &e<player> [time] <reason>&c.");
    }

    public static Component alreadyBanned(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 omistaa jo porttikiellon.");
    }

    public static Component cannotBan(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 cannot be banned.");
    }

    public static Component banDurationDenied() {
        return legacy("§c§lModeraatio §8> §fEt voi antaa porttikieltoa noin pitkäksi aikaa.");
    }

    public static Component banSenderMessage(PunishmentEntry entry) {
        return applyPunishment(
                "§c§lModeraatio §8> §fAnnoit porttikiellon pelaajalle &e%VICTIM%§f syystä §e%REASON%§f, ja ajaksi §e%DURATION%&f.",
                entry, null, false
        );
    }

    public static Component banNotification(PunishmentEntry entry, boolean silent) {
        String base = "§e%VICTIM% §fsai bannit koska §e%REASON%";
        if (silent) {
            base += SILENT_TAG;
        }
        return applyPunishment(base, entry, null, silent);
    }

    public static Component banLayout(PunishmentEntry entry) {
        return joinLines(List.of(
                "porttikieltos loppuu &e%END_DATE%&f.",
                "porttikiellon syy on &e%REASON%&f.",
                "",
                "pitääkö päästä taas pelaamaan?",
                "&edc.gahvila.net &f-> &e#unban-hakemus"
        ), entry);
    }

    // -------------------------------------------------------------------------
    // Unbans
    // -------------------------------------------------------------------------

    public static Component unbanUsage() {
        return legacy("&cUsage: /unban &e<player>&c.");
    }

    public static Component notBanned(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 is not banned.");
    }

    public static Component unbanSenderMessage(PunishmentEntry entry, String unoperator) {
        return applyPunishment("&7Unbanned &c&o%VICTIM%&7.", entry, unoperator, false);
    }

    public static Component unbanNotification(PunishmentEntry entry, String unoperator, boolean silent) {
        String base = "&c&o%UNOPERATOR%&7 unbanned &c&o%VICTIM%&7.";
        if (silent) {
            base += SILENT_TAG;
        }
        return applyPunishment(base, entry, unoperator, silent);
    }

    // -------------------------------------------------------------------------
    // Mutes
    // -------------------------------------------------------------------------

    public static Component muteUsage(boolean tempOnly) {
        return legacy(tempOnly
                ? "&cUsage: /tempmute &e<player> <time> <reason>&c."
                : "&cUsage: /mute &e<player> [time] <reason>&c.");
    }

    public static Component alreadyMuted(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 is already muted.");
    }

    public static Component cannotMute(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 cannot be muted.");
    }

    public static Component muteSenderMessage(PunishmentEntry entry) {
        return applyPunishment(
                "&aMuted &c&o%VICTIM%&a for &o%DURATION%&r&a because of &e&o%REASON%&a.",
                entry, null, false
        );
    }

    public static Component muteNotification(PunishmentEntry entry, boolean silent) {
        String base = "§e%VICTIM% §fsai mykistyksen koska §e%REASON%.";
        if (silent) {
            base += SILENT_TAG;
        }
        return applyPunishment(base, entry, null, silent);
    }

    public static Component muteLayout(PunishmentEntry entry) {
        return joinLines(List.of(
                "sulla on mykistys.",
                "mykistys loppuu &e%END_DATE%&f.",
                "mykistyksen syy on &e%REASON%&f."
        ), entry);
    }

    // -------------------------------------------------------------------------
    // Unmutes
    // -------------------------------------------------------------------------

    public static Component unmuteUsage() {
        return legacy("&cUsage: /unmute &e<player>&c.");
    }

    public static Component notMuted(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 is not muted.");
    }

    public static Component unmuteSenderMessage(PunishmentEntry entry, String unoperator) {
        return applyPunishment("&7Unmuted &c&o%VICTIM%&7.", entry, unoperator, false);
    }

    public static Component unmuteNotification(PunishmentEntry entry, String unoperator, boolean silent) {
        String base = "&c&o%UNOPERATOR%&7 unmuted &c&o%VICTIM%&7.";
        if (silent) {
            base += SILENT_TAG;
        }
        return applyPunishment(base, entry, unoperator, silent);
    }

    // -------------------------------------------------------------------------
    // Kicks
    // -------------------------------------------------------------------------

    public static Component kickUsage() {
        return legacy("&cUsage: /kick &e<player> <reason>&c.");
    }

    public static Component kickMustBeOnline(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 must be online.");
    }

    public static Component cannotKick(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 cannot be kicked.");
    }

    public static Component kickSenderMessage(PunishmentEntry entry) {
        return applyPunishment(
                "§c§lModeraatio §8> §fPotkittiin pelaaja &e%VICTIM% §fsyystä §8\"§e%REASON%§8\"§f.",
                entry, null, false
        );
    }

    public static Component kickNotification(PunishmentEntry entry, boolean silent) {
        String base = "§e%VICTIM% §fpotkittiin servulta koska §e%REASON%.";
        if (silent) {
            base += SILENT_TAG;
        }
        return applyPunishment(base, entry, null, silent);
    }

    public static Component kickLayout(PunishmentEntry entry) {
        return joinLines(List.of(
                "sut heitettiin servulta pihalle koska:",
                "&e%REASON%&f",
                "",
                "älä jatka samaan malliin veli."
        ), entry);
    }

    // -------------------------------------------------------------------------
    // History
    // -------------------------------------------------------------------------

    public static Component historyUsage() {
        return legacy("&cUsage: /history &e<player> [page]");
    }

    public static Component historyNoPermission() {
        return legacy("&7You may not view history.");
    }

    public static Component historyEmpty(String target) {
        return legacy("&c&o" + escapeLegacy(target) + "&7 has no history.");
    }

    public static Component pageDoesNotExist(int page) {
        return legacy("&7Page &e" + page + "&7 does not exist.");
    }

    public static List<Component> historyHeader() {
        return List.of(
                legacy("&7[&eID&7] &8/ &7Punishment Type&f"),
                legacy("Operator &8/ &7Reason &8/ &7Date Enacted")
        );
    }

    public static List<Component> historyEntry(PunishmentEntry entry) {
        long now = System.currentTimeMillis();
        String statusStr;
        if (entry.revokedAt() != null) {
            String by = entry.revokedByName() != null && !entry.revokedByName().isBlank()
                    ? " by " + escapeLegacy(entry.revokedByName())
                    : "";
            statusStr = "&aRevoked" + by;
        } else if (entry.isCurrentlyActive()) {
            statusStr = "&cActive &7(" + formatTimeRemaining(entry, now) + ")";
        } else {
            statusStr = "&7Expired";
        }
        Component hover = legacy("&7Status: " + statusStr
                + "\n&7Duration: &e" + formatDuration(entry)
                + "\n&7Ends: &e" + formatEndDate(entry));

        Component line1 = applyPunishment("&7[&e%ID%&7] / %TYPE%&f", entry, null, false)
                .hoverEvent(HoverEvent.showText(hover));
        Component line2 = applyPunishment("%OPERATOR% &8/ &7%REASON% &8/ &7%START_DATE%", entry, null, false)
                .hoverEvent(HoverEvent.showText(hover));
        return List.of(line1, line2);
    }

    public static Component historyFooter(String target, int page, boolean hasNext) {
        Component base = legacy("&7Page &e" + page + "&7.");
        if (!hasNext) {
            return base;
        }
        return base.append(Component.text(" "))
                .append(legacy("&a&l[Next Page]")
                        .hoverEvent(HoverEvent.showText(legacy("Click for next page")))
                        .clickEvent(ClickEvent.runCommand("/history " + target + " " + (page + 1))));
    }

    // -------------------------------------------------------------------------
    // Banlist & Mutelist
    // -------------------------------------------------------------------------

    public static Component banListUsage() {
        return legacy("&cKäyttö: /banlist &e[sivu]");
    }

    public static Component banListNoPermission() {
        return legacy("&7You may not view the banlist.");
    }

    public static Component banListEmpty() {
        return legacy("Ei ole aktiivisia porttikieltoja.");
    }

    public static Component banListPageMissing(int page) {
        return legacy("Sivua &e" + page + " &fei ole.");
    }

    public static List<Component> banListHeader() {
        return List.of(
                legacy("&m                           &r&f"),
                legacy("&eAntaja &6| &eSyy &6| &eAikaa jäljellä&f"),
                legacy("&m                           ")
        );
    }

    public static List<Component> banListEntry(PunishmentEntry entry) {
        return List.of(
                applyPunishment("&7[&e%ID%&7] &e&o%VICTIM%&f", entry, null, false),
                applyPunishment("%OPERATOR% &6| &f%REASON% &6| &f%TIME_REMAINING%", entry, null, false)
        );
    }

    public static Component banListFooter(int page, boolean hasNext) {
        Component base = legacy("Sivu &e" + page + "&7");
        if (!hasNext) {
            return base;
        }
        return base.append(legacy(" §a§lSEURAAVA SIVU")
                .hoverEvent(HoverEvent.showText(legacy("Klikkaa päästäksesi seuraavalle sivulle")))
                .clickEvent(ClickEvent.runCommand("/banlist " + (page + 1))));
    }

    public static Component muteListUsage() {
        return legacy("&cUsage: /mutelist &e[page]");
    }

    public static Component muteListNoPermission() {
        return legacy("&7You may not view the mutelist.");
    }

    public static Component muteListEmpty() {
        return legacy("&7There are no active mutes.");
    }

    public static List<Component> muteListHeader() {
        return List.of(
                legacy("&7[&eID&7] &e&oSubject&f"),
                legacy("&7Operator &8/ &7Reason &8/ &7Time Remaining")
        );
    }

    public static List<Component> muteListEntry(PunishmentEntry entry) {
        return List.of(
                applyPunishment("&7[&e%ID%&7] &e&o%VICTIM%&f", entry, null, false),
                applyPunishment("&7%OPERATOR% &8/ &7%REASON% &8/ &7%TIME_REMAINING%", entry, null, false)
        );
    }

    public static Component muteListFooter(int page, boolean hasNext) {
        Component base = legacy("&7Page &e" + page + "&7.");
        if (!hasNext) {
            return base;
        }
        return base.append(Component.text(" "))
                .append(legacy("&a&l[Next Page]")
                        .hoverEvent(HoverEvent.showText(legacy("Click for next page")))
                        .clickEvent(ClickEvent.runCommand("/mutelist " + (page + 1))));
    }

    // -------------------------------------------------------------------------
    // Alts
    // -------------------------------------------------------------------------

    public static Component altsUsage() {
        return legacy("&cUsage: /alts &e<player>&c.");
    }

    public static Component altsNoPermission() {
        return legacy("&cYou may not check alts.");
    }

    public static Component altsEmpty() {
        return legacy("&7No alt accounts found");
    }

    public static List<Component> altsHeader(String target) {
        return List.of(
                legacy("&7Alt account report for &c&o" + escapeLegacy(target) + "&7 follows.&f"),
                legacy("&7Strong possibility - Same address as banned player.&f"),
                legacy("&7Mere possibility - Linked to banned player by common past address")
        );
    }

    public static Component altsEntry(String username, String ip, long recordedAt, boolean strongMatch, boolean isBanned, boolean isMuted) {
        String safeUser = escapeLegacy(username != null && !username.isBlank() ? username : UNKNOWN_PLAYER);
        String nameFormatted;
        if (isBanned) {
            nameFormatted = "&c&o" + safeUser;
        } else if (isMuted) {
            nameFormatted = "&e&o" + safeUser;
        } else {
            nameFormatted = "&o" + safeUser;
        }
        String detectionKind = strongMatch ? "&cStrong possibility" : "&eMere possibility";
        String date = DurationParser.formatDate(recordedAt);
        return legacy(nameFormatted + " &7(per " + escapeLegacy(ip) + ") at " + date + " - " + detectionKind);
    }

    public static Component altsFooter(String target, int page, boolean hasNext) {
        if (!hasNext) {
            return Component.empty();
        }
        return legacy("&7<Next Page>")
                .hoverEvent(HoverEvent.showText(legacy("Click for next page")))
                .clickEvent(ClickEvent.runCommand("/alts " + target + " " + (page + 1)));
    }

    // -------------------------------------------------------------------------
    // Formatting helpers
    // -------------------------------------------------------------------------

    public static Component legacy(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        return LEGACY.deserialize(raw.replace('§', '&'));
    }

    private static Component joinLines(List<String> templates, PunishmentEntry entry) {
        Component result = Component.empty();
        for (int i = 0; i < templates.size(); i++) {
            if (i > 0) {
                result = result.append(Component.newline());
            }
            result = result.append(applyPunishment(templates.get(i), entry, null, false));
        }
        return result;
    }

    private static Component applyPunishment(String template, PunishmentEntry entry, String unoperator, boolean silent) {
        long now = System.currentTimeMillis();
        String victim = entry.victimName() != null && !entry.victimName().isBlank() ? entry.victimName() : UNKNOWN_PLAYER;
        String operator = entry.operatorName() != null && !entry.operatorName().isBlank() ? entry.operatorName() : CONSOLE_DISPLAY;
        String reason = entry.reason() != null && !entry.reason().isBlank() ? entry.reason() : "-";

        Map<String, String> vars = Map.ofEntries(
                Map.entry("%ID%", String.valueOf(entry.id())),
                Map.entry("%TYPE%", entry.type().displayName()),
                Map.entry("%TYPE_VERB%", entry.type().verbDisplayName()),
                Map.entry("%VICTIM%", escapeLegacy(victim)),
                Map.entry("%VICTIM_ID%", entry.victimUuid() != null ? entry.victimUuid().toString() : ""),
                Map.entry("%OPERATOR%", escapeLegacy(operator)),
                Map.entry("%OPERATOR_ID%", entry.operatorUuid() != null ? entry.operatorUuid().toString() : ""),
                Map.entry("%UNOPERATOR%", escapeLegacy(unoperator != null ? unoperator : CONSOLE_DISPLAY)),
                Map.entry("%REASON%", escapeLegacy(reason)),
                Map.entry("%SCOPE%", "Kaikki pelimuodot"),
                Map.entry("%DURATION%", formatDuration(entry)),
                Map.entry("%START_DATE%", DurationParser.formatDate(entry.createdAt())),
                Map.entry("%END_DATE%", formatEndDate(entry)),
                Map.entry("%TIME_REMAINING%", formatTimeRemaining(entry, now)),
                Map.entry("%HAS_EXPIRED%", entry.isExpiredAt(now) ? "Expired" : "Not expired"),
                Map.entry("%SILENCE%", silent ? SILENT_TAG : "")
        );

        String out = template;
        for (Map.Entry<String, String> kv : vars.entrySet()) {
            out = out.replace(kv.getKey(), kv.getValue());
        }
        return legacy(out);
    }

    private static String formatDuration(PunishmentEntry entry) {
        if (entry.isPermanent()) {
            return PERMANENT_DURATION;
        }
        long dur = entry.durationMillis();
        return dur > 0L ? DurationParser.formatDuration(dur, PERMANENT_DURATION) : PERMANENT_DURATION;
    }

    private static String formatEndDate(PunishmentEntry entry) {
        if (entry.isPermanent()) {
            return PERMANENT_END;
        }
        return DurationParser.formatDate(entry.expiresAt());
    }

    private static String formatTimeRemaining(PunishmentEntry entry, long nowMs) {
        if (entry.isPermanent()) {
            return PERMANENT_END;
        }
        if (entry.isExpiredAt(nowMs)) {
            return NO_TIME_REMAINING;
        }
        return DurationParser.formatDuration(entry.remainingMillis(nowMs), PERMANENT_END);
    }

    private static String escapeLegacy(String s) {
        if (s == null) return "";
        return s.replace("§", "").replaceAll("&(?=[0-9a-fA-Fk-oK-OrRxX#])", "");
    }
}
