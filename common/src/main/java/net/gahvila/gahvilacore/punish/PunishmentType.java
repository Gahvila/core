package net.gahvila.gahvilacore.punish;

public enum PunishmentType {
    BAN,
    MUTE,
    KICK;

    public static PunishmentType fromString(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toUpperCase()) {
            case "BAN" -> BAN;
            case "MUTE" -> MUTE;
            case "KICK" -> KICK;
            default -> null;
        };
    }

    public String displayName() {
        return switch (this) {
            case BAN -> "Ban";
            case MUTE -> "Mute";
            case KICK -> "Kick";
        };
    }

    public String verbDisplayName() {
        return switch (this) {
            case BAN -> "Banned";
            case MUTE -> "Muted";
            case KICK -> "Kicked";
        };
    }
}
