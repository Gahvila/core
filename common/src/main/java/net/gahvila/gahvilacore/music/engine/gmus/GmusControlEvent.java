package net.gahvila.gahvilacore.music.engine.gmus;

/**
 * Explicit stop / voice-control event on a GMUS v1 timeline.
 */
public record GmusControlEvent(
        long timeUs,
        int action,
        int targetId
) {
    public static final int ACTION_STOP_ALL = 0;
    public static final int ACTION_STOP_TRACK = 1;
    public static final int ACTION_STOP_CHOKE_GROUP = 2;

    public GmusControlEvent {
        timeUs = Math.max(0L, timeUs);
        targetId = Math.max(0, targetId);
    }
}
