package net.gahvila.gahvilacore.music.playermusicblocks;

import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Paper adapter around {@link PlayerMusicBlockPermissionSpec}.
 */
public final class PlayerMusicBlockPermissions {

    public static final String PERMISSION_USE = PlayerMusicBlockPermissionSpec.PERMISSION_USE;
    public static final String PERMISSION_BYPASS = PlayerMusicBlockPermissionSpec.PERMISSION_BYPASS;
    public static final String PERMISSION_ADMIN = PlayerMusicBlockPermissionSpec.PERMISSION_ADMIN;
    public static final String PERMISSION_RAYTRACING = PlayerMusicBlockPermissionSpec.PERMISSION_RAYTRACING;
    public static final String PERMISSION_ACOUSTICS_ALIAS = PlayerMusicBlockPermissionSpec.PERMISSION_ACOUSTICS_ALIAS;

    public static final String PREFIX_LIMIT = PlayerMusicBlockPermissionSpec.PREFIX_LIMIT;
    public static final String PREFIX_RANGE = PlayerMusicBlockPermissionSpec.PREFIX_RANGE;
    public static final String PREFIX_VOLUME = PlayerMusicBlockPermissionSpec.PREFIX_VOLUME;
    public static final String PREFIX_SONGS = PlayerMusicBlockPermissionSpec.PREFIX_SONGS;

    public static final int DEFAULT_BLOCK_LIMIT = PlayerMusicBlockPermissionSpec.DEFAULT_BLOCK_LIMIT;
    public static final int DEFAULT_MAX_RANGE = PlayerMusicBlockPermissionSpec.DEFAULT_MAX_RANGE;
    public static final int ABS_MAX_RANGE = PlayerMusicBlockPermissionSpec.ABS_MAX_RANGE;
    public static final int DEFAULT_MAX_VOLUME = PlayerMusicBlockPermissionSpec.DEFAULT_MAX_VOLUME;
    public static final int DEFAULT_MAX_SONGS = PlayerMusicBlockPermissionSpec.DEFAULT_MAX_SONGS;

    private PlayerMusicBlockPermissions() {}

    public static PermissionSubject adapt(Player player) {
        if (player == null) return null;
        return new PermissionSubject() {
            @Override
            public boolean isOp() {
                return player.isOp();
            }

            @Override
            public boolean hasPermission(String permission) {
                return player.hasPermission(permission);
            }

            @Override
            public Iterable<String> getEffectiveTruePermissions() {
                List<String> perms = new ArrayList<>();
                for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
                    if (info.getValue()) {
                        perms.add(info.getPermission());
                    }
                }
                return perms;
            }
        };
    }

    public static boolean isAdmin(Player player) {
        return PlayerMusicBlockPermissionSpec.isAdmin(adapt(player));
    }

    public static boolean canUse(Player player) {
        return PlayerMusicBlockPermissionSpec.canUse(adapt(player));
    }

    public static int getMaxBlocks(Player player) {
        return PlayerMusicBlockPermissionSpec.getMaxBlocks(adapt(player));
    }

    public static int getMaxRange(Player player) {
        return PlayerMusicBlockPermissionSpec.getMaxRange(adapt(player));
    }

    public static int getMaxVolume(Player player) {
        return PlayerMusicBlockPermissionSpec.getMaxVolume(adapt(player));
    }

    public static int getMaxPlaylistSize(Player player) {
        return PlayerMusicBlockPermissionSpec.getMaxPlaylistSize(adapt(player));
    }

    public static boolean canUseRaytracing(Player player) {
        return PlayerMusicBlockPermissionSpec.canUseRaytracing(adapt(player));
    }
}
