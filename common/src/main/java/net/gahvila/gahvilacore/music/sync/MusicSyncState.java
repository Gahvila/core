package net.gahvila.gahvilacore.music.sync;

/**
 * Real-time music synchronization state for a player, updated via Velocity plugin messaging.
 * Maintains tempo, smoothed energy envelope, and rhythmic one-shots (bass kick, high accents).
 */
public class MusicSyncState {

    public static final int SPECTRUM_BANDS = MusicSpectrumMath.SPECTRUM_BANDS;

    // Balanced frequency-dependent per-tick decay (clean drops between beats without twitching)
    private static final float[] BAND_DECAY = {
            0.74f, 0.73f, 0.72f, 0.71f, 0.70f, 0.69f, 0.68f, 0.67f
    };

    private volatile boolean playing = false;
    private volatile boolean speakerActive = false;
    private volatile float tempo = 20.0f;
    private volatile float energy = 0.0f;
    private volatile boolean bassKick = false;
    private volatile boolean highAccent = false;
    private volatile long lastBassKickMillis = 0L;
    private volatile long lastHighAccentMillis = 0L;
    private volatile float avgPitch = 1.0f;
    private volatile String songTitle = "";
    private volatile long lastUpdateMillis = System.currentTimeMillis();
    private final float[] spectrumBands = new float[SPECTRUM_BANDS];

    public boolean isPlaying() {
        return playing;
    }

    public void setPlaying(boolean playing) {
        this.playing = playing;
    }

    public boolean isSpeakerActive() {
        return speakerActive;
    }

    public void setSpeakerActive(boolean speakerActive) {
        this.speakerActive = speakerActive;
    }

    public float getTempo() {
        return tempo;
    }

    public void setTempo(float tempo) {
        this.tempo = tempo;
    }

    public float getEnergy() {
        return energy;
    }

    public void setEnergy(float energy) {
        this.energy = energy;
    }

    public boolean isBassKick() {
        return bassKick;
    }

    public void setBassKick(boolean bassKick) {
        this.bassKick = bassKick;
    }

    public long getLastBassKickMillis() {
        return lastBassKickMillis;
    }

    public void markBassKick(long nowMillis) {
        this.lastBassKickMillis = nowMillis;
    }

    public boolean isHighAccent() {
        return highAccent;
    }

    public void setHighAccent(boolean highAccent) {
        this.highAccent = highAccent;
    }

    public long getLastHighAccentMillis() {
        return lastHighAccentMillis;
    }

    public void markHighAccent(long nowMillis) {
        this.lastHighAccentMillis = nowMillis;
    }

    public float getAvgPitch() {
        return avgPitch;
    }

    public void setAvgPitch(float avgPitch) {
        this.avgPitch = avgPitch;
    }

    public String getSongTitle() {
        return songTitle;
    }

    public void setSongTitle(String songTitle) {
        this.songTitle = songTitle;
    }

    public long getLastUpdateMillis() {
        return lastUpdateMillis;
    }

    public void touch() {
        this.lastUpdateMillis = System.currentTimeMillis();
    }

    /**
     * Smooth exponential bass-kick envelope in {@code [0, 1]} based on {@code lastBassKickMillis}.
     * Resilient to tick-ordering differences between Paper and Minestom.
     */
    public float getBassKickEnvelope(long nowMillis) {
        if (!playing) return 0.0f;
        if (bassKick) return 1.0f;
        long last = lastBassKickMillis;
        if (last <= 0L) return 0.0f;
        long dt = nowMillis - last;
        if (dt <= 0L) return 1.0f;
        if (dt >= 380L) return 0.0f;
        return (float) Math.exp(-dt / 120.0);
    }

    /**
     * Smooth exponential high-accent envelope in {@code [0, 1]} based on {@code lastHighAccentMillis}.
     */
    public float getHighAccentEnvelope(long nowMillis) {
        if (!playing) return 0.0f;
        if (highAccent) return 1.0f;
        long last = lastHighAccentMillis;
        if (last <= 0L) return 0.0f;
        long dt = nowMillis - last;
        if (dt <= 0L) return 1.0f;
        if (dt >= 300L) return 0.0f;
        return (float) Math.exp(-dt / 95.0);
    }

    public synchronized float getSpectrumBand(int index) {
        if (index < 0 || index >= SPECTRUM_BANDS) return 0.0f;
        return spectrumBands[index];
    }

    public synchronized void copySpectrumBands(float[] dest) {
        if (dest == null) return;
        int len = Math.min(dest.length, SPECTRUM_BANDS);
        System.arraycopy(spectrumBands, 0, dest, 0, len);
    }

    public synchronized void mergeSpectrumBand(int index, float value) {
        if (index < 0 || index >= SPECTRUM_BANDS) return;
        float clamped = Math.max(0.0f, Math.min(1.0f, value));
        if (clamped > spectrumBands[index]) {
            spectrumBands[index] = clamped;
        }
    }

    public synchronized void decaySpectrumBands() {
        for (int i = 0; i < SPECTRUM_BANDS; i++) {
            float v = spectrumBands[i] * BAND_DECAY[i];
            spectrumBands[i] = v > 0.004f ? v : 0.0f;
        }
    }

    public synchronized void clearSpectrumBands() {
        for (int i = 0; i < SPECTRUM_BANDS; i++) {
            spectrumBands[i] = 0.0f;
        }
    }
}
