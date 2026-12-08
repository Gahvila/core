package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.i18n.Language;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared catalog of all cosmetic particle effects across Paper and Minestom.
 */
public enum ParticleEffectType {
    NONE("none", "Ei mitään", "Ei aktiivista partikkelia.", null, (p, e, s, t) -> {}),
    SMOKE("smoke", "Savu", "Pehmeää savua leijailee jalkojesi ympärillä.", "gahvilacore.particles.smoke", ParticleStylesCore::smokeEffect),
    FIRE("fire", "Tuli", "Hehkuvia liekkejä ja kipinöitä ympärilläsi.", "gahvilacore.particles.fire", ParticleStylesCore::fireEffect),
    KIMALLUS("kimallus", "Kimallus", "Komeutta hehkuva hento kimallus pääsi ympärillä.", "gahvilacore.particles.kimallus", ParticleStylesCore::kimallusEffect),
    TAIKAMATTO("taikamatto", "Taikamatto", "Sininen olento, joka muuttuu taikamatoksi lentäessäsi.", "gahvilacore.particles.taikamatto", ParticleStylesCore::taikamattoEffect),
    VISUALISOIJA("visualisoija", "Visualisoija", "Musiikin taajuuksiin reagoiva 3D-spektrirengas ympärilläsi.", "gahvilacore.particles.visualisoija", ParticleStylesCore::visualisoijaEffect),
    SADEPILVI("sadepilvi", "Sadepilvi", "Pieni sadepilvi leijailee pääsi yläpuolella sadettaen vesipisaroita.", "gahvilacore.particles.sadepilvi", ParticleStylesCore::sadepilviEffect),
    LINNUNRATA("linnunrata", "Linnunrata", "Pääsi yläpuolella pyörivä kimalteleva miniatyyri-spiraaligalaksi.", "gahvilacore.particles.linnunrata", ParticleStylesCore::linnunrataEffect),
    ENKELIN_SIIVET("enkelinsiivet", "Enkelin siivet", "Hohtavat ja sulavasti lepattavat enkelin siivet selässäsi.", "gahvilacore.particles.enkelinsiivet", ParticleStylesCore::enkelinSiivetEffect);

    @FunctionalInterface
    public interface EffectRenderer {
        void spawn(ParticlePlayerSnapshot player, ParticleEmitter emitter, @Nullable MusicSyncState sync, int tick);
    }

    private final String id;
    private final String displayName;
    private final String description;
    private final @Nullable String permissionNode;
    private final EffectRenderer renderer;

    ParticleEffectType(
            String id,
            String displayName,
            String description,
            @Nullable String permissionNode,
            EffectRenderer renderer
    ) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.permissionNode = permissionNode;
        this.renderer = renderer;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDisplayName(Language language) {
        if (language != Language.EN) {
            return displayName;
        }
        return switch (this) {
            case NONE -> "None";
            case SMOKE -> "Smoke";
            case FIRE -> "Fire";
            case KIMALLUS -> "Sparkle";
            case TAIKAMATTO -> "Magic Carpet";
            case VISUALISOIJA -> "Visualizer";
            case SADEPILVI -> "Rain Cloud";
            case LINNUNRATA -> "Milky Way";
            case ENKELIN_SIIVET -> "Angel Wings";
        };
    }

    public String getDescription() {
        return description;
    }

    public String getDescription(Language language) {
        if (language != Language.EN) {
            return description;
        }
        return switch (this) {
            case NONE -> "No active particle.";
            case SMOKE -> "Soft smoke drifting around your feet.";
            case FIRE -> "Glowing flames and embers around you.";
            case KIMALLUS -> "A gentle radiant shimmer around your head.";
            case TAIKAMATTO -> "A blue spirit that turns into a magic carpet while flying.";
            case VISUALISOIJA -> "3D holographic audio wings reacting to your music.";
            case SADEPILVI -> "A small rain cloud floating above your head with falling droplets.";
            case LINNUNRATA -> "A spinning miniature spiral galaxy above your head.";
            case ENKELIN_SIIVET -> "Glowing angel wings gracefully fluttering on your back.";
        };
    }

    public String getPermissionNode() {
        return permissionNode != null ? permissionNode : "gahvilacore.particles." + this.name().toLowerCase(Locale.ROOT);
    }

    public boolean isNone() {
        return this == NONE;
    }

    public void spawn(ParticlePlayerSnapshot player, ParticleEmitter emitter, @Nullable MusicSyncState sync, int tick) {
        if (renderer != null && player != null && emitter != null) {
            renderer.spawn(player, emitter, sync, tick);
        }
    }

    public static boolean isClearAlias(@Nullable String name) {
        return name != null && (name.equalsIgnoreCase("none")
                || name.equalsIgnoreCase("off")
                || name.equalsIgnoreCase("pois"));
    }

    public static ParticleEffectType fromString(@Nullable String name) {
        if (name == null || name.isBlank() || isClearAlias(name)) {
            return NONE;
        }
        String trimmed = name.trim();
        for (ParticleEffectType effect : values()) {
            if (effect.name().equalsIgnoreCase(trimmed) || effect.id.equalsIgnoreCase(trimmed)) {
                return effect;
            }
        }
        if (trimmed.equalsIgnoreCase("siivet") || trimmed.equalsIgnoreCase("wings")
                || trimmed.equalsIgnoreCase("enkelinsiivet") || trimmed.equalsIgnoreCase("enkelin_siivet")) {
            return ENKELIN_SIIVET;
        }
        if (trimmed.equalsIgnoreCase("pilvi") || trimmed.equalsIgnoreCase("cloud")
                || trimmed.equalsIgnoreCase("rain") || trimmed.equalsIgnoreCase("sade")) {
            return SADEPILVI;
        }
        if (trimmed.equalsIgnoreCase("galaxy") || trimmed.equalsIgnoreCase("galaksi")
                || trimmed.equalsIgnoreCase("milkyway")) {
            return LINNUNRATA;
        }
        return NONE;
    }

    /**
     * Returns permission nodes for all selectable (non-NONE) particle effects.
     */
    public static List<String> getAllPermissionNodes() {
        List<String> nodes = new ArrayList<>();
        for (ParticleEffectType effect : values()) {
            if (effect != NONE) {
                nodes.add(effect.getPermissionNode());
            }
        }
        return List.copyOf(nodes);
    }
}
