package net.gahvila.gahvilacore.music.engine.gmus;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Polyphonic track definition in a GMUS v1 song.
 * Unlike NBS layers, a GMUS track may contain arbitrary simultaneous polyphony.
 */
public record GmusTrack(
        int id,
        @NotNull String name,
        @NotNull GmusRole role,
        float volume,
        int pan,
        int priority,
        int chokeGroup,
        boolean muted,
        boolean lowPriority,
        @Nullable SpatialPosition3D position3D
) {
    public static final int FLAG_MUTED = 1 << 0;
    public static final int FLAG_LOW_PRIORITY = 1 << 1;
    public static final int FLAG_HAS_3D_POSITION = 1 << 2;
    public static final int FLAG_3D_WORLD_LOCKED = 1 << 3;

    public GmusTrack(
            int id,
            @NotNull String name,
            @NotNull GmusRole role,
            float volume,
            int pan,
            int priority,
            int chokeGroup,
            boolean muted,
            boolean lowPriority
    ) {
        this(id, name, role, volume, pan, priority, chokeGroup, muted, lowPriority, null);
    }

    public GmusTrack {
        name = name != null ? name : ("Track " + id);
        role = role != null ? role : GmusRole.MELODY;
        volume = Math.max(0.0f, Math.min(2.0f, volume));
        pan = Math.max(-100, Math.min(100, pan));
        priority = Math.max(0, Math.min(255, priority));
        chokeGroup = Math.max(0, Math.min(255, chokeGroup));
    }

    public boolean has3DPosition() {
        return position3D != null;
    }

    public boolean is3DWorldLocked() {
        return position3D != null && position3D.worldLocked();
    }
}
