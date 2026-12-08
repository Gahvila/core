package net.gahvila.gahvilacore.music.musicblocks;

import de.leonhard.storage.Json;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared Admin MusicBlock manager handling {@code data/musicblocks.json} persistence,
 * CRUD mutations, spatial block collision checks, and periodic updates.
 */
public class AdminMusicBlockManagerCore {

    public static final int DEFAULT_RANGE = 16;
    public static final int DEFAULT_VOLUME = 100;

    private final MusicBlockPlatform platform;
    private final Json musicBlockData;
    private final Map<String, AdminMusicBlockCore> activeMusicBlocks = new ConcurrentHashMap<>();
    private long tickCounter = 0L;

    public AdminMusicBlockManagerCore(MusicBlockPlatform platform, Path dataDirectory) {
        this.platform = platform;
        this.musicBlockData = new Json("musicblocks.json", dataDirectory.resolve("data").toString());
    }

    public boolean createMusicBlock(
            String name,
            SoundLocation location,
            List<String> songTitles,
            int range,
            int volume,
            List<Integer> triggerTicks,
            boolean acoustics,
            boolean mutable,
            boolean directional
    ) {
        if (name == null || name.isBlank() || location == null || activeMusicBlocks.containsKey(name)) {
            return false;
        }

        AdminMusicBlockCore block = new AdminMusicBlockCore(
                platform, name, location, songTitles, range, volume, triggerTicks, acoustics, mutable, directional
        );
        block.start();
        activeMusicBlocks.put(name, block);
        saveMusicBlock(block);
        return true;
    }

    public boolean removeMusicBlock(String name) {
        AdminMusicBlockCore block = activeMusicBlocks.remove(name);
        if (block != null) {
            block.stop();
            musicBlockData.remove(name);
            return true;
        }
        return false;
    }

    private void saveMusicBlock(AdminMusicBlockCore block) {
        String path = block.getName();
        SoundLocation loc = block.getLocation();
        musicBlockData.set(path + ".world", loc.world());
        musicBlockData.set(path + ".x", loc.x());
        musicBlockData.set(path + ".y", loc.y());
        musicBlockData.set(path + ".z", loc.z());
        musicBlockData.set(path + ".songs", new ArrayList<>(block.getSongTitles()));
        musicBlockData.set(path + ".range", block.getRange());
        musicBlockData.set(path + ".volume", block.getVolume());
        musicBlockData.set(path + ".triggerTicks", new ArrayList<>(block.getTriggerTicks()));
        musicBlockData.set(path + ".acoustics", block.isAcousticsEnabled());
        musicBlockData.set(path + ".mutable", block.isMutable());
        musicBlockData.set(path + ".directional", block.isDirectional());
    }

    public void loadMusicBlocks() {
        stopAll();
        Set<String> blockNames = musicBlockData.getFileData().toJsonObject().keySet();
        platform.getLogger().info("Loading {} music blocks...", blockNames.size());
        for (String name : blockNames) {
            loadSingleBlockFromStorage(name, null);
        }
    }

    /**
     * Loads any persisted music blocks belonging to {@code targetWorldName} that are not already active.
     */
    public void loadMusicBlocksForWorld(String targetWorldName) {
        if (targetWorldName == null || targetWorldName.isBlank()) {
            return;
        }
        Set<String> blockNames = musicBlockData.getFileData().toJsonObject().keySet();
        for (String name : blockNames) {
            if (!activeMusicBlocks.containsKey(name)) {
                loadSingleBlockFromStorage(name, targetWorldName);
            }
        }
    }

    private void loadSingleBlockFromStorage(String name, @Nullable String filterWorldName) {
        String worldName = musicBlockData.getString(name + ".world");
        if (worldName == null || worldName.isBlank()) {
            return;
        }
        if (filterWorldName != null && !platform.matchesWorld(filterWorldName, worldName)) {
            return;
        }
        if (!platform.isWorldLoaded(worldName)) {
            if (filterWorldName == null) {
                platform.getLogger().warn("Failed to load music block '{}': World '{}' not found.", name, worldName);
            }
            return;
        }

        double x = musicBlockData.getDouble(name + ".x");
        double y = musicBlockData.getDouble(name + ".y");
        double z = musicBlockData.getDouble(name + ".z");
        List<String> songTitles = musicBlockData.getStringList(name + ".songs");
        int range = musicBlockData.getOrDefault(name + ".range", DEFAULT_RANGE);
        int volume = musicBlockData.getOrDefault(name + ".volume", DEFAULT_VOLUME);
        boolean acoustics = musicBlockData.getOrDefault(name + ".acoustics", false);
        boolean mutable = musicBlockData.getOrDefault(name + ".mutable", true);
        boolean directional = musicBlockData.getOrDefault(name + ".directional", true);

        List<Integer> triggerTicks = new ArrayList<>();
        List<?> rawList = musicBlockData.getList(name + ".triggerTicks");
        if (rawList != null) {
            for (Object o : rawList) {
                if (o instanceof Number num) {
                    triggerTicks.add(num.intValue());
                } else if (o instanceof String str) {
                    try {
                        triggerTicks.add(Integer.parseInt(str.trim()));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        SoundLocation loc = new SoundLocation(worldName, x, y, z);
        AdminMusicBlockCore block = new AdminMusicBlockCore(
                platform, name, loc, songTitles, range, volume, triggerTicks, acoustics, mutable, directional
        );
        block.start();
        activeMusicBlocks.put(name, block);
    }

    /**
     * Should be invoked every 5 ticks (250ms) on the main server thread.
     */
    public void tickAll() {
        tickCounter++;
        boolean checkScheduleAndParticles = (tickCounter % 4 == 0); // every 20 ticks
        for (AdminMusicBlockCore block : activeMusicBlocks.values()) {
            block.tick(checkScheduleAndParticles);
        }
    }

    public void stopAll() {
        activeMusicBlocks.values().forEach(AdminMusicBlockCore::stop);
        activeMusicBlocks.clear();
    }

    public Set<String> getActiveBlockNames() {
        return activeMusicBlocks.keySet();
    }

    public @Nullable AdminMusicBlockCore getMusicBlock(String name) {
        return activeMusicBlocks.get(name);
    }

    public boolean hasBlockAt(@Nullable String worldName, int blockX, int blockY, int blockZ) {
        if (worldName == null) {
            return false;
        }
        for (AdminMusicBlockCore block : activeMusicBlocks.values()) {
            SoundLocation loc = block.getLocation();
            if (loc != null
                    && platform.matchesWorld(worldName, loc.world())
                    && (int) Math.floor(loc.x()) == blockX
                    && (int) Math.floor(loc.y()) == blockY
                    && (int) Math.floor(loc.z()) == blockZ) {
                return true;
            }
        }
        return false;
    }

    private void replaceBlock(AdminMusicBlockCore newBlock) {
        AdminMusicBlockCore oldBlock = activeMusicBlocks.remove(newBlock.getName());
        if (oldBlock != null) {
            oldBlock.stop();
        }
        newBlock.start();
        activeMusicBlocks.put(newBlock.getName(), newBlock);
        saveMusicBlock(newBlock);
    }

    public boolean setBlockVolume(String name, int newVolume) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), old.getRange(), newVolume,
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean setBlockRange(String name, int newRange) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), newRange, old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean setBlockTimes(String name, List<Integer> newTimes) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                newTimes, old.isAcousticsEnabled(), old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean addBlockSongs(String name, List<String> songsToAdd) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        List<String> newSongs = new ArrayList<>(old.getSongTitles());
        newSongs.addAll(songsToAdd);
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), newSongs, old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean removeBlockSongs(String name, List<String> songsToRemove) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        List<String> newSongs = new ArrayList<>(old.getSongTitles());
        newSongs.removeAll(songsToRemove);
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), newSongs, old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean setBlockAcoustics(String name, boolean acoustics) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), acoustics, old.isMutable(), old.isDirectional()));
        return true;
    }

    public boolean setBlockMutable(String name, boolean mutable) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), mutable, old.isDirectional()));
        return true;
    }

    public boolean setBlockDirectional(String name, boolean directional) {
        AdminMusicBlockCore old = getMusicBlock(name);
        if (old == null) return false;
        replaceBlock(new AdminMusicBlockCore(
                platform, name, old.getLocation(), old.getSongTitles(), old.getRange(), old.getVolume(),
                old.getTriggerTicks(), old.isAcousticsEnabled(), old.isMutable(), directional));
        return true;
    }

    public void onPlayerQuit(UUID uuid) {
        MusicBlockAcousticsCore.clearDebug(uuid);
        for (AdminMusicBlockCore block : activeMusicBlocks.values()) {
            block.removePlayer(uuid);
        }
    }
}
