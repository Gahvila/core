package net.gahvila.gahvilacore.actionbar;

/**
 * Ownership scope for an ActionBar slot. {@link #BACKEND} slots are automatically cleared on the proxy
 * whenever a player switches backend servers.
 */
public enum ActionBarScope {
    PROXY,
    BACKEND
}
