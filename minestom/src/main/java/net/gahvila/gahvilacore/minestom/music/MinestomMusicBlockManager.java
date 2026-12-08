package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.AdminMusicBlockManagerCore;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Minestom adapter around {@link AdminMusicBlockManagerCore}.
 */
public class MinestomMusicBlockManager {

    private final MinestomMusicBlockPlatform platform;
    private final AdminMusicBlockManagerCore core;
    private Task tickTask;

    public MinestomMusicBlockManager(MinestomMusicBlockPlatform platform, Path dataDirectory) {
        this.platform = platform;
        this.core = new AdminMusicBlockManagerCore(platform, dataDirectory);
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                core.onPlayerQuit(event.getPlayer().getUuid()));

        this.tickTask = MinecraftServer.getSchedulerManager().submitTask(() -> {
            core.tickAll();
            return TaskSchedule.tick(5);
        }, ExecutionType.TICK_START);
    }

    public void shutdown() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        core.stopAll();
    }

    public AdminMusicBlockManagerCore getCore() {
        return core;
    }

    public MinestomMusicBlockPlatform getPlatform() {
        return platform;
    }

    public boolean createMusicBlock(
            String name,
            Instance instance,
            Point blockPos,
            List<String> songTitles,
            int range,
            int volume,
            List<Integer> triggerTicks,
            boolean acoustics,
            boolean mutable,
            boolean directional
    ) {
        if (instance == null || blockPos == null) return false;
        String worldName = platform.getWorldResolver().getWorldName(instance);
        SoundLocation sl = new SoundLocation(worldName, blockPos.blockX(), blockPos.blockY(), blockPos.blockZ());
        return core.createMusicBlock(name, sl, songTitles, range, volume, triggerTicks, acoustics, mutable, directional);
    }

    public boolean createMusicBlock(
            String name,
            Instance instance,
            Point blockPos,
            List<String> songTitles,
            int range,
            int volume,
            List<Integer> triggerTicks
    ) {
        return createMusicBlock(name, instance, blockPos, songTitles, range, volume, triggerTicks, false, true, true);
    }

    public boolean removeMusicBlock(String name) { return core.removeMusicBlock(name); }
    public void loadMusicBlocks() { core.loadMusicBlocks(); }
    public void loadMusicBlocksForWorld(String worldName) { core.loadMusicBlocksForWorld(worldName); }
    public void stopAll() { core.stopAll(); }
    public Set<String> getActiveBlockNames() { return core.getActiveBlockNames(); }
    public @Nullable AdminMusicBlockCore getMusicBlock(String name) { return core.getMusicBlock(name); }

    public boolean setBlockVolume(String name, int newVolume) { return core.setBlockVolume(name, newVolume); }
    public boolean setBlockRange(String name, int newRange) { return core.setBlockRange(name, newRange); }
    public boolean setBlockTimes(String name, List<Integer> newTimes) { return core.setBlockTimes(name, newTimes); }
    public boolean addBlockSongs(String name, List<String> songsToAdd) { return core.addBlockSongs(name, songsToAdd); }
    public boolean removeBlockSongs(String name, List<String> songsToRemove) { return core.removeBlockSongs(name, songsToRemove); }
    public boolean setBlockAcoustics(String name, boolean acoustics) { return core.setBlockAcoustics(name, acoustics); }
    public boolean setBlockMutable(String name, boolean mutable) { return core.setBlockMutable(name, mutable); }
    public boolean setBlockDirectional(String name, boolean directional) { return core.setBlockDirectional(name, directional); }
}
