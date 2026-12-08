package net.gahvila.gahvilacore.minestom.permission;

/**
 * Tri-state permission lookup result matching LuckPerms's {@code Tristate} without exposing
 * {@code net.luckperms.*} types on GahvilaCore's public Minestom API boundary.
 */
public enum PermissionResult {
    TRUE,
    FALSE,
    UNDEFINED;

    public boolean asBoolean() {
        return this == TRUE;
    }

    public boolean isDefined() {
        return this != UNDEFINED;
    }
}
