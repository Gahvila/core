package net.gahvila.gahvilacore.music.musicblocks;

/**
 * Minimal platform-neutral permission view for resolving static and numeric permission nodes.
 */
public interface PermissionSubject {

    boolean isOp();

    boolean hasPermission(String permission);

    /**
     * Returns all effective permissions granted as {@code true} for this subject
     * (used to scan numeric suffixes such as {@code music.musicblock.limit.<n>}).
     */
    Iterable<String> getEffectiveTruePermissions();
}
