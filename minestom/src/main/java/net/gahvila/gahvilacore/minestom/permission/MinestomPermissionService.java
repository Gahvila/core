package net.gahvila.gahvilacore.minestom.permission;

import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandSender;
import net.minestom.server.command.ConsoleSender;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Default {@link MinestomPermissionProvider} backed by {@link MinestomLuckPermsBridge}
 * with configurable fallback to Minestom operator permission level and static admin usernames/UUIDs.
 *
 * <p>Evaluation order for players:
 * <ol>
 *   <li>{@link ConsoleSender} always evaluates to {@link PermissionResult#TRUE}.</li>
 *   <li>LuckPerms tri-state lookup: explicit {@code TRUE} grants, explicit {@code FALSE} denies
 *       (overriding OP/admin fallback), {@code UNDEFINED} continues to fallback.</li>
 *   <li>Configured {@code defaultPermissions} (if any) grant matching nodes.</li>
 *   <li>If {@code opFallback} is enabled and the sender is an OP ({@code permissionLevel >= opPermissionLevel})
 *       or listed in {@code admins}, the permission is granted.</li>
 * </ol></p>
 */
public final class MinestomPermissionService implements MinestomPermissionProvider {

    public static final int DEFAULT_OP_PERMISSION_LEVEL = 2;

    private static volatile @Nullable MinestomPermissionService sharedDefault;

    private final MinestomLuckPermsBridge luckPerms;
    private final Set<String> adminsLower = ConcurrentHashMap.newKeySet();
    private final Set<String> defaultPermissionsLower = ConcurrentHashMap.newKeySet();
    private final int opPermissionLevel;
    private final boolean opFallback;

    public MinestomPermissionService(
            @Nullable MinestomLuckPermsBridge luckPerms,
            @Nullable Collection<String> admins,
            int opPermissionLevel,
            boolean opFallback,
            @Nullable Collection<String> defaultPermissions
    ) {
        this.luckPerms = luckPerms != null ? luckPerms : MinestomLuckPermsBridge.noop();
        this.opPermissionLevel = Math.max(1, opPermissionLevel);
        this.opFallback = opFallback;
        if (admins != null) {
            for (String entry : admins) {
                addAdmin(entry);
            }
        }
        if (defaultPermissions != null) {
            for (String perm : defaultPermissions) {
                addDefaultPermission(perm);
            }
        }
    }

    public static MinestomPermissionService sharedDefault() {
        MinestomPermissionService current = sharedDefault;
        if (current != null) {
            return current;
        }
        synchronized (MinestomPermissionService.class) {
            if (sharedDefault == null) {
                MinestomLuckPermsBridge bridge = MinestomLuckPermsBridge.createAttachOnly(
                        null, null, false, null
                );
                sharedDefault = new MinestomPermissionService(
                        bridge,
                        Collections.emptyList(),
                        DEFAULT_OP_PERMISSION_LEVEL,
                        true,
                        Collections.emptyList()
                );
            }
            return sharedDefault;
        }
    }

    public MinestomLuckPermsBridge getLuckPerms() {
        return luckPerms;
    }

    public int getOpPermissionLevel() {
        return opPermissionLevel;
    }

    public boolean isOpFallback() {
        return opFallback;
    }

    public void addAdmin(@Nullable String nameOrUuid) {
        if (nameOrUuid != null && !nameOrUuid.isBlank()) {
            adminsLower.add(nameOrUuid.trim().toLowerCase(Locale.ROOT));
        }
    }

    public boolean removeAdmin(@Nullable String nameOrUuid) {
        if (nameOrUuid == null || nameOrUuid.isBlank()) {
            return false;
        }
        return adminsLower.remove(nameOrUuid.trim().toLowerCase(Locale.ROOT));
    }

    public Set<String> getAdmins() {
        return Set.copyOf(adminsLower);
    }

    public void addDefaultPermission(@Nullable String permission) {
        if (permission != null && !permission.isBlank()) {
            defaultPermissionsLower.add(permission.trim().toLowerCase(Locale.ROOT));
        }
    }

    public boolean removeDefaultPermission(@Nullable String permission) {
        if (permission == null || permission.isBlank()) {
            return false;
        }
        return defaultPermissionsLower.remove(permission.trim().toLowerCase(Locale.ROOT));
    }

    public Set<String> getDefaultPermissions() {
        return Set.copyOf(defaultPermissionsLower);
    }

    public boolean isConfigAdmin(@Nullable UUID uuid, @Nullable String username) {
        if (adminsLower.isEmpty()) {
            return false;
        }
        if (username != null && adminsLower.contains(username.toLowerCase(Locale.ROOT))) {
            return true;
        }
        return uuid != null && adminsLower.contains(uuid.toString().toLowerCase(Locale.ROOT));
    }

    @Override
    public boolean isOp(CommandSender sender) {
        if (sender instanceof ConsoleSender) {
            return true;
        }
        if (sender instanceof Player player) {
            return player.getPermissionLevel() >= opPermissionLevel
                    || isConfigAdmin(player.getUuid(), player.getUsername());
        }
        return false;
    }

    @Override
    public PermissionResult checkPermission(CommandSender sender, String permission) {
        if (sender == null || permission == null || permission.isBlank()) {
            return PermissionResult.UNDEFINED;
        }
        if (sender instanceof ConsoleSender) {
            return PermissionResult.TRUE;
        }
        if (sender instanceof Player player) {
            PermissionResult lp = luckPerms.checkPermission(player, permission);
            if (lp != PermissionResult.UNDEFINED) {
                return lp;
            }
            if (!defaultPermissionsLower.isEmpty()
                    && defaultPermissionsLower.contains(permission.toLowerCase(Locale.ROOT))) {
                return PermissionResult.TRUE;
            }
        }
        return PermissionResult.UNDEFINED;
    }

    @Override
    public boolean hasPermission(CommandSender sender, String permission) {
        if (sender == null || permission == null || permission.isBlank()) {
            return false;
        }
        if (sender instanceof ConsoleSender) {
            return true;
        }
        PermissionResult result = checkPermission(sender, permission);
        if (result == PermissionResult.TRUE) {
            return true;
        }
        if (result == PermissionResult.FALSE) {
            return false;
        }
        return opFallback && isOp(sender);
    }

    @Override
    public PermissionResult checkPermission(UUID uuid, String permission) {
        if (uuid == null || permission == null || permission.isBlank()) {
            return PermissionResult.UNDEFINED;
        }
        PermissionResult lp = luckPerms.checkPermission(uuid, permission);
        if (lp != PermissionResult.UNDEFINED) {
            return lp;
        }
        if (!defaultPermissionsLower.isEmpty()
                && defaultPermissionsLower.contains(permission.toLowerCase(Locale.ROOT))) {
            return PermissionResult.TRUE;
        }
        return PermissionResult.UNDEFINED;
    }

    @Override
    public boolean hasPermission(UUID uuid, @Nullable String username, String permission) {
        if (uuid == null || permission == null || permission.isBlank()) {
            return false;
        }
        PermissionResult result = checkPermission(uuid, permission);
        if (result == PermissionResult.TRUE) {
            return true;
        }
        if (result == PermissionResult.FALSE) {
            return false;
        }
        if (!opFallback) {
            return false;
        }
        if (isConfigAdmin(uuid, username)) {
            return true;
        }
        if (MinecraftServer.isStarted()) {
            Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (online != null) {
                return isOp(online);
            }
        }
        return false;
    }

    @Override
    public boolean hasPermission(UUID uuid, String permission) {
        return hasPermission(uuid, null, permission);
    }

    @Override
    public Iterable<String> getEffectiveTruePermissions(Player player) {
        if (player == null) {
            return Collections.emptyList();
        }
        Iterable<String> lpPerms = luckPerms.getEffectiveTruePermissions(player);
        if (defaultPermissionsLower.isEmpty()) {
            return lpPerms;
        }
        Set<String> merged = new LinkedHashSet<>();
        for (String p : lpPerms) {
            merged.add(p);
        }
        merged.addAll(defaultPermissionsLower);
        return merged;
    }

    @Override
    public Iterable<String> getEffectiveTruePermissions(UUID uuid) {
        if (uuid == null) {
            return Collections.emptyList();
        }
        Iterable<String> lpPerms = luckPerms.getEffectiveTruePermissions(uuid);
        if (defaultPermissionsLower.isEmpty()) {
            return lpPerms;
        }
        Set<String> merged = new LinkedHashSet<>();
        for (String p : lpPerms) {
            merged.add(p);
        }
        merged.addAll(defaultPermissionsLower);
        return merged;
    }

    @Override
    public PermissionSubject toSubject(@Nullable Player player) {
        if (player == null) {
            return EMPTY_SUBJECT;
        }
        return new PermissionSubject() {
            @Override
            public boolean isOp() {
                if (!opFallback || !MinestomPermissionService.this.isOp(player)) {
                    return false;
                }
                // Respect explicit LuckPerms negation of music admin/bypass nodes even for OPs
                return checkPermission(player, PlayerMusicBlockPermissionSpec.PERMISSION_ADMIN) != PermissionResult.FALSE
                        && checkPermission(player, PlayerMusicBlockPermissionSpec.PERMISSION_BYPASS) != PermissionResult.FALSE;
            }

            @Override
            public boolean hasPermission(String permission) {
                return MinestomPermissionService.this.hasPermission(player, permission);
            }

            @Override
            public Iterable<String> getEffectiveTruePermissions() {
                return MinestomPermissionService.this.getEffectiveTruePermissions(player);
            }
        };
    }

    @Override
    public @Nullable String getPrefix(Player player) {
        return luckPerms.getPrefix(player);
    }

    @Override
    public @Nullable String getSuffix(Player player) {
        return luckPerms.getSuffix(player);
    }

    @Override
    public @Nullable String getPrimaryGroup(Player player) {
        return luckPerms.getPrimaryGroup(player);
    }

    @Override
    public @Nullable String getMetaValue(Player player, String key) {
        return luckPerms.getMetaValue(player, key);
    }

    @Override
    public boolean isInGroup(Player player, String groupName) {
        return luckPerms.isInGroup(player, groupName);
    }

    @Override
    public boolean isLuckPermsAvailable() {
        return luckPerms.isAvailable();
    }

    public void cleanupPreLoginUser(UUID uuid) {
        luckPerms.cleanupPreLoginUser(uuid);
    }

    public void refreshCommands(@Nullable Player player) {
        if (player != null && player.isOnline()) {
            player.refreshCommands();
        }
    }

    public void refreshAllCommands() {
        if (!MinecraftServer.isStarted()) {
            return;
        }
        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            if (player.isOnline()) {
                player.refreshCommands();
            }
        }
    }

    public void shutdown() {
        luckPerms.shutdown();
    }
}
