package net.gahvila.gahvilacore.music.engine.player;

import org.jetbrains.annotations.NotNull;

public record SoundLocation(@NotNull String world, double x, double y, double z) {}
