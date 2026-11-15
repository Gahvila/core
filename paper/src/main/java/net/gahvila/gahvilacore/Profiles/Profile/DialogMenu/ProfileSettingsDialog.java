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

public class ProfileSettingsDialog {

    private final ProfileSettingsManager settingsManager;
    private ProfileMainDialog mainDialog;

    public ProfileSettingsDialog(ProfileSettingsManager settingsManager) {
        this.settingsManager = settingsManager;
    }

    public void setMainDialog(ProfileMainDialog mainDialog) {
        this.mainDialog = mainDialog;
    }

    public void show(Player player) {
        player.showDialog(createSettingsDialog(player));
    }

    public Dialog createSettingsDialog(Player player) {
        boolean discord = settingsManager.isDiscordEnabled(player);
        boolean tpa = settingsManager.isTpaEnabled(player);
        boolean speaker = settingsManager.isSpeakerEnabled(player);
        boolean pack = settingsManager.isGahvilaPackEnabled(player);

        String discordStatus = discord ? "<green><b>Päällä</b></green>" : "<red><b>Pois</b></red>";
        String tpaStatus = tpa ? "<green><b>Sallittu</b></green>" : "<red><b>Estetty</b></red>";
        String speakerStatus = speaker ? "<green><b>Päällä</b></green>" : "<red><b>Pois</b></red>";
        String packStatus = pack ? "<green><b>Käytössä</b></green>" : "<red><b>Pois</b></red>";

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Profiili | Asetukset</b>"))
                        .body(List.of(
                                DialogBody.plainMessage(toMM("<gray>Muokkaa tilisi asetuksia alta:</gray>")),
                                DialogBody.plainMessage(toMM("<st>                                           </st>"))))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("Discord: " + discordStatus))
                                        .tooltip(toMM(
                                                "<gray>Kytke viestien siirtyminen Discordin ja pelin välillä</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            boolean val = settingsManager.toggleDiscordEnabled(player);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f,
                                                    val ? 1.2f : 0.8f);
                                            show(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("TPA-pyynnöt: " + tpaStatus))
                                        .tooltip(toMM(
                                                "<gray>Määrittää voivatko muut pelaajat lähettää sinulle TPA-pyyntöjä</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            boolean val = settingsManager.toggleTpaEnabled(player);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f,
                                                    val ? 1.2f : 0.8f);
                                            show(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("Kaiutintila: " + speakerStatus))
                                        .tooltip(toMM(
                                                "<gray>Musiikin kuuleminen muiden kaiuttimista ja oman kaiuttimen käyttö</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            boolean val = settingsManager.toggleSpeakerEnabled(player);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f,
                                                    val ? 1.2f : 0.8f);
                                            show(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("Resurssipakki: " + packStatus))
                                        .tooltip(toMM("<gray>Palvelimen resurssipaketin automaattinen lataus</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            boolean val = settingsManager.toggleGahvilaPackEnabled(player);
                                            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f,
                                                    val ? 1.2f : 0.8f);
                                            if (val) {
                                                player.sendMessage(toMM(
                                                        "<green>Resurssipakki otettu käyttöön! Lähetetään latauspyyntö...</green>"));
                                            } else {
                                                player.sendMessage(toMM("<gray>Resurssipakki estetty.</gray>"));
                                            }
                                            show(player);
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
