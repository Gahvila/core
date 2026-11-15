package net.gahvila.gahvilacore.Music.PlayerMusicBlocks;

import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

/**
 * Resolves permission-based limits and feature flags for Player MusicBlocks.
 */
public final class PlayerMusicBlockPermissions {

    public static final String PERMISSION_USE = "music.musicblock.use";
    public static final String PERMISSION_BYPASS = "music.musicblock.bypass";
    public static final String PERMISSION_ADMIN = "music.admin.musicblocks";
    public static final String PERMISSION_RAYTRACING = "music.musicblock.raytracing";
    public static final String PERMISSION_ACOUSTICS_ALIAS = "music.musicblock.acoustics";

    public static final String PREFIX_LIMIT = "music.musicblock.limit.";
    public static final String PREFIX_RANGE = "music.musicblock.range.";
    public static final String PREFIX_VOLUME = "music.musicblock.volume.";
    public static final String PREFIX_SONGS = "music.musicblock.songs.";

    public static final int DEFAULT_BLOCK_LIMIT = 1;
    public static final int DEFAULT_MAX_RANGE = 16;
    public static final int ABS_MAX_RANGE = 64;
    public static final int DEFAULT_MAX_VOLUME = 100;
    public static final int DEFAULT_MAX_SONGS = 10;

    private PlayerMusicBlockPermissions() {}

    public static boolean isAdmin(Player player) {
        if (player == null) return false;
        return player.isOp()
                || player.hasPermission(PERMISSION_ADMIN)
                || player.hasPermission(PERMISSION_BYPASS);
    }

    public static boolean canUse(Player player) {
        if (player == null) return false;
        return isAdmin(player) || player.hasPermission(PERMISSION_USE);
    }

    public static int getMaxBlocks(Player player) {
        if (player == null) return 0;
        if (isAdmin(player) || player.hasPermission(PREFIX_LIMIT + "unlimited") || player.hasPermission(PREFIX_LIMIT + "*")) {
            return Integer.MAX_VALUE;
        }
        int resolved = resolveHighestIntPermission(player, PREFIX_LIMIT, -1);
        if (resolved >= 0) {
            return resolved;
        }
        return canUse(player) ? DEFAULT_BLOCK_LIMIT : 0;
    }

    public static int getMaxRange(Player player) {
        if (player == null) return DEFAULT_MAX_RANGE;
        if (isAdmin(player) || player.hasPermission(PREFIX_RANGE + "unlimited") || player.hasPermission(PREFIX_RANGE + "*")) {
            return ABS_MAX_RANGE;
        }
        int resolved = resolveHighestIntPermission(player, PREFIX_RANGE, DEFAULT_MAX_RANGE);
        return Math.max(1, Math.min(ABS_MAX_RANGE, resolved));
    }

    public static int getMaxVolume(Player player) {
        if (player == null) return DEFAULT_MAX_VOLUME;
        if (isAdmin(player) || player.hasPermission(PREFIX_VOLUME + "*")) {
            return 100;
        }
        int resolved = resolveHighestIntPermission(player, PREFIX_VOLUME, DEFAULT_MAX_VOLUME);
        return Math.max(0, Math.min(100, resolved));
    }

    public static int getMaxPlaylistSize(Player player) {
        if (player == null) return DEFAULT_MAX_SONGS;
        if (isAdmin(player) || player.hasPermission(PREFIX_SONGS + "unlimited") || player.hasPermission(PREFIX_SONGS + "*")) {
            return Integer.MAX_VALUE;
        }
        int resolved = resolveHighestIntPermission(player, PREFIX_SONGS, DEFAULT_MAX_SONGS);
        return Math.max(1, resolved);
    }

    public static boolean canUseRaytracing(Player player) {
        if (player == null) return false;
        return isAdmin(player)
                || player.hasPermission(PERMISSION_RAYTRACING)
                || player.hasPermission(PERMISSION_ACOUSTICS_ALIAS);
    }

    private static int resolveHighestIntPermission(Player player, String prefix, int fallback) {
        int highest = -1;
        for (PermissionAttachmentInfo info : player.getEffectivePermissions()) {
            if (!info.getValue()) continue;
            String perm = info.getPermission().toLowerCase();
            if (!perm.startsWith(prefix)) continue;
            String suffix = perm.substring(prefix.length());
            try {
                int val = Integer.parseInt(suffix);
                if (val > highest) {
                    highest = val;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return highest >= 0 ? highest : fallback;
    }
}

