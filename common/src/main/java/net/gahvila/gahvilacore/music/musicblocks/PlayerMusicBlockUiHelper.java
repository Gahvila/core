package net.gahvila.gahvilacore.music.musicblocks;

import net.gahvila.gahvilacore.music.MusicSorting;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.awt.Color;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared UI state, copy, and presentation helpers for Player MusicBlock Dialog menus
 * across Paper and Minestom, following {@code AGENTS.md}.
 */
public final class PlayerMusicBlockUiHelper {

    public static final int PICKER_COLUMNS = 7;
    public static final int PICKER_ROWS = 5;
    public static final int SONGS_PER_PAGE = PICKER_COLUMNS * PICKER_ROWS;
    public static final int PRIMARY_BUTTON_WIDTH = 150;
    public static final int EXIT_BUTTON_WIDTH = 150;
    public static final int ICON_BUTTON_WIDTH = 20;

    public static final String DIVIDER_MM = "<st>                                           </st>";
    public static final String BTN_CLOSE_TEXT = "Sulje valikko";
    public static final String BTN_MAIN_MENU_MM = "Päävalikko";
    public static final String BTN_BACK_MM = "◀ <b>Takaisin</b>";
    public static final String BTN_CANCEL_MM = "Peruuta";

    public static final String TITLE_MAIN_MM = "<b>Musiikkipalikat | Päävalikko</b>";
    public static final String TITLE_SONG_ACTION_MM = "<b>Musiikkipalikka | Kappale</b>";
    public static final String TITLE_SEARCH_MM = "<b>Musiikkipalikka | Haku</b>";
    public static final String TITLE_DELETE_MM = "<b>Musiikkipalikka | Poista</b>";

    private final Map<UUID, String> searchFilterByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> playlistOnlyModeByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, MusicSorting> sortingByPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> openedFromListByPlayer = new ConcurrentHashMap<>();

    public void clearPlayerState(UUID uuid) {
        if (uuid == null) return;
        searchFilterByPlayer.remove(uuid);
        playlistOnlyModeByPlayer.remove(uuid);
        sortingByPlayer.remove(uuid);
        openedFromListByPlayer.remove(uuid);
    }

    public String getSearchFilter(UUID uuid) {
        return searchFilterByPlayer.getOrDefault(uuid, "");
    }

    public void setSearchFilter(UUID uuid, String query) {
        if (query == null || query.isBlank()) {
            searchFilterByPlayer.remove(uuid);
        } else {
            searchFilterByPlayer.put(uuid, query.trim());
        }
    }

    public boolean isPlaylistOnly(UUID uuid) {
        return playlistOnlyModeByPlayer.getOrDefault(uuid, false);
    }

    public void initPlaylistOnlyIfAbsent(UUID uuid, boolean defaultVal) {
        playlistOnlyModeByPlayer.putIfAbsent(uuid, defaultVal);
    }

    public void setPlaylistOnly(UUID uuid, boolean value) {
        playlistOnlyModeByPlayer.put(uuid, value);
    }

    public MusicSorting getSorting(UUID uuid) {
        return sortingByPlayer.getOrDefault(uuid, MusicSorting.ALPHABETICAL);
    }

    public MusicSorting cycleSorting(UUID uuid) {
        MusicSorting current = getSorting(uuid);
        MusicSorting[] vals = MusicSorting.values();
        MusicSorting next = vals[(current.ordinal() + 1) % vals.length];
        sortingByPlayer.put(uuid, next);
        return next;
    }

    public boolean isOpenedFromList(UUID uuid) {
        return openedFromListByPlayer.getOrDefault(uuid, false);
    }

    public void setOpenedFromList(UUID uuid, boolean openedFromList) {
        openedFromListByPlayer.put(uuid, openedFromList);
    }

    public static String titleBlock(String label) {
        return "<b>Musiikkipalikka</b> <dark_gray>(<yellow>" + escapeMM(label) + "</yellow><dark_gray>)</dark_gray>";
    }

    public static String titleSettings(String label) {
        return "<b>Musiikkipalikka</b> <dark_gray>(<yellow>Asetukset</yellow><dark_gray>)</dark_gray>";
    }

    public static String titlePicker(int pageOneBased, int totalPages) {
        return "<b>Kappalevalitsin</b> <dark_gray>(<yellow>" + pageOneBased + "</yellow><dark_gray>/</dark_gray><yellow>" + totalPages + "</yellow><dark_gray>)</dark_gray>";
    }

    public static TextColor getColorFromTitle(String title) {
        int hash = title.hashCode();
        float hue = (hash & 0xFFFFFFF) / (float) 0xFFFFFFF;
        Color color = Color.getHSBColor(hue, 1.0f, 1.0f);
        return TextColor.color(color.getRed(), color.getGreen(), color.getBlue());
    }

    public static String formatCoords(PlayerMusicBlockCore mb) {
        return mb.getBlockX() + ", " + mb.getBlockY() + ", " + mb.getBlockZ();
    }

    public static String getStatusIcon(PlayerMusicBlockCore mb) {
        if (mb.getSongTitles().isEmpty()) return "<yellow>●</yellow>";
        if (mb.isPaused()) return "<red>●</red>";
        if (mb.isLoaded()) return "<green>●</green>";
        return "<gray>●</gray>";
    }

    public static String getStatusLabel(PlayerMusicBlockCore mb) {
        if (mb.getSongTitles().isEmpty()) return "<yellow>Soittolista tyhjä</yellow>";
        if (mb.isPaused()) return "<red>Tauolla</red>";
        if (mb.isLoaded()) {
            return "<green>Soi</green> <gray>(kuuntelijoita: " + mb.getActiveListenerCount() + ")</gray>";
        }
        return "<gray>Lepotilassa</gray>";
    }

    public static String getSortIcon(MusicSorting sorting) {
        return "⇅";
    }

    public static String escapeMM(String input) {
        if (input == null) return "";
        return MiniMessage.miniMessage().escapeTags(input);
    }
}
