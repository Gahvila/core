package net.gahvila.gahvilacore.Music.MusicBlocks;

import de.leonhard.storage.Json;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Music.MusicManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class MusicBlockManager implements Listener {

    private final GahvilaCore plugin;
    private final MusicManager musicManager;
    private final Json musicBlockData;
    private final Map<String, MusicBlock> activeMusicBlocks = new ConcurrentHashMap<>();

    private static final int DEFAULT_RANGE = 16;
    private static final int DEFAULT_VOLUME = 100;

    public MusicBlockManager(GahvilaCore plugin, MusicManager musicManager) {
        this.plugin = plugin;
        this.musicManager = musicManager;
        this.musicBlockData = new Json("musicblocks.json", plugin.getDataFolder() + "/data/");

        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public boolean createMusicBlock(String name, Location location, List<String> songTitles, int range, int volume,
            List<Integer> triggerTicks, boolean acoustics, boolean mutable, boolean directional) {
        if (activeMusicBlocks.containsKey(name)) {
            return false;
        }

        MusicBlock block = new MusicBlock(plugin, musicManager, name, location, songTitles, range, volume, triggerTicks,
                acoustics, mutable, directional);
        block.start();
        activeMusicBlocks.put(name, block);
        saveMusicBlock(block);
        return true;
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
        MusicBlock block = activeMusicBlocks.remove(name);
        if (block != null) {
            block.stop();
            deleteMusicBlockFromConfig(name);
            return true;
        }
        return false;
    }

    private void saveMusicBlock(MusicBlock block) {
        String path = block.getName();
        musicBlockData.set(path + ".world", block.getLocation().getWorld().getName());
        musicBlockData.set(path + ".x", block.getLocation().getX());
        musicBlockData.set(path + ".y", block.getLocation().getY());
        musicBlockData.set(path + ".z", block.getLocation().getZ());
        musicBlockData.set(path + ".songs", block.getSongTitles());
        musicBlockData.set(path + ".range", block.getRange());
        musicBlockData.set(path + ".volume", block.getVolume());
        musicBlockData.set(path + ".triggerTicks", block.getTriggerTicks());
        musicBlockData.set(path + ".acoustics", block.isAcousticsEnabled());
        musicBlockData.set(path + ".mutable", block.isMutable());
        musicBlockData.set(path + ".directional", block.isDirectional());
    }

    private void deleteMusicBlockFromConfig(String name) {
        musicBlockData.remove(name);
    }

    public void loadMusicBlocks() {
        stopAll();
        Set<String> blockNames = musicBlockData.getFileData().toJsonObject().keySet();
        Bukkit.getLogger().info("Loading " + blockNames.size() + " music blocks...");
        for (String name : blockNames) {
            String path = name;
            String worldName = musicBlockData.getString(path + ".world");
            World world = Bukkit.getWorld(worldName);

            if (world == null) {
                Bukkit.getLogger()
                        .warning("Failed to load music block '" + name + "': World '" + worldName + "' not found.");
                continue;
            }

            double x = musicBlockData.getDouble(path + ".x");
            double y = musicBlockData.getDouble(path + ".y");
            double z = musicBlockData.getDouble(path + ".z");
            List<String> songTitles = musicBlockData.getStringList(path + ".songs");
            int range = musicBlockData.getOrDefault(path + ".range", DEFAULT_RANGE);
            int volume = musicBlockData.getOrDefault(path + ".volume", DEFAULT_VOLUME);
            boolean acoustics = musicBlockData.getOrDefault(path + ".acoustics", false);
            boolean mutable = musicBlockData.getOrDefault(path + ".mutable", true);
            boolean directional = musicBlockData.getOrDefault(path + ".directional", true);

            List<Integer> triggerTicks = new ArrayList<>();
            List<?> rawList = musicBlockData.getList(path + ".triggerTicks");
            for (Object o : rawList) {
                if (o instanceof Number)
                    triggerTicks.add(((Number) o).intValue());
                else if (o instanceof String)
                    triggerTicks.add(Integer.parseInt((String) o));
            }

            Location location = new Location(world, x, y, z);
            MusicBlock block = new MusicBlock(plugin, musicManager, name, location, songTitles, range, volume,
                    triggerTicks, acoustics, mutable, directional);
            block.start();
            activeMusicBlocks.put(name, block);
        }
    }

    public void stopAll() {
        activeMusicBlocks.values().forEach(MusicBlock::stop);
        activeMusicBlocks.clear();
    }

    public Set<String> getActiveBlockNames() {
        return activeMusicBlocks.keySet();
    }

    public MusicBlock getMusicBlock(String name) {
        return activeMusicBlocks.get(name);
    }

    public boolean hasBlockAt(Location loc) {
        if (loc == null || loc.getWorld() == null)
            return false;
        for (MusicBlock block : activeMusicBlocks.values()) {
            Location bLoc = block.getLocation();
            if (bLoc != null && bLoc.getWorld() != null
                    && bLoc.getWorld().equals(loc.getWorld())
                    && bLoc.getBlockX() == loc.getBlockX()
                    && bLoc.getBlockY() == loc.getBlockY()
                    && bLoc.getBlockZ() == loc.getBlockZ()) {
                return true;
            }
        }
        return false;
    }

    private void updateBlock(MusicBlock newBlock) {
        MusicBlock oldBlock = activeMusicBlocks.remove(newBlock.getName());
        if (oldBlock != null) {
            oldBlock.stop();
        }

        newBlock.start();
        activeMusicBlocks.put(newBlock.getName(), newBlock);
        saveMusicBlock(newBlock);
    }

    private void createUpdatedBlock(String name, Location loc, List<String> songs, int range, int volume,
            List<Integer> ticks, boolean acoustics, boolean mutable, boolean directional) {
        MusicBlock newBlock = new MusicBlock(plugin, musicManager, name, loc, songs, range, volume, ticks,
                acoustics, mutable, directional);
        updateBlock(newBlock);
    }

    public boolean setBlockVolume(String name, int newVolume) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), old.getRange(), newVolume,
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean setBlockRange(String name, int newRange) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), newRange, old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean setBlockTimes(String name, List<Integer> newTimes) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(), newTimes,
                old.isAcousticsEnabled(), old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean addBlockSongs(String name, List<String> songsToAdd) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        List<String> newSongs = new ArrayList<>(old.getSongTitles());
        newSongs.addAll(songsToAdd);
        createUpdatedBlock(name, old.getLocation(), newSongs, old.getRange(), old.getVolume(), old.getTriggerTicks(),
                old.isAcousticsEnabled(), old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean removeBlockSongs(String name, List<String> songsToRemove) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        List<String> newSongs = new ArrayList<>(old.getSongTitles());
        newSongs.removeAll(songsToRemove);
        createUpdatedBlock(name, old.getLocation(), newSongs, old.getRange(), old.getVolume(), old.getTriggerTicks(),
                old.isAcousticsEnabled(), old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean setBlockAcoustics(String name, boolean acoustics) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), acoustics, old.isMutable(), old.isDirectional());
        return true;
    }

    public boolean setBlockMutable(String name, boolean mutable) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), mutable, old.isDirectional());
        return true;
    }

    public boolean setBlockDirectional(String name, boolean directional) {
        MusicBlock old = getMusicBlock(name);
        if (old == null)
            return false;
        createUpdatedBlock(name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), directional);
        return true;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        MusicBlockAcoustics.clearDebug(player.getUniqueId());
        for (MusicBlock block : activeMusicBlocks.values()) {
            block.removePlayer(player);
        }
    }
}