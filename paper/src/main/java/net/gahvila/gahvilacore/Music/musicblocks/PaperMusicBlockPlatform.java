package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.actionbar.PaperActionBarManager;
import net.gahvila.gahvilacore.music.playermusicblocks.MusicBlockProtectionHook;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlock;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockDialogMenu;
import net.gahvila.gahvilacore.music.playermusicblocks.PlayerMusicBlockPermissions;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.GlobalSoundEmitter;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.engine.player.emitter.StaticSoundEmitter;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockPlatform;
import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Paper implementation of {@link MusicBlockPlatform} backing both Admin and Player MusicBlocks.
 */
public class PaperMusicBlockPlatform implements MusicBlockPlatform {

    private static final Particle.DustOptions DUST_DIRECT = new Particle.DustOptions(Color.fromRGB(0, 255, 0), 1.5f);
    private static final Particle.DustOptions DUST_PORTAL = new Particle.DustOptions(Color.fromRGB(0, 220, 255), 1.5f);
    private static final Particle.DustOptions DUST_SHADOW = new Particle.DustOptions(Color.fromRGB(255, 170, 0), 1.5f);
    private static final Particle.DustOptions DUST_ISOLATED = new Particle.DustOptions(Color.fromRGB(255, 0, 0), 1.5f);
    private static final Particle.DustOptions DUST_BEAM = new Particle.DustOptions(Color.fromRGB(200, 220, 255), 0.8f);

    private final GahvilaCore plugin;
    private final MusicManager musicManager;
    private volatile @Nullable PlayerMusicBlockDialogMenu dialogMenu;
    private volatile @Nullable PaperActionBarManager actionBarManager;

    public PaperMusicBlockPlatform(GahvilaCore plugin, MusicManager musicManager) {
        this.plugin = plugin;
        this.musicManager = musicManager;
    }

    public void setDialogMenu(@Nullable PlayerMusicBlockDialogMenu dialogMenu) {
        this.dialogMenu = dialogMenu;
    }

    public void setActionBarManager(@Nullable PaperActionBarManager actionBarManager) {
        this.actionBarManager = actionBarManager;
    }

    private void sendDebugBar(Player player, Component component) {
        if (actionBarManager != null) {
            actionBarManager.show(player, "musicblock:debug", ActionBarPriority.BACKGROUND, component, 1500L);
        } else {
            player.sendActionBar(component);
        }
    }

    public static OnlinePlayerInfo toPlayerInfo(Player player) {
        Location loc = player.getLocation();
        Location eye = player.getEyeLocation();
        return new OnlinePlayerInfo(
                player.getUniqueId(),
                player.getEntityId(),
                player.getName(),
                player.getWorld().getName(),
                loc.getX(), loc.getY(), loc.getZ(),
                eye.getX(), eye.getY(), eye.getZ()
        );
    }

    public static @Nullable Location toBukkitLocation(@Nullable BlockPosition pos) {
        if (pos == null || pos.worldName() == null) return null;
        World w = Bukkit.getWorld(pos.worldName());
        return w != null ? new Location(w, pos.x(), pos.y(), pos.z()) : null;
    }

    @Override
    public SongCatalog getSongCatalog() {
        return musicManager.getCatalog();
    }

    @Override
    public Logger getLogger() {
        return plugin.getSLF4JLogger();
    }

    @Override
    public boolean isWorldLoaded(String worldName) {
        return worldName != null && Bukkit.getWorld(worldName) != null;
    }

    @Override
    public long getWorldFullTime(String worldName) {
        World w = Bukkit.getWorld(worldName);
        return w != null ? w.getFullTime() : 0L;
    }

    @Override
    public long getWorldDayTime(String worldName) {
        World w = Bukkit.getWorld(worldName);
        return w != null ? w.getTime() : 0L;
    }

    @Override
    public List<OnlinePlayerInfo> getOnlinePlayersInWorld(String worldName) {
        World w = Bukkit.getWorld(worldName);
        if (w == null) return List.of();
        List<Player> players = w.getPlayers();
        if (players.isEmpty()) return List.of();
        List<OnlinePlayerInfo> result = new ArrayList<>(players.size());
        for (Player p : players) {
            if (p.isOnline()) {
                result.add(toPlayerInfo(p));
            }
        }
        return result;
    }

    @Override
    public Map<String, List<OnlinePlayerInfo>> getOnlinePlayersByWorld() {
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        if (online.isEmpty()) return Map.of();
        Map<String, List<OnlinePlayerInfo>> byWorld = new HashMap<>();
        for (Player p : online) {
            if (p.isOnline()) {
                byWorld.computeIfAbsent(p.getWorld().getName(), k -> new ArrayList<>()).add(toPlayerInfo(p));
            }
        }
        return byWorld;
    }

    @Override
    public @Nullable OnlinePlayerInfo getOnlinePlayer(UUID uuid) {
        Player p = Bukkit.getPlayer(uuid);
        return (p != null && p.isOnline()) ? toPlayerInfo(p) : null;
    }

    @Override
    public boolean isChunkLoaded(String worldName, int chunkX, int chunkZ) {
        World w = Bukkit.getWorld(worldName);
        return w != null && w.isChunkLoaded(chunkX, chunkZ);
    }

    @Override
    public boolean isBlockSolid(String worldName, int x, int y, int z) {
        World w = Bukkit.getWorld(worldName);
        return w != null && w.getBlockAt(x, y, z).getType().isSolid();
    }

    @Override
    public @Nullable AcousticWorldView getAcousticWorldView(String worldName) {
        World w = Bukkit.getWorld(worldName);
        return w != null ? MusicBlockAcoustics.worldView(w) : null;
    }

    @Override
    public SoundEmitter createDirectionalEmitter(SoundLocation location, int maxRange) {
        return new StaticSoundEmitter(location, maxRange);
    }

    @Override
    public SoundEmitter createNonDirectionalEmitter() {
        return new GlobalSoundEmitter(false);
    }

    @Override
    public boolean isListeningToVelocity(UUID playerUuid) {
        if (playerUuid == null || plugin.getMusicSyncManager() == null) return false;
        return plugin.getMusicSyncManager().isExternalMusicMuted(playerUuid)
                || plugin.getMusicSyncManager().getSyncState(playerUuid).isPlaying();
    }

    @Override
    public void spawnNoteParticle(String worldName, double x, double y, double z) {
        World w = Bukkit.getWorld(worldName);
        if (w != null) {
            w.spawnParticle(Particle.NOTE, x, y, z, 1, 0, 0, 0, 0);
        }
    }

    @Override
    public void renderAcousticsDebug(
            UUID playerUuid,
            String blockName,
            SoundLocation blockLoc,
            MusicBlockAcousticsCore.AcousticProfile profile,
            float currentVol,
            SoundLocation smoothedOrigin
    ) {
        Player player = Bukkit.getPlayer(playerUuid);
        if (player == null || !player.isOnline()) return;
        World world = Bukkit.getWorld(blockLoc.world());
        if (world == null || !player.getWorld().equals(world)) return;

        Location blockCenter = new Location(world, blockLoc.x() + 0.5, blockLoc.y() + 0.5, blockLoc.z() + 0.5);
        Location origin = new Location(world, smoothedOrigin.x(), smoothedOrigin.y(), smoothedOrigin.z());
        Location eye = player.getEyeLocation();

        player.spawnParticle(Particle.NOTE, blockCenter, 1, 0, 0, 0, 0);

        Particle.DustOptions dustColor;
        String modeColor;
        switch (profile.mode()) {
            case DIRECT -> {
                dustColor = DUST_DIRECT;
                modeColor = "<green>DIRECT</green>";
            }
            case PORTAL -> {
                dustColor = DUST_PORTAL;
                modeColor = "<aqua>PORTAL</aqua>";
            }
            case SHADOW -> {
                dustColor = DUST_SHADOW;
                modeColor = "<gold>SHADOW (Diffracted)</gold>";
            }
            default -> {
                dustColor = DUST_ISOLATED;
                modeColor = currentVol > 0.008f ? "<red>ISOLATED (Fading)</red>" : "<red>ISOLATED (Silent)</red>";
            }
        }

        player.spawnParticle(Particle.DUST, origin, 4, 0.1, 0.1, 0.1, dustColor);

        if (currentVol > 0.008f) {
            Vector ray = eye.toVector().subtract(origin.toVector());
            double rayLen = ray.length();
            if (rayLen > 0.5) {
                Vector step = ray.clone().normalize().multiply(1.2);
                int count = (int) Math.min(15, rayLen / 1.2);
                Location pLoc = origin.clone();
                for (int i = 0; i < count; i++) {
                    pLoc.add(step);
                    player.spawnParticle(Particle.DUST, pLoc, 1, 0, 0, 0, DUST_BEAM);
                }
            }
        }

        String msg = String.format(
                "<gray>[<yellow>%s</yellow>]</gray> %s <gray>|</gray> Vol: <white>%.0f%%</white> <gray>|</gray> Exp: <white>%.0f%%</white> <gray>|</gray> Origin: <aqua>%.1f, %.1f, %.1f</aqua>",
                blockName,
                modeColor,
                currentVol * 100.0f,
                profile.exposure() * 100.0f,
                origin.getX(), origin.getY(), origin.getZ()
        );
        sendDebugBar(player, MiniMessage.miniMessage().deserialize(msg));
    }

    @Override
    public void renderAcousticsDebugMuted(UUID playerUuid, String blockName, SoundLocation blockLoc, float currentVol) {
        Player player = Bukkit.getPlayer(playerUuid);
        if (player == null || !player.isOnline()) return;
        World world = Bukkit.getWorld(blockLoc.world());
        if (world != null && player.getWorld().equals(world)) {
            Location blockCenter = new Location(world, blockLoc.x() + 0.5, blockLoc.y() + 0.5, blockLoc.z() + 0.5);
            player.spawnParticle(Particle.NOTE, blockCenter, 1, 0, 0, 0, 0);
        }
        String msg = String.format(
                "<gray>[<yellow>%s</yellow>]</gray> <yellow>MUTED (Velocity Music Active)</yellow> <gray>|</gray> Vol: <white>%.0f%%</white>",
                blockName,
                currentVol * 100.0f
        );
        sendDebugBar(player, MiniMessage.miniMessage().deserialize(msg));
    }

    @Override
    public void sendMessage(UUID playerUuid, Component message) {
        Player player = Bukkit.getPlayer(playerUuid);
        if (player != null && player.isOnline()) {
            player.sendMessage(message);
        }
    }

    @Override
    public boolean canBuildAt(UUID playerUuid, BlockPosition pos) {
        Player player = Bukkit.getPlayer(playerUuid);
        Location loc = toBukkitLocation(pos);
        return player != null && loc != null && MusicBlockProtectionHook.canBuildAt(player, loc);
    }

    @Override
    public boolean canManageBlock(UUID playerUuid, UUID ownerUuid, @Nullable BlockPosition pos) {
        Player player = Bukkit.getPlayer(playerUuid);
        return player != null && MusicBlockProtectionHook.canManageBlock(player, ownerUuid, toBukkitLocation(pos));
    }

    @Override
    public boolean canHearInPlot(OnlinePlayerInfo listener, BlockPosition blockPos) {
        Player player = Bukkit.getPlayer(listener.uuid());
        Location loc = toBukkitLocation(blockPos);
        return player != null && loc != null && MusicBlockProtectionHook.canHearInPlot(player.getLocation(), loc);
    }

    @Override
    public @Nullable PermissionSubject getPermissionSubject(UUID playerUuid) {
        Player player = Bukkit.getPlayer(playerUuid);
        return player != null ? PlayerMusicBlockPermissions.adapt(player) : null;
    }

    @Override
    public boolean isPrimaryThread() {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public void runAsync(Runnable task) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskAsynchronously(plugin, task);
        } else {
            task.run();
        }
    }

    @Override
    public void runAsyncDelayed(Runnable task, long delayTicks) {
        if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, task, delayTicks);
        }
    }

    @Override
    public void openPlayerMusicBlockMenu(UUID playerUuid, PlayerMusicBlockCore block) {
        PlayerMusicBlockDialogMenu menu = this.dialogMenu;
        if (menu == null) return;
        Player player = Bukkit.getPlayer(playerUuid);
        if (player != null && player.isOnline()) {
            menu.openBlockMenuDirect(player, new PlayerMusicBlock(block));
        }
    }
}
