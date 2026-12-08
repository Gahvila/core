package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockManagerCore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Set;

/**
 * Paper adapter around {@link AdminMusicBlockManagerCore}.
 */
public class MusicBlockManager implements Listener {

    private final GahvilaCore plugin;
    private final PaperMusicBlockPlatform platform;
    private final AdminMusicBlockManagerCore core;
    private BukkitTask tickTask;

    public MusicBlockManager(GahvilaCore plugin, MusicManager musicManager) {
        this(plugin, new PaperMusicBlockPlatform(plugin, musicManager));
    }

    public MusicBlockManager(GahvilaCore plugin, PaperMusicBlockPlatform platform) {
        this.plugin = plugin;
        this.platform = platform;
        this.core = new AdminMusicBlockManagerCore(platform, plugin.getDataFolder().toPath());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        startTickTask();
    }

    private void startTickTask() {
        if (tickTask != null) {
            tickTask.cancel();
        }
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, core::tickAll, 5L, 5L);
    }

    public PaperMusicBlockPlatform getPlatform() {
        return platform;
    }

    public AdminMusicBlockManagerCore getCore() {
        return core;
    }

    public boolean createMusicBlock(String name, Location location, List<String> songTitles, int range, int volume,
            List<Integer> triggerTicks, boolean acoustics, boolean mutable, boolean directional) {
        if (location == null || location.getWorld() == null) return false;
        SoundLocation sl = new SoundLocation(location.getWorld().getName(), location.getX(), location.getY(), location.getZ());
        return core.createMusicBlock(name, sl, songTitles, range, volume, triggerTicks, acoustics, mutable, directional);
    }

    public boolean createMusicBlock(String name, Location location, List<String> songTitles, int range, int volume,
            List<Integer> triggerTicks, boolean acoustics, boolean mutable) {
        return createMusicBlock(name, location, songTitles, range, volume, triggerTicks, acoustics, mutable, true);
    }

    public boolean createMusicBlock(String name, Location location, List<String> songTitles, int range, int volume,
            List<Integer> triggerTicks, boolean acoustics) {
        return createMusicBlock(name, location, songTitles, range, volume, triggerTicks, acoustics, true, true);
    }

    public boolean createMusicBlock(String name, Location location, List<String> songTitles, int range, int volume,
            List<Integer> triggerTicks) {
        return createMusicBlock(name, location, songTitles, range, volume, triggerTicks, false, true, true);
    }

    public boolean removeMusicBlock(String name) {
        return core.removeMusicBlock(name);
    }

    public void loadMusicBlocks() {
        core.loadMusicBlocks();
    }

    public void stopAll() {
        core.stopAll();
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.stopAll();
    }

    public Set<String> getActiveBlockNames() {
        return core.getActiveBlockNames();
    }

    public MusicBlock getMusicBlock(String name) {
        AdminMusicBlockCore found = core.getMusicBlock(name);
        return found != null ? new MusicBlock(found) : null;
    }

    public boolean hasBlockAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        return core.hasBlockAt(loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
    }

    public boolean setBlockVolume(String name, int newVolume) { return core.setBlockVolume(name, newVolume); }
    public boolean setBlockRange(String name, int newRange) { return core.setBlockRange(name, newRange); }
    public boolean setBlockTimes(String name, List<Integer> newTimes) { return core.setBlockTimes(name, newTimes); }
    public boolean addBlockSongs(String name, List<String> songsToAdd) { return core.addBlockSongs(name, songsToAdd); }
    public boolean removeBlockSongs(String name, List<String> songsToRemove) { return core.removeBlockSongs(name, songsToRemove); }
    public boolean setBlockAcoustics(String name, boolean acoustics) { return core.setBlockAcoustics(name, acoustics); }
    public boolean setBlockMutable(String name, boolean mutable) { return core.setBlockMutable(name, mutable); }
    public boolean setBlockDirectional(String name, boolean directional) { return core.setBlockDirectional(name, directional); }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        core.onPlayerQuit(event.getPlayer().getUniqueId());
    }
}
