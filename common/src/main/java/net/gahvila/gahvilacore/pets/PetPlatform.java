package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.UUID;

/**
 * Platform-specific hooks required by {@link PetManagerCore} (implemented separately on Paper and Minestom).
 */
public interface PetPlatform {

    boolean isPlayerOnline(UUID uuid);

    boolean isPlayerEligibleForPet(UUID uuid);

    @Nullable PetOwnerSnapshot getOwnerSnapshot(UUID uuid);

    @Nullable ImpostorWorldView getWorldView(String worldKey);

    ImpostorPacketBackend getPacketBackend();

    boolean hasPermission(UUID uuid, String permissionNode);

    void runOnMainThread(Runnable task);

    @Nullable Path getDataDirectory();

    default @Nullable MusicSyncState getMusicSyncState(UUID uuid) {
        return null;
    }
}
