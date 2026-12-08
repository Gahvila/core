package net.gahvila.gahvilacore.punish;

import net.gahvila.gahvilacore.model.PunishmentRecord;

import java.util.UUID;

public record PunishmentEntry(
        long id,
        PunishmentType type,
        UUID victimUuid,
        String victimName,
        String victimIp,
        UUID operatorUuid,
        String operatorName,
        String reason,
        long createdAt,
        long expiresAt,
        boolean active,
        Long revokedAt,
        UUID revokedByUuid,
        String revokedByName,
        Long legacyLbId
) {
    public boolean isPermanent() {
        return type != PunishmentType.KICK && expiresAt <= 0L;
    }

    public boolean isExpiredAt(long nowMs) {
        if (type == PunishmentType.KICK) {
            return true;
        }
        if (!active) {
            return true;
        }
        if (isPermanent()) {
            return false;
        }
        return nowMs >= expiresAt;
    }

    public boolean isCurrentlyActive() {
        return !isExpiredAt(System.currentTimeMillis());
    }

    public long durationMillis() {
        if (isPermanent() || type == PunishmentType.KICK) {
            return -1L;
        }
        return Math.max(0L, expiresAt - createdAt);
    }

    public long remainingMillis(long nowMs) {
        if (isPermanent() || type == PunishmentType.KICK) {
            return -1L;
        }
        return Math.max(0L, expiresAt - nowMs);
    }

    public PunishmentRecord toPunishmentRecord() {
        boolean perm = isPermanent();
        boolean exp = !active || (!perm && type != PunishmentType.KICK && System.currentTimeMillis() >= expiresAt) || type == PunishmentType.KICK;
        return new PunishmentRecord(
                type.name(),
                reason != null && !reason.isBlank() ? reason : "-",
                operatorName != null && !operatorName.isBlank() ? operatorName : "Turret defense",
                createdAt,
                perm ? -1L : expiresAt,
                exp,
                perm
        );
    }
}
