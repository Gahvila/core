package net.gahvila.gahvilacore.music.playermusicblocks;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.gahvila.gahvilacore.music.MusicManager;
import net.gahvila.gahvilacore.music.MusicSorting;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Sound;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.BTN_BACK_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.BTN_CANCEL_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.BTN_CLOSE_TEXT;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.BTN_MAIN_MENU_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.DIVIDER_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.EXIT_BUTTON_WIDTH;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.ICON_BUTTON_WIDTH;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.PICKER_COLUMNS;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.PRIMARY_BUTTON_WIDTH;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.SONGS_PER_PAGE;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.TITLE_DELETE_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.TITLE_MAIN_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.TITLE_SEARCH_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.TITLE_SONG_ACTION_MM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.escapeMM;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.formatCoords;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.getColorFromTitle;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.getSortIcon;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.getStatusLabel;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.titleBlock;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.titlePicker;
import static net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper.titleSettings;
import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Paper Dialog UI for Player MusicBlocks, backed by shared {@link PlayerMusicBlockUiHelper}
 * and {@link SongCatalog} sorting/formatting utilities.
 */
public class PlayerMusicBlockDialogMenu {

    private final PlayerMusicBlockManager manager;
    private final MusicManager musicManager;
    private final PlayerMusicBlockUiHelper uiState = new PlayerMusicBlockUiHelper();

    public PlayerMusicBlockDialogMenu(PlayerMusicBlockManager manager, MusicManager musicManager) {
        this.manager = manager;
        this.musicManager = musicManager;
    }

    public void clearPlayerState(UUID uuid) {
        uiState.clearPlayerState(uuid);
    }

    public void openBlockMenuDirect(Player player, PlayerMusicBlock block) {
        if (player != null) {
            uiState.setOpenedFromList(player.getUniqueId(), false);
        }
        showBlockMenu(player, block);
    }

    public void openBlockMenuFromList(Player player, PlayerMusicBlock block) {
        if (player != null) {
            uiState.setOpenedFromList(player.getUniqueId(), true);
        }
        showBlockMenu(player, block);
    }

    public void showMainMenu(Player player) {
        if (!PlayerMusicBlockPermissions.canUse(player)) {
            player.sendMessage(Component.text("Ei oikeuksia."));
            return;
        }

        List<PlayerMusicBlock> owned = manager.getBlocksOwnedBy(player.getUniqueId());
        int maxBlocks = PlayerMusicBlockPermissions.getMaxBlocks(player);
        String limitText = maxBlocks == Integer.MAX_VALUE ? "∞" : String.valueOf(maxBlocks);

        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(toMM("Palikat: <yellow>" + owned.size() + "</yellow><dark_gray>/</dark_gray><yellow>" + limitText + "</yellow>")));
        if (owned.isEmpty()) {
            body.add(DialogBody.plainMessage(toMM("<gray>Sinulla ei ole vielä yhtään musiikkipalikkaa.</gray>")));
        }
        body.add(DialogBody.plainMessage(toMM(DIVIDER_MM)));

        List<ActionButton> buttons = new ArrayList<>();
        boolean atLimit = owned.size() >= maxBlocks;
        buttons.add(ActionButton.builder(toMM(atLimit
                        ? "<gray><b>Aseta uusi palikka</b></gray>"
                        : "<green><b>Aseta uusi palikka</b></green>"))
                .width(PRIMARY_BUTTON_WIDTH)
                .tooltip(atLimit ? toMM("<gray>Palikkaraja täynnä.</gray>") : Component.empty())
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 1.0f);
                    player.closeDialog();
                    manager.startSetSession(player, null);
                }, ClickCallback.Options.builder().build()))
                .build());

        for (PlayerMusicBlock mb : owned) {
            String locText = formatCoords(mb.getCore());
            String currentSong = mb.getEffectiveCurrentSongTitle();

            String tooltip = "<white><b>" + escapeMM(mb.getDisplayLabel()) + "</b></white><br>"
                    + "<gray>Tila:</gray> " + getStatusLabel(mb.getCore()) + "<br>"
                    + "<gray>Sijainti:</gray> <yellow>" + locText + "</yellow><br>"
                    + "<gray>Kappaleet:</gray> <yellow>" + mb.getSongTitles().size() + "</yellow><br>"
                    + (currentSong != null ? "<gray>Kappale:</gray> <aqua>" + escapeMM(currentSong) + "</aqua><br>" : "")
                    + "<gray>Kantama:</gray> <yellow>" + mb.getRange() + "m</yellow> <dark_gray>•</dark_gray> "
                    + "<gray>Voimakkuus:</gray> <yellow>" + mb.getVolume() + "%</yellow>";

            buttons.add(ActionButton.builder(toMM(
                            "<b>" + escapeMM(mb.getDisplayLabel()) + "</b> <gray>(" + locText + ")</gray>"))
                    .width(PRIMARY_BUTTON_WIDTH)
                    .tooltip(toMM(tooltip))
                    .action(DialogAction.customClick((resp, aud) -> {
                        playClick(player, 1.0f);
                        openBlockMenuFromList(player, mb);
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        ActionButton closeButton = ActionButton.builder(Component.text(BTN_CLOSE_TEXT))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> player.closeDialog(), ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(TITLE_MAIN_MM))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, closeButton, 1)));
        player.showDialog(dialog);
    }

    public void showBlockMenu(Player player, PlayerMusicBlock block) {
        if (block == null) {
            showMainMenu(player);
            return;
        }
        if (!verifyManageAccess(player, block)) return;

        block.resolvePlaylist();
        String ownerLabel = !block.getOwnerName().isBlank() ? block.getOwnerName() : block.getOwnerUuid().toString().substring(0, 8);
        String currentSong = block.getEffectiveCurrentSongTitle();
        List<String> songs = block.getSongTitles();
        List<String> missing = block.getMissingSongs();

        List<DialogBody> body = new ArrayList<>();
        if (!block.getOwnerUuid().equals(player.getUniqueId())) {
            body.add(DialogBody.plainMessage(toMM("<gray>Omistaja:</gray> <yellow>" + escapeMM(ownerLabel) + "</yellow>")));
        }
        body.add(DialogBody.plainMessage(toMM("<gray>Tila:</gray> " + getStatusLabel(block.getCore()))));
        if (currentSong != null && !currentSong.isBlank()) {
            body.add(DialogBody.plainMessage(toMM("<gray>Kappale:</gray> <yellow>" + escapeMM(currentSong) + "</yellow>")));
        }
        if (!missing.isEmpty()) {
            body.add(DialogBody.plainMessage(toMM("<red>Puuttuvat kappaleet: " + missing.size() + "</red>")));
        }
        body.add(DialogBody.plainMessage(toMM(DIVIDER_MM)));

        List<ActionButton> buttons = new ArrayList<>();

        String playPauseLabel = block.isPaused() ? "<green><b>Toista</b></green>" : "<red><b>Tauko</b></red>";
        buttons.add(ActionButton.builder(toMM(playPauseLabel))
                .width(PRIMARY_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean newPaused = !block.isPaused();
                    block.setPaused(newPaused);
                    if (!newPaused) manager.tryActivateIfNeeded(block);
                    playClick(player, newPaused ? 0.8f : 1.2f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM("<b>Seuraava kappale</b>"))
                .width(PRIMARY_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    if (!block.skipSong()) {
                        player.sendMessage(Component.text("Soittolistalla ei ole kelvollisia kappaleita."));
                        playClick(player, 0.7f);
                    } else {
                        playClick(player, 1.2f);
                    }
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM("<b>Kappaleet</b> <gray>(" + songs.size() + ")</gray>"))
                .width(PRIMARY_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    uiState.initPlaylistOnlyIfAbsent(player.getUniqueId(), false);
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM("<b>Asetukset</b>"))
                .width(PRIMARY_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    playClick(player, 1.0f);
                    showSettingsMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        if (block.getOwnerUuid().equals(player.getUniqueId()) || PlayerMusicBlockPermissions.isAdmin(player)) {
            buttons.add(ActionButton.builder(toMM("<b>Vaihda sijainti</b>"))
                    .width(PRIMARY_BUTTON_WIDTH)
                    .action(DialogAction.customClick((resp, aud) -> {
                        if (!verifyManageAccess(player, block)) return;
                        playClick(player, 1.0f);
                        player.closeDialog();
                        manager.startSetSession(player, block.getId());
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        if (!missing.isEmpty()) {
            buttons.add(ActionButton.builder(toMM("<yellow><b>Poista puuttuvat</b></yellow>"))
                    .width(PRIMARY_BUTTON_WIDTH)
                    .action(DialogAction.customClick((resp, aud) -> {
                        if (!verifyManageAccess(player, block)) return;
                        for (String m : missing) block.removeSong(m);
                        playClick(player, 1.1f);
                        showBlockMenu(player, block);
                    }, ClickCallback.Options.builder().build()))
                    .build());
        }

        buttons.add(ActionButton.builder(toMM("<red>Poista palikka</red>"))
                .width(PRIMARY_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    playClick(player, 0.8f);
                    showDeleteConfirmDialog(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        boolean fromList = uiState.isOpenedFromList(player.getUniqueId());
        ActionButton exitButton = (fromList && block.getOwnerUuid().equals(player.getUniqueId()))
                ? ActionButton.builder(toMM(BTN_MAIN_MENU_MM))
                        .width(EXIT_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> {
                            playClick(player, 0.9f);
                            showMainMenu(player);
                        }, ClickCallback.Options.builder().build()))
                        .build()
                : ActionButton.builder(Component.text(BTN_CLOSE_TEXT))
                        .width(EXIT_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> player.closeDialog(), ClickCallback.Options.builder().build()))
                        .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(titleBlock(block.getDisplayLabel())))
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(body)
                        .build())
                .type(DialogType.multiAction(buttons, exitButton, 2)));
        player.showDialog(dialog);
    }

    public void showSettingsMenu(Player player, PlayerMusicBlock block) {
        if (!verifyManageAccess(player, block)) return;

        int maxRange = PlayerMusicBlockPermissions.getMaxRange(player);
        int maxVol = PlayerMusicBlockPermissions.getMaxVolume(player);
        boolean canRaytrace = PlayerMusicBlockPermissions.canUseRaytracing(player);

        int clampedRange = Math.max(1, Math.min(maxRange, block.getRange()));
        int clampedVol = Math.max(0, Math.min(maxVol, block.getVolume()));

        List<DialogBody> body = new ArrayList<>();
        if (maxRange <= 1) body.add(DialogBody.plainMessage(toMM("<gray>Kantama:</gray> <yellow>1m</yellow> <gray>(maksimi)</gray>")));
        if (maxVol <= 0) body.add(DialogBody.plainMessage(toMM("<gray>Voimakkuus:</gray> <yellow>0%</yellow> <gray>(maksimi)</gray>")));
        if (!canRaytrace) body.add(DialogBody.plainMessage(toMM("<gray>Akustiikka: <red>Ei oikeutta</red></gray>")));
        if (!body.isEmpty()) {
            body.add(DialogBody.plainMessage(toMM(DIVIDER_MM)));
        }

        List<DialogInput> inputs = new ArrayList<>();
        if (maxRange > 1) {
            inputs.add(DialogInput.numberRange("range", Component.text("Kantama (metriä)"), 1.0f, (float) maxRange)
                    .width(240).initial((float) clampedRange).step(1.0f).build());
        }
        if (maxVol > 0) {
            inputs.add(DialogInput.numberRange("volume", Component.text("Äänenvoimakkuus (%)"), 0.0f, (float) maxVol)
                    .width(240).initial((float) clampedVol).step(1.0f).build());
        }
        inputs.add(DialogInput.bool("particles", Component.text("Nuottipartikkelit"))
                .initial(block.isParticlesEnabled()).onTrue("Päällä").onFalse("Pois").build());
        inputs.add(DialogInput.bool("directional", Component.text("Suuntaääni (3D)"))
                .initial(block.isDirectional()).onTrue("Päällä (3D)").onFalse("Pois (Stereo)").build());
        inputs.add(DialogInput.bool("shuffle", Component.text("Sekoitustoisto"))
                .initial(block.isShuffle()).onTrue("Päällä").onFalse("Pois").build());
        if (canRaytrace) {
            inputs.add(DialogInput.bool("acoustics", Component.text("Akustiikka"))
                    .initial(block.isAcoustics()).onTrue("Päällä").onFalse("Pois").build());
        }

        ActionButton saveButton = ActionButton.builder(toMM("<green><b>Tallenna</b></green>"))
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
                        if (v != null) block.setVolume(Math.max(0, Math.min(maxVol, Math.round(v))));
                    }
                    Boolean part = resp.getBoolean("particles");
                    if (part != null) block.setParticlesEnabled(part);
                    Boolean dir = resp.getBoolean("directional");
                    if (dir != null) block.setDirectional(dir);
                    Boolean shuf = resp.getBoolean("shuffle");
                    if (shuf != null) block.setShuffle(shuf);
                    if (canRaytrace) {
                        Boolean ac = resp.getBoolean("acoustics");
                        if (ac != null) block.setAcoustics(ac);
                    }
                    playClick(player, 1.2f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton backButton = ActionButton.builder(toMM(BTN_BACK_MM))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(titleSettings(block.getDisplayLabel())))
                        .pause(false).afterAction(DialogBase.DialogAfterAction.NONE).body(body).inputs(inputs).build())
                .type(DialogType.confirmation(saveButton, backButton)));
        player.showDialog(dialog);
    }

    public void showPlaylistMenu(Player player, PlayerMusicBlock block, int page) {
        if (!verifyManageAccess(player, block)) return;

        UUID uuid = player.getUniqueId();
        boolean playlistOnly = uiState.isPlaylistOnly(uuid);
        String filter = uiState.getSearchFilter(uuid);
        MusicSorting sorting = uiState.getSorting(uuid);

        int maxSongs = PlayerMusicBlockPermissions.getMaxPlaylistSize(player);
        String maxSongsLabel = maxSongs == Integer.MAX_VALUE ? "∞" : String.valueOf(maxSongs);
        List<String> currentPlaylist = block.getSongTitles();
        String activeSong = block.getEffectiveCurrentSongTitle();

        List<ActionButton> buttons = new ArrayList<>();
        int totalPages;
        int safePage;

        if (!playlistOnly) {
            List<Song> sortedSongs = musicManager.getCatalog().getFilteredSortedSongs(filter, sorting);
            totalPages = Math.max(1, (int) Math.ceil(sortedSongs.size() / (double) SONGS_PER_PAGE));
            safePage = Math.max(0, Math.min(page, totalPages - 1));

            int start = safePage * SONGS_PER_PAGE;
            int end = Math.min(start + SONGS_PER_PAGE, sortedSongs.size());

            for (int i = start; i < end; i++) {
                Song song = sortedSongs.get(i);
                String title = song.getMetadata().getTitle();
                boolean inList = currentPlaylist.contains(title);
                boolean isPlayingThis = inList && title.equals(activeSong) && !block.isPaused();

                Component icon = isPlayingThis ? Component.text("▶", NamedTextColor.AQUA)
                        : (inList ? Component.text("✔", NamedTextColor.GREEN) : Component.text("♪").color(getColorFromTitle(title)));

                String artist = SongCatalog.getSongArtist(song);
                String artistLine = artist.isBlank() ? "" : "<gray>" + escapeMM(artist) + "</gray><br>";
                String stateLine = isPlayingThis
                        ? "<br><aqua>Soi nyt</aqua>"
                        : (inList ? "<br><green>Soittolistalla</green>" : "");
                Component tooltip = toMM("<white><b>" + escapeMM(title) + "</b></white><br>"
                        + artistLine + "<b>" + SongCatalog.formatSongLength(song) + "</b>" + stateLine);

                buttons.add(ActionButton.builder(icon)
                        .width(ICON_BUTTON_WIDTH)
                        .tooltip(tooltip)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            if (block.getSongTitles().contains(title)) {
                                block.removeSong(title);
                                playClick(player, 0.8f);
                            } else if (block.getSongTitles().size() >= maxSongs) {
                                player.sendMessage(toMM("Soittolista on täynnä (<yellow>" + maxSongsLabel + "</yellow>)."));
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
                    icon = toMM("<red>!");
                    tooltip = toMM("<white><b>" + escapeMM(title) + "</b></white><br><red>Kappaletta ei löydy.</red>");
                } else {
                    icon = isPlayingThis ? Component.text("▶", NamedTextColor.GREEN) : Component.text("♪").color(getColorFromTitle(title));
                    String artist = SongCatalog.getSongArtist(song);
                    String artistLine = artist.isBlank() ? "" : "<gray>" + escapeMM(artist) + "</gray><br>";
                    tooltip = toMM("<white><b>" + escapeMM(title) + "</b></white><br>" + artistLine
                            + "<b>" + SongCatalog.formatSongLength(song) + "</b>"
                            + (isPlayingThis ? "<br><green>Valittuna palikassa</green>" : ""));
                }

                buttons.add(ActionButton.builder(icon)
                        .width(ICON_BUTTON_WIDTH)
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

        final int currentPageFixed = safePage;
        while (buttons.size() < SONGS_PER_PAGE) {
            buttons.add(ActionButton.builder(Component.text(" ")).width(ICON_BUTTON_WIDTH).build());
        }

        var prevBtn = ActionButton.builder(toMM(safePage > 0 ? "<green><b><</b>" : "<gray><b><</b>"))
                .width(ICON_BUTTON_WIDTH).tooltip(toMM(safePage > 0 ? "Aikaisempi sivu" : "Ensimmäinen sivu"));
        if (safePage > 0) {
            prevBtn.action(DialogAction.customClick((resp, aud) -> {
                playClick(player, 0.95f);
                showPlaylistMenu(player, block, currentPageFixed - 1);
            }, ClickCallback.Options.builder().build()));
        }
        buttons.add(prevBtn.build());

        String searchTooltip = filter.isEmpty()
                ? "Haku"
                : "Haku: <yellow>" + escapeMM(filter) + "</yellow>";
        buttons.add(ActionButton.builder(toMM(filter.isEmpty() ? "<white>?" : "<green>?"))
                .width(ICON_BUTTON_WIDTH).tooltip(toMM(searchTooltip))
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 1.0f);
                    showSongSearchDialog(player, block);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM("<white>" + getSortIcon(sorting)))
                .width(ICON_BUTTON_WIDTH)
                .tooltip(toMM("<gray>Järjestys:</gray> <yellow>" + sorting.getDisplayName() + "</yellow>"))
                .action(DialogAction.customClick((resp, aud) -> {
                    uiState.cycleSorting(uuid);
                    playClick(player, 1.05f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM(playlistOnly ? "<green>☰" : "<gray>☰"))
                .width(ICON_BUTTON_WIDTH)
                .tooltip(toMM(playlistOnly
                        ? "Näkymä: <green>Soittolista</green> <gray>(" + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray>"
                        : "Näkymä: <yellow>Kaikki kappaleet</yellow> <gray>(" + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray>"))
                .action(DialogAction.customClick((resp, aud) -> {
                    uiState.setPlaylistOnly(uuid, !playlistOnly);
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM(block.isPaused() ? "<red>⏯" : "<aqua>⏯"))
                .width(ICON_BUTTON_WIDTH)
                .tooltip(toMM(block.isPaused() ? "Tila: <red>Tauolla</red>" : "Tila: <green>Toistetaan</green>"))
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean newPaused = !block.isPaused();
                    block.setPaused(newPaused);
                    if (!newPaused) manager.tryActivateIfNeeded(block);
                    playClick(player, newPaused ? 0.8f : 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }, ClickCallback.Options.builder().build()))
                .build());

        buttons.add(ActionButton.builder(toMM("<white>⏭"))
                .width(ICON_BUTTON_WIDTH).tooltip(toMM("Seuraava kappale"))
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    block.skipSong();
                    playClick(player, 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }, ClickCallback.Options.builder().build()))
                .build());

        var nextBtn = ActionButton.builder(toMM(safePage + 1 < totalPages ? "<green><b>></b>" : "<gray><b>></b>"))
                .width(ICON_BUTTON_WIDTH).tooltip(toMM(safePage + 1 < totalPages ? "Seuraava sivu" : "Viimeinen sivu"));
        if (safePage + 1 < totalPages) {
            nextBtn.action(DialogAction.customClick((resp, aud) -> {
                playClick(player, 1.05f);
                showPlaylistMenu(player, block, currentPageFixed + 1);
            }, ClickCallback.Options.builder().build()));
        }
        buttons.add(nextBtn.build());

        ActionButton backButton = ActionButton.builder(toMM(BTN_BACK_MM))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        String modeText = playlistOnly ? "<green>Soittolista</green>" : "<yellow>Kaikki kappaleet</yellow>";
        String filterText = filter.isEmpty() ? "" : " <dark_gray>•</dark_gray> <gray>Haku:</gray> <yellow>" + escapeMM(filter) + "</yellow>";
        List<DialogBody> body = List.of(
                DialogBody.plainMessage(toMM(
                        modeText + " <dark_gray>•</dark_gray> <gray>Valittu:</gray> <yellow>" + currentPlaylist.size() + "/" + maxSongsLabel + "</yellow>" + filterText
                )),
                DialogBody.plainMessage(toMM(DIVIDER_MM))
        );

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(titlePicker(safePage + 1, totalPages)))
                        .pause(false).afterAction(DialogBase.DialogAfterAction.NONE).body(body).build())
                .type(DialogType.multiAction(buttons, backButton, PICKER_COLUMNS)));
        player.showDialog(dialog);
    }

    private void showPlaylistSongActionDialog(Player player, PlayerMusicBlock block, String songTitle, int returnPage) {
        List<ActionButton> actions = List.of(
                ActionButton.builder(toMM("<b>Toista nyt</b>"))
                        .width(PRIMARY_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            block.playSongNow(songTitle);
                            manager.tryActivateIfNeeded(block);
                            playClick(player, 1.2f);
                            showPlaylistMenu(player, block, returnPage);
                        }, ClickCallback.Options.builder().build()))
                        .build(),
                ActionButton.builder(toMM("<red>Poista soittolistalta</red>"))
                        .width(PRIMARY_BUTTON_WIDTH)
                        .action(DialogAction.customClick((resp, aud) -> {
                            if (!verifyManageAccess(player, block)) return;
                            block.removeSong(songTitle);
                            playClick(player, 0.8f);
                            showPlaylistMenu(player, block, returnPage);
                        }, ClickCallback.Options.builder().build()))
                        .build()
        );

        ActionButton back = ActionButton.builder(toMM(BTN_BACK_MM))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showPlaylistMenu(player, block, returnPage);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(TITLE_SONG_ACTION_MM))
                        .pause(false).afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.plainMessage(toMM("<b>" + escapeMM(songTitle) + "</b>")),
                                DialogBody.plainMessage(toMM(DIVIDER_MM)),
                                DialogBody.plainMessage(toMM("<gray>Valitse toiminto:</gray>"))
                        ))
                        .build())
                .type(DialogType.multiAction(actions, back, 1)));
        player.showDialog(dialog);
    }

    private void showSongSearchDialog(Player player, PlayerMusicBlock block) {
        String currentFilter = uiState.getSearchFilter(player.getUniqueId());
        DialogInput filterInput = DialogInput.text("query", Component.text("Hakusana"))
                .initial(currentFilter).maxLength(40).width(240).build();

        ActionButton apply = ActionButton.builder(toMM("<b>Hae</b>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    uiState.setSearchFilter(player.getUniqueId(), resp.getText("query"));
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton cancel = ActionButton.builder(toMM(BTN_BACK_MM))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.9f);
                    showPlaylistMenu(player, block, 0);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(TITLE_SEARCH_MM))
                        .pause(false).afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.plainMessage(toMM("<gray>Jätä tyhjäksi tyhjentääksesi haun.</gray>")),
                                DialogBody.plainMessage(toMM(DIVIDER_MM))
                        ))
                        .inputs(List.of(filterInput)).build())
                .type(DialogType.confirmation(apply, cancel)));
        player.showDialog(dialog);
    }

    private void showDeleteConfirmDialog(Player player, PlayerMusicBlock block) {
        ActionButton confirm = ActionButton.builder(toMM("<red><b>Poista</b></red>"))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean wasOwner = block.getOwnerUuid().equals(player.getUniqueId());
                    boolean fromList = uiState.isOpenedFromList(player.getUniqueId());
                    String label = block.getDisplayLabel();
                    manager.deleteBlock(block);
                    player.sendMessage(toMM("Musiikkipalikka <yellow>" + escapeMM(label) + "</yellow> poistettu."));
                    playClick(player, 0.8f);
                    if (wasOwner && fromList) {
                        showMainMenu(player);
                    } else {
                        player.closeDialog();
                    }
                }, ClickCallback.Options.builder().build()))
                .build();

        ActionButton cancel = ActionButton.builder(toMM(BTN_CANCEL_MM))
                .width(EXIT_BUTTON_WIDTH)
                .action(DialogAction.customClick((resp, aud) -> {
                    playClick(player, 0.95f);
                    showBlockMenu(player, block);
                }, ClickCallback.Options.builder().build()))
                .build();

        Dialog dialog = Dialog.create(builder -> builder.empty()
                .base(DialogBase.builder(toMM(TITLE_DELETE_MM))
                        .pause(false).afterAction(DialogBase.DialogAfterAction.NONE)
                        .body(List.of(
                                DialogBody.plainMessage(toMM("Haluatko varmasti poistaa musiikkipalikan <yellow>" + escapeMM(block.getDisplayLabel()) + "</yellow>?")),
                                DialogBody.plainMessage(toMM(DIVIDER_MM))
                        ))
                        .build())
                .type(DialogType.confirmation(confirm, cancel)));
        player.showDialog(dialog);
    }

    private boolean verifyManageAccess(Player player, PlayerMusicBlock block) {
        if (!MusicBlockProtectionHook.canManageBlock(player, block.getOwnerUuid(), block.resolveLocation())) {
            player.sendMessage(Component.text("Ei oikeuksia."));
            player.closeDialog();
            return false;
        }
        return true;
    }

    private static void playClick(Player player, float pitch) {
        player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 1.0f, pitch);
    }
}
