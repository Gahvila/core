package net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Enum.ParticleEffect;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleManager;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ParticleTypeDialog {

    private final ParticleManager particleManager;

    public ParticleTypeDialog(ParticleManager particleManager) {
        this.particleManager = particleManager;
    }

    public void show(Player player) {
        player.showDialog(createTypeDialog(player));
    }

    public Dialog createTypeDialog(Player player) {
        List<ActionButton> dynamicButtons = new ArrayList<>();

        for (ParticleEffect effect : ParticleEffect.values()) {
            if (effect == ParticleEffect.NONE) continue;
            if (player.hasPermission(effect.getPermissionNode())) {
                dynamicButtons.add(
                        ActionButton.builder(toMM("<b>" + effect.getDisplayName()))
                                .width(75)
                                .action(DialogAction.customClick((response, audience) -> {
                                            particleManager.setParticle(player, effect);
                                            show(player);
                                        },
                                        ClickCallback.Options.builder().build()
                                ))
                                .build()
                );
            }
        }

        String currentParticle = particleManager.getParticle(player) != ParticleEffect.NONE
                ? particleManager.getParticle(player).getDisplayName()
                : "Ei mitään";

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Partikkeli | Partikkelin valinta</b>"))
                        .body(List.of(
                                DialogBody.plainMessage(toMM("Tällä hetkellä partikkelisi näyttää tältä:")),
                                DialogBody.plainMessage(toMM("<white>Käytössä oleva partikkeli: <b>" + currentParticle + "</b></white>")),
                                DialogBody.plainMessage(toMM("<st>                                           </st>")),
                                DialogBody.plainMessage(toMM("Valitse alta partikkeli minkä haluat itsellesi käyttöön:"))
                        ))
                        .build())
                .type(DialogType.multiAction(
                        dynamicButtons,
                        ActionButton.builder(toMM("Päävalikko"))
                                .action(DialogAction.staticAction(ClickEvent.runCommand("particles")))
                                .build(),
                        4
                )));
    }
}
