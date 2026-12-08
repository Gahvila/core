package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorModelData;
import net.gahvila.gahvilacore.pets.impostor.ImpostorRenderConfig;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Central modular registry of companion pet types.
 * Built-in pets (starting with Rem) are registered automatically; additional pets can be registered
 * dynamically without modifying core pet logic.
 */
public final class PetRegistry {

    private static final PetRegistry DEFAULT = new PetRegistry();

    public static final PetDefinition REM = new PetDefinition(
            "rem",
            "Rem",
            "gahvila.pet.rem",
            List.of("deadlock_rem", "gargoyle"),
            new PetVisualSpec.ImpostorVisualSpec(
                    ImpostorModelData.DEFAULT_REM_RESOURCE,
                    "rem/rem_model.bin",
                    ImpostorRenderConfig.builder()
                            .scale(0.85f)
                            .viewDistance(40.0)
                            .lod1Distance(12.0)
                            .lod2Distance(24.0)
                            .speechBubbles(false)
                            .build(),
                    PetAnimationState::defaultClipName
            ),
            PetBehaviorProfile.defaultCompanion(),
            PetSoundProfile.REM
    );

    public static final PetDefinition VERITY = new PetDefinition(
            "verity",
            "Verity",
            "gahvila.pet.verity",
            List.of("smiley", "ball", "pallo"),
            VerityDisplayModel.buildVisualSpec(),
            PetBehaviorProfile.rollingCompanion(),
            PetSoundProfile.VERITY
    );

    public static final PetDefinition EMERALD_KING600 = new PetDefinition(
            "emerald_king600",
            "Emerald_king600",
            "gahvila.pet.emerald_king600",
            List.of("emeraldking600", "emeraldking", "emerald"),
            new PetVisualSpec.PlayerNpcVisualSpec(
                    "Emerald_king600",
                    0.5f,
                    40.0,
                    true,
                    "minecraft:dragon_head",
                    "minecraft:golden_chestplate",
                    "minecraft:golden_leggings",
                    "minecraft:golden_boots"
            ),
            PetBehaviorProfile.playerNpcCompanion(),
            PetSoundProfile.PLAYER_NPC
    );

    static {
        DEFAULT.register(REM);
        DEFAULT.register(VERITY);
        DEFAULT.register(EMERALD_KING600);
    }

    private final Map<String, PetDefinition> byId = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<PetDefinition> ordered = new CopyOnWriteArrayList<>();

    public PetRegistry() {
    }

    public static PetRegistry getDefault() {
        return DEFAULT;
    }

    public void register(PetDefinition definition) {
        if (definition == null) {
            return;
        }
        String key = definition.id().toLowerCase(Locale.ROOT);
        PetDefinition prev = byId.put(key, definition);
        if (prev != null) {
            int idx = ordered.indexOf(prev);
            if (idx >= 0) {
                ordered.set(idx, definition);
                return;
            }
        }
        ordered.add(definition);
    }

    public @Nullable PetDefinition getById(@Nullable String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        return byId.get(id.trim().toLowerCase(Locale.ROOT));
    }

    public @Nullable PetDefinition find(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String clean = query.trim().toLowerCase(Locale.ROOT);
        PetDefinition exact = byId.get(clean);
        if (exact != null) {
            return exact;
        }
        for (PetDefinition def : ordered) {
            if (def.displayName().equalsIgnoreCase(clean)) {
                return def;
            }
            for (String alias : def.aliases()) {
                if (alias.equalsIgnoreCase(clean)) {
                    return def;
                }
            }
        }
        return null;
    }

    public List<PetDefinition> getAll() {
        return Collections.unmodifiableList(ordered);
    }

    public static boolean isClearAlias(@Nullable String input) {
        if (input == null || input.isBlank()) {
            return true;
        }
        return switch (input.trim().toLowerCase(Locale.ROOT)) {
            case "none", "off", "clear", "pois", "ei" -> true;
            default -> false;
        };
    }
}
