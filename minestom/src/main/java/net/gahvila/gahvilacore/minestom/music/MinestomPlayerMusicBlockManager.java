package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.musicblocks.MusicBlockPlatform;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockManagerCore;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Point;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerBlockBreakEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerStartDiggingEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.item.ItemStack;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.Task;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Minestom adapter around {@link PlayerMusicBlockManagerCore}, wiring Minestom block interaction,
 * digging, block break, and disconnect events.
 */
public class MinestomPlayerMusicBlockManager {

    private final MinestomMusicBlockPlatform platform;
    private final PlayerMusicBlockManagerCore core;

    private @Nullable MinestomPlayerMusicBlockDialogMenu dialogMenu;
    private Task tickTask;

    public MinestomPlayerMusicBlockManager(
            MinestomMusicBlockPlatform platform,
            @Nullable MinestomMusicBlockManager adminManager,
            Path dataDirectory
    ) {
        this.platform = platform;
        this.core = new PlayerMusicBlockManagerCore(
                platform,
                adminManager != null ? adminManager.getCore() : null,
                dataDirectory
        );
    }

    public void setDialogMenu(@Nullable MinestomPlayerMusicBlockDialogMenu dialogMenu) {
        this.dialogMenu = dialogMenu;
        this.platform.setDialogMenu(dialogMenu);
    }

    public void init(EventNode<Event> eventNode) {
        core.loadFromDisk();

        eventNode.addListener(PlayerBlockInteractEvent.class, this::onBlockInteract);
        eventNode.addListener(PlayerStartDiggingEvent.class, this::onStartDigging);
        eventNode.addListener(PlayerBlockBreakEvent.class, this::onBlockBreak);
        eventNode.addListener(PlayerDisconnectEvent.class, this::onDisconnect);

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
        core.shutdown();
    }

    public PlayerMusicBlockManagerCore getCore() {
        return core;
    }

    public MinestomMusicBlockPlatform getPlatform() {
        return platform;
    }

    public void onSongsReloaded() {
        core.onSongsReloaded();
    }

    public void tryActivateIfNeeded(PlayerMusicBlockCore block) {
        core.tryActivateIfNeeded(block);
    }

    public void notifyRangeUpdated(PlayerMusicBlockCore block) {
        core.notifyRangeUpdated(block);
    }

    public List<PlayerMusicBlockCore> getBlocksOwnedBy(UUID ownerUuid) {
        return core.getBlocksOwnedBy(ownerUuid);
    }

    public @Nullable PlayerMusicBlockCore getBlock(UUID ownerUuid, int id) {
        return core.getBlock(ownerUuid, id);
    }

    public @Nullable PlayerMusicBlockCore getBlockAt(Instance instance, Point pos) {
        if (instance == null || pos == null) return null;
        return core.getBlockAt(toPos(instance, pos));
    }

    public boolean deleteBlock(PlayerMusicBlockCore block) {
        return core.deleteBlock(block);
    }

    public void startSetSession(Player player, @Nullable Integer targetBlockId) {
        startSetSession(player, targetBlockId, false);
    }

    public void startSetSession(Player player, @Nullable Integer targetBlockId, boolean toggleIfActive) {
        if (player == null) return;
        core.startSetSession(player.getUuid(), targetBlockId, toggleIfActive);
    }

    public boolean cancelSetSession(Player player) {
        return player != null && core.cancelSetSession(player.getUuid());
    }

    private MusicBlockPlatform.BlockPosition toPos(Instance instance, Point pos) {
        return new MusicBlockPlatform.BlockPosition(
                platform.getWorldResolver().getWorldName(instance),
                pos.blockX(),
                pos.blockY(),
                pos.blockZ()
        );
    }

    private void onBlockInteract(PlayerBlockInteractEvent event) {
        if (event.getHand() != PlayerHand.MAIN) {
            return;
        }
        Player player = event.getPlayer();
        Instance inst = event.getInstance();
        Point pos = event.getBlockPosition();
        MusicBlockPlatform.BlockPosition blockPos = toPos(inst, pos);

        if (core.handleBlockClickForSetSession(player.getUuid(), player.getUsername(), blockPos, event.getBlock().solid())) {
            event.setCancelled(true);
            event.setBlockingItemUse(true);
            return;
        }

        if (player.getGameMode() != GameMode.SPECTATOR) {
            ItemStack mainHand = player.getItemInMainHand();
            boolean holdingBlock = mainHand != null && !mainHand.isAir() && mainHand.material().block() != null;
            if (player.isSneaking() && holdingBlock) {
                return;
            }
            if (core.handleRightClickBlock(player.getUuid(), player.getUsername(), blockPos)) {
                event.setCancelled(true);
                event.setBlockingItemUse(true);
            }
        }
    }

    private void onStartDigging(PlayerStartDiggingEvent event) {
        Player player = event.getPlayer();
        if (!core.hasActiveSetSession(player.getUuid())) {
            return;
        }
        MusicBlockPlatform.BlockPosition blockPos = toPos(event.getInstance(), event.getBlockPosition());
        if (core.handleBlockClickForSetSession(player.getUuid(), player.getUsername(), blockPos, event.getBlock().solid())) {
            event.setCancelled(true);
        }
    }

    private void onBlockBreak(PlayerBlockBreakEvent event) {
        if (event.isCancelled()) return;
        core.onBlockDestroyed(toPos(event.getInstance(), event.getBlockPosition()));
    }

    private void onDisconnect(PlayerDisconnectEvent event) {
        UUID uuid = event.getPlayer().getUuid();
        core.onPlayerQuit(uuid);
        if (dialogMenu != null) {
            dialogMenu.clearPlayerState(uuid);
        }
    }
}
