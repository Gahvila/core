package net.gahvila.gahvilacore.music.playermusicblocks;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockManager;
import net.gahvila.gahvilacore.music.musicblocks.PaperMusicBlockPlatform;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockPlatform;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockManagerCore;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.UUID;

/**
 * Paper adapter around {@link PlayerMusicBlockManagerCore}, wiring Bukkit block/interact lifecycle events.
 */
public class PlayerMusicBlockManager implements Listener {

    private final GahvilaCore plugin;
    private final PaperMusicBlockPlatform platform;
    private final PlayerMusicBlockManagerCore core;

    private PlayerMusicBlockDialogMenu dialogMenu;
    private BukkitTask mainTickTask;

    public PlayerMusicBlockManager(GahvilaCore plugin, MusicManager musicManager, MusicBlockManager adminMusicBlockManager) {
        this.plugin = plugin;
        this.platform = adminMusicBlockManager != null
                ? adminMusicBlockManager.getPlatform()
                : new PaperMusicBlockPlatform(plugin, musicManager);
        this.core = new PlayerMusicBlockManagerCore(
                this.platform,
                adminMusicBlockManager != null ? adminMusicBlockManager.getCore() : null,
                plugin.getDataFolder().toPath()
        );

        this.core.loadFromDisk();
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        this.mainTickTask = Bukkit.getScheduler().runTaskTimer(plugin, core::tickAll, 5L, 5L);
    }

    public PlayerMusicBlockManagerCore getCore() {
        return core;
    }

    public void setDialogMenu(PlayerMusicBlockDialogMenu dialogMenu) {
        this.dialogMenu = dialogMenu;
        this.platform.setDialogMenu(dialogMenu);
    }

    public void shutdown() {
        if (mainTickTask != null) {
            mainTickTask.cancel();
            mainTickTask = null;
        }
        core.shutdown();
    }

    public void tryActivateIfNeeded(PlayerMusicBlock block) {
        if (block != null) {
            core.tryActivateIfNeeded(block.getCore());
        }
    }

    public void onSongsReloaded() {
        core.onSongsReloaded();
    }

    public PlayerMusicBlock createBlock(Player owner, Location location) {
        if (owner == null || location == null || location.getWorld() == null) return null;
        PlayerMusicBlockCore created = core.createBlock(
                owner.getUniqueId(),
                owner.getName(),
                PlayerMusicBlockPermissions.adapt(owner),
                toPos(location)
        );
        return created != null ? new PlayerMusicBlock(created) : null;
    }

    public boolean moveBlock(PlayerMusicBlock block, Location newLocation) {
        if (block == null || newLocation == null || newLocation.getWorld() == null) return false;
        return core.moveBlock(block.getCore(), toPos(newLocation));
    }

    public boolean deleteBlock(PlayerMusicBlock block) {
        return block != null && core.deleteBlock(block.getCore());
    }

    public void notifyRangeUpdated(PlayerMusicBlock block) {
        if (block != null) {
            core.notifyRangeUpdated(block.getCore());
        }
    }

    public List<PlayerMusicBlock> getBlocksOwnedBy(UUID ownerUuid) {
        return core.getBlocksOwnedBy(ownerUuid).stream().map(PlayerMusicBlock::new).toList();
    }

    public int getOwnedBlockCount(UUID ownerUuid) {
        return core.getOwnedBlockCount(ownerUuid);
    }

    public PlayerMusicBlock getBlock(UUID ownerUuid, int id) {
        PlayerMusicBlockCore found = core.getBlock(ownerUuid, id);
        return found != null ? new PlayerMusicBlock(found) : null;
    }

    public PlayerMusicBlock getBlockAt(Location location) {
        if (location == null || location.getWorld() == null) return null;
        PlayerMusicBlockCore found = core.getBlockAt(toPos(location));
        return found != null ? new PlayerMusicBlock(found) : null;
    }

    public boolean hasAnyMusicBlockAt(Location location) {
        return location != null && location.getWorld() != null && core.hasAnyMusicBlockAt(toPos(location));
    }

    public void startSetSession(Player player, Integer targetBlockId) {
        startSetSession(player, targetBlockId, false);
    }

    public void startSetSession(Player player, Integer targetBlockId, boolean toggleIfActive) {
        if (player == null) return;
        core.startSetSession(player.getUniqueId(), targetBlockId, toggleIfActive);
    }

    public boolean cancelSetSession(Player player) {
        return player != null && core.cancelSetSession(player.getUniqueId());
    }

    public boolean hasActiveSetSession(UUID uuid) {
        return core.hasActiveSetSession(uuid);
    }

    public void markDirty() { core.markDirty(); }
    public void markDirtyAndFlushSoon() { core.markDirtyAndFlushSoon(); }
    public void saveToDiskSync() { core.saveToDiskSync(); }
    public void loadFromDisk() { core.loadFromDisk(); }

    private static MusicBlockPlatform.BlockPosition toPos(Location loc) {
        return new MusicBlockPlatform.BlockPosition(
                loc.getWorld().getName(),
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ()
        );
    }

    private static MusicBlockPlatform.BlockPosition toPos(Block block) {
        return new MusicBlockPlatform.BlockPosition(
                block.getWorld().getName(),
                block.getX(),
                block.getY(),
                block.getZ()
        );
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null) return;

        Player player = event.getPlayer();
        MusicBlockPlatform.BlockPosition pos = toPos(clicked);

        if (core.handleBlockClickForSetSession(player.getUniqueId(), player.getName(), pos, clicked.getType().isSolid())) {
            event.setCancelled(true);
            return;
        }

        if (action == Action.RIGHT_CLICK_BLOCK && player.getGameMode() != GameMode.SPECTATOR) {
            if (player.isSneaking() && event.isBlockInHand()) {
                return;
            }
            if (core.handleRightClickBlock(player.getUniqueId(), player.getName(), pos)) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        core.onBlockDestroyed(toPos(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        for (Block b : event.blockList()) {
            core.onBlockDestroyed(toPos(b));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        for (Block b : event.blockList()) {
            core.onBlockDestroyed(toPos(b));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBurn(BlockBurnEvent event) {
        core.onBlockDestroyed(toPos(event.getBlock()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        if (!event.getNewState().getType().isSolid()) {
            core.onBlockDestroyed(toPos(event.getBlock()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            core.onBlockDestroyed(toPos(b));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            core.onBlockDestroyed(toPos(b));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        core.onPlayerQuit(uuid);
        if (dialogMenu != null) {
            dialogMenu.clearPlayerState(uuid);
        }
    }
}
