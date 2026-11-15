package net.gahvila.gahvilacore.Profiles.Profile.DialogMenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeManager;
import net.gahvila.gahvilacore.Profiles.Profile.ProfileSettingsManager;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.kyori.adventure.text.event.ClickCallback;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class ProfileDataDialog {

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
            .withZone(ZoneId.of("Europe/Helsinki"));

    private final GahvilaCore plugin;
    private final ProfileSettingsManager settingsManager;
    private final PlaytimeManager playtimeManager;
    private ProfileMainDialog mainDialog;

    public ProfileDataDialog(GahvilaCore plugin, ProfileSettingsManager settingsManager, PlaytimeManager playtimeManager) {
        this.plugin = plugin;
        this.settingsManager = settingsManager;
        this.playtimeManager = playtimeManager;
    }

    public void setMainDialog(ProfileMainDialog mainDialog) {
        this.mainDialog = mainDialog;
    }

    public void fetchAndShow(Player player) {
        player.sendMessage(toMM("<gray>Noudetaan profiilitietojasi...</gray>"));

        var playtimeFuture = playtimeManager != null ? playtimeManager.getPlaytime(player) : java.util.concurrent.CompletableFuture.completedFuture(0L);
        var punishmentsFuture = settingsManager.fetchPunishments(player);

        playtimeFuture.thenCombine(punishmentsFuture, (playtime, punishments) -> {
            Bukkit.getScheduler().runTask(plugin, () -> show(player, playtime, punishments));
            return null;
        }).exceptionally(t -> {
            Bukkit.getScheduler().runTask(plugin, () -> show(player, 0L, List.of()));
            return null;
        });
    }

    public void show(Player player, long playtimeSeconds, List<PunishmentRecord> punishments) {
        player.showDialog(createDataDialog(player, playtimeSeconds, punishments));
    }

    public Dialog createDataDialog(Player player, long playtimeSeconds, List<PunishmentRecord> punishments) {
        List<DialogBody> bodies = new ArrayList<>();

        bodies.add(DialogBody.plainMessage(toMM("<gray>Sinusta tallennetut tiedot palvelimella:</gray>")));
        bodies.add(DialogBody.plainMessage(toMM("<st>                                           </st>")));
        bodies.add(DialogBody.plainMessage(toMM("<b>Nimi:</b> <white>" + player.getName() + "</white>")));
        bodies.add(DialogBody.plainMessage(toMM("<b>UUID:</b> <gray>" + player.getUniqueId() + "</gray>")));
        bodies.add(DialogBody.plainMessage(toMM("")));

        String playtimeFormatted = PlaytimeManager.formatDuration(playtimeSeconds);
        bodies.add(DialogBody.plainMessage(toMM("<b>Peliaika:</b> <yellow>" + playtimeFormatted + "</yellow>")));
        bodies.add(DialogBody.plainMessage(toMM("<st>                                           </st>")));

        bodies.add(DialogBody.plainMessage(toMM("<b>Rangaistushistoria (" + (punishments != null ? punishments.size() : 0) + "):</b>")));
        if (punishments == null || punishments.isEmpty()) {
            bodies.add(DialogBody.plainMessage(toMM("<green>Ei rekisteröityjä rangaistuksia.</green>")));
        } else {
            int limit = Math.min(punishments.size(), 15);
            for (int i = 0; i < limit; i++) {
                PunishmentRecord pr = punishments.get(i);
                String status = pr.isActive()
                        ? "<red>[AKTIIVINEN]</red>"
                        : (pr.permanent() ? "<dark_red>[PYSYVÄ]</dark_red>" : "<gray>[Päättynyt]</gray>");

                String dateStr = pr.startDateMillis() > 0
                        ? DATE_FORMATTER.format(Instant.ofEpochMilli(pr.startDateMillis()))
                        : "-";

                bodies.add(DialogBody.plainMessage(toMM(
                        pr.getTypeFormatted() + " " + status + " <gray>(" + dateStr + ")</gray><newline>"
                        + "<gray>  Syy: <white>" + pr.reason() + "</white><newline>"
                        + "  Asettaja: <white>" + pr.operator() + "</white></gray>"
                )));
            }
            if (punishments.size() > limit) {
                bodies.add(DialogBody.plainMessage(toMM("<gray>... ja " + (punishments.size() - limit) + " muuta rangaistusta.</gray>")));
            }
        }

        return Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<b>Profiili | Omat tiedot</b>"))
                        .body(bodies)
                        .build())
                .type(DialogType.multiAction(
                        List.of(
                                ActionButton.builder(toMM("<b>Päivitä tiedot</b>"))
                                        .tooltip(toMM("<gray>Nouda tiedot uudelleen</gray>"))
                                        .action(DialogAction.customClick((resp, aud) -> fetchAndShow(player), ClickCallback.Options.builder().build()))
                                        .build()
                        ),
                        ActionButton.builder(toMM("◀ <b>Takaisin</b>"))
                                .action(DialogAction.customClick((resp, aud) -> {
                                    if (mainDialog != null) mainDialog.show(player);
                                }, ClickCallback.Options.builder().build()))
                                .build(),
                        1
                )));
    }
}
