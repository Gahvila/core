package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.music.acoustics.AcousticWorldView;
import net.gahvila.gahvilacore.music.acoustics.MusicBlockAcousticsCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

/**
 * Paper adapter around {@link MusicBlockAcousticsCore}.
 */
public final class MusicBlockAcoustics {

    private MusicBlockAcoustics() {}

    public enum PropagationMode {
        DIRECT,
        PORTAL,
        SHADOW,
        ISOLATED;

        public static PropagationMode fromCore(MusicBlockAcousticsCore.PropagationMode mode) {
            return switch (mode) {
                case DIRECT -> DIRECT;
                case PORTAL -> PORTAL;
                case SHADOW -> SHADOW;
                case ISOLATED -> ISOLATED;
            };
        }
    }

    public record AcousticProfile(
            Location soundLocation,
            float volumeMultiplier,
            float pitchModifier,
            boolean isOccluded,
            PropagationMode mode,
            float exposure
    ) {}

    private static final Set<Material> ACOUSTIC_FIXTURES = EnumSet.noneOf(Material.class);

    static {
        for (Material mat : Material.values()) {
            if (mat.isLegacy()) continue;
            if (MusicBlockAcousticsCore.isAcousticFixtureKey(mat.name())) {
                ACOUSTIC_FIXTURES.add(mat);
            }
        }
    }

    public static boolean toggleDebug(UUID uuid) {
        return MusicBlockAcousticsCore.toggleDebug(uuid);
    }

    public static boolean isDebugging(UUID uuid) {
        return MusicBlockAcousticsCore.isDebugging(uuid);
    }

    public static void clearDebug(UUID uuid) {
        MusicBlockAcousticsCore.clearDebug(uuid);
    }

    public static boolean isAcousticFixture(Block block) {
        return block != null && ACOUSTIC_FIXTURES.contains(block.getType());
    }

    public static AcousticWorldView worldView(World world) {
        return new BukkitAcousticWorldView(world);
    }

    public static AcousticProfile calculateAcoustics(Location blockLoc, Player player, int maxRange) {
        if (blockLoc == null || player == null || !player.isOnline()) {
            return new AcousticProfile(blockLoc, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }
        World world = blockLoc.getWorld();
        Location eye = player.getEyeLocation();
        if (world == null || !world.equals(eye.getWorld())) {
            return new AcousticProfile(blockLoc, 0.0f, 1.0f, true, PropagationMode.ISOLATED, 0.0f);
        }
        Location chest = player.getLocation().add(0, 1.0, 0);
        MusicBlockAcousticsCore.AcousticProfile core = MusicBlockAcousticsCore.calculateAcoustics(
                worldView(world),
                blockLoc.getX(), blockLoc.getY(), blockLoc.getZ(),
                eye.getX(), eye.getY(), eye.getZ(),
                chest.getX(), chest.getY(), chest.getZ(),
                maxRange
        );
        SoundLocation sl = core.soundLocation();
        Location loc = new Location(world, sl.x(), sl.y(), sl.z());
        return new AcousticProfile(
                loc,
                core.volumeMultiplier(),
                core.pitchModifier(),
                core.isOccluded(),
                PropagationMode.fromCore(core.mode()),
                core.exposure()
        );
    }

    private record BukkitAcousticWorldView(World world) implements AcousticWorldView {

        @Override
        public String worldName() {
            return world.getName();
        }

        @Override
        public boolean isRayClear(
                double startX, double startY, double startZ,
                double endX, double endY, double endZ,
                double blockCenterX, double blockCenterY, double blockCenterZ,
                double centerTolerance
        ) {
            double dx = endX - startX;
            double dy = endY - startY;
            double dz = endZ - startZ;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (dist <= 0.001) {
                return true;
            }
            Location origin = new Location(world, startX, startY, startZ);
            Vector dir = new Vector(dx / dist, dy / dist, dz / dist);
            RayTraceResult hit = world.rayTraceBlocks(origin, dir, dist, FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitBlock() == null) {
                return true;
            }
            if (centerTolerance > 0.0) {
                Vector hitPos = hit.getHitPosition();
                double hx = hitPos.getX() - blockCenterX;
                double hy = hitPos.getY() - blockCenterY;
                double hz = hitPos.getZ() - blockCenterZ;
                return (hx * hx + hy * hy + hz * hz) <= (centerTolerance * centerTolerance);
            }
            return false;
        }

        @Override
        public float getAcousticPassability(int x, int y, int z) {
            Block block = world.getBlockAt(x, y, z);
            Material mat = block.getType();
            if (mat.isAir() || block.isPassable()) {
                return 1.0f;
            }
            if (Tag.DOORS.isTagged(mat) || Tag.TRAPDOORS.isTagged(mat)) {
                BlockData data = block.getBlockData();
                if (data instanceof Openable openable) {
                    if (openable.isOpen()) {
                        return 1.0f;
                    }
                    if (Tag.WOODEN_DOORS.isTagged(mat) || Tag.WOODEN_TRAPDOORS.isTagged(mat)) {
                        return 0.35f;
                    }
                    return 0.0f;
                }
            }
            return 0.0f;
        }

        @Override
        public boolean isAcousticFixture(int x, int y, int z) {
            return ACOUSTIC_FIXTURES.contains(world.getBlockAt(x, y, z).getType());
        }
    }
}
