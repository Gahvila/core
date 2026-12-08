package net.gahvila.gahvilacore.minestom.music;

import net.gahvila.gahvilacore.music.MusicSorting;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.musicblocks.PermissionSubject;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockCore;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockPermissionSpec;
import net.gahvila.gahvilacore.music.musicblocks.PlayerMusicBlockUiHelper;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.BinaryTag;
import net.kyori.adventure.nbt.CompoundBinaryTag;
import net.kyori.adventure.nbt.NumberBinaryTag;
import net.kyori.adventure.nbt.StringBinaryTag;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.dialog.Dialog;
import net.minestom.server.dialog.DialogAction;
import net.minestom.server.dialog.DialogActionButton;
import net.minestom.server.dialog.DialogAfterAction;
import net.minestom.server.dialog.DialogBody;
import net.minestom.server.dialog.DialogInput;
import net.minestom.server.dialog.DialogMetadata;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerCustomClickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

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
 * Native Minestom Dialog UI for Player MusicBlocks with 1:1 visual and functional parity with Paper's
 * {@code PlayerMusicBlockDialogMenu}, powered by {@link DialogAfterAction#NONE} and {@link PlayerCustomClickEvent}.
 */
public class MinestomPlayerMusicBlockDialogMenu {

    private static final String ACTION_NAMESPACE = "gahvilacore";
    private static final String ACTION_PREFIX = "pmb/";

    private final MinestomPlayerMusicBlockManager manager;
    private final MinestomMusicManager musicManager;
    private final PlayerMusicBlockUiHelper uiState = new PlayerMusicBlockUiHelper();
    private final Map<UUID, Map<String, Consumer<@Nullable CompoundBinaryTag>>> activeCallbacks = new ConcurrentHashMap<>();

    public MinestomPlayerMusicBlockDialogMenu(
            MinestomPlayerMusicBlockManager manager,
            MinestomMusicManager musicManager
    ) {
        this.manager = manager;
        this.musicManager = musicManager;
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerCustomClickEvent.class, this::onCustomClick);
    }

    public void clearPlayerState(UUID uuid) {
        uiState.clearPlayerState(uuid);
        activeCallbacks.remove(uuid);
    }

    private void onCustomClick(PlayerCustomClickEvent event) {
        Key key = event.getKey();
        if (key == null || !ACTION_NAMESPACE.equals(key.namespace()) || !key.value().startsWith(ACTION_PREFIX)) {
            return;
        }
        Player player = event.getPlayer();
        Map<String, Consumer<@Nullable CompoundBinaryTag>> map = activeCallbacks.get(player.getUuid());
        if (map == null) {
            return;
        }
        Consumer<@Nullable CompoundBinaryTag> handler = map.get(key.value());
        if (handler == null) {
            return;
        }
        BinaryTag raw = event.getPayload();
        CompoundBinaryTag compound = (raw instanceof CompoundBinaryTag c) ? c : null;
        handler.accept(compound);
    }

    private static final class DialogSession {
        private final Map<String, Consumer<@Nullable CompoundBinaryTag>> handlers = new HashMap<>();
        private final AtomicInteger counter = new AtomicInteger(0);

        DialogActionButton button(
                Component label,
                @Nullable Component tooltip,
                int width,
                @Nullable Consumer<@Nullable CompoundBinaryTag> onClick
        ) {
            DialogAction action = null;
            if (onClick != null) {
                String path = ACTION_PREFIX + counter.incrementAndGet();
                handlers.put(path, onClick);
                action = new DialogAction.DynamicCustom(Key.key(ACTION_NAMESPACE, path), null);
            }
            return new DialogActionButton(label, tooltip, width, action);
        }

        DialogActionButton button(Component label, int width, @Nullable Consumer<@Nullable CompoundBinaryTag> onClick) {
            return button(label, null, width, onClick);
        }
    }

    private void present(Player player, DialogSession session, Dialog dialog) {
        activeCallbacks.put(player.getUuid(), session.handlers);
        player.showDialog(dialog);
    }

    private void closeDialog(Player player) {
        activeCallbacks.remove(player.getUuid());
        player.closeDialog();
    }

    private static DialogBody plainBody(Component contents) {
        return new DialogBody.PlainMessage(contents, DialogBody.PlainMessage.DEFAULT_WIDTH);
    }

    private static DialogMetadata metadata(Component title, List<DialogBody> body, List<DialogInput> inputs) {
        return new DialogMetadata(
                title,
                null,
                true,
                false,
                DialogAfterAction.NONE,
                body != null ? body : List.of(),
                inputs != null ? inputs : List.of()
        );
    }

    public void openBlockMenuDirect(Player player, PlayerMusicBlockCore block) {
        if (player != null) {
            uiState.setOpenedFromList(player.getUuid(), false);
        }
        showBlockMenu(player, block);
    }

    public void openBlockMenuFromList(Player player, PlayerMusicBlockCore block) {
        if (player != null) {
            uiState.setOpenedFromList(player.getUuid(), true);
        }
        showBlockMenu(player, block);
    }

    // =========================================================================
    // 1. Main Menu (Owned MusicBlocks + Limits + Create)
    // =========================================================================

    public void showMainMenu(Player player) {
        PermissionSubject subject = manager.getPlatform().getPermissionProvider().toSubject(player);
        if (!PlayerMusicBlockPermissionSpec.canUse(subject)) {
            player.sendMessage(Component.text("Ei oikeuksia."));
            return;
        }

        List<PlayerMusicBlockCore> owned = manager.getBlocksOwnedBy(player.getUuid());
        int maxBlocks = PlayerMusicBlockPermissionSpec.getMaxBlocks(subject);
        String limitText = maxBlocks == Integer.MAX_VALUE ? "∞" : String.valueOf(maxBlocks);

        List<DialogBody> body = new ArrayList<>();
        body.add(plainBody(toMM("Palikat: <yellow>" + owned.size() + "</yellow><dark_gray>/</dark_gray><yellow>" + limitText + "</yellow>")));
        if (owned.isEmpty()) {
            body.add(plainBody(toMM("<gray>Sinulla ei ole vielä yhtään musiikkipalikkaa.</gray>")));
        }
        body.add(plainBody(toMM(DIVIDER_MM)));

        DialogSession session = new DialogSession();
        List<DialogActionButton> buttons = new ArrayList<>();

        boolean atLimit = owned.size() >= maxBlocks;
        buttons.add(session.button(
                toMM(atLimit
                        ? "<gray><b>Aseta uusi palikka</b></gray>"
                        : "<green><b>Aseta uusi palikka</b></green>"),
                atLimit ? toMM("<gray>Palikkaraja täynnä.</gray>") : null,
                PRIMARY_BUTTON_WIDTH,
                payload -> {
                    playClick(player, 1.0f);
                    closeDialog(player);
                    manager.startSetSession(player, null);
                }
        ));

        for (PlayerMusicBlockCore mb : owned) {
            String locText = formatCoords(mb);
            String currentSong = mb.getEffectiveCurrentSongTitle();

            String tooltip = "<white><b>" + escapeMM(mb.getDisplayLabel()) + "</b></white><br>"
                    + "<gray>Tila:</gray> " + getStatusLabel(mb) + "<br>"
                    + "<gray>Sijainti:</gray> <yellow>" + locText + "</yellow><br>"
                    + "<gray>Kappaleet:</gray> <yellow>" + mb.getSongTitles().size() + "</yellow><br>"
                    + (currentSong != null ? "<gray>Kappale:</gray> <aqua>" + escapeMM(currentSong) + "</aqua><br>" : "")
                    + "<gray>Kantama:</gray> <yellow>" + mb.getRange() + "m</yellow> <dark_gray>•</dark_gray> "
                    + "<gray>Voimakkuus:</gray> <yellow>" + mb.getVolume() + "%</yellow>";

            buttons.add(session.button(
                    toMM("<b>" + escapeMM(mb.getDisplayLabel()) + "</b> <gray>(" + locText + ")</gray>"),
                    toMM(tooltip),
                    PRIMARY_BUTTON_WIDTH,
                    payload -> {
                        playClick(player, 1.0f);
                        openBlockMenuFromList(player, mb);
                    }
            ));
        }

        DialogActionButton closeButton = session.button(Component.text(BTN_CLOSE_TEXT), EXIT_BUTTON_WIDTH, payload -> closeDialog(player));
        Dialog dialog = new Dialog.MultiAction(
                metadata(toMM(TITLE_MAIN_MM), body, List.of()),
                buttons,
                closeButton,
                1
        );
        present(player, session, dialog);
    }

    // =========================================================================
    // 2. Single MusicBlock Control Panel
    // =========================================================================

    public void showBlockMenu(Player player, PlayerMusicBlockCore block) {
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
        if (!block.getOwnerUuid().equals(player.getUuid())) {
            body.add(plainBody(toMM("<gray>Omistaja:</gray> <yellow>" + escapeMM(ownerLabel) + "</yellow>")));
        }
        body.add(plainBody(toMM("<gray>Tila:</gray> " + getStatusLabel(block))));
        if (currentSong != null && !currentSong.isBlank()) {
            body.add(plainBody(toMM("<gray>Kappale:</gray> <yellow>" + escapeMM(currentSong) + "</yellow>")));
        }
        if (!missing.isEmpty()) {
            body.add(plainBody(toMM("<red>Puuttuvat kappaleet: " + missing.size() + "</red>")));
        }
        body.add(plainBody(toMM(DIVIDER_MM)));

        DialogSession session = new DialogSession();
        List<DialogActionButton> buttons = new ArrayList<>();

        String playPauseLabel = block.isPaused() ? "<green><b>Toista</b></green>" : "<red><b>Tauko</b></red>";
        buttons.add(session.button(toMM(playPauseLabel), PRIMARY_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            boolean newPaused = !block.isPaused();
            block.setPaused(newPaused);
            if (!newPaused) manager.tryActivateIfNeeded(block);
            playClick(player, newPaused ? 0.8f : 1.2f);
            showBlockMenu(player, block);
        }));

        buttons.add(session.button(toMM("<b>Seuraava kappale</b>"), PRIMARY_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            if (!block.skipSong()) {
                player.sendMessage(Component.text("Soittolistalla ei ole kelvollisia kappaleita."));
                playClick(player, 0.7f);
            } else {
                playClick(player, 1.2f);
            }
            showBlockMenu(player, block);
        }));

        buttons.add(session.button(toMM("<b>Kappaleet</b> <gray>(" + songs.size() + ")</gray>"), PRIMARY_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            uiState.initPlaylistOnlyIfAbsent(player.getUuid(), false);
            playClick(player, 1.0f);
            showPlaylistMenu(player, block, 0);
        }));

        buttons.add(session.button(toMM("<b>Asetukset</b>"), PRIMARY_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            playClick(player, 1.0f);
            showSettingsMenu(player, block);
        }));

        PermissionSubject subject = manager.getPlatform().getPermissionProvider().toSubject(player);
        if (block.getOwnerUuid().equals(player.getUuid()) || PlayerMusicBlockPermissionSpec.isAdmin(subject)) {
            buttons.add(session.button(toMM("<b>Vaihda sijainti</b>"), PRIMARY_BUTTON_WIDTH, payload -> {
                if (!verifyManageAccess(player, block)) return;
                playClick(player, 1.0f);
                closeDialog(player);
                manager.startSetSession(player, block.getId());
            }));
        }

        if (!missing.isEmpty()) {
            buttons.add(session.button(toMM("<yellow><b>Poista puuttuvat</b></yellow>"), PRIMARY_BUTTON_WIDTH, payload -> {
                if (!verifyManageAccess(player, block)) return;
                for (String m : missing) block.removeSong(m);
                playClick(player, 1.1f);
                showBlockMenu(player, block);
            }));
        }

        buttons.add(session.button(toMM("<red>Poista palikka</red>"), PRIMARY_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            playClick(player, 0.8f);
            showDeleteConfirmDialog(player, block);
        }));

        boolean fromList = uiState.isOpenedFromList(player.getUuid());
        DialogActionButton exitButton = (fromList && block.getOwnerUuid().equals(player.getUuid()))
                ? session.button(toMM(BTN_MAIN_MENU_MM), EXIT_BUTTON_WIDTH, payload -> {
                    playClick(player, 0.9f);
                    showMainMenu(player);
                })
                : session.button(Component.text(BTN_CLOSE_TEXT), EXIT_BUTTON_WIDTH, payload -> closeDialog(player));

        Dialog dialog = new Dialog.MultiAction(
                metadata(toMM(titleBlock(block.getDisplayLabel())), body, List.of()),
                buttons,
                exitButton,
                2
        );
        present(player, session, dialog);
    }

    // =========================================================================
    // 3. Settings Screen (Sliders & Toggles)
    // =========================================================================

    public void showSettingsMenu(Player player, PlayerMusicBlockCore block) {
        if (!verifyManageAccess(player, block)) return;

        PermissionSubject subject = manager.getPlatform().getPermissionProvider().toSubject(player);
        int maxRange = PlayerMusicBlockPermissionSpec.getMaxRange(subject);
        int maxVol = PlayerMusicBlockPermissionSpec.getMaxVolume(subject);
        boolean canRaytrace = PlayerMusicBlockPermissionSpec.canUseRaytracing(subject);

        int clampedRange = Math.max(1, Math.min(maxRange, block.getRange()));
        int clampedVol = Math.max(0, Math.min(maxVol, block.getVolume()));

        List<DialogBody> body = new ArrayList<>();
        if (maxRange <= 1) body.add(plainBody(toMM("<gray>Kantama:</gray> <yellow>1m</yellow> <gray>(maksimi)</gray>")));
        if (maxVol <= 0) body.add(plainBody(toMM("<gray>Voimakkuus:</gray> <yellow>0%</yellow> <gray>(maksimi)</gray>")));
        if (!canRaytrace) body.add(plainBody(toMM("<gray>Akustiikka: <red>Ei oikeutta</red></gray>")));
        if (!body.isEmpty()) {
            body.add(plainBody(toMM(DIVIDER_MM)));
        }

        List<DialogInput> inputs = new ArrayList<>();
        if (maxRange > 1) {
            inputs.add(new DialogInput.NumberRange(
                    "range", 240, Component.text("Kantama (metriä)"), "options.generic_value",
                    1.0f, (float) maxRange, (float) clampedRange, 1.0f
            ));
        }
        if (maxVol > 0) {
            inputs.add(new DialogInput.NumberRange(
                    "volume", 240, Component.text("Äänenvoimakkuus (%)"), "options.generic_value",
                    0.0f, (float) maxVol, (float) clampedVol, 1.0f
            ));
        }
        inputs.add(new DialogInput.Boolean("particles", Component.text("Nuottipartikkelit"), block.isParticlesEnabled(), "Päällä", "Pois"));
        inputs.add(new DialogInput.Boolean("directional", Component.text("Suuntaääni (3D)"), block.isDirectional(), "Päällä (3D)", "Pois (Stereo)"));
        inputs.add(new DialogInput.Boolean("shuffle", Component.text("Sekoitustoisto"), block.isShuffle(), "Päällä", "Pois"));
        if (canRaytrace) {
            inputs.add(new DialogInput.Boolean("acoustics", Component.text("Akustiikka"), block.isAcoustics(), "Päällä", "Pois"));
        }

        DialogSession session = new DialogSession();
        DialogActionButton saveButton = session.button(toMM("<green><b>Tallenna</b></green>"), EXIT_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            if (payload != null) {
                if (maxRange > 1) {
                    Float r = readFloat(payload, "range");
                    if (r != null) {
                        block.setRange(Math.max(1, Math.min(maxRange, Math.round(r))));
                        manager.notifyRangeUpdated(block);
                    }
                }
                if (maxVol > 0) {
                    Float v = readFloat(payload, "volume");
                    if (v != null) {
                        block.setVolume(Math.max(0, Math.min(maxVol, Math.round(v))));
                    }
                }
                Boolean part = readBool(payload, "particles", "Päällä");
                if (part != null) block.setParticlesEnabled(part);
                Boolean dir = readBool(payload, "directional", "Päällä (3D)");
                if (dir != null) block.setDirectional(dir);
                Boolean shuf = readBool(payload, "shuffle", "Päällä");
                if (shuf != null) block.setShuffle(shuf);
                if (canRaytrace) {
                    Boolean ac = readBool(payload, "acoustics", "Päällä");
                    if (ac != null) block.setAcoustics(ac);
                }
            }
            playClick(player, 1.2f);
            showBlockMenu(player, block);
        });

        DialogActionButton backButton = session.button(toMM(BTN_BACK_MM), EXIT_BUTTON_WIDTH, payload -> {
            playClick(player, 0.9f);
            showBlockMenu(player, block);
        });

        Dialog dialog = new Dialog.Confirmation(
                metadata(toMM(titleSettings(block.getDisplayLabel())), body, inputs),
                saveButton,
                backButton
        );
        present(player, session, dialog);
    }

    // =========================================================================
    // 4. Song Picker (7x5 Grid + Control Row + Search & Sorting)
    // =========================================================================

    public void showPlaylistMenu(Player player, PlayerMusicBlockCore block, int page) {
        if (!verifyManageAccess(player, block)) return;

        UUID uuid = player.getUuid();
        boolean playlistOnly = uiState.isPlaylistOnly(uuid);
        String filter = uiState.getSearchFilter(uuid);
        MusicSorting sorting = uiState.getSorting(uuid);

        PermissionSubject subject = manager.getPlatform().getPermissionProvider().toSubject(player);
        int maxSongs = PlayerMusicBlockPermissionSpec.getMaxPlaylistSize(subject);
        String maxSongsLabel = maxSongs == Integer.MAX_VALUE ? "∞" : String.valueOf(maxSongs);
        List<String> currentPlaylist = block.getSongTitles();
        String activeSong = block.getEffectiveCurrentSongTitle();

        DialogSession session = new DialogSession();
        List<DialogActionButton> buttons = new ArrayList<>();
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

                final int targetPage = safePage;
                buttons.add(session.button(icon, tooltip, ICON_BUTTON_WIDTH, payload -> {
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
                    showPlaylistMenu(player, block, targetPage);
                }));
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

                final int targetPage = safePage;
                buttons.add(session.button(icon, tooltip, ICON_BUTTON_WIDTH, payload -> {
                    if (!verifyManageAccess(player, block)) return;
                    playClick(player, 1.0f);
                    if (!valid) {
                        block.removeSong(title);
                        showPlaylistMenu(player, block, targetPage);
                    } else {
                        showPlaylistSongActionDialog(player, block, title, targetPage);
                    }
                }));
            }
        }

        final int currentPageFixed = safePage;
        while (buttons.size() < SONGS_PER_PAGE) {
            buttons.add(session.button(Component.text(" "), ICON_BUTTON_WIDTH, null));
        }

        // Bottom 7-column control row
        buttons.add(session.button(
                toMM(safePage > 0 ? "<green><b><</b>" : "<gray><b><</b>"),
                toMM(safePage > 0 ? "Aikaisempi sivu" : "Ensimmäinen sivu"),
                ICON_BUTTON_WIDTH,
                safePage > 0 ? payload -> {
                    playClick(player, 0.95f);
                    showPlaylistMenu(player, block, currentPageFixed - 1);
                } : null
        ));

        String searchTooltip = filter.isEmpty()
                ? "Haku"
                : "Haku: <yellow>" + escapeMM(filter) + "</yellow>";
        buttons.add(session.button(
                toMM(filter.isEmpty() ? "<white>?" : "<green>?"),
                toMM(searchTooltip),
                ICON_BUTTON_WIDTH,
                payload -> {
                    playClick(player, 1.0f);
                    showSongSearchDialog(player, block);
                }
        ));

        buttons.add(session.button(
                toMM("<white>" + getSortIcon(sorting)),
                toMM("<gray>Järjestys:</gray> <yellow>" + sorting.getDisplayName() + "</yellow>"),
                ICON_BUTTON_WIDTH,
                payload -> {
                    uiState.cycleSorting(uuid);
                    playClick(player, 1.05f);
                    showPlaylistMenu(player, block, 0);
                }
        ));

        buttons.add(session.button(
                toMM(playlistOnly ? "<green>☰" : "<gray>☰"),
                toMM(playlistOnly
                        ? "Näkymä: <green>Soittolista</green> <gray>(" + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray>"
                        : "Näkymä: <yellow>Kaikki kappaleet</yellow> <gray>(" + currentPlaylist.size() + "/" + maxSongsLabel + ")</gray>"),
                ICON_BUTTON_WIDTH,
                payload -> {
                    uiState.setPlaylistOnly(uuid, !playlistOnly);
                    playClick(player, 1.0f);
                    showPlaylistMenu(player, block, 0);
                }
        ));

        buttons.add(session.button(
                toMM(block.isPaused() ? "<red>⏯" : "<aqua>⏯"),
                toMM(block.isPaused() ? "Tila: <red>Tauolla</red>" : "Tila: <green>Toistetaan</green>"),
                ICON_BUTTON_WIDTH,
                payload -> {
                    if (!verifyManageAccess(player, block)) return;
                    boolean newPaused = !block.isPaused();
                    block.setPaused(newPaused);
                    if (!newPaused) manager.tryActivateIfNeeded(block);
                    playClick(player, newPaused ? 0.8f : 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }
        ));

        buttons.add(session.button(
                toMM("<white>⏭"),
                toMM("Seuraava kappale"),
                ICON_BUTTON_WIDTH,
                payload -> {
                    if (!verifyManageAccess(player, block)) return;
                    block.skipSong();
                    playClick(player, 1.2f);
                    showPlaylistMenu(player, block, currentPageFixed);
                }
        ));

        buttons.add(session.button(
                toMM(safePage + 1 < totalPages ? "<green><b>></b>" : "<gray><b>></b>"),
                toMM(safePage + 1 < totalPages ? "Seuraava sivu" : "Viimeinen sivu"),
                ICON_BUTTON_WIDTH,
                safePage + 1 < totalPages ? payload -> {
                    playClick(player, 1.05f);
                    showPlaylistMenu(player, block, currentPageFixed + 1);
                } : null
        ));

        DialogActionButton backButton = session.button(
                toMM(BTN_BACK_MM),
                null,
                EXIT_BUTTON_WIDTH,
                payload -> {
                    playClick(player, 0.9f);
                    showBlockMenu(player, block);
                }
        );

        String modeText = playlistOnly ? "<green>Soittolista</green>" : "<yellow>Kaikki kappaleet</yellow>";
        String filterText = filter.isEmpty() ? "" : " <dark_gray>•</dark_gray> <gray>Haku:</gray> <yellow>" + escapeMM(filter) + "</yellow>";
        List<DialogBody> body = List.of(
                plainBody(toMM(
                        modeText + " <dark_gray>•</dark_gray> <gray>Valittu:</gray> <yellow>" + currentPlaylist.size() + "/" + maxSongsLabel + "</yellow>" + filterText
                )),
                plainBody(toMM(DIVIDER_MM))
        );

        Dialog dialog = new Dialog.MultiAction(
                metadata(toMM(titlePicker(safePage + 1, totalPages)), body, List.of()),
                buttons,
                backButton,
                PICKER_COLUMNS
        );
        present(player, session, dialog);
    }

    private void showPlaylistSongActionDialog(Player player, PlayerMusicBlockCore block, String songTitle, int returnPage) {
        DialogSession session = new DialogSession();
        List<DialogActionButton> actions = List.of(
                session.button(toMM("<b>Toista nyt</b>"), PRIMARY_BUTTON_WIDTH, payload -> {
                    if (!verifyManageAccess(player, block)) return;
                    block.playSongNow(songTitle);
                    manager.tryActivateIfNeeded(block);
                    playClick(player, 1.2f);
                    showPlaylistMenu(player, block, returnPage);
                }),
                session.button(toMM("<red>Poista soittolistalta</red>"), PRIMARY_BUTTON_WIDTH, payload -> {
                    if (!verifyManageAccess(player, block)) return;
                    block.removeSong(songTitle);
                    playClick(player, 0.8f);
                    showPlaylistMenu(player, block, returnPage);
                })
        );

        DialogActionButton back = session.button(toMM(BTN_BACK_MM), EXIT_BUTTON_WIDTH, payload -> {
            playClick(player, 0.9f);
            showPlaylistMenu(player, block, returnPage);
        });

        Dialog dialog = new Dialog.MultiAction(
                metadata(toMM(TITLE_SONG_ACTION_MM),
                        List.of(
                                plainBody(toMM("<b>" + escapeMM(songTitle) + "</b>")),
                                plainBody(toMM(DIVIDER_MM)),
                                plainBody(toMM("<gray>Valitse toiminto:</gray>"))
                        ), List.of()),
                actions,
                back,
                1
        );
        present(player, session, dialog);
    }

    private void showSongSearchDialog(Player player, PlayerMusicBlockCore block) {
        String currentFilter = uiState.getSearchFilter(player.getUuid());
        DialogInput filterInput = new DialogInput.Text(
                "query", 240, Component.text("Hakusana"),
                true, currentFilter, 40, null
        );

        DialogSession session = new DialogSession();
        DialogActionButton apply = session.button(toMM("<b>Hae</b>"), EXIT_BUTTON_WIDTH, payload -> {
            String q = payload != null ? readString(payload, "query") : "";
            uiState.setSearchFilter(player.getUuid(), q);
            playClick(player, 1.0f);
            showPlaylistMenu(player, block, 0);
        });
        DialogActionButton cancel = session.button(toMM(BTN_BACK_MM), EXIT_BUTTON_WIDTH, payload -> {
            playClick(player, 0.9f);
            showPlaylistMenu(player, block, 0);
        });

        Dialog dialog = new Dialog.Confirmation(
                metadata(
                        toMM(TITLE_SEARCH_MM),
                        List.of(
                                plainBody(toMM("<gray>Jätä tyhjäksi tyhjentääksesi haun.</gray>")),
                                plainBody(toMM(DIVIDER_MM))
                        ),
                        List.of(filterInput)
                ),
                apply,
                cancel
        );
        present(player, session, dialog);
    }

    // =========================================================================
    // 5. Delete Confirmation
    // =========================================================================

    private void showDeleteConfirmDialog(Player player, PlayerMusicBlockCore block) {
        DialogSession session = new DialogSession();
        DialogActionButton confirm = session.button(toMM("<red><b>Poista</b></red>"), EXIT_BUTTON_WIDTH, payload -> {
            if (!verifyManageAccess(player, block)) return;
            boolean wasOwner = block.getOwnerUuid().equals(player.getUuid());
            boolean fromList = uiState.isOpenedFromList(player.getUuid());
            String label = block.getDisplayLabel();
            manager.deleteBlock(block);
            player.sendMessage(toMM("Musiikkipalikka <yellow>" + escapeMM(label) + "</yellow> poistettu."));
            playClick(player, 0.8f);
            if (wasOwner && fromList) {
                showMainMenu(player);
            } else {
                closeDialog(player);
            }
        });

        DialogActionButton cancel = session.button(toMM(BTN_CANCEL_MM), EXIT_BUTTON_WIDTH, payload -> {
            playClick(player, 0.95f);
            showBlockMenu(player, block);
        });

        Dialog dialog = new Dialog.Confirmation(
                metadata(
                        toMM(TITLE_DELETE_MM),
                        List.of(
                                plainBody(toMM("Haluatko varmasti poistaa musiikkipalikan <yellow>" + escapeMM(block.getDisplayLabel()) + "</yellow>?")),
                                plainBody(toMM(DIVIDER_MM))
                        ),
                        List.of()
                ),
                confirm,
                cancel
        );
        present(player, session, dialog);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private boolean verifyManageAccess(Player player, PlayerMusicBlockCore block) {
        if (!manager.getPlatform().canManageBlock(player.getUuid(), block.getOwnerUuid(), block.getPosition())) {
            player.sendMessage(Component.text("Ei oikeuksia."));
            closeDialog(player);
            return false;
        }
        return true;
    }

    private static void playClick(Player player, float pitch) {
        player.playSound(Sound.sound(Key.key("minecraft:ui.button.click"), Sound.Source.MASTER, 1.0f, pitch), Sound.Emitter.self());
    }

    private static @Nullable Float readFloat(CompoundBinaryTag compound, String key) {
        BinaryTag tag = compound.get(key);
        if (tag instanceof NumberBinaryTag num) {
            return num.floatValue();
        }
        if (tag instanceof StringBinaryTag str) {
            try {
                return Float.parseFloat(str.value());
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static @Nullable Boolean readBool(CompoundBinaryTag compound, String key, String onTrueLabel) {
        BinaryTag tag = compound.get(key);
        if (tag instanceof NumberBinaryTag num) {
            return num.byteValue() != 0;
        }
        if (tag instanceof StringBinaryTag str) {
            String v = str.value();
            if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase(onTrueLabel) || v.equals("1")) {
                return true;
            }
            return false;
        }
        return null;
    }

    private static @Nullable String readString(CompoundBinaryTag compound, String key) {
        BinaryTag tag = compound.get(key);
        return (tag instanceof StringBinaryTag str) ? str.value() : null;
    }
}
