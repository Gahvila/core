package net.gahvila.gahvilacore.music.engine.player;

/**
 * Convenience builder wrapper preserving 100% contract compatibility with existing code
 * calling BukkitSongPlayer.Builder.
 */
public final class BukkitSongPlayer {

    private BukkitSongPlayer() {}

    public static class Builder extends SongPlayer.Builder {
        public Builder() {
            super();
        }
    }
}
