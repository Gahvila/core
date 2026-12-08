package net.gahvila.gahvilacore.model;

import net.gahvila.gahvilacore.i18n.Language;

public record PunishmentRecord(
        String type,
        String reason,
        String operator,
        long startDateMillis,
        long endDateMillis,
        boolean expired,
        boolean permanent
) {
    public boolean isActive() {
        if (expired) return false;
        if (permanent) return true;
        return System.currentTimeMillis() < endDateMillis;
    }

    public String getTypeFormatted() {
        return getTypeFormatted(Language.FI);
    }

    public String getTypeFormatted(Language language) {
        boolean en = language == Language.EN;
        return switch (type != null ? type.toUpperCase() : "UNKNOWN") {
            case "BAN" -> en ? "<red><b>Ban</b></red>" : "<red><b>Porttikielto (Ban)</b></red>";
            case "MUTE" -> en ? "<yellow><b>Mute</b></yellow>" : "<yellow><b>Mykistys (Mute)</b></yellow>";
            case "WARN" -> en ? "<gold><b>Warning</b></gold>" : "<gold><b>Varoitus (Warn)</b></gold>";
            case "KICK" -> en ? "<aqua><b>Kick</b></aqua>" : "<aqua><b>Potkaisu (Kick)</b></aqua>";
            default -> "<white><b>" + type + "</b></white>";
        };
    }
}
