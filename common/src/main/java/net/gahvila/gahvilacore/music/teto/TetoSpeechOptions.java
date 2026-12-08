package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.kyori.adventure.sound.Sound;

import java.util.Objects;

/**
 * Immutable configuration options for Kasane Teto Finnish speech playback.
 */
public final class TetoSpeechOptions {

    public static final int DEFAULT_MAX_TEXT_LENGTH = 250;
    public static final double DEFAULT_RANGE = 24.0;

    private static final TetoSpeechOptions DEFAULTS = builder().build();
    private static final TetoSpeechOptions CONCURRENT = builder().interruptPrevious(false).build();

    private final float volume;
    private final float pitchMultiplier;
    private final float speed;
    private final Sound.Source soundSource;
    private final double range;
    private final boolean interruptPrevious;
    private final int maxTextLength;
    private final boolean requireGahvilaPack;

    private TetoSpeechOptions(Builder builder) {
        this.volume = builder.volume;
        this.pitchMultiplier = builder.pitchMultiplier;
        this.speed = builder.speed;
        this.soundSource = builder.soundSource;
        this.range = builder.range;
        this.interruptPrevious = builder.interruptPrevious;
        this.maxTextLength = builder.maxTextLength;
        this.requireGahvilaPack = builder.requireGahvilaPack;
    }

    public static TetoSpeechOptions defaults() {
        return DEFAULTS;
    }

    public static TetoSpeechOptions concurrent() {
        return CONCURRENT;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder(this);
    }

    public float volume() {
        return volume;
    }

    public float pitchMultiplier() {
        return pitchMultiplier;
    }

    public float speed() {
        return speed;
    }

    public Sound.Source soundSource() {
        return soundSource;
    }

    public double range() {
        return range;
    }

    public boolean interruptPrevious() {
        return interruptPrevious;
    }

    public int maxTextLength() {
        return maxTextLength;
    }

    public boolean requireGahvilaPack() {
        return requireGahvilaPack;
    }

    public static Sound.Source toAdventureSource(SoundCategory category) {
        if (category == null) {
            return Sound.Source.VOICE;
        }
        return switch (category) {
            case MASTER -> Sound.Source.MASTER;
            case MUSIC -> Sound.Source.MUSIC;
            case RECORDS -> Sound.Source.RECORD;
            case WEATHER -> Sound.Source.WEATHER;
            case BLOCKS -> Sound.Source.BLOCK;
            case HOSTILE -> Sound.Source.HOSTILE;
            case NEUTRAL -> Sound.Source.NEUTRAL;
            case PLAYERS -> Sound.Source.PLAYER;
            case AMBIENT -> Sound.Source.AMBIENT;
            case VOICE -> Sound.Source.VOICE;
        };
    }

    public static final class Builder {
        private float volume = 1.0f;
        private float pitchMultiplier = 1.0f;
        private float speed = 1.0f;
        private Sound.Source soundSource = Sound.Source.VOICE;
        private double range = DEFAULT_RANGE;
        private boolean interruptPrevious = true;
        private int maxTextLength = DEFAULT_MAX_TEXT_LENGTH;
        private boolean requireGahvilaPack = false;

        private Builder() {}

        private Builder(TetoSpeechOptions source) {
            this.volume = source.volume;
            this.pitchMultiplier = source.pitchMultiplier;
            this.speed = source.speed;
            this.soundSource = source.soundSource;
            this.range = source.range;
            this.interruptPrevious = source.interruptPrevious;
            this.maxTextLength = source.maxTextLength;
            this.requireGahvilaPack = source.requireGahvilaPack;
        }

        public Builder volume(float volume) {
            this.volume = Math.max(0.0f, volume);
            return this;
        }

        public Builder pitchMultiplier(float pitchMultiplier) {
            this.pitchMultiplier = FinnishPhonemizer.clampPitch(pitchMultiplier);
            return this;
        }

        public Builder speed(float speed) {
            this.speed = Math.max(0.25f, Math.min(3.0f, speed));
            return this;
        }

        public Builder soundSource(Sound.Source soundSource) {
            this.soundSource = Objects.requireNonNull(soundSource, "soundSource");
            return this;
        }

        public Builder soundCategory(SoundCategory soundCategory) {
            Objects.requireNonNull(soundCategory, "soundCategory");
            this.soundSource = toAdventureSource(soundCategory);
            return this;
        }

        public Builder range(double range) {
            this.range = range;
            return this;
        }

        public Builder interruptPrevious(boolean interruptPrevious) {
            this.interruptPrevious = interruptPrevious;
            return this;
        }

        public Builder maxTextLength(int maxTextLength) {
            this.maxTextLength = Math.max(1, Math.min(2000, maxTextLength));
            return this;
        }

        public Builder requireGahvilaPack(boolean requireGahvilaPack) {
            this.requireGahvilaPack = requireGahvilaPack;
            return this;
        }

        public TetoSpeechOptions build() {
            return new TetoSpeechOptions(this);
        }
    }
}
