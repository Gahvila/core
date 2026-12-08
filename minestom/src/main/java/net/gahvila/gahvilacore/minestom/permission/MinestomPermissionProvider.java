package net.gahvila.gahvilacore.minestom.permission;

import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.minestom.server.command.CommandSender;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.UUID;

/**
 * Pluggable permission and metadata provider for Minestom commands, Player MusicBlock limits,
 * and host server integrations.
 *
 * <p>{@link #defaultProvider()} returns a shared {@link MinestomPermissionService} that
 * automatically attaches to LuckPerms-Minestom when present (respecting active contexts and
 * explicit negations) and falls back cleanly to operator permission level / console when absent.</p>
 */
public interface MinestomPermissionProvider {

    boolean isOp(CommandSender sender);

    boolean hasPermission(CommandSender sender, String permission);

    /**
     * Performs a tri-state permission lookup distinguishing explicit grants ({@link PermissionResult#TRUE}),
     * explicit negations ({@link PermissionResult#FALSE}), and unset nodes ({@link PermissionResult#UNDEFINED}).
     */
    default PermissionResult checkPermission(CommandSender sender, String permission) {
        return hasPermission(sender, permission) ? PermissionResult.TRUE : PermissionResult.UNDEFINED;
    }

    /**
     * Performs a tri-state permission lookup by {@link UUID} (e.g. during pre-login or for offline lookups).
     */
    default PermissionResult checkPermission(UUID uuid, String permission) {
        return PermissionResult.UNDEFINED;
    }

    /**
     * Checks a permission by {@link UUID}.
     */
    default boolean hasPermission(UUID uuid, String permission) {
        return checkPermission(uuid, permission) == PermissionResult.TRUE;
    }

    /**
     * Checks a permission by {@link UUID} and optional username (allowing config-based admin matching).
     */
    default boolean hasPermission(UUID uuid, @Nullable String username, String permission) {
        return hasPermission(uuid, permission);
    }

    /**
     * Returns {@code true} if the permission node is explicitly set (either {@code true} or {@code false})
     * for {@code sender}, rather than merely inherited via OP fallback.
     */
    default boolean isPermissionSet(CommandSender sender, String permission) {
        return checkPermission(sender, permission).isDefined();
    }

    default Iterable<String> getEffectiveTruePermissions(Player player) {
        return Collections.emptyList();
    }

    default Iterable<String> getEffectiveTruePermissions(UUID uuid) {
        return Collections.emptyList();
    }

    default @Nullable String getPrefix(Player player) {
        return null;
    }

    default @Nullable String getSuffix(Player player) {
        return null;
    }

    default @Nullable String getPrimaryGroup(Player player) {
        return null;
    }

    default @Nullable String getMetaValue(Player player, String key) {
        return null;
    }

    default boolean isInGroup(Player player, String groupName) {
        return false;
    }

    default boolean isLuckPermsAvailable() {
        return false;
    }

    default PermissionSubject toSubject(@Nullable Player player) {
        if (player == null) {
            return EMPTY_SUBJECT;
        }
        return new PermissionSubject() {
            @Override
            public boolean isOp() {
                return MinestomPermissionProvider.this.isOp(player);
            }

            @Override
            public boolean hasPermission(String permission) {
                return MinestomPermissionProvider.this.hasPermission(player, permission);
            }

            @Override
            public Iterable<String> getEffectiveTruePermissions() {
                return MinestomPermissionProvider.this.getEffectiveTruePermissions(player);
            }
        };
    }

    PermissionSubject EMPTY_SUBJECT = new PermissionSubject() {
        @Override public boolean isOp() { return false; }
        @Override public boolean hasPermission(String permission) { return false; }
        @Override public Iterable<String> getEffectiveTruePermissions() { return Collections.emptyList(); }
    };

    static MinestomPermissionProvider defaultProvider() {
        return MinestomPermissionService.sharedDefault();
    }
}
