package net.gahvila.gahvilacore.minestom.particles;

import net.gahvila.gahvilacore.particles.ParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleKind;
import net.gahvila.gahvilacore.particles.ParticlePlayerSnapshot;
import net.kyori.adventure.text.format.TextColor;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.EntityPose;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.network.packet.server.play.ParticlePacket;
import net.minestom.server.particle.Particle;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;

/**
 * Minestom {@link ParticleEmitter} sending native {@link ParticlePacket}s to nearby viewers.
 */
public final class MinestomParticleEmitter implements ParticleEmitter {

    private static final double VIEWER_PREFILTER_RADIUS_SQ = (DEFAULT_VIEW_DISTANCE + 8.0) * (DEFAULT_VIEW_DISTANCE + 8.0);
    private static final EnumMap<ParticleKind, Particle> SIMPLE_PARTICLES = new EnumMap<>(ParticleKind.class);

    static {
        SIMPLE_PARTICLES.put(ParticleKind.SMOKE, Particle.SMOKE);
        SIMPLE_PARTICLES.put(ParticleKind.CAMPFIRE_COSY_SMOKE, Particle.CAMPFIRE_COSY_SMOKE);
        SIMPLE_PARTICLES.put(ParticleKind.FLAME, Particle.FLAME);
        SIMPLE_PARTICLES.put(ParticleKind.SMALL_FLAME, Particle.SMALL_FLAME);
        SIMPLE_PARTICLES.put(ParticleKind.LAVA, Particle.LAVA);
        SIMPLE_PARTICLES.put(ParticleKind.END_ROD, Particle.END_ROD);
        SIMPLE_PARTICLES.put(ParticleKind.ELECTRIC_SPARK, Particle.ELECTRIC_SPARK);
        SIMPLE_PARTICLES.put(ParticleKind.GLOW, Particle.GLOW);
        SIMPLE_PARTICLES.put(ParticleKind.ENCHANT, Particle.ENCHANT);
        SIMPLE_PARTICLES.put(ParticleKind.CLOUD, Particle.CLOUD);
        SIMPLE_PARTICLES.put(ParticleKind.FALLING_DRIPSTONE_WATER, Particle.FALLING_DRIPSTONE_WATER);
        SIMPLE_PARTICLES.put(ParticleKind.DRIPPING_WATER, Particle.DRIPPING_WATER);
        SIMPLE_PARTICLES.put(ParticleKind.NOTE, Particle.NOTE);
    }

    private final List<Player> nearbyViewers;

    private MinestomParticleEmitter(List<Player> nearbyViewers) {
        this.nearbyViewers = nearbyViewers;
    }

    /**
     * Creates an emitter pre-filtered to online players within view distance of {@code origin} in {@code instance}.
     */
    public static MinestomParticleEmitter forOrigin(Instance instance, Pos origin) {
        Collection<Player> players = instance.getPlayers();
        if (players.isEmpty()) {
            return new MinestomParticleEmitter(List.of());
        }
        List<Player> viewers = new ArrayList<>(players.size());
        double ox = origin.x();
        double oy = origin.y();
        double oz = origin.z();
        for (Player viewer : players) {
            if (!viewer.isOnline()) continue;
            Pos vPos = viewer.getPosition();
            double dx = vPos.x() - ox;
            double dy = vPos.y() - oy;
            double dz = vPos.z() - oz;
            if ((dx * dx + dy * dy + dz * dz) <= VIEWER_PREFILTER_RADIUS_SQ) {
                viewers.add(viewer);
            }
        }
        return new MinestomParticleEmitter(viewers);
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
        if (nearbyViewers.isEmpty()) return;
        Particle particle = SIMPLE_PARTICLES.get(kind);
        if (particle != null) {
            broadcast(x, y, z, new ParticlePacket(particle, false, false, x, y, z, offsetX, offsetY, offsetZ, speed, count));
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
        if (nearbyViewers.isEmpty()) return;
        int r = clampChannel(red);
        int g = clampChannel(green);
        int b = clampChannel(blue);
        Particle dust = Particle.DUST.withProperties(TextColor.color(r, g, b), scale);
        broadcast(x, y, z, new ParticlePacket(dust, false, false, x, y, z, offsetX, offsetY, offsetZ, speed, count));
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
        if (nearbyViewers.isEmpty()) return;
        TextColor from = TextColor.color(clampChannel(fromRed), clampChannel(fromGreen), clampChannel(fromBlue));
        TextColor to = TextColor.color(clampChannel(toRed), clampChannel(toGreen), clampChannel(toBlue));
        Particle dust = Particle.DUST_COLOR_TRANSITION.withProperties(from, to, scale);
        broadcast(x, y, z, new ParticlePacket(dust, false, false, x, y, z, offsetX, offsetY, offsetZ, speed, count));
    }

    private void broadcast(double x, double y, double z, ParticlePacket packet) {
        for (int i = 0, size = nearbyViewers.size(); i < size; i++) {
            Player viewer = nearbyViewers.get(i);
            if (!viewer.isOnline()) continue;
            Pos vPos = viewer.getPosition();
            double dx = vPos.x() - x;
            double dy = vPos.y() - y;
            double dz = vPos.z() - z;
            if ((dx * dx + dy * dy + dz * dz) <= DEFAULT_VIEW_DISTANCE_SQ) {
                viewer.sendPacket(packet);
            }
        }
    }

    private static int clampChannel(float value) {
        int scaled = Math.round(value * 255.0f);
        return Math.max(0, Math.min(255, scaled));
    }

    public static ParticlePlayerSnapshot snapshotOf(Player player) {
        Pos pos = player.getPosition();
        float yaw = pos.yaw();
        return new ParticlePlayerSnapshot(
                player.getUuid(),
                pos.x(),
                pos.y(),
                pos.z(),
                yaw,
                pos.pitch(),
                yaw,
                player.isFlying(),
                player.isFlyingWithElytra(),
                player.isSneaking(),
                player.getPose() == EntityPose.SWIMMING,
                player.getVehicle() != null,
                player.isOnGround(),
                player.isSprinting()
        );
    }
}
