package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Pluggable protection and audibility hook for Minestom Player MusicBlocks
 * (analogous to Paper's {@code MusicBlockProtectionHook} for PlotSquared/CrashClaim/WorldGuard).
 */
public interface MinestomMusicBlockProtectionHook {

    default boolean canBuildAt(Player player, Instance instance, int x, int y, int z) {
        return player != null && instance != null;
    }

    default boolean canManageBlock(
            Player player,
            UUID ownerUuid,
            @Nullable Instance instance,
            int x, int y, int z,
            MinestomPermissionProvider permissions
    ) {
        if (player == null || ownerUuid == null) return false;
        return ownerUuid.equals(player.getUuid())
                || PlayerMusicBlockPermissionSpec.isAdmin(permissions.toSubject(player));
    }

    default boolean canHearInPlot(Player listener, Instance blockInstance, int x, int y, int z) {
        return listener != null && blockInstance != null && blockInstance.equals(listener.getInstance());
    }

    static MinestomMusicBlockProtectionHook allowAll() {
        return new MinestomMusicBlockProtectionHook() {};
    }
}
