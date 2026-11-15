package net.gahvila.gahvilacore.Music.engine.model;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * High-performance record representing a track/layer within an NBS song.
 */
public record Layer(
        int id,
        String name,
        boolean locked,
        byte volume,
        int panning,
        Map<Long, Note> notes
) {
    public static final int NEUTRAL_PANNING = 100;

    public String getName() {
        return name != null ? name : "";
    }

    public boolean isLocked() {
        return locked;
    }

    public byte getVolume() {
        return volume;
    }

    public int getPanning() {
        return panning;
    }

    public Note getNote(long tick) {
        return notes != null ? notes.get(tick) : null;
    }

    public Map<Long, Note> getNotes() {
        return notes != null ? Collections.unmodifiableMap(notes) : Collections.emptyMap();
    }

    public boolean isEmpty() {
        return notes == null || notes.isEmpty();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private int id = 0;
        private String name = "";
        private boolean locked = false;
        private byte volume = 100;
        private int panning = 100;
        private final Map<Long, Note> notes = new HashMap<>();

        public Builder id(int id) {
            this.id = id;
            return this;
        }

        public Builder name(String name) {
            this.name = name != null ? name : "";
            return this;
        }

        public Builder locked(boolean locked) {
            this.locked = locked;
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

        public Builder note(long tick, Note note) {
            if (note != null) {
                this.notes.put(tick, note);
            } else {
                this.notes.remove(tick);
            }
            return this;
        }

        public Layer build() {
            return new Layer(id, name, locked, volume, panning, Map.copyOf(notes));
        }
    }
}
