package net.gahvila.gahvilacore.Profiles.Particles.Backend.Enum;

import net.gahvila.gahvilacore.Profiles.Particles.Backend.Effect.ParticleSpawner;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Effect.ParticleStyles;
import org.bukkit.entity.Player;

/**
 * Modular particle cosmetic definitions.
 * Add new particle effects here by providing an identifier, display name, description,
 * permission node, and spawner function.
 */
public enum ParticleEffect {
    NONE("none", "Ei mitään", "Ei aktiivista partikkelia.", null, (player, tick) -> {}),
    SMOKE("smoke", "Savu", "Pehmeää savua leijailee jalkojesi ympärillä.", "gahvilacore.particles.smoke", ParticleStyles::smokeEffect),
    FIRE("fire", "Tuli", "Hehkuvia liekkejä ja kipinöitä ympärilläsi.", "gahvilacore.particles.fire", ParticleStyles::fireEffect),
    KIMALLUS("kimallus", "Kimallus", "Komeutta hehkuva hento kimallus pääsi ympärillä.", "gahvilacore.particles.kimallus", ParticleStyles::kimallusEffect),
    TAIKAMATTO("taikamatto", "Taikamatto", "Sininen olento, joka muuttuu taikamatoksi lentäessäsi.", "gahvilacore.particles.taikamatto", ParticleStyles::taikamattoEffect),
    VISUALISOIJA("visualisoija", "Visualisoija", "Musiikkiin reagoiva 3D-visualisoija vanhan ajan hengessä.", "gahvilacore.particles.visualisoija", ParticleStyles::visualisoijaEffect),
    SADEPILVI("sadepilvi", "Sadepilvi", "Pieni sadepilvi leijailee pääsi yläpuolella sadettaen vesipisaroita.", "gahvilacore.particles.sadepilvi", ParticleStyles::sadepilviEffect),
    LINNUNRATA("linnunrata", "Linnunrata", "Pääsi yläpuolella pyörivä kimalteleva miniatyyri-spiraaligalaksi.", "gahvilacore.particles.linnunrata", ParticleStyles::linnunrataEffect),
    ENKELIN_SIIVET("enkelinsiivet", "Enkelin siivet", "Hohtavat ja sulavasti lepattavat enkelin siivet selässäsi.", "gahvilacore.particles.enkelinsiivet", ParticleStyles::enkelinSiivetEffect);

    private final String id;
    private final String displayName;
    private final String description;
    private final String permissionNode;
    private final ParticleSpawner spawner;

    ParticleEffect(String id, String displayName, String description, String permissionNode, ParticleSpawner spawner) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.permissionNode = permissionNode;
        this.spawner = spawner;
    }

    public String getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getDescription() {
        return description;
    }

    public String getPermissionNode() {
        return permissionNode != null ? permissionNode : "gahvilacore.particles." + this.name().toLowerCase();
    }

    public void spawn(Player player, int tick) {
        if (spawner != null) {
            spawner.spawn(player, tick);
        }
    }

    public static ParticleEffect fromString(String name) {
        if (name == null || name.isBlank() || name.equalsIgnoreCase("none") || name.equalsIgnoreCase("off") || name.equalsIgnoreCase("pois")) {
            return NONE;
        }
        for (ParticleEffect effect : values()) {
            if (effect.name().equalsIgnoreCase(name) || effect.id.equalsIgnoreCase(name)) {
                return effect;
            }
        }
        if (name.equalsIgnoreCase("siivet") || name.equalsIgnoreCase("wings") || name.equalsIgnoreCase("enkelinsiivet") || name.equalsIgnoreCase("enkelin_siivet")) {
            return ENKELIN_SIIVET;
        }
        if (name.equalsIgnoreCase("pilvi") || name.equalsIgnoreCase("cloud") || name.equalsIgnoreCase("rain") || name.equalsIgnoreCase("sade")) {
            return SADEPILVI;
        }
        if (name.equalsIgnoreCase("galaxy") || name.equalsIgnoreCase("galaksi") || name.equalsIgnoreCase("milkyway")) {
            return LINNUNRATA;
        }
        return NONE;
    }
}

