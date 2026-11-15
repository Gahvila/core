package net.gahvila.gahvilacore.model;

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
        return switch (type != null ? type.toUpperCase() : "UNKNOWN") {
            case "BAN" -> "<red><b>Porttikielto (Ban)</b></red>";
            case "MUTE" -> "<yellow><b>Mykistys (Mute)</b></yellow>";
            case "WARN" -> "<gold><b>Varoitus (Warn)</b></gold>";
            case "KICK" -> "<aqua><b>Potkaisu (Kick)</b></aqua>";
            default -> "<white><b>" + type + "</b></white>";
        };
    }
}

