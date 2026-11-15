package net.gahvila.gahvilacore.Music.engine.model;

/**
 * Record representing a custom or functional instrument defined in an NBS file.
 */
public record CustomInstrument(
        int id,
        String name,
        String soundFile,
        byte soundKey,
        boolean pressPianoKey
) {
    public static final String TEMPO_CHANGER_NAME = "Tempo Changer";
    public static final String SOUND_STOPPER_NAME = "Sound Stopper";

    public String getName() {
        return name;
    }

    public String getSoundFile() {
        return soundFile;
    }

    public String getFileName() {
        return soundFile;
    }

    public int getKey() {
        return soundKey & 0xFF;
    }

    public byte getSoundKey() {
        return soundKey;
    }

    public boolean shouldPressKey() {
        return pressPianoKey;
    }

    public boolean isTempoChanger() {
        if (name == null) return false;
        return name.equalsIgnoreCase(TEMPO_CHANGER_NAME)
                || name.replace("_", " ").equalsIgnoreCase(TEMPO_CHANGER_NAME)
                || name.equalsIgnoreCase("tempochanger");
    }

    public boolean isSoundStopper() {
        if (name == null) return false;
        return name.equalsIgnoreCase(SOUND_STOPPER_NAME)
                || name.replace("_", " ").equalsIgnoreCase(SOUND_STOPPER_NAME)
                || name.equalsIgnoreCase("soundstopper");
    }
}
