package net.gahvila.gahvilacore.Profiles.Profile.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.Profiles.Prefix.Backend.PrefixManager;
import net.gahvila.gahvilacore.Profiles.Prefix.Frontend.DialogMenu.PrefixMainDialog;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;

import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ProfileCosmeticsDialog {

    private final PrefixManager prefixManager;
    private final PrefixMainDialog prefixMainDialog;
    private net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleMainDialog particleMainDialog;
    private ProfileMainDialog mainDialog;

    public ProfileCosmeticsDialog(PrefixManager prefixManager, PrefixMainDialog prefixMainDialog) {
        this.prefixManager = prefixManager;
        this.prefixMainDialog = prefixMainDialog;
    }

    public void setParticleMainDialog(
            net.gahvila.gahvilacore.Profiles.Particles.Frontend.DialogMenu.ParticleMainDialog particleMainDialog) {
        this.particleMainDialog = particleMainDialog;
    }

    public void setMainDialog(ProfileMainDialog mainDialog) {
        this.mainDialog = mainDialog;
    }

    public void show(Player player) {
        player.showDialog(createCosmeticsDialog(player));
    }

    public Dialog createCosmeticsDialog(Player player) {
        String prefixAndName = prefixManager != null ? prefixManager.generatePrefixAndName(player) : player.getName();

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Profiili | Kosmetiikka</b>"))
                        .body(List.of(
                                DialogBody.plainMessage(toMM("Tällä hetkellä etuliitteesi näyttää tältä:")),
                                DialogBody.plainMessage(toMM(prefixAndName)),
                                DialogBody.plainMessage(toMM("<st>                                           </st>"))))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("<b>Prefixit ja värit</b>"))
                                        .tooltip(toMM("<gray>Avaa etuliite- ja värimuokkain</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            if (prefixMainDialog != null) {
                                                prefixMainDialog.show(player);
                                            }
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("<b>Partikkelit</b>"))
                                        .tooltip(toMM("<gray>Valitse ja muokkaa partikkeliefektejäsi</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            if (particleMainDialog != null) {
                                                particleMainDialog.show(player);
                                            }
                                        }, ClickCallback.Options.builder().build()))
                                        .build()),
                        ActionButton.builder(toMM("◀ <b>Takaisin</b>"))
                                .action(DialogAction.customClick((resp, aud) -> {
                                    if (mainDialog != null)
                                        mainDialog.show(player);
                                }, ClickCallback.Options.builder().build()))
                                .build(),
                        1)));
    }
}
