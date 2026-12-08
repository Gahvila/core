package net.gahvila.gahvilacore.music.musicblocks;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Shared permission node definitions and limit resolution logic for Player MusicBlocks.
 */
public final class PlayerMusicBlockPermissionSpec {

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

    private PlayerMusicBlockPermissionSpec() {}

    public static boolean isAdmin(@Nullable PermissionSubject subject) {
        if (subject == null) return false;
        return subject.isOp()
                || subject.hasPermission(PERMISSION_ADMIN)
                || subject.hasPermission(PERMISSION_BYPASS);
    }

    public static boolean canUse(@Nullable PermissionSubject subject) {
        if (subject == null) return false;
        return isAdmin(subject) || subject.hasPermission(PERMISSION_USE);
    }

    public static int getMaxBlocks(@Nullable PermissionSubject subject) {
        if (subject == null) return 0;
        if (isAdmin(subject)
                || subject.hasPermission(PREFIX_LIMIT + "unlimited")
                || subject.hasPermission(PREFIX_LIMIT + "*")) {
            return Integer.MAX_VALUE;
        }
        int resolved = resolveHighestIntPermission(subject, PREFIX_LIMIT, -1);
        if (resolved >= 0) {
            return resolved;
        }
        return canUse(subject) ? DEFAULT_BLOCK_LIMIT : 0;
    }

    public static int getMaxRange(@Nullable PermissionSubject subject) {
        if (subject == null) return DEFAULT_MAX_RANGE;
        if (isAdmin(subject)
                || subject.hasPermission(PREFIX_RANGE + "unlimited")
                || subject.hasPermission(PREFIX_RANGE + "*")) {
            return ABS_MAX_RANGE;
        }
        int resolved = resolveHighestIntPermission(subject, PREFIX_RANGE, DEFAULT_MAX_RANGE);
        return Math.max(1, Math.min(ABS_MAX_RANGE, resolved));
    }

    public static int getMaxVolume(@Nullable PermissionSubject subject) {
        if (subject == null) return DEFAULT_MAX_VOLUME;
        if (isAdmin(subject) || subject.hasPermission(PREFIX_VOLUME + "*")) {
            return 100;
        }
        int resolved = resolveHighestIntPermission(subject, PREFIX_VOLUME, DEFAULT_MAX_VOLUME);
        return Math.max(0, Math.min(100, resolved));
    }

    public static int getMaxPlaylistSize(@Nullable PermissionSubject subject) {
        if (subject == null) return DEFAULT_MAX_SONGS;
        if (isAdmin(subject)
                || subject.hasPermission(PREFIX_SONGS + "unlimited")
                || subject.hasPermission(PREFIX_SONGS + "*")) {
            return Integer.MAX_VALUE;
        }
        int resolved = resolveHighestIntPermission(subject, PREFIX_SONGS, DEFAULT_MAX_SONGS);
        return Math.max(1, resolved);
    }

    public static boolean canUseRaytracing(@Nullable PermissionSubject subject) {
        if (subject == null) return false;
        return isAdmin(subject)
                || subject.hasPermission(PERMISSION_RAYTRACING)
                || subject.hasPermission(PERMISSION_ACOUSTICS_ALIAS);
    }

    public static int resolveHighestIntPermission(PermissionSubject subject, String prefix, int fallback) {
        int highest = -1;
        Iterable<String> perms = subject.getEffectiveTruePermissions();
        if (perms != null) {
            for (String raw : perms) {
                if (raw == null) continue;
                String perm = raw.toLowerCase(Locale.ROOT);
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
        }
        return highest >= 0 ? highest : fallback;
    }
}
