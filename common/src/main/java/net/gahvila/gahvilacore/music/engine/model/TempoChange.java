package net.gahvila.gahvilacore.music.engine.model;

/**
 * Record representing a dynamic tempo change event at a specific song tick.
 */
public record TempoChange(
        long tick,
        float tempo
) {}
