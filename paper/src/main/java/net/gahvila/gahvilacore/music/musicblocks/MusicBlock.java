package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockCore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Objects;

/**
 * Paper view wrapper around {@link AdminMusicBlockCore}.
 */
public class MusicBlock {

    private final AdminMusicBlockCore core;

    public MusicBlock(AdminMusicBlockCore core) {
        this.core = core;
    }

    public AdminMusicBlockCore getCore() {
        return core;
    }

    public void start() {
        core.start();
    }

    public void stop() {
        core.stop();
    }

    public SongPlayer addPlayer(Player player) {
        if (player == null) return null;
        return core.addPlayer(PaperMusicBlockPlatform.toPlayerInfo(player));
    }

    public void removePlayer(Player player) {
        if (player != null) {
            core.removePlayer(player.getUniqueId());
        }
    }

    public String getName() { return core.getName(); }

    public Location getLocation() {
        SoundLocation sl = core.getLocation();
        World world = Bukkit.getWorld(sl.world());
        return new Location(world, sl.x(), sl.y(), sl.z());
    }

    public List<String> getSongTitles() { return core.getSongTitles(); }
    public int getRange() { return core.getRange(); }
    public int getVolume() { return core.getVolume(); }
    public List<Integer> getTriggerTicks() { return core.getTriggerTicks(); }
    public boolean isAcousticsEnabled() { return core.isAcousticsEnabled(); }
    public boolean isMutable() { return core.isMutable(); }
    public boolean isDirectional() { return core.isDirectional(); }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof MusicBlock other && Objects.equals(core, other.core));
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(core);
    }
}
