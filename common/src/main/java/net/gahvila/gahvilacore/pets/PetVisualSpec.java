package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorRenderConfig;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * Visual specification describing how a {@link PetDefinition} is rendered.
 * Implementations can plug in REMM v7 impostor atlases or native 3D display rigs.
 */
public interface PetVisualSpec {

    /**
     * Impostor billboard visual spec backed by a {@code REMM} v7 atlas resource.
     */
    record ImpostorVisualSpec(
            String modelResourcePath,
            @Nullable String externalOverrideRelPath,
            ImpostorRenderConfig renderConfig,
            Function<PetAnimationState, String> clipMapper
    ) implements PetVisualSpec {

        public ImpostorVisualSpec(
                String modelResourcePath,
                @Nullable String externalOverrideRelPath,
                ImpostorRenderConfig renderConfig
        ) {
            this(modelResourcePath, externalOverrideRelPath, renderConfig, PetAnimationState::defaultClipName);
        }

        public String resolveClipName(PetAnimationState state) {
            return clipMapper != null ? clipMapper.apply(state) : state.defaultClipName();
        }
    }

    /**
     * Single 3D {@code BlockDisplay} or {@code TextDisplay} quad sub-part oriented relative to a pet's local pivot center {@code (0, 0, 0)}.
     */
    record DisplayPart(
            String blockKey,
            int argb,
            float cx,
            float cy,
            float cz,
            float sx,
            float sy,
            float sz,
            float qx,
            float qy,
            float qz,
            float qw
    ) {
        public DisplayPart(
                String blockKey,
                float cx,
                float cy,
                float cz,
                float sx,
                float sy,
                float sz,
                float qx,
                float qy,
                float qz,
                float qw
        ) {
            this(blockKey, 0, cx, cy, cz, sx, sy, sz, qx, qy, qz, qw);
        }

        public static DisplayPart textQuad(
                int argb,
                float cx,
                float cy,
                float cz,
                float w,
                float h,
                float qx,
                float qy,
                float qz,
                float qw
        ) {
            return new DisplayPart("", argb, cx, cy, cz, w, h, 0.0f, qx, qy, qz, qw);
        }

        public boolean isTextQuad() {
            return argb != 0;
        }
    }

    /**
     * Native 3D multi-part {@code BlockDisplay} pet model requiring no resource pack.
     */
    record DisplayModelVisualSpec(
            List<DisplayPart> parts,
            float radius,
            float scale,
            double viewDistance,
            boolean groundShadow
    ) implements PetVisualSpec {
        public DisplayModelVisualSpec {
            parts = List.copyOf(parts);
        }
    }

    /**
     * Native packet-based Player NPC pet visual specification.
     */
    record PlayerNpcVisualSpec(
            String profileName,
            float scale,
            double viewDistance,
            boolean forceClassicSteveSkin,
            @Nullable String helmetKey,
            @Nullable String chestplateKey,
            @Nullable String leggingsKey,
            @Nullable String bootsKey
    ) implements PetVisualSpec {}
}
