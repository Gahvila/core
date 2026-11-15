package net.gahvila.gahvilacore.Music.PlayerMusicBlocks;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.Music.MusicManager;
import net.gahvila.gahvilacore.Music.MusicSorting;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

/**
 * Paper Dialog UI for Player MusicBlocks, styled cohesively with the Velocity music picker
 * and configured with DialogAfterAction.NONE for flicker-free screen transitions.
 */
public class PlayerMusicBlockDialogMenu {

    private static final int PICKER_COLUMNS = 7;
    private static final int PICKER_ROWS = 5;
    private static final int SONGS_PER_PAGE = PICKER_COLUMNS * PICKER_ROWS;
    private static final int EXIT_BUTTON_WIDTH = 120;

    private final PlayerMusicBlockManager manager;
    private final MusicManager musicManager;

    private final Map<UUID, String> searchFilterByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> playlistOnlyModeByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, MusicSorting> sortingByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> openedFromListByPlayer = new ConcurrentHashMap<>();

    public PlayerMusicBlockDialogMenu(PlayerMusicBlockManager manager, MusicManager musicManager) {
        this.manager = manager;
        this.musicManager = musicManager;
    }

    public void clearPlayerState(UUID uuid) {
        searchFilterByPlayer.remove(uuid);
        playlistOnlyModeByPlayer.remove(uuid);
        sortingByPlayer.remove(uuid);
        openedFromListByPlayer.remove(uuid);
    }

    public void openBlockMenuDirect(Player player, PlayerMusicBlock block) {
        if (player != null) {
            openedFromListByPlayer.put(player.getUniqueId(), false);
        }
        showBlockMenu(player, block);
    }

    public void openBlockMenuFromList(Player player, PlayerMusicBlock block) {
        if (player != null) {
            openedFromListByPlayer.put(player.getUniqueId(), true);
        }
        showBlockMenu(player, block);
    }

    // =========================================================================
    // 1. Main Menu (Owned MusicBlocks + Limits + Create)
    // =========================================================================

    public void showMainMenu(Player player) {
        if (!PlayerMusicBlockPermissions.canUse(player)) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta käyttää musiikkipalikoita.</red>"));
            return;
        }

        List<PlayerMusicBlock> owned = manager.getBlocksOwnedBy(player.getUniqueId());
        int maxBlocks = PlayerMusicBlockPermissions.getMaxBlocks(player);
        String limitText = maxBlocks == Integer.MAX_VALUE ? "∞" : String.valueOf(maxBlocks);

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(toMM(
                "<white>Palikat:</white> <yellow>" + owned.size() + "/" + limitText + "</yellow>"
        )));
        if (owned.isEmpty()) {
            body.add(DialogBody.plainMessage(toMM("<gray>Sinulla ei ole vielä yhtään musiikkipalikkaa.</gray>")));
        }

        List<ActionButton> buttons = new ArrayList<>();

        boolean atLimit = owned.size() >= maxBlocks;
        buttons.add(ActionButton.builder(toMM(atLimit
                        ? "<gray><b>+ Aseta uusi palikka (raja täynnä)</b></gray>"
                        : "<green><b>+ Aseta uusi musiikkipalikka</b></green>"))
                .width(230)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 1.0f);
                    player.closeDialog();
                    manager.startSetSession(player, null);
                }, ClickCallback.Options.builder().build()))
                .build());

        for (PlayerMusicBlock mb : owned) {
            String statusIcon = getStatusIcon(mb);
            String locText = formatCoords(mb);
            String currentSong = mb.getEffectiveCurrentSongTitle();

            String tooltip = "<yellow>Musiikkipalikka " + mb.getDisplayLabel() + "</yellow><br>"
                    + "<gray>Sijainti:</gray> <white>" + locText + "</white><br>"
                    + "<gray>Kappaleet:</gray> <yellow>" + mb.getSongTitles().size() + "</yellow><br>"
                    + (currentSong != null ? "<gray>Kappale:</gray> <aqua>" + escapeMM(currentSong) + "</aqua><br>" : "")
                    + "<gray>Kantama:</gray> <white>" + mb.getRange() + "m</white> <dark_gray>|</dark_gray> "
                    + "<gray>Voimakkuus:</gray> <white>" + mb.getVolume() + "%</white>";

            buttons.add(ActionButton.builder(toMM(
                            statusIcon + " <yellow>" + mb.getDisplayLabel() + "</yellow> <gray>(" + locText + ")</gray>"))
                    .width(230)
                    .tooltip(toMM(tooltip))
                    .action(DialogAction.customClick((resp, aud) -> {
                        playClick(player, 1.0f);
                        openBlockMenuFromList(player, mb);
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        ActionButton closeButton = ActionButton.builder(toMM("<red>Sulje"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> player.closeDialog(), ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<gold><b>Musiikkipalikat</b></gold> <dark_gray>(<yellow>Omat palikat</yellow><dark_gray>)</dark_gray>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, closeButton, 1)));
        player.showDialog(dialog);
    }

    // =========================================================================
    // 2. Single MusicBlock Control Panel
    // =========================================================================

    public void showBlockMenu(Player player, PlayerMusicBlock block) {
        if (block == null) {
            showMainMenu(player);
            return;
        }
        if (!verifyManageAccess(player, block)) {
            return;
        }

        block.resolvePlaylist();
        String ownerLabel = !block.getOwnerName().isBlank() ? block.getOwnerName() : block.getOwnerUuid().toString().substring(0, 8);
        String currentSong = block.getEffectiveCurrentSongTitle();
        List<String> songs = block.getSongTitles();
        List<String> missing = block.getMissingSongs();

        List<DialogBody> body = new ArrayList<>();
        if (!block.getOwnerUuid().equals(player.getUniqueId())) {
            body.add(DialogBody.plainMessage(toMM("<white>Omistaja:</white> <yellow>" + escapeMM(ownerLabel) + "</yellow>")));
        }
        body.add(DialogBody.plainMessage(toMM("<white>Tila:</white> " + getStatusLabel(block))));
        if (currentSong != null && !currentSong.isBlank()) {
            body.add(DialogBody.plainMessage(toMM("<white>Kappale:</white> <aqua>♪</aqua> <yellow>" + escapeMM(currentSong) + "</yellow>")));
        }

        if (!missing.isEmpty()) {
            body.add(DialogBody.plainMessage(toMM(
                    "<red>⚠ Puuttuvat kappaleet: " + missing.size() + "</red>"
            )));
        }

        List<ActionButton> buttons = new ArrayList<>();

        // Play / Pause
        String playPauseLabel = block.isPaused() ? "<red>⏯</red> <white>Toista</white>" : "<aqua>⏯</aqua> <white>Tauko</white>";
        buttons.add(ActionButton.builder(toMM(playPauseLabel))
                .width(120)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean newPaused = !block.isPaused();
                    block.setPaused(newPaused);
                    if (!newPaused) {
                        manager.tryActivateIfNeeded(block);
                    }
                    playClick(player, newPaused ? 0.8f : 1.2f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        // Next song
        buttons.add(ActionButton.builder(toMM("<yellow>⏭</yellow> <white>Seuraava</white>"))
                .width(120)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    if (!block.skipSong()) {
                        player.sendMessage(toMM("<red>Soittolistalla ei ole kelvollisia kappaleita.</red>"));
                        playClick(player, 0.7f);
                    } else {
                        playClick(player, 1.2f);
                    }
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        // Song picker
        buttons.add(ActionButton.builder(toMM("<aqua>🎵</aqua> <b>Kappaleet</b> <gray>(" + songs.size() + ")</gray>"))
                .width(120)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    if (!playlistOnlyModeByPlayer.containsKey(player.getUniqueId())) {
                        playlistOnlyModeByPlayer.put(player.getUniqueId(), false);
                    }
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        // Settings
        buttons.add(ActionButton.builder(toMM("<yellow>⚙</yellow> <b>Asetukset</b>"))
                .width(120)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    playClick(player, 1.0f);
                    showSettingsMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        // Move location (owner or admin)
        if (block.getOwnerUuid().equals(player.getUniqueId()) || PlayerMusicBlockPermissions.isAdmin(player)) {
            buttons.add(ActionButton.builder(toMM("<gold>⇄</gold> <b>Vaihda sijainti</b>"))
                    .width(120)
                    .action(DialogAction.customClick((resp, aud) -> {
                        if (!verifyManageAccess(player, block)) return;
                        playClick(player, 1.0f);
                        player.closeDialog();
                        manager.startSetSession(player, block.getId());
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        // Cleanup missing songs
        if (!missing.isEmpty()) {
            buttons.add(ActionButton.builder(toMM("<yellow>🧹 Poista puuttuvat</yellow>"))
                    .width(120)
                    .action(DialogAction.customClick((resp, aud) -> {
                        if (!verifyManageAccess(player, block)) return;
                        for (String m : missing) {
                            block.removeSong(m);
                        }
                        playClick(player, 1.1f);
                        showBlockMenu(player, block);
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        // Delete block
        buttons.add(ActionButton.builder(toMM("<red>🗑 Poista</red>"))
                .width(120)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    playClick(player, 0.8f);
                    showDeleteConfirmDialog(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        boolean fromList = openedFromListByPlayer.getOrDefault(player.getUniqueId(), false);
        ActionButton exitButton = (fromList && block.getOwnerUuid().equals(player.getUniqueId()))
                ? ActionButton.builder(toMM("<aqua>◀ Takaisin</aqua>"))
                        .width(EXIT_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> {
                            playClick(player, 0.9f);
                            showMainMenu(player);
                        }, ClickCallback.Options.builder().build()))
                        .build()
                : ActionButton.builder(toMM("<red>Sulje"))
                        .width(EXIT_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> player.closeDialog(), ClickCallback.Options.builder().build()))
                        .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<gold><b>Musiikkipalikka</b></gold> <dark_gray>(<yellow>" + block.getDisplayLabel() + "</yellow><dark_gray>)</dark_gray>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, exitButton, 2)));
        player.showDialog(dialog);
    }

    // =========================================================================
    // 3. Settings Screen (Sliders & Toggles)
    // =========================================================================

    public void showSettingsMenu(Player player, PlayerMusicBlock block) {
        if (!verifyManageAccess(player, block)) return;

        int maxRange = PlayerMusicBlockPermissions.getMaxRange(player);
        int maxVol = PlayerMusicBlockPermissions.getMaxVolume(player);
        boolean canRaytrace = PlayerMusicBlockPermissions.canUseRaytracing(player);

        int clampedRange = Math.max(1, Math.min(maxRange, block.getRange()));
        int clampedVol = Math.max(0, Math.min(maxVol, block.getVolume()));

        List<DialogBody> body = new ArrayList<>();
        if (maxRange <= 1) {
            body.add(DialogBody.plainMessage(toMM("<white>Kantama:</white> <aqua>1m</aqua> <gray>(maksimi)</gray>")));
        }
        if (maxVol <= 0) {
            body.add(DialogBody.plainMessage(toMM("<white>Voimakkuus:</white> <aqua>0%</aqua> <gray>(maksimi)</gray>")));
        }
        if (!canRaytrace) {
            body.add(DialogBody.plainMessage(toMM("<gray>Akustiikka (Raytracing): <red>Ei oikeutta</red></gray>")));
        }

        List<DialogInput> inputs = new ArrayList<>();
        if (maxRange > 1) {
            inputs.add(DialogInput.numberRange("range", toMM("<white>Kantama (metriä)</white>"), 1.0f, (float) maxRange)
                    .width(240)
                    .initial((float) clampedRange)
                    .step(1.0f)
                    .build());
        }
        if (maxVol > 0) {
            inputs.add(DialogInput.numberRange("volume", toMM("<white>Äänenvoimakkuus (%)</white>"), 0.0f, (float) maxVol)
                    .width(240)
                    .initial((float) clampedVol)
                    .step(1.0f)
                    .build());
        }
        inputs.add(DialogInput.bool("particles", toMM("<white>Nuottipartikkelit</white>"))
                .initial(block.isParticlesEnabled())
                .onTrue("Päällä")
                .onFalse("Pois")
                .build());
        inputs.add(DialogInput.bool("directional", toMM("<white>Suuntaääni (3D)</white>"))
                .initial(block.isDirectional())
                .onTrue("Päällä (3D)")
                .onFalse("Pois (Stereo)")
                .build());
        inputs.add(DialogInput.bool("shuffle", toMM("<white>Sekoitustoisto (Shuffle)</white>"))
                .initial(block.isShuffle())
                .onTrue("Päällä")
                .onFalse("Pois")
                .build());
        if (canRaytrace) {
            inputs.add(DialogInput.bool("acoustics", toMM("<white>Akustiikka (Raytracing)</white>"))
                    .initial(block.isAcoustics())
                    .onTrue("Päällä")
                    .onFalse("Pois")
                    .build());
        }

        ActionButton saveButton = ActionButton.builder(toMM("<green>💾 <b>Tallenna</b></green>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;

                    if (maxRange > 1) {
                        Float r = resp.getFloat("range");
                        if (r != null) {
                            block.setRange(Math.max(1, Math.min(maxRange, Math.round(r))));
                            manager.notifyRangeUpdated(block);
                        }
                    }
                    if (maxVol > 0) {
                        Float v = resp.getFloat("volume");
                        if (v != null) {
                            block.setVolume(Math.max(0, Math.min(maxVol, Math.round(v))));
                        }
                    }
                    Boolean part = resp.getBoolean("particles");
                    if (part != null) {
                        block.setParticlesEnabled(part);
                    }
                    Boolean dir = resp.getBoolean("directional");
                    if (dir != null) {
                        block.setDirectional(dir);
                    }
                    Boolean shuf = resp.getBoolean("shuffle");
                    if (shuf != null) {
                        block.setShuffle(shuf);
                    }
                    if (canRaytrace) {
                        Boolean ac = resp.getBoolean("acoustics");
                        if (ac != null) {
                            block.setAcoustics(ac);
                        }
                    }

                    playClick(player, 1.2f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton backButton = ActionButton.builder(toMM("<aqua>◀ Takaisin</aqua>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<gold><b>Asetukset</b></gold> <dark_gray>(<yellow>" + block.getDisplayLabel() + "</yellow><dark_gray>)</dark_gray>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .inputs(inputs)
                        .build())
                .type(DialogType.confirmation(saveButton, backButton)));
        player.showDialog(dialog);
    }

    // =========================================================================
    // 4. Song Picker (7x6 Velocity Music Picker Style + Search & Sorting)
    // =========================================================================

    public void showPlaylistMenu(Player player, PlayerMusicBlock block, int page) {
        if (!verifyManageAccess(player, block)) return;

        UUID uuid = player.getUniqueId();
        boolean playlistOnly = playlistOnlyModeByPlayer.getOrDefault(uuid, false);
        String filter = searchFilterByPlayer.getOrDefault(uuid, "");
        MusicSorting sorting = sortingByPlayer.getOrDefault(uuid, MusicSorting.ALPHABETICAL);

        int maxSongs = PlayerMusicBlockPermissions.getMaxPlaylistSize(player);
        String maxSongsLabel = maxSongs == Integer.MAX_VALUE ? "∞" : String.valueOf(maxSongs);
        List<String> currentPlaylist = block.getSongTitles();
        String activeSong = block.getEffectiveCurrentSongTitle();

        List<ActionButton> buttons = new ArrayList<>();
        int totalPages;
        int safePage;

        if (!playlistOnly) {
            List<Song> sortedSongs = getFilteredSortedSongs(filter, sorting);
            totalPages = Math.max(1, (int) Math.ceil(sortedSongs.size() / (double) SONGS_PER_PAGE));
            safePage = Math.max(0, Math.min(page, totalPages - 1));

            int start = safePage * SONGS_PER_PAGE;
            int end = Math.min(start + SONGS_PER_PAGE, sortedSongs.size());

            for (int i = start; i < end; i++) {
                Song song = sortedSongs.get(i);
                String title = song.getMetadata().getTitle();
                boolean inList = currentPlaylist.contains(title);
                boolean isPlayingThis = inList && title.equals(activeSong) && !block.isPaused();

                Component icon;
                if (isPlayingThis) {
                    icon = Component.text("▶", NamedTextColor.AQUA);
                } else if (inList) {
                    icon = Component.text("✔", NamedTextColor.GREEN);
                } else {
                    icon = Component.text("♪").color(getColorFromTitle(title));
                }

                String artist = getSongArtist(song);
                String artistLine = artist.isBlank() ? "" : "<gray>" + escapeMM(artist) + "</gray><br>";
                String stateLine = inList
                        ? "<green>✓ Soittolistalla <gray>(Klikkaa poistaaksesi)</gray></green>"
                        : "<gray>Klikkaa lisätäksesi soittolistalle</gray>";
                Component tooltip = toMM("<yellow>" + escapeMM(title) + "</yellow><br>"
                        + artistLine + "<b>" + formatSongLength(song) + "</b><br>" + stateLine);

                buttons.add(ActionButton.builder(icon)
                        .width(20)
                        .tooltip(tooltip)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            if (block.getSongTitles().contains(title)) {
                                block.removeSong(title);
                                playClick(player, 0.8f);
                            } else if (block.getSongTitles().size() >= maxSongs) {
                                player.sendMessage(toMM("<red>Soittolista on täynnä (max " + maxSongsLabel + ").</red>"));
                                playClick(player, 0.7f);
                            } else {
                                block.addSong(title);
                                manager.tryActivateIfNeeded(block);
                                playClick(player, 1.2f);
                            }
                            showPlaylistMenu(player, block, safePage);
                        }, ClickCallback.Options.builder().build()))
                        .build());
            }
        } else {
            String lowerFilter = filter.toLowerCase(Locale.ROOT);
            List<String> filteredPlaylist = currentPlaylist.stream()
                    .filter(title -> lowerFilter.isEmpty() || title.toLowerCase(Locale.ROOT).contains(lowerFilter))
                    .toList();

            totalPages = Math.max(1, (int) Math.ceil(filteredPlaylist.size() / (double) SONGS_PER_PAGE));
            safePage = Math.max(0, Math.min(page, totalPages - 1));

            int start = safePage * SONGS_PER_PAGE;
            int end = Math.min(start + SONGS_PER_PAGE, filteredPlaylist.size());

            for (int i = start; i < end; i++) {
                String title = filteredPlaylist.get(i);
                Song song = musicManager.getSong(title);
                boolean valid = song != null;
                boolean isPlayingThis = title.equals(activeSong);

                Component icon;
                Component tooltip;
                if (!valid) {
                    icon = toMM("<red>⚠");
                    tooltip = toMM("<yellow>" + escapeMM(title) + "</yellow><br><red>Kappaletta ei enää löydy palvelimelta.</red><br><gray>Klikkaa poistaaksesi listasta</gray>");
                } else {
                    icon = isPlayingThis ? Component.text("▶", NamedTextColor.GREEN) : Component.text("♪").color(getColorFromTitle(title));
                    String artist = getSongArtist(song);
                    String artistLine = artist.isBlank() ? "" : "<gray>" + escapeMM(artist) + "</gray><br>";
                    tooltip = toMM("<yellow>" + escapeMM(title) + "</yellow><br>" + artistLine
                            + "<b>" + formatSongLength(song) + "</b><br>"
                            + (isPlayingThis ? "<green>▶ Valittuna palikassa</green><br>" : "")
                            + "<gray>Klikkaa hallitaksesi (Toista / Poista)</gray>");
                }

                buttons.add(ActionButton.builder(icon)
                        .width(20)
                        .tooltip(tooltip)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            playClick(player, 1.0f);
                            if (!valid) {
                                block.removeSong(title);
                                showPlaylistMenu(player, block, safePage);
                            } else {
                                showPlaylistSongActionDialog(player, block, title, safePage);
                            }
                        }, ClickCallback.Options.builder().build()))
                        .build());
            }
        }

        // Pad remaining slots up to 42 so bottom controls stay aligned like Velocity's music menu
        final int currentPageFixed = safePage;
        while (buttons.size() < SONGS_PER_PAGE) {
            buttons.add(ActionButton.builder(Component.text(" "))
                    .width(20)
                    .build());
        }

        // Bottom 7-column control row:
        // 1. Prev page
        var prevBtn = ActionButton.builder(toMM(safePage > 0 ? "<yellow>◀" : "<gray>◀"))
                .width(20)
                .tooltip(toMM(safePage > 0 ? "Edellinen sivu" : "Ensimmäinen sivu"));
        if (safePage > 0) {
            prevBtn.action(DialogAction.customClick((resp, aud) -> {
                playClick(player, 0.95f);
                showPlaylistMenu(player, block, currentPageFixed - 1);
            }, ClickCallback.Options.builder().build()));
        }
        buttons.add(prevBtn.build());

        // 2. Search button
        String searchTooltip = filter.isEmpty()
                ? "Hae kappaleita nimellä tai artistilla"
                : "Haku aktiivinen: <yellow>" + escapeMM(filter) + "</yellow><br><gray>Klikkaa muuttaaksesi tai tyhjentääksesi</gray>";
        buttons.add(ActionButton.builder(toMM(filter.isEmpty() ? "<aqua>🔍" : "<green>🔍"))
                .width(20)
                .tooltip(toMM(searchTooltip))
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 1.0f);
                    showSongSearchDialog(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        // 3. Cycle Sorting
        String sortIcon = switch (sorting) {
            case ALPHABETICAL -> "🔠";
            case ARTIST -> "🎵";
            case LENGTH -> "🕒";
            case DATE_ADDED -> "📅";
        };
        buttons.add(ActionButton.builder(toMM("<yellow>" + sortIcon))
                .width(20)
                .tooltip(toMM("Järjestys: <yellow>" + sorting.getDisplayName() + "</yellow><br><gray>Klikkaa vaihtaaksesi järjestystä</gray>"))
                .action(DialogAction.customClick((resp, aud) -> {
                    MusicSorting[] vals = MusicSorting.values();
                    MusicSorting next = vals[(sorting.ordinal() + 1) % vals.length];
                    sortingByPlayer.put(uuid, next);
                    playClick(player, 1.05f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        // 4. Toggle All Songs <-> Playlist Only
        buttons.add(ActionButton.builder(toMM(playlistOnly ? "<green>📋" : "<gray>📋"))
                .width(20)
                .tooltip(toMM(playlistOnly
                        ? "Näkymä: <green>Palikan soittolista</green> <gray>(" + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray><br><gray>Klikkaa selataksesi kaikkia kappaleita</gray>"
                        : "Näkymä: <yellow>Kaikki kappaleet</yellow> <gray>(Valittu " + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray><br><gray>Klikkaa näyttääksesi vain palikan soittolistan</gray>"))
                .action(DialogAction.customClick((resp, aud) -> {
                    playlistOnlyModeByPlayer.put(uuid, !playlistOnly);
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        // 5. Play / Pause
        String playPauseIcon = block.isPaused() ? "<red>⏯" : "<aqua>⏯";
        buttons.add(ActionButton.builder(toMM(playPauseIcon))
                .width(20)
                .tooltip(toMM(block.isPaused() ? "Tila: <red>Tauolla</red> (Klikkaa toistaaksesi)" : "Tila: <green>Toistetaan</green> (Klikkaa tauottaaksesi)"))
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean newPaused = !block.isPaused();
                    block.setPaused(newPaused);
                    if (!newPaused) {
                        manager.tryActivateIfNeeded(block);
                    }
                    playClick(player, newPaused ? 0.8f : 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }, ClickCallback.Options.builder().build()))
                .build());

        // 6. Skip song
        buttons.add(ActionButton.builder(toMM("<yellow>⏭"))
                .width(20)
                .tooltip(toMM("Seuraava kappale soittolistasta"))
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    block.skipSong();
                    playClick(player, 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }, ClickCallback.Options.builder().build()))
                .build());

        // 7. Next page
        var nextBtn = ActionButton.builder(toMM(safePage + 1 < totalPages ? "<yellow>▶" : "<gray>▶"))
                .width(20)
                .tooltip(toMM(safePage + 1 < totalPages ? "Seuraava sivu" : "Viimeinen sivu"));
        if (safePage + 1 < totalPages) {
            nextBtn.action(DialogAction.customClick((resp, aud) -> {
                playClick(player, 1.05f);
                showPlaylistMenu(player, block, currentPageFixed + 1);
            }, ClickCallback.Options.builder().build()));
        }
        buttons.add(nextBtn.build());

        ActionButton backButton = ActionButton.builder(toMM("<aqua>◀ Takaisin</aqua>"))
                .width(EXIT_BUTTON_WIDTH)
                .tooltip(toMM("Palaa musiikkipalikan hallintaan"))
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        List<DialogBody> body = new ArrayList<>();
        String modeText = playlistOnly ? "<green>Soittolista</green>" : "<yellow>Kaikki kappaleet</yellow>";
        String filterText = filter.isEmpty() ? "" : " <dark_gray>|</dark_gray> <white>Haku:</white> <aqua>" + escapeMM(filter) + "</aqua>";
        body.add(DialogBody.plainMessage(toMM(
                modeText + " <dark_gray>|</dark_gray> <white>Valittu:</white> <yellow>" + currentPlaylist.size() + "/" + maxSongsLabel + "</yellow>" + filterText
        )));

        String titleText = "<gold><b>Kappalevalitsin " + block.getDisplayLabel() + "</b></gold> <gray>(" + (safePage + 1) + "/" + totalPages + ")</gray>";
        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(titleText))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, backButton, PICKER_COLUMNS)));
        player.showDialog(dialog);
    }

    private List<Song> getFilteredSortedSongs(String filter, MusicSorting sorting) {
        String q = filter != null ? filter.trim().toLowerCase(Locale.ROOT) : "";
        Comparator<Song> comparator = switch (sorting) {
            case ALPHABETICAL -> Comparator.comparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            case ARTIST -> Comparator.comparing(this::getSongArtist, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            case LENGTH -> Comparator.comparingLong(Song::getSongLength);
            case DATE_ADDED -> Comparator.comparingLong((Song s) -> s.getMetadata().getFileTime()).reversed()
                    .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
        };

        return musicManager.getSongs().stream()
                .filter(song -> q.isEmpty()
                        || song.getMetadata().getTitle().toLowerCase(Locale.ROOT).contains(q)
                        || getSongArtist(song).toLowerCase(Locale.ROOT).contains(q))
                .sorted(comparator)
                .toList();
    }

    private void showPlaylistSongActionDialog(Player player, PlayerMusicBlock block, String songTitle, int returnPage) {
        List<ActionButton> actions = List.of(
                ActionButton.builder(toMM("<green>▶ <b>Toista tämä kappale nyt</b></green>"))
                        .width(220)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            block.playSongNow(songTitle);
                            manager.tryActivateIfNeeded(block);
                            playClick(player, 1.2f);
                            showPlaylistMenu(player, block, returnPage);
                        }, ClickCallback.Options.builder().build()))
                        .build(),
                ActionButton.builder(toMM("<red>🗑 <b>Poista soittolistalta</b></red>"))
                        .width(220)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            block.removeSong(songTitle);
                            playClick(player, 0.8f);
                            showPlaylistMenu(player, block, returnPage);
                        }, ClickCallback.Options.builder().build()))
                        .build()
        );

        ActionButton back = ActionButton.builder(toMM("<aqua>◀ Takaisin</aqua>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showPlaylistMenu(player, block, returnPage);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<gold><b>" + escapeMM(songTitle) + "</b></gold>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(DialogBody.plainMessage(toMM("<gray>Valitse toiminto tälle kappaleelle:</gray>"))))
                        .build())
                .type(DialogType.multiAction(actions, back, 1)));
        player.showDialog(dialog);
    }

    private void showSongSearchDialog(Player player, PlayerMusicBlock block) {
        String currentFilter = searchFilterByPlayer.getOrDefault(player.getUniqueId(), "");
        DialogInput filterInput = DialogInput.text("query", toMM("<white>Hakusana (tyhjä tyhjentää haun)</white>"))
                .initial(currentFilter)
                .maxLength(40)
                .width(240)
                .build();

        ActionButton apply = ActionButton.builder(toMM("<green>🔍 <b>Hae</b></green>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    String q = resp.getText("query");
                    if (q == null || q.isBlank()) {
                        searchFilterByPlayer.remove(player.getUniqueId());
                    } else {
                        searchFilterByPlayer.put(player.getUniqueId(), q.trim());
                    }
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton cancel = ActionButton.builder(toMM("<aqua>◀ Takaisin</aqua>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<gold><b>Hae kappaleita</b></gold>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .inputs(List.of(filterInput))
                        .build())
                .type(DialogType.confirmation(apply, cancel)));
        player.showDialog(dialog);
    }

    // =========================================================================
    // 5. Delete Confirmation
    // =========================================================================

    private void showDeleteConfirmDialog(Player player, PlayerMusicBlock block) {
        ActionButton confirm = ActionButton.builder(toMM("<red><b>Kyllä, poista</b></red>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean wasOwner = block.getOwnerUuid().equals(player.getUniqueId());
                    boolean fromList = openedFromListByPlayer.getOrDefault(player.getUniqueId(), false);
                    String label = block.getDisplayLabel();
                    manager.deleteBlock(block);
                    player.sendMessage(toMM("<yellow>Musiikkipalikka <white>" + label + "</white> poistettu.</yellow>"));
                    playClick(player, 0.8f);
                    if (wasOwner && fromList) {
                        showMainMenu(player);
                    } else {
                        player.closeDialog();
                    }
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton cancel = ActionButton.builder(toMM("<aqua>◀ Peruuta</aqua>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.95f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM("<red><b>Poista musiikkipalikka?</b></red>"))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(DialogBody.plainMessage(toMM(
                                "<white>Haluatko varmasti poistaa musiikkipalikan <yellow>" + block.getDisplayLabel() + "</yellow>?</white>"))))
                        .build())
                .type(DialogType.confirmation(confirm, cancel)));
        player.showDialog(dialog);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private boolean verifyManageAccess(Player player, PlayerMusicBlock block) {
        if (!MusicBlockProtectionHook.canManageBlock(player, block.getOwnerUuid(), block.resolveLocation())) {
            player.sendMessage(toMM("<red>Sinulla ei ole oikeutta hallita tätä musiikkipalikkaa.</red>"));
            player.closeDialog();
            return false;
        }
        return true;
    }

    private String getSongArtist(Song song) {
        if (song == null || song.getMetadata() == null) return "";
        String orig = song.getMetadata().getOriginalAuthor();
        if (orig != null && !orig.isBlank()) return orig.trim();
        String author = song.getMetadata().getAuthor();
        if (author != null && !author.isBlank()) return author.trim();
        return "";
    }

    private static String formatSongLength(Song song) {
        if (song == null) return "00:00";
        long totalSeconds = Math.max(0L, (long) song.getSongLengthInSeconds());
        long mins = totalSeconds / 60;
        long secs = totalSeconds % 60;
        return String.format("%02d:%02d", mins, secs);
    }

    private static TextColor getColorFromTitle(String title) {
        int hash = title.hashCode();
        float hue = (hash & 0xFFFFFFF) / (float) 0xFFFFFFF;
        Color color = Color.getHSBColor(hue, 1.0f, 1.0f);
        return TextColor.color(color.getRed(), color.getGreen(), color.getBlue());
    }

    private static String formatCoords(PlayerMusicBlock mb) {
        return mb.getBlockX() + ", " + mb.getBlockY() + ", " + mb.getBlockZ();
    }

    private static String getStatusIcon(PlayerMusicBlock mb) {
        if (mb.getSongTitles().isEmpty()) return "<yellow>⏹</yellow>";
        if (mb.isPaused()) return "<red>⏸</red>";
        if (mb.isLoaded()) return "<green>▶</green>";
        return "<aqua>💤</aqua>";
    }

    private static String getStatusLabel(PlayerMusicBlock mb) {
        if (mb.getSongTitles().isEmpty()) return "<yellow>⏹ Soittolista tyhjä</yellow>";
        if (mb.isPaused()) return "<red>⏸ Tauolla</red>";
        if (mb.isLoaded()) {
            return "<green>▶ Soi</green> <gray>(kuuntelijoita: " + mb.getActiveListenerCount() + ")</gray>";
        }
        return "<aqua>💤 Lepotilassa</aqua>";
    }

    private static void playClick(Player player, float pitch) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, pitch);
    }

    private static String escapeMM(String input) {
        if (input == null) return "";
        return input.replace("<", "\\<");
    }
}
