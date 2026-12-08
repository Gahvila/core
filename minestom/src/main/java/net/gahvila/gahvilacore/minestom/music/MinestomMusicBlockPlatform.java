package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.gahvila.gahvilacore.music.musicblocks.MusicBlockPlatform;
import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.gahvila.gahvilacore.actionbar.ActionBarPriority;
import net.gahvila.gahvilacore.minestom.actionbar.MinestomActionBarManager;
import net.gahvila.gahvilacore.minestom.permission.MinestomPermissionProvider;
import net.gahvila.gahvilacore.minestom.util.MinestomWorldResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;
import net.minestom.server.timer.ExecutionType;
import net.minestom.server.timer.TaskSchedule;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Minestom implementation of {@link MusicBlockPlatform} shared by both Admin and Player MusicBlocks.
 */
public class MinestomMusicBlockPlatform implements MusicBlockPlatform {

    private static final Particle.Dust DUST_DIRECT = Particle.DUST.withProperties(TextColor.color(0, 255, 0), 1.5f);
    private static final Particle.Dust DUST_PORTAL = Particle.DUST.withProperties(TextColor.color(0, 220, 255), 1.5f);
    private static final Particle.Dust DUST_SHADOW = Particle.DUST.withProperties(TextColor.color(255, 170, 0), 1.5f);
    private static final Particle.Dust DUST_ISOLATED = Particle.DUST.withProperties(TextColor.color(255, 0, 0), 1.5f);
    private static final Particle.Dust DUST_BEAM = Particle.DUST.withProperties(TextColor.color(200, 220, 255), 0.8f);

    private final MinestomMusicManager musicManager;
    private final @Nullable MinestomMusicSyncManager musicSyncManager;
    private final MinestomWorldResolver worldResolver;
    private final Logger logger;

    private volatile MinestomPermissionProvider permissionProvider;
    private volatile MinestomMusicBlockProtectionHook protectionHook;
    private volatile @Nullable MinestomPlayerMusicBlockDialogMenu dialogMenu;
    private volatile @Nullable MinestomActionBarManager actionBarManager;

    public MinestomMusicBlockPlatform(
            MinestomMusicManager musicManager,
            @Nullable MinestomMusicSyncManager musicSyncManager,
            MinestomWorldResolver worldResolver,
            MinestomPermissionProvider permissionProvider,
            MinestomMusicBlockProtectionHook protectionHook,
            Logger logger
    ) {
        this.musicManager = musicManager;
        this.musicSyncManager = musicSyncManager;
        this.worldResolver = worldResolver;
        this.permissionProvider = permissionProvider != null ? permissionProvider : MinestomPermissionProvider.defaultProvider();
        this.protectionHook = protectionHook != null ? protectionHook : MinestomMusicBlockProtectionHook.allowAll();
        this.logger = logger;
    }

    public void setPermissionProvider(MinestomPermissionProvider permissionProvider) {
        this.permissionProvider = permissionProvider != null ? permissionProvider : MinestomPermissionProvider.defaultProvider();
    }

    public MinestomPermissionProvider getPermissionProvider() {
        return permissionProvider;
    }

    public void setProtectionHook(MinestomMusicBlockProtectionHook protectionHook) {
        this.protectionHook = protectionHook != null ? protectionHook : MinestomMusicBlockProtectionHook.allowAll();
    }

    public MinestomMusicBlockProtectionHook getProtectionHook() {
        return protectionHook;
    }

    public void setDialogMenu(@Nullable MinestomPlayerMusicBlockDialogMenu dialogMenu) {
        this.dialogMenu = dialogMenu;
    }

    public void setActionBarManager(@Nullable MinestomActionBarManager actionBarManager) {
        this.actionBarManager = actionBarManager;
    }

    private void sendDebugBar(Player player, Component component) {
        if (actionBarManager != null) {
            actionBarManager.show(player, "musicblock:debug", ActionBarPriority.BACKGROUND, component, 1500L);
        } else {
            player.sendActionBar(component);
        }
    }

    public MinestomWorldResolver getWorldResolver() {
        return worldResolver;
    }

    public OnlinePlayerInfo toPlayerInfo(Player player) {
        Pos pos = player.getPosition();
        String worldName = worldResolver.getWorldName(player.getInstance());
        return new OnlinePlayerInfo(
                player.getUuid(),
                player.getEntityId(),
                player.getUsername(),
                worldName,
                pos.x(), pos.y(), pos.z(),
                pos.x(), pos.y() + player.getEyeHeight(), pos.z()
        );
    }

    @Override
    public SongCatalog getSongCatalog() {
        return musicManager.getCatalog();
    }

    @Override
    public Logger getLogger() {
        return logger;
    }

    @Override
    public boolean isWorldLoaded(String worldName) {
        return worldResolver.resolve(worldName) != null;
    }

    @Override
    public boolean matchesWorld(@Nullable String worldA, @Nullable String worldB) {
        if (worldA == null || worldB == null) {
            return false;
        }
        if (worldA.equalsIgnoreCase(worldB)) {
            return true;
        }
        Instance a = worldResolver.resolve(worldA);
        Instance b = worldResolver.resolve(worldB);
        return a != null && a == b;
    }

    @Override
    public String canonicalWorldName(@Nullable String worldName) {
        if (worldName == null || worldName.isBlank()) {
            return "";
        }
        Instance inst = worldResolver.resolve(worldName);
        return inst != null ? worldResolver.getWorldName(inst) : worldName.trim();
    }

    @Override
    public long getWorldFullTime(String worldName) {
        Instance inst = worldResolver.resolve(worldName);
        return inst != null ? inst.getWorldAge() : 0L;
    }

    @Override
    public long getWorldDayTime(String worldName) {
        Instance inst = worldResolver.resolve(worldName);
        if (inst == null) return 0L;
        long time = inst.getTime() % 24000L;
        return time < 0 ? time + 24000L : time;
    }

    @Override
    public List<OnlinePlayerInfo> getOnlinePlayersInWorld(String worldName) {
        Instance inst = worldResolver.resolve(worldName);
        if (inst == null) return List.of();
        Collection<Player> players = inst.getPlayers();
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
        Collection<Player> online = MinecraftServer.getConnectionManager().getOnlinePlayers();
        if (online.isEmpty()) return Map.of();
        Map<String, List<OnlinePlayerInfo>> byWorld = new HashMap<>();
        for (Player p : online) {
            if (p.isOnline() && p.getInstance() != null) {
                String worldName = worldResolver.getWorldName(p.getInstance());
                byWorld.computeIfAbsent(worldName, k -> new ArrayList<>()).add(toPlayerInfo(p));
            }
        }
        return byWorld;
    }

    @Override
    public @Nullable OnlinePlayerInfo getOnlinePlayer(UUID uuid) {
        Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
        return (p != null && p.isOnline() && p.getInstance() != null) ? toPlayerInfo(p) : null;
    }

    @Override
    public boolean isChunkLoaded(String worldName, int chunkX, int chunkZ) {
        Instance inst = worldResolver.resolve(worldName);
        return inst != null && inst.isChunkLoaded(chunkX, chunkZ);
    }

    @Override
    public boolean isBlockSolid(String worldName, int x, int y, int z) {
        Instance inst = worldResolver.resolve(worldName);
        if (inst == null || !inst.isChunkLoaded(x >> 4, z >> 4)) return false;
        return inst.getBlock(x, y, z).solid();
    }

    @Override
    public @Nullable AcousticWorldView getAcousticWorldView(String worldName) {
        Instance inst = worldResolver.resolve(worldName);
        return inst != null ? new MinestomAcousticWorldView(inst, worldName) : null;
    }

    @Override
    public SoundEmitter createDirectionalEmitter(SoundLocation location, int maxRange) {
        return new MinestomStaticSoundEmitter(location, maxRange, worldResolver);
    }

    @Override
    public SoundEmitter createNonDirectionalEmitter() {
        return new MinestomGlobalSoundEmitter(false);
    }

    @Override
    public boolean isListeningToVelocity(UUID playerUuid) {
        if (playerUuid == null || musicSyncManager == null) return false;
        return musicSyncManager.isExternalMusicMuted(playerUuid)
                || musicSyncManager.getSyncState(playerUuid).isPlaying();
    }

    @Override
    public void spawnNoteParticle(String worldName, double x, double y, double z) {
        Instance inst = worldResolver.resolve(worldName);
        if (inst == null) return;
        ParticlePacket packet = new ParticlePacket(Particle.NOTE, x, y, z, 0f, 0f, 0f, 0f, 1);
        for (Player p : inst.getPlayers()) {
            if (!p.isOnline()) continue;
            Pos pos = p.getPosition();
            double dx = pos.x() - x;
            double dy = pos.y() - y;
            double dz = pos.z() - z;
            if ((dx * dx + dy * dy + dz * dz) <= 64.0 * 64.0) {
                p.sendPacket(packet);
            }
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
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        if (player == null || !player.isOnline()) return;
        Instance inst = player.getInstance();
        if (inst == null || !worldResolver.matches(inst, blockLoc.world())) return;

        player.sendPacket(new ParticlePacket(
                Particle.NOTE, blockLoc.x() + 0.5, blockLoc.y() + 0.5, blockLoc.z() + 0.5, 0f, 0f, 0f, 0f, 1
        ));

        Particle.Dust dustColor;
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

        player.sendPacket(new ParticlePacket(
                dustColor, smoothedOrigin.x(), smoothedOrigin.y(), smoothedOrigin.z(), 0.1f, 0.1f, 0.1f, 0f, 4
        ));

        if (currentVol > 0.008f) {
            Pos pos = player.getPosition();
            double eyeX = pos.x();
            double eyeY = pos.y() + player.getEyeHeight();
            double eyeZ = pos.z();
            double rx = eyeX - smoothedOrigin.x();
            double ry = eyeY - smoothedOrigin.y();
            double rz = eyeZ - smoothedOrigin.z();
            double rayLen = Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (rayLen > 0.5) {
                double stepX = (rx / rayLen) * 1.2;
                double stepY = (ry / rayLen) * 1.2;
                double stepZ = (rz / rayLen) * 1.2;
                int count = (int) Math.min(15, rayLen / 1.2);
                double px = smoothedOrigin.x();
                double py = smoothedOrigin.y();
                double pz = smoothedOrigin.z();
                for (int i = 0; i < count; i++) {
                    px += stepX;
                    py += stepY;
                    pz += stepZ;
                    player.sendPacket(new ParticlePacket(DUST_BEAM, px, py, pz, 0f, 0f, 0f, 0f, 1));
                }
            }
        }

        String msg = String.format(
                "<gray>[<yellow>%s</yellow>]</gray> %s <gray>|</gray> Vol: <white>%.0f%%</white> <gray>|</gray> Exp: <white>%.0f%%</white> <gray>|</gray> Origin: <aqua>%.1f, %.1f, %.1f</aqua>",
                blockName,
                modeColor,
                currentVol * 100.0f,
                profile.exposure() * 100.0f,
                smoothedOrigin.x(), smoothedOrigin.y(), smoothedOrigin.z()
        );
        sendDebugBar(player, MiniMessage.miniMessage().deserialize(msg));
    }

    @Override
    public void renderAcousticsDebugMuted(UUID playerUuid, String blockName, SoundLocation blockLoc, float currentVol) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        if (player == null || !player.isOnline()) return;
        Instance inst = player.getInstance();
        if (inst != null && worldResolver.matches(inst, blockLoc.world())) {
            player.sendPacket(new ParticlePacket(
                    Particle.NOTE, blockLoc.x() + 0.5, blockLoc.y() + 0.5, blockLoc.z() + 0.5, 0f, 0f, 0f, 0f, 1
            ));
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
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        if (player != null && player.isOnline()) {
            player.sendMessage(message);
        }
    }

    @Override
    public boolean canBuildAt(UUID playerUuid, BlockPosition pos) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        Instance inst = worldResolver.resolve(pos.worldName());
        return player != null && inst != null && protectionHook.canBuildAt(player, inst, pos.x(), pos.y(), pos.z());
    }

    @Override
    public boolean canManageBlock(UUID playerUuid, UUID ownerUuid, @Nullable BlockPosition pos) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        if (player == null) return false;
        Instance inst = pos != null ? worldResolver.resolve(pos.worldName()) : null;
        int x = pos != null ? pos.x() : 0;
        int y = pos != null ? pos.y() : 0;
        int z = pos != null ? pos.z() : 0;
        return protectionHook.canManageBlock(player, ownerUuid, inst, x, y, z, permissionProvider);
    }

    @Override
    public boolean canHearInPlot(OnlinePlayerInfo listener, BlockPosition blockPos) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(listener.uuid());
        Instance inst = worldResolver.resolve(blockPos.worldName());
        return player != null && inst != null && protectionHook.canHearInPlot(player, inst, blockPos.x(), blockPos.y(), blockPos.z());
    }

    @Override
    public @Nullable PermissionSubject getPermissionSubject(UUID playerUuid) {
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        return player != null ? permissionProvider.toSubject(player) : null;
    }

    @Override
    public boolean isPrimaryThread() {
        return true;
    }

    @Override
    public void runAsync(Runnable task) {
        CompletableFuture.runAsync(task);
    }

    @Override
    public void runAsyncDelayed(Runnable task, long delayTicks) {
        if (!MinecraftServer.isStarted()) {
            CompletableFuture.runAsync(task);
            return;
        }
        MinecraftServer.getSchedulerManager()
                .buildTask(() -> CompletableFuture.runAsync(task))
                .delay(TaskSchedule.tick((int) Math.max(1L, delayTicks)))
                .executionType(ExecutionType.TICK_START)
                .schedule();
    }

    @Override
    public void openPlayerMusicBlockMenu(UUID playerUuid, PlayerMusicBlockCore block) {
        MinestomPlayerMusicBlockDialogMenu menu = this.dialogMenu;
        if (menu == null) return;
        Player player = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        if (player != null && player.isOnline()) {
            menu.openBlockMenuDirect(player, block);
        }
    }
}
