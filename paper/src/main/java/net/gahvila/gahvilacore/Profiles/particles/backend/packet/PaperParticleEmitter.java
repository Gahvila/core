package net.gahvila.gahvilacore.profiles.particles.backend.packet;

import com.github.retrooper.packetevents.protocol.particle.Particle;
import com.github.retrooper.packetevents.protocol.particle.data.ParticleDustColorTransitionData;
import com.github.retrooper.packetevents.protocol.particle.data.ParticleDustData;
import com.github.retrooper.packetevents.protocol.particle.type.ParticleTypes;
import net.gahvila.gahvilacore.particles.ParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleKind;
import net.gahvila.gahvilacore.particles.ParticlePlayerSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.EnumMap;

/**
 * Paper {@link ParticleEmitter} backed by PacketEvents ({@link PacketParticleUtil}).
 */
public final class PaperParticleEmitter implements ParticleEmitter {

    private static final EnumMap<ParticleKind, Particle<?>> SIMPLE_PARTICLES = new EnumMap<>(ParticleKind.class);

    static {
        SIMPLE_PARTICLES.put(ParticleKind.SMOKE, new Particle<>(ParticleTypes.SMOKE));
        SIMPLE_PARTICLES.put(ParticleKind.CAMPFIRE_COSY_SMOKE, new Particle<>(ParticleTypes.CAMPFIRE_COSY_SMOKE));
        SIMPLE_PARTICLES.put(ParticleKind.FLAME, new Particle<>(ParticleTypes.FLAME));
        SIMPLE_PARTICLES.put(ParticleKind.SMALL_FLAME, new Particle<>(ParticleTypes.SMALL_FLAME));
        SIMPLE_PARTICLES.put(ParticleKind.LAVA, new Particle<>(ParticleTypes.LAVA));
        SIMPLE_PARTICLES.put(ParticleKind.END_ROD, new Particle<>(ParticleTypes.END_ROD));
        SIMPLE_PARTICLES.put(ParticleKind.ELECTRIC_SPARK, new Particle<>(ParticleTypes.ELECTRIC_SPARK));
        SIMPLE_PARTICLES.put(ParticleKind.GLOW, new Particle<>(ParticleTypes.GLOW));
        SIMPLE_PARTICLES.put(ParticleKind.ENCHANT, new Particle<>(ParticleTypes.ENCHANT));
        SIMPLE_PARTICLES.put(ParticleKind.CLOUD, new Particle<>(ParticleTypes.CLOUD));
        SIMPLE_PARTICLES.put(ParticleKind.FALLING_DRIPSTONE_WATER, new Particle<>(ParticleTypes.FALLING_DRIPSTONE_WATER));
        SIMPLE_PARTICLES.put(ParticleKind.DRIPPING_WATER, new Particle<>(ParticleTypes.DRIPPING_WATER));
        SIMPLE_PARTICLES.put(ParticleKind.NOTE, new Particle<>(ParticleTypes.NOTE));
    }

    private final World world;

    public PaperParticleEmitter(World world) {
        this.world = world;
    }

    @Override
    public void spawn(
            double x,
            double y,
            double z,
            ParticleKind kind,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    ) {
        Particle<?> particle = SIMPLE_PARTICLES.get(kind);
        if (particle != null) {
            PacketParticleUtil.spawnParticle(world, x, y, z, particle, count, offsetX, offsetY, offsetZ, speed);
        }
    }

    @Override
    public void spawnDust(
            double x,
            double y,
            double z,
            float scale,
            float red,
            float green,
            float blue,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    ) {
        Particle<ParticleDustData> dust = new Particle<>(
                ParticleTypes.DUST,
                new ParticleDustData(scale, red, green, blue)
        );
        PacketParticleUtil.spawnParticle(world, x, y, z, dust, count, offsetX, offsetY, offsetZ, speed);
    }

    @Override
    public void spawnDustTransition(
            double x,
            double y,
            double z,
            float scale,
            float fromRed,
            float fromGreen,
            float fromBlue,
            float toRed,
            float toGreen,
            float toBlue,
            int count,
            float offsetX,
            float offsetY,
            float offsetZ,
            float speed
    ) {
        Particle<ParticleDustColorTransitionData> dust = new Particle<>(
                ParticleTypes.DUST_COLOR_TRANSITION,
                new ParticleDustColorTransitionData(scale, fromRed, fromGreen, fromBlue, toRed, toGreen, toBlue)
        );
        PacketParticleUtil.spawnParticle(world, x, y, z, dust, count, offsetX, offsetY, offsetZ, speed);
    }

    public static ParticlePlayerSnapshot snapshotOf(Player player) {
        Location loc = player.getLocation();
        return new ParticlePlayerSnapshot(
                player.getUniqueId(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw(),
                loc.getPitch(),
                player.getBodyYaw(),
                player.isFlying(),
                player.isGliding(),
                player.isSneaking(),
                player.isSwimming(),
                player.isInsideVehicle(),
                player.isOnGround(),
                player.isSprinting()
        );
    }
}
