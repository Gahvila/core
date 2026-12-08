package net.gahvila.gahvilacore.music.engine.model;

/**
 * High-performance immutable record representing a parsed NBS note.
 */
public record Note(
        int instrument,
        int key,
        byte volume,
        int panning,
        short pitch,
        boolean isCustomInstrument
) {
    public static final int NEUTRAL_PANNING = 100;
    public static final int MINIMUM_KEY = 0;
    public static final int MAXIMUM_KEY = 87;
    public static final int MINIMUM_VOLUME = 0;
    public static final int MAXIMUM_VOLUME = 100;

    public int getInstrument() {
        return instrument;
    }

    public boolean isCustomInstrument() {
        return isCustomInstrument;
    }

    public int getKey() {
        return key;
    }

    public byte getVolume() {
        return volume;
    }

    public int getPanning() {
        return panning;
    }

    public short getPitch() {
        return pitch;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private int instrument = 0;
        private int key = 45;
        private byte volume = 100;
        private int panning = 100;
        private short pitch = 0;
        private boolean isCustomInstrument = false;

        public Builder instrument(int instrument, boolean isCustomInstrument) {
            this.instrument = instrument;
            this.isCustomInstrument = isCustomInstrument;
            return this;
        }

        public Builder key(int key) {
            this.key = key;
            return this;
        }

        public Builder volume(byte volume) {
            this.volume = volume;
            return this;
        }

        public Builder panning(int panning) {
            this.panning = panning;
            return this;
        }

        public Builder pitch(short pitch) {
            this.pitch = pitch;
            return this;
        }

        public Note build() {
            return new Note(instrument, key, volume, panning, pitch, isCustomInstrument);
        }
    }
}
