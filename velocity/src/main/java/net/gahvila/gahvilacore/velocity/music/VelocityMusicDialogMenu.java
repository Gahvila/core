package net.gahvila.gahvilacore.velocity.music;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.chat.clickevent.RunCommandClickEvent;
import com.github.retrooper.packetevents.protocol.dialog.CommonDialogData;
import com.github.retrooper.packetevents.protocol.dialog.DialogAction;
import com.github.retrooper.packetevents.protocol.dialog.MultiActionDialog;
import com.github.retrooper.packetevents.protocol.dialog.NoticeDialog;
import com.github.retrooper.packetevents.protocol.dialog.action.StaticAction;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.github.retrooper.packetevents.protocol.dialog.button.CommonButtonData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerClearDialog;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog;
import com.velocitypowered.api.proxy.Player;
import net.gahvila.gahvilacore.Music.MusicSorting;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityMusicDialogMenu {

    private final VelocityMusicManager musicManager;
    private static final int COLUMNS = 7;
    private static final int ROWS = 6;
    private static final int ENTRIES_PER_PAGE = COLUMNS * ROWS;

    public VelocityMusicDialogMenu(VelocityMusicManager musicManager) {
        this.musicManager = musicManager;
    }

    public void show(Player player, int page) {
        if (!musicManager.isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>"));
            return;
        }

        musicManager.setPage(player, page);

        List<Song> songs = musicManager.getSongsSorted(player);
        List<ActionButton> buttons = new ArrayList<>();

        int totalPages = (int) Math.ceil(songs.size() / (double) ENTRIES_PER_PAGE);
        if (totalPages == 0) totalPages = 1;
        page = Math.max(0, Math.min(page, totalPages - 1));

        int start = page * ENTRIES_PER_PAGE;
        int end = Math.min(start + ENTRIES_PER_PAGE, songs.size());

        for (int i = start; i < end; i++) {
            Song song = songs.get(i);
            String title = song.getMetadata().getTitle();
            TextColor color = getColorFromTitle(title);

            Component label = Component.text("♪").color(color);
            String artist = musicManager.getSongArtist(song);
            String artistLine = artist.isBlank() ? "" : "<gray>" + artist + "</gray><br>";
            Component tooltip = toMM("<yellow>" + title + "</yellow><br>" + artistLine + "<b>" + VelocityMusicManager.songLength(song) + "</b>");

            buttons.add(createButton(label, tooltip, 20, "/music click play " + title));
        }

        // Fill remaining grid slots to prevent button shifts
        while (buttons.size() < ENTRIES_PER_PAGE) {
            buttons.add(createButton(Component.text(" "), Component.empty(), 20, "/music click page " + page));
        }

        // Navigation row (7 buttons for 7 columns):
        // 1. Prev page
        if (page > 0) {
            buttons.add(createButton(toMM("<yellow>◀"), toMM("Edellinen sivu"), 20, "/music click page " + (page - 1)));
        } else {
            buttons.add(createButton(toMM("<gray>◀"), toMM("Ensimmäinen sivu"), 20, "/music click page 0"));
        }

        // 2. Stop button
        buttons.add(createButton(toMM("<red>⏹"), toMM("Lopeta toisto"), 20, "/music click stop"));

        // 3. Play/Pause button
        var sp = musicManager.getSongPlayer(player);
        String playPauseIcon = (sp != null && sp.isPlaying()) ? "<aqua>⏯" : "<red>⏯";
        buttons.add(createButton(toMM(playPauseIcon), toMM("Tauko / Toista"), 20, "/music click pause"));

        // 4. Radio button
        boolean radio = musicManager.getRadioEnabled(player);
        String radioIcon = radio ? "<green>📻" : "<gray>📻";
        buttons.add(createButton(toMM(radioIcon), toMM(radio ? "Radio: <green>Päällä</green> (Klikkaa sammuttaaksesi)" : "Radio: <red>Pois</red> (Klikkaa kytkeäksesi päälle)"), 20, "/music click radio"));

        // 5. Speaker button
        boolean speaker = musicManager.getSpeakerEnabled(player);
        String speakerIcon = speaker ? "<green>📢" : "<gray>📢";
        buttons.add(createButton(toMM(speakerIcon), toMM(speaker ? "Kaiutintila: <green>Päällä</green> (Klikkaa sammuttaaksesi)" : "Kaiutintila: <red>Pois</red> (Klikkaa kytkeäksesi päälle)"), 20, "/music click speaker main"));

        // 6. Settings button
        buttons.add(createButton(toMM("<yellow>⚙"), toMM("Asetukset (Järjestys, Crossfade, Jatkuva toisto, Kaiutin)"), 20, "/music click settings"));

        // 7. Next page
        if (page + 1 < totalPages) {
            buttons.add(createButton(toMM("<yellow>▶"), toMM("Seuraava sivu"), 20, "/music click page " + (page + 1)));
        } else {
            buttons.add(createButton(toMM("<gray>▶"), toMM("Viimeinen sivu"), 20, "/music click page " + page));
        }

        // Exit button
        ActionButton exitButton = createButton(toMM("<red>Sulje"), toMM("Sulje valikko"), 50, "/music click close");

        CommonDialogData commonData = new CommonDialogData(
                toMM("<gold><b>Musiikkisoitin</b></gold> <gray>(" + (page + 1) + "/" + totalPages + ")"),
                Component.empty(),
                true,
                false,
                DialogAction.NONE,
                Collections.emptyList(),
                Collections.emptyList()
        );

        MultiActionDialog dialog = new MultiActionDialog(commonData, buttons, exitButton, COLUMNS);
        WrapperPlayServerShowDialog packet = new WrapperPlayServerShowDialog(dialog);
        packet.setServerVersion(ServerVersion.V_26_3);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    public void showSettings(Player player) {
        if (!musicManager.isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>"));
            return;
        }

        List<ActionButton> buttons = new ArrayList<>();

        // 1. Sorting
        MusicSorting sort = musicManager.getSorting(player);
        String sortIcon = switch (sort) {
            case ALPHABETICAL -> "🔠";
            case ARTIST -> "🎵";
            case LENGTH -> "🕒";
            case DATE_ADDED -> "📅";
        };
        buttons.add(createButton(
                toMM("Järjestys: <yellow>" + sort.getDisplayName() + "</yellow> " + sortIcon),
                toMM("<gray>Vaihda lajittelutapaa: Aakkoset → Artisti → Pituus → Lisäyspäivä</gray>"),
                160,
                "/music click sort"
        ));

        // 2. Crossfade
        boolean crossfade = musicManager.getCrossfadeEnabled(player);
        buttons.add(createButton(
                toMM("Crossfade: " + (crossfade ? "<green>Päällä</green>" : "<red>Pois</red>")),
                toMM("<gray>Kappaleiden välinen häivytys toiston aikana</gray>"),
                160,
                "/music click crossfade"
        ));

        // 3. Shuffle / Auto next songs
        boolean auto = musicManager.getAutoEnabled(player);
        buttons.add(createButton(
                toMM("Jatkuva toisto (Shuffle): " + (auto ? "<green>Päällä</green>" : "<red>Pois</red>")),
                toMM("<gray>Soittaa seuraavat kappaleet satunnaisessa järjestyksessä</gray>"),
                160,
                "/music click shuffle"
        ));

        // 4. Speaker mode
        boolean speaker = musicManager.getSpeakerEnabled(player);
        buttons.add(createButton(
                toMM("Kaiutintila: " + (speaker ? "<green>Päällä</green>" : "<red>Pois</red>")),
                toMM("<gray>Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi</gray>"),
                160,
                "/music click speaker settings"
        ));

        // 5. Volume control
        int vol = musicManager.getVolume(player);
        buttons.add(createButton(
                toMM("Äänenvoimakkuus: <yellow>" + vol + "/10</yellow>"),
                toMM("<gray>Klikkaa nostaaksesi tai säädä: /music volume <1-10></gray>"),
                160,
                "/music click volume " + (vol >= 10 ? 1 : vol + 1)
        ));

        // 6. Back button
        buttons.add(createButton(
                toMM("<aqua>◀ Takaisin kappalelistaan</aqua>"),
                toMM("<gray>Palaa takaisin musiikkivalikkoon</gray>"),
                160,
                "/music click page " + musicManager.getPage(player)
        ));

        ActionButton exitButton = createButton(toMM("<red>Sulje"), toMM("Sulje valikko"), 50, "/music click close");

        CommonDialogData commonData = new CommonDialogData(
                toMM("<gold><b>Musiikkivalikko</b></gold> <dark_gray>(<yellow>Asetukset</yellow><dark_gray>)</dark_gray>"),
                toMM("<yellow>Asetukset tallentuvat automaattisesti.</yellow>"),
                true,
                false,
                DialogAction.NONE,
                Collections.emptyList(),
                Collections.emptyList()
        );

        MultiActionDialog dialog = new MultiActionDialog(commonData, buttons, exitButton, 1);
        WrapperPlayServerShowDialog packet = new WrapperPlayServerShowDialog(dialog);
        packet.setServerVersion(ServerVersion.V_26_3);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    public NoticeDialog createClosingDialog() {
        CommonDialogData common = new CommonDialogData(
                toMM("<b>Musiikkivalikko</b> <dark_gray>(<yellow>0</yellow><dark_gray>/</dark_gray><yellow>0</yellow><dark_gray>)</dark_gray>"),
                Component.empty(),
                true,
                false,
                DialogAction.CLOSE,
                Collections.emptyList(),
                Collections.emptyList()
        );
        return new NoticeDialog(common, createButton(Component.text("Sulje valikko"), Component.empty(), 150, "/music click close"));
    }

    public void close(Player player) {
        WrapperPlayServerShowDialog showPacket = new WrapperPlayServerShowDialog(createClosingDialog());
        showPacket.setServerVersion(ServerVersion.V_26_3);
        WrapperPlayServerClearDialog clearPacket = new WrapperPlayServerClearDialog();
        clearPacket.setServerVersion(ServerVersion.V_26_3);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, showPacket);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, clearPacket);
    }

    private ActionButton createButton(Component label, Component tooltip, int width, String command) {
        CommonButtonData btnData = new CommonButtonData(label, tooltip, width);
        StaticAction action = new StaticAction(new RunCommandClickEvent(command));
        return new ActionButton(btnData, action);
    }

    private TextColor getColorFromTitle(String title) {
        int hash = title.hashCode();
        float hue = (hash & 0xFFFFFFF) / (float) 0xFFFFFFF;
        Color color = Color.getHSBColor(hue, 1.0f, 1.0f);
        return TextColor.color(color.getRed(), color.getGreen(), color.getBlue());
    }
}
