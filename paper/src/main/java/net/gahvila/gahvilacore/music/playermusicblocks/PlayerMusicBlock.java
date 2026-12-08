package net.gahvila.gahvilacore.music.playermusicblocks;

import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Paper view wrapper around {@link PlayerMusicBlockCore}.
 */
public class PlayerMusicBlock {

    public static final long UNLOAD_GRACE_PERIOD_MS = PlayerMusicBlockCore.UNLOAD_GRACE_PERIOD_MS;

    private final PlayerMusicBlockCore core;

    public PlayerMusicBlock(PlayerMusicBlockCore core) {
        this.core = core;
    }

    public PlayerMusicBlockCore getCore() {
        return core;
    }

    public Location resolveLocation() {
        String worldName = core.getWorldName();
        World world = worldName != null ? Bukkit.getWorld(worldName) : null;
        return world != null ? new Location(world, core.getBlockX(), core.getBlockY(), core.getBlockZ()) : null;
    }

    public List<Song> resolvePlaylist() { return core.resolvePlaylist(); }
    public boolean canLoad() { return core.canLoad(); }
    public boolean loadAndPlay() { return core.loadAndPlay(); }
    public void unload() { core.unload(); }
    public void setPaused(boolean paused) { core.setPaused(paused); }
    public boolean skipSong() { return core.skipSong(); }
    public void playSongNow(String songTitle) { core.playSongNow(songTitle); }

    public void setLocation(Location newLocation) {
        if (newLocation != null && newLocation.getWorld() != null) {
            core.setPosition(
                    newLocation.getWorld().getName(),
                    newLocation.getBlockX(),
                    newLocation.getBlockY(),
                    newLocation.getBlockZ()
            );
        }
    }

    public void setRange(int range) { core.setRange(range); }
    public void setVolume(int volume) { core.setVolume(volume); }
    public void setAcoustics(boolean acoustics) { core.setAcoustics(acoustics); }
    public void setParticlesEnabled(boolean particlesEnabled) { core.setParticlesEnabled(particlesEnabled); }
    public void setDirectional(boolean directional) { core.setDirectional(directional); }
    public void setShuffle(boolean shuffle) { core.setShuffle(shuffle); }
    public boolean addSong(String songTitle) { return core.addSong(songTitle); }
    public boolean removeSong(String songTitle) { return core.removeSong(songTitle); }
    public void reloadAfterSongsRefresh() { core.reloadAfterSongsRefresh(); }

    public UUID getOwnerUuid() { return core.getOwnerUuid(); }
    public int getId() { return core.getId(); }
    public String getOwnerName() { return core.getOwnerName(); }
    public void setOwnerName(String ownerName) { core.setOwnerName(ownerName); }
    public String getDisplayLabel() { return core.getDisplayLabel(); }
    public String getWorldName() { return core.getWorldName(); }
    public int getBlockX() { return core.getBlockX(); }
    public int getBlockY() { return core.getBlockY(); }
    public int getBlockZ() { return core.getBlockZ(); }
    public Location getBlockLocation() { return resolveLocation(); }
    public List<String> getSongTitles() { return core.getSongTitles(); }
    public List<String> getMissingSongs() { return core.getMissingSongs(); }
    public int getRange() { return core.getRange(); }
    public int getVolume() { return core.getVolume(); }
    public boolean isAcoustics() { return core.isAcoustics(); }
    public boolean isShuffle() { return core.isShuffle(); }
    public boolean isParticlesEnabled() { return core.isParticlesEnabled(); }
    public boolean isDirectional() { return core.isDirectional(); }
    public boolean isPaused() { return core.isPaused(); }
    public boolean isLoaded() { return core.isLoaded(); }
    public String getEffectiveCurrentSongTitle() { return core.getEffectiveCurrentSongTitle(); }
    public long getEffectiveCurrentTick() { return core.getEffectiveCurrentTick(); }
    public String getCurrentSongTitle() { return core.getCurrentSongTitle(); }
    public long getCurrentTick() { return core.getCurrentTick(); }
    public int getActiveListenerCount() { return core.getActiveListenerCount(); }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof PlayerMusicBlock other && Objects.equals(core, other.core));
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(core);
    }
}
