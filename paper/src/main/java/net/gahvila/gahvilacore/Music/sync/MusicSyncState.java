package net.gahvila.gahvilacore.Music.sync;

/**
 * Real-time music synchronization state for a player, updated via Velocity plugin messaging.
 * Maintains tempo, smoothed energy envelope, and rhythmic one-shots (bass kick, high accents).
 */
public class MusicSyncState {

    private volatile boolean playing = false;
    private volatile float tempo = 20.0f;
    private volatile float energy = 0.0f;
    private volatile boolean bassKick = false;
    private volatile boolean highAccent = false;
    private volatile float avgPitch = 1.0f;
    private volatile String songTitle = "";
    private volatile long lastUpdateMillis = System.currentTimeMillis();

    public boolean isPlaying() {
        return playing;
    }

    public void setPlaying(boolean playing) {
        this.playing = playing;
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

    public boolean isHighAccent() {
        return highAccent;
    }

    public void setHighAccent(boolean highAccent) {
        this.highAccent = highAccent;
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
}

