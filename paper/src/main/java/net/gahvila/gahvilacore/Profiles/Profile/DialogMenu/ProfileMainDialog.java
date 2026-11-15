package net.gahvila.gahvilacore.Profiles.Profile.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Prefix.Backend.PrefixManager;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.entity.Player;

import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ProfileMainDialog {

    private final GahvilaCore plugin;
    private final PrefixManager prefixManager;
    private ProfileSettingsDialog settingsDialog;
    private ProfileCosmeticsDialog cosmeticsDialog;
    private ProfileDataDialog dataDialog;

    public ProfileMainDialog(GahvilaCore plugin, PrefixManager prefixManager) {
        this.plugin = plugin;
        this.prefixManager = prefixManager;
    }

    public void setDialogs(ProfileSettingsDialog settingsDialog, ProfileCosmeticsDialog cosmeticsDialog, ProfileDataDialog dataDialog) {
        this.settingsDialog = settingsDialog;
        this.cosmeticsDialog = cosmeticsDialog;
        this.dataDialog = dataDialog;
    }

    public void show(Player player) {
        player.showDialog(createMainDialog(player));
    }

    public Dialog createMainDialog(Player player) {
        String prefixAndName = prefixManager != null ? prefixManager.generatePrefixAndName(player) : player.getName();

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Profiili | Päävalikko</b>"))
                        .body(List.of(
                                DialogBody.plainMessage(toMM("Tervetuloa profiiliisi, " + prefixAndName + "<white>!</white>")),
                                DialogBody.plainMessage(toMM("<gray>Valitse haluamasi osio alta:</gray>")),
                                DialogBody.plainMessage(toMM("<st>                                           </st>"))
                        ))
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("<b>Asetukset</b>"))
                                        .tooltip(toMM("<gray>Muokkaa tilisi asetuksia ja yksityisyyttä</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            if (settingsDialog != null) settingsDialog.show(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("<b>Kosmetiikka</b>"))
                                        .tooltip(toMM("<gray>Etuliitteet, värit ja partikkelit</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            if (cosmeticsDialog != null) cosmeticsDialog.show(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build(),
                                ActionButton.builder(toMM("<b>Omat tiedot</b>"))
                                        .tooltip(toMM("<gray>Tarkastele sinusta tallennettuja tietoja</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> {
                                            if (dataDialog != null) dataDialog.fetchAndShow(player);
                                        }, ClickCallback.Options.builder().build()))
                                        .build()
                        ),
                        ActionButton.builder(toMM("Sulje valikko")).build(),
                        1
                )));
    }
}
