package net.gahvila.gahvilacore.pets;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Immutable descriptor for a selectable companion pet type.
 */
public record PetDefinition(
        String id,
        String displayName,
        String permissionNode,
        List<String> aliases,
        PetVisualSpec visualSpec,
        PetBehaviorProfile behaviorProfile,
        PetSoundProfile soundProfile
) {
    public PetDefinition(
            String id,
            String displayName,
            String permissionNode,
            List<String> aliases,
            PetVisualSpec visualSpec,
            PetBehaviorProfile behaviorProfile
    ) {
        this(id, displayName, permissionNode, aliases, visualSpec, behaviorProfile, PetSoundProfile.NONE);
    }

    public PetDefinition {
        Objects.requireNonNull(id, "id");
        id = id.trim().toLowerCase(Locale.ROOT);
        displayName = (displayName != null && !displayName.isBlank()) ? displayName : id;
        permissionNode = (permissionNode != null && !permissionNode.isBlank())
                ? permissionNode
                : "gahvila.pet." + id;
        aliases = aliases != null ? List.copyOf(aliases) : List.of();
        Objects.requireNonNull(visualSpec, "visualSpec");
        behaviorProfile = behaviorProfile != null ? behaviorProfile : PetBehaviorProfile.defaultCompanion();
        soundProfile = soundProfile != null ? soundProfile : PetSoundProfile.NONE;
    }
}
