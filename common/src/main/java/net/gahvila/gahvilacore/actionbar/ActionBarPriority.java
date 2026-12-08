package net.gahvila.gahvilacore.actionbar;

/**
 * Priority tiers for managed ActionBar slots.
 * <p>
 * Higher weights render first (on Line 1 when GahvilaPack's dual-line shader is active,
 * or exclusively on single-line clients).
 */
public enum ActionBarPriority {
    BACKGROUND(0),
    LOW(10),
    NORMAL(20),
    HIGH(30),
    LYRICS(40),
    CRITICAL(50);

    private final int weight;

    ActionBarPriority(int weight) {
        this.weight = weight;
    }

    public int weight() {
        return weight;
    }

    public static ActionBarPriority fromOrdinal(int ordinal) {
        ActionBarPriority[] values = values();
        if (ordinal < 0 || ordinal >= values.length) {
            return NORMAL;
        }
        return values[ordinal];
    }
}
