package net.gahvila.gahvilacore.profiles.particles.backend.effect;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.profiles.particles.backend.packet.PaperParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleStylesCore;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.UUID;

/**
 * Paper facade delegating all particle rendering and state management to {@link ParticleStylesCore}.
 */
public final class ParticleStyles {

    private ParticleStyles() {}

    public static void cleanup(UUID uuid) {
        ParticleStylesCore.cleanup(uuid);
    }

    public static void clearAll() {
        ParticleStylesCore.clearAll();
    }

    public static float[] hsvToRgb(float h, float s, float v) {
        return ParticleStylesCore.hsvToRgb(h, s, v);
    }

    public static void smokeEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::smokeEffect);
    }

    public static void fireEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::fireEffect);
    }

    public static void kimallusEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::kimallusEffect);
    }

    public static void taikamattoEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::taikamattoEffect);
    }

    public static void visualisoijaEffect(Player player, int tick) {
        spawn(player, tick, true, ParticleStylesCore::visualisoijaEffect);
    }

    public static void sadepilviEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::sadepilviEffect);
    }

    public static void linnunrataEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::linnunrataEffect);
    }

    public static void enkelinSiivetEffect(Player player, int tick) {
        spawn(player, tick, false, ParticleStylesCore::enkelinSiivetEffect);
    }

    private static void spawn(
            Player player,
            int tick,
            boolean withMusicSync,
            net.gahvila.gahvilacore.particles.ParticleEffectType.EffectRenderer renderer
    ) {
        if (player == null) return;
        World world = player.getWorld();
        if (world == null) return;
        MusicSyncState sync = (withMusicSync
                && GahvilaCore.getInstance() != null
                && GahvilaCore.getInstance().getMusicSyncManager() != null)
                ? GahvilaCore.getInstance().getMusicSyncManager().getSyncState(player)
                : null;
        renderer.spawn(PaperParticleEmitter.snapshotOf(player), new PaperParticleEmitter(world), sync, tick);
    }
}
