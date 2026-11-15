package net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.Enum.ParticleEffect;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ParticleMainDialog {

    private final ParticleManager particleManager;

    public ParticleMainDialog(ParticleManager particleManager) {
        this.particleManager = particleManager;
    }

    public void show(Player player) {
        player.showDialog(createMainDialog(player));
    }

    public Dialog createMainDialog(Player player) {
        String currentParticle = particleManager.getParticle(player) != ParticleEffect.NONE
                ? particleManager.getParticle(player).getDisplayName()
                : "Ei mitään";

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Partikkeli | Päävalikko</b>"))
                        .body(Arrays.asList(
                                DialogBody.plainMessage(toMM("Tällä hetkellä partikkelisi näyttää tältä:")),
                                DialogBody.plainMessage(toMM("<white>Käytössä oleva partikkeli: <b>" + currentParticle + "</b></white>")),
                                DialogBody.plainMessage(toMM("<st>                                           </st>"))
                        ))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("<b>Partikkelin valinta</b>"))
                                        .action(DialogAction.staticAction((ClickEvent.runCommand("particles select")))).build(),
                                ActionButton.builder(toMM("<b>Poista käytöstä</b>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            particleManager.removeParticle(player);
                                            show(player);
                                        }, ClickCallback.Options.builder().build())).build()
                        ),
                        ActionButton.builder(Component.text("Sulje valikko")).build(),
                        2
                )));
    }
}
