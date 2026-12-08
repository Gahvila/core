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

import java.util.ArrayList;
import java.util.List;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Paper sub-dialog grid for choosing among unlocked companion pets.
 */
public class PaperPetTypeDialog {

    private final PaperPetManager petManager;

    public PaperPetTypeDialog(PaperPetManager petManager) {
        this.petManager = petManager;
    }

    public void show(Player player) {
        player.showDialog(createTypeDialog(player));
    }

    public Dialog createTypeDialog(Player player) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        List<PetDefinition> unlocked = PetUiSpec.getUnlockedPets(
                petManager.getCore().getRegistry(),
                player::hasPermission
        );
        List<ActionButton> dynamicButtons = new ArrayList<>(unlocked.size());

        for (PetDefinition pet : unlocked) {
            dynamicButtons.add(
                    ActionButton.builder(PetUiSpec.petButtonLabel(pet))
                            .width(PetUiSpec.TYPE_BUTTON_WIDTH)
                            .action(DialogAction.customClick((response, audience) -> {
                                        petManager.setPet(player, pet);
                                        show(player);
                                    },
                                    ClickCallback.Options.builder().build()
                            ))
                            .build()
            );
        }

        PetDefinition current = petManager.getCore().getPet(player.getUniqueId());
        Component carouselLine = buildCarouselLine(player, current, unlocked, lang);
        ActionButton mainMenuBtn = ActionButton.builder(toMM(PetUiSpec.btnMainMenuMm(lang)))
                .action(DialogAction.staticAction(ClickEvent.runCommand("pet")))
                .build();

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(toMM(PetUiSpec.introLineMm(lang))));
        body.add(DialogBody.plainMessage(carouselLine, 300));
        body.add(DialogBody.plainMessage(toMM(PetUiSpec.DIVIDER_MM)));
        body.add(DialogBody.plainMessage(toMM(unlocked.isEmpty()
                ? PetUiSpec.noUnlockedMm(lang)
                : PetUiSpec.selectPromptMm(lang))));

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(PetUiSpec.typeTitleMm(lang)))
                        .body(body)
                        .build())
                .type(dynamicButtons.isEmpty()
                        ? DialogType.notice(mainMenuBtn)
                        : DialogType.multiAction(dynamicButtons, mainMenuBtn, PetUiSpec.TYPE_COLUMNS)));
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
