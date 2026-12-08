package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.pets.impostor.ImpostorAnimationCadence;
import net.gahvila.gahvilacore.pets.impostor.ImpostorDisplayRig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorModelData;
import net.gahvila.gahvilacore.pets.impostor.ImpostorPacketBackend;
import net.gahvila.gahvilacore.pets.impostor.ImpostorRenderConfig;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;

import java.util.UUID;

/**
 * {@link PetRenderer} backed by an {@link ImpostorDisplayRig} and {@link PetVisualSpec.ImpostorVisualSpec}.
 */
public final class ImpostorPetRenderer implements PetRenderer {

    private final PetVisualSpec.ImpostorVisualSpec visualSpec;
    private final ImpostorDisplayRig rig;

    public ImpostorPetRenderer(
            ImpostorModelData model,
            PetVisualSpec.ImpostorVisualSpec visualSpec,
            ImpostorPacketBackend packetBackend
    ) {
        this.visualSpec = visualSpec;
        this.rig = new ImpostorDisplayRig(model, packetBackend);
    }

    @Override
    public void syncAndRender(
            ImpostorWorldView world,
            double x,
            double y,
            double z,
            float yawDeg,
            PetAnimationState state,
            float animTimeSec,
            boolean teleported
    ) {
        ImpostorRenderConfig cfg = visualSpec.renderConfig();
        String clipName = resolveClipName(state);
        float yawRad = (float) Math.toRadians(yawDeg);
        ImpostorAnimationCadence cadence = state.cadence();

        rig.advanceTelemetryTick();
        rig.tickSpeech(cfg);
        rig.syncViewers(world, x, y, z, cfg, clipName, animTimeSec, yawRad, cadence);
        if (!rig.hasViewers()) {
            return;
        }
        rig.sendAnchorMove(x, y, z, cadence, cfg, teleported);
        rig.updateActiveTiers(world, clipName, animTimeSec, yawRad, cadence, cfg, teleported);
    }

    @Override
    public void removeViewer(UUID viewerId) {
        rig.removeViewer(viewerId);
    }

    @Override
    public void despawnAll() {
        rig.despawnAll();
    }

    private String resolveClipName(PetAnimationState state) {
        ImpostorModelData model = rig.getModel();
        String preferred = visualSpec.resolveClipName(state);
        if (preferred != null && model.clip(preferred) != null) {
            return preferred;
        }
        return switch (state) {
            case JUMP, SLIDE -> model.clip("walk") != null ? "walk" : "idle";
            case NAP, SLEEP, IDLE_LONG -> model.clip("idle") != null ? "idle" : firstClipName(model);
            case EMOTE -> model.clip("idle_long") != null ? "idle_long" : "idle";
            default -> "idle";
        };
    }

    private static String firstClipName(ImpostorModelData model) {
        return model.clips().isEmpty() ? "idle" : model.clips().keySet().iterator().next();
    }
}
