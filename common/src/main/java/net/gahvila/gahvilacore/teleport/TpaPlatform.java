package net.gahvila.gahvilacore.teleport;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Platform bridge consumed by {@link TpaEngine}.
 */
public interface TpaPlatform {

    boolean isOnline(UUID uuid);

    @Nullable String getPlayerName(UUID uuid);

    boolean isTpaEnabled(UUID receiverUuid);

    boolean isTargetLocationSafe(UUID teleportingUuid, UUID destinationPlayerUuid);

    void teleportPlayerToPlayer(UUID teleportingUuid, UUID destinationPlayerUuid);

    void sendMessage(UUID uuid, Component message);

    void playRequestBell(UUID receiverUuid);

    void playTeleportAccepted(UUID teleportedUuid, UUID otherUuid);

    void playRequestDenied(UUID senderUuid);

    void scheduleDelayed(Runnable task, long delayTicks);
}
