package net.gahvila.gahvilacore.punish;

import java.util.UUID;

public record PlayerIpRecord(
        UUID uuid,
        String ip,
        String username,
        long firstSeen,
        long lastSeen
) {}
