package net.gahvila.gahvilacore.profiles.particles.backend.enums;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.profiles.particles.backend.packet.PaperParticleEmitter;
import net.gahvila.gahvilacore.particles.ParticleEffectType;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Paper compatibility wrapper around shared {@link ParticleEffectType}.
 */
public enum ParticleEffect {
    NONE(ParticleEffectType.NONE),
    SMOKE(ParticleEffectType.SMOKE),
    FIRE(ParticleEffectType.FIRE),
    KIMALLUS(ParticleEffectType.KIMALLUS),
    TAIKAMATTO(ParticleEffectType.TAIKAMATTO),
    VISUALISOIJA(ParticleEffectType.VISUALISOIJA),
    SADEPILVI(ParticleEffectType.SADEPILVI),
    LINNUNRATA(ParticleEffectType.LINNUNRATA),
    ENKELIN_SIIVET(ParticleEffectType.ENKELIN_SIIVET);

    private final ParticleEffectType type;

    ParticleEffect(ParticleEffectType type) {
        this.type = type;
    }

    public ParticleEffectType toType() {
        return type;
    }

    public String getId() {
        return type.getId();
    }

    public String getDisplayName() {
        return type.getDisplayName();
    }

    public String getDescription() {
        return type.getDescription();
    }

    public String getPermissionNode() {
        return type.getPermissionNode();
    }

    public void spawn(Player player, int tick) {
        if (player == null || type.isNone()) return;
        World world = player.getWorld();
        if (world == null) return;
        MusicSyncState sync = (type == ParticleEffectType.VISUALISOIJA
                && GahvilaCore.getInstance() != null
                && GahvilaCore.getInstance().getMusicSyncManager() != null)
                ? GahvilaCore.getInstance().getMusicSyncManager().getSyncState(player)
                : null;
        type.spawn(PaperParticleEmitter.snapshotOf(player), new PaperParticleEmitter(world), sync, tick);
    }

    public static ParticleEffect fromType(ParticleEffectType type) {
        if (type == null) return NONE;
        return switch (type) {
            case NONE -> NONE;
            case SMOKE -> SMOKE;
            case FIRE -> FIRE;
            case KIMALLUS -> KIMALLUS;
            case TAIKAMATTO -> TAIKAMATTO;
            case VISUALISOIJA -> VISUALISOIJA;
            case SADEPILVI -> SADEPILVI;
            case LINNUNRATA -> LINNUNRATA;
            case ENKELIN_SIIVET -> ENKELIN_SIIVET;
        };
    }

    public static ParticleEffect fromString(String name) {
        return fromType(ParticleEffectType.fromString(name));
    }
}
