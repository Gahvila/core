package net.gahvila.gahvilacore.Profiles.Profile.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.Profiles.Profile.ProfileSettingsManager;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

/**
 * Question dialog shown to players on first join when the Gahvila pack
 * setting has not yet been chosen.
 */
public class GahvilaPackDialog {

    private final ProfileSettingsManager settingsManager;

    public GahvilaPackDialog(ProfileSettingsManager settingsManager) {
        this.settingsManager = settingsManager;
    }

    public void show(Player player) {
        if (player == null || !player.isOnline())
            return;
        player.showDialog(createDialog(player));
    }

    public Dialog createDialog(Player player) {
        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Gahvila | Palvelinpaketti</b>"))
                        .body(List.of(
                                DialogBody.plainMessage(
                                        toMM("<gray>Haluatko ottaa käyttöön palvelimen resurssipaketin?</gray>")),
                                DialogBody.plainMessage(toMM(
                                        "<gray>Käyttö ei ole pakollista, mutta jotkin toiminnot eivät ole käytettävissä ilman.</gray>")),
                                DialogBody.plainMessage(toMM("<st>                                           </st>")),
                                DialogBody.plainMessage(toMM(
                                        "<yellow>Voit muuttaa valintaasi milloin vain komennolla <gold>/profiili</gold>.</yellow>"))))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("<green>✔ <b>Kyllä</b></green>"))
                                        .tooltip(toMM("<gray>Lataa resurssipakki</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            settingsManager.setGahvilaPackEnabled(player, true);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 1.2f);
                                            player.sendMessage(toMM(
                                                    "<green>Resurssipakki otettu käyttöön! Lähetetään latauspyyntö...</green>"));
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("<red>✖ <b>Ei</b></red>"))
                                        .tooltip(toMM("<gray>Jatka ilman resurssipakkia</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            settingsManager.setGahvilaPackEnabled(player, false);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, 0.8f);
                                            player.sendMessage(toMM(
                                                    "<gray>Resurssipakki estetty. Voit ottaa sen käyttöön myöhemmin komennolla <yellow>/profiili</yellow>.</gray>"));
                                        }, ClickCallback.Options.builder().build()))
                                        .build()),
                        null,
                        2)));
    }
}
