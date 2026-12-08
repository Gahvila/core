package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Platform bridge allowing {@link AdminMusicBlockCore}, {@link AdminMusicBlockManagerCore},
 * {@link PlayerMusicBlockCore}, and {@link PlayerMusicBlockManagerCore} to run identically
 * on both Paper and Minestom.
 */
public interface MusicBlockPlatform {

    record OnlinePlayerInfo(
            UUID uuid,
            int entityId,
            String name,
            String worldName,
            double x,
            double y,
            double z,
            double eyeX,
            double eyeY,
            double eyeZ
    ) {
        public double distanceSquaredTo(double tx, double ty, double tz) {
            double dx = x - tx;
            double dy = y - ty;
            double dz = z - tz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    record BlockPosition(String worldName, int x, int y, int z) {}

    SongCatalog getSongCatalog();

    Logger getLogger();

    boolean isWorldLoaded(String worldName);

    default boolean matchesWorld(@Nullable String worldA, @Nullable String worldB) {
        return worldA != null && worldA.equals(worldB);
    }

    default String canonicalWorldName(@Nullable String worldName) {
        return worldName != null ? worldName : "";
    }

    long getWorldFullTime(String worldName);

    long getWorldDayTime(String worldName);

    List<OnlinePlayerInfo> getOnlinePlayersInWorld(String worldName);

    Map<String, List<OnlinePlayerInfo>> getOnlinePlayersByWorld();

    @Nullable OnlinePlayerInfo getOnlinePlayer(UUID uuid);

    boolean isChunkLoaded(String worldName, int chunkX, int chunkZ);

    boolean isBlockSolid(String worldName, int x, int y, int z);

    @Nullable AcousticWorldView getAcousticWorldView(String worldName);

    /**
     * Creates a directional 3D emitter anchored at {@code location}.
     * Implementations should also implement {@link net.gahvila.gahvilacore.music.engine.player.emitter.AcousticControl}.
     */
    SoundEmitter createDirectionalEmitter(SoundLocation location, int maxRange);

    /**
     * Creates a non-directional (stereo) world-scoped emitter with blanket-stop disabled.
     * Implementations should also implement {@link net.gahvila.gahvilacore.music.engine.player.emitter.AcousticControl}.
     */
    SoundEmitter createNonDirectionalEmitter();

    boolean isListeningToVelocity(UUID playerUuid);

    void spawnNoteParticle(String worldName, double x, double y, double z);

    void renderAcousticsDebug(
            UUID playerUuid,
            String blockName,
            SoundLocation blockLoc,
            MusicBlockAcousticsCore.AcousticProfile profile,
            float currentVol,
            SoundLocation smoothedOrigin
    );

    void renderAcousticsDebugMuted(UUID playerUuid, String blockName, SoundLocation blockLoc, float currentVol);

    void sendMessage(UUID playerUuid, Component message);

    boolean canBuildAt(UUID playerUuid, BlockPosition pos);

    boolean canManageBlock(UUID playerUuid, UUID ownerUuid, @Nullable BlockPosition pos);

    boolean canHearInPlot(OnlinePlayerInfo listener, BlockPosition blockPos);

    @Nullable PermissionSubject getPermissionSubject(UUID playerUuid);

    boolean isPrimaryThread();

    void runAsync(Runnable task);

    void runAsyncDelayed(Runnable task, long delayTicks);

    default void openPlayerMusicBlockMenu(UUID playerUuid, PlayerMusicBlockCore block) {}
}
