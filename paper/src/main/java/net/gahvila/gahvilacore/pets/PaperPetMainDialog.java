package net.gahvila.gahvilacore.pets;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;

import java.util.List;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Paper root dialog menu for selecting or disabling companion pets ({@code /pet}).
 */
public class PaperPetMainDialog {

    private final PaperPetManager petManager;

    public PaperPetMainDialog(PaperPetManager petManager) {
        this.petManager = petManager;
    }

    public void show(Player player) {
        player.showDialog(createMainDialog(player));
    }

    public Dialog createMainDialog(Player player) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        List<PetDefinition> unlocked = PetUiSpec.getUnlockedPets(
                petManager.getCore().getRegistry(),
                player::hasPermission
        );
        PetDefinition current = petManager.getCore().getPet(player.getUniqueId());
        Component carouselLine = buildCarouselLine(player, current, unlocked, lang);

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(PetUiSpec.mainTitleMm(lang)))
                        .body(List.of(
                                DialogBody.plainMessage(toMM(PetUiSpec.introLineMm(lang))),
                                DialogBody.plainMessage(carouselLine, 300),
                                DialogBody.plainMessage(toMM(PetUiSpec.DIVIDER_MM))
                        ))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM(PetUiSpec.btnSelectMm(lang)))
                                        .action(DialogAction.staticAction(ClickEvent.runCommand("pet select"))).build(),
                                ActionButton.builder(toMM(PetUiSpec.btnDisableMm(lang)))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            petManager.removePet(player);
                                            show(player);
                                        }, ClickCallback.Options.builder().build())).build()
                        ),
                        ActionButton.builder(Component.text(PetUiSpec.btnCloseText(lang))).build(),
                        PetUiSpec.MAIN_COLUMNS
                )));
    }

    private Component buildCarouselLine(Player player, PetDefinition current, List<PetDefinition> unlocked, Language lang) {
        if (unlocked.isEmpty()) {
            return PetUiSpec.currentPetLine(current, lang);
        }
        ClickEvent prev = ClickEvent.callback(audience -> {
            applyCycledPet(player, PetUiSpec.cyclePet(current, unlocked, -1));
            show(player);
        }, ClickCallback.Options.builder().build());
        ClickEvent next = ClickEvent.callback(audience -> {
            applyCycledPet(player, PetUiSpec.cyclePet(current, unlocked, 1));
            show(player);
        }, ClickCallback.Options.builder().build());
        return PetUiSpec.currentPetCarouselLine(current, unlocked, lang, prev, next);
    }

    private void applyCycledPet(Player player, PetDefinition target) {
        if (target == null) {
            petManager.removePet(player);
        } else {
            petManager.setPet(player, target);
        }
    }
}
