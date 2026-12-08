package net.gahvila.gahvilacore.velocity.music;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.chat.clickevent.RunCommandClickEvent;
import com.github.retrooper.packetevents.protocol.dialog.CommonDialogData;
import com.github.retrooper.packetevents.protocol.dialog.Dialog;
import com.github.retrooper.packetevents.protocol.dialog.DialogAction;
import com.github.retrooper.packetevents.protocol.dialog.MultiActionDialog;
import com.github.retrooper.packetevents.protocol.dialog.NoticeDialog;
import com.github.retrooper.packetevents.protocol.dialog.action.DynamicCustomAction;
import com.github.retrooper.packetevents.protocol.dialog.action.StaticAction;
import com.github.retrooper.packetevents.protocol.dialog.body.DialogBody;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessage;
import com.github.retrooper.packetevents.protocol.dialog.body.PlainMessageDialogBody;
import com.github.retrooper.packetevents.protocol.dialog.button.ActionButton;
import com.github.retrooper.packetevents.protocol.dialog.button.CommonButtonData;
import com.github.retrooper.packetevents.protocol.dialog.input.Input;
import com.github.retrooper.packetevents.protocol.dialog.input.TextInputControl;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerShowDialog;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import net.gahvila.gahvilacore.actionbar.DualLineActionBarComposer;
import net.gahvila.gahvilacore.database.MusicStatsRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.LangKey;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.music.GmusTagTaxonomy;
import net.gahvila.gahvilacore.music.MusicCoverArtRenderer;
import net.gahvila.gahvilacore.music.MusicRecommendationEngine;
import net.gahvila.gahvilacore.music.MusicSorting;
import net.gahvila.gahvilacore.music.MusicWaveformAnalyzer;
import net.gahvila.gahvilacore.music.SmallcapsFont;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.engine.gmus.GmusCoverArt;
import net.gahvila.gahvilacore.music.engine.gmus.GmusLyricLine;
import net.gahvila.gahvilacore.music.engine.gmus.GmusTimelineData;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.events.MusicLyricEvent;
import net.gahvila.gahvilacore.music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogHelper;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;

import java.awt.Color;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Unified 3-zone desktop-style Minecraft Music Player dialog UI:
 * <ul>
 *   <li><b>Left Sidebar (70px):</b> Home, Songs, Albums, Stats, Liked Songs, Live Lyrics, and live mode toggles.</li>
 *   <li><b>Main Content Pane (244px):</b> Dynamic view swapping cleanly with zero layout shift.</li>
 *   <li><b>Persistent Bottom Player Dock (326px):</b> 110-bar SoundCloud waveform scrubber, spinning colored disc,
 *       like button, playback transport controls, inline horizontal volume slider, and lyrics button.</li>
 * </ul>
 * Total window size is {@code 340x156px} (17 text lines, ~153px tall) so it fits cleanly inside default
 * windowed Minecraft ({@code 854x480}) and high GUI scales with zero scrollbars.
 */
public class VelocityMusicDialogMenu {

    public enum AppTab {
        HOME, SONGS, LIKED, ALBUMS, ALBUM_DETAIL, LYRICS, STATS
    }

    private final VelocityMusicManager musicManager;

    // --- 3-Zone Desktop Layout Geometry (exact pixel locks for 0.0px shift) ---
    // 374px = even width (17px symmetric margin around 340px backdrop) with odd half-width (187px),
    // matched uniquely by GahvilaPack's core gui shader to suppress PlainMessageDialogBody's white focus box.
    private static final int APP_BODY_WIDTH = 374;
    private static final int APP_PANEL_ADVANCE_PX = 341; // 171 - 1 + 171
    private static final int SIDEBAR_PX = 70;
    private static final int SIDEBAR_GUTTER_PX = 12;
    private static final int MAIN_PX = 244;
    private static final int DOCK_PX = SIDEBAR_PX + SIDEBAR_GUTTER_PX + MAIN_PX; // 326px exact
    private static final int DOCK_WAVEFORM_SEGMENTS = 123; // 122*2 + 3 = 247px (~1.4s precision, balanced dock spacing!)
    private static final int ICON_PX = 9; // All 19 custom 8x8 pixel icons have guaranteed 9px advance

    // --- Page sizes (all views output exactly 13 main-pane lines so dock never shifts vertically) ---
    private static final int SONGS_PER_PAGE = 9;
    private static final int LIKED_PER_PAGE = 10;
    private static final int ALBUMS_PER_PAGE = 10;
    public static final int ALBUM_TRACKS_PER_PAGE = 10;
    private static final int LYRICS_PER_PAGE = 10;
    private static final int HOME_CARDS_COUNT = 4;
    private static final int HOME_RECS_COUNT = 4;

    // --- Live refresh lifecycle ---
    private static final long LIVE_REFRESH_MS = 100L;      // 10Hz smooth letter-by-letter sweep on Lyrics tab
    private static final long STANDARD_REFRESH_MS = 250L;  // Calm polling for all non-Lyrics tabs
    private static final long HUB_CLOSE_GRACE_MS = 250L;
    private static final long HUB_MAX_SESSION_MS = TimeUnit.MINUTES.toMillis(30);

    // --- Resource-pack pixel art font (assets/gahvila/font/music_ui.json) ---
    private static final Key MUSIC_UI_FONT = Key.key("gahvila", "music_ui");
    private static final char GLYPH_WAVEFORM_BASE = '\uE200';    // +0..7
    private static final char GLYPH_PLAYHEAD = '\uE208';
    private static final char GLYPH_VOL_LEFT = '\uE210';
    private static final char GLYPH_VOL_MID = '\uE211';
    private static final char GLYPH_VOL_RIGHT = '\uE212';
    private static final char GLYPH_VOL_KNOB = '\uE213';
    private static final char GLYPH_DISC_BASE = '\uE220';        // +0..3 spinning, +4 static
    private static final char GLYPH_EQ_BASE = '\uE230';          // +0..7

    // 19 fixed-width 8x8 pixel icons (all 9px advance)
    private static final char ICO_HOME = '\uE250';
    private static final char ICO_SONGS = '\uE251';
    private static final char ICO_ALBUMS = '\uE252';
    private static final char ICO_STATS = '\uE253';
    private static final char ICO_HEART_FILLED = '\uE254';
    private static final char ICO_HEART_EMPTY = '\uE255';
    private static final char ICO_LYRICS = '\uE256';
    private static final char ICO_RADIO = '\uE257';
    private static final char ICO_SPEAKER = '\uE258';
    private static final char ICO_SHUFFLE = '\uE259';
    private static final char ICO_CROSSFADE = '\uE25A';
    private static final char ICO_SEARCH = '\uE25B';
    private static final char ICO_SORT = '\uE25C';
    private static final char ICO_PREV = '\uE25D';
    private static final char ICO_PLAY = '\uE25E';
    private static final char ICO_PAUSE = '\uE25F';
    private static final char ICO_NEXT = '\uE260';
    private static final char ICO_STOP = '\uE261';
    private static final char ICO_CLEAR = '\uE262';

    // 3-zone desktop frame, cards, and main hairline divider
    private static final char GLYPH_APP_LEFT = '\uE270';         // 170x156
    private static final char GLYPH_APP_ACCENT_LEFT = '\uE271';  // 170x156
    private static final char GLYPH_APP_RIGHT = '\uE272';        // 170x156
    private static final char GLYPH_APP_ACCENT_RIGHT = '\uE273'; // 170x156
    private static final char GLYPH_CARD_BG = '\uE274';          // 54x24 (advance 55)
    private static final char GLYPH_CARD_DISC = '\uE275';        // 54x24 (advance 55)
    private static final char GLYPH_MAIN_DIVIDER = '\uE276';     // 122x10 (x2 w/ -1px = 243px)
    private static final char GLYPH_CARD_SLEEVE = '\uE277';      // 54x24 album sleeve frame + peeking vinyl (advance 55)
    private static final char GLYPH_CARD_ACCENT = '\uE278';      // 54x24 tintable top accent strip (advance 55)

    // Semantic colors matching Minecraft dark stereo theme
    private static final TextColor VOL_RAIL_EMPTY = TextColor.color(0x484856);
    private static final TextColor WAVEFORM_EMPTY = TextColor.color(0x3B3B48);
    private static final TextColor WAVEFORM_IDLE = TextColor.color(0x282834);
    private static final TextColor DIVIDER_COLOR = TextColor.color(0x343442);
    private static final TextColor HEART_RED = TextColor.color(0xFF4B6E);
    private static final TextColor HEART_MUTED = TextColor.color(0x9E5060);
    private static final TextColor ACCENT_IDLE = TextColor.color(0x4A4A58);
    private static final TextColor MUTED_ICON = TextColor.color(0x525262);
    private static final TextColor LYRIC_VERSE_SUNG = TextColor.color(0x55F0FF);
    private static final TextColor LYRIC_VERSE_GLOW = TextColor.color(0xC8F7FF);
    private static final TextColor LYRIC_VERSE_UNREAD = TextColor.color(0x7E8694);
    private static final TextColor LYRIC_CHORUS_SUNG = TextColor.color(0xFFD046);
    private static final TextColor LYRIC_CHORUS_GLOW = TextColor.color(0xFFF3B8);
    private static final TextColor LYRIC_CHORUS_UNREAD = TextColor.color(0x8F8A82);

    private static final int EXIT_WIDTH = 150;
    private static final String DIVIDER_MM = "<st>                                           </st>";
    private static final String PACK_REQUIRED_MM = "Gahvila-paketti ei ole käytössä. Ota se käyttöön komennolla <yellow>/profiili</yellow>.";
    private static final String AZ_LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final TextColor DISABLED_LETTER = TextColor.color(0x3E3E4C);

    private final Map<UUID, HubSession> activeSessions = new ConcurrentHashMap<>();
    private final Map<UUID, AtomicLong> closeGenerations = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerUiState> uiStates = new ConcurrentHashMap<>();
    private final Map<UUID, String> lastStatsTopAlbum = new ConcurrentHashMap<>();
    private ProxyServer server;
    private ScheduledTask refreshTask;

    private record CloseGuard(UUID uuid, long expectedGen) {}
    private static final ThreadLocal<CloseGuard> ACTIVE_CLOSE_GUARD = new ThreadLocal<>();

    public VelocityMusicDialogMenu(VelocityMusicManager musicManager) {
        this.musicManager = musicManager;
    }

    // =====================================================================
    // Per-Player UI State & Live Session Lifecycle
    // =====================================================================

    private static final class PlayerUiState {
        volatile AppTab tab = AppTab.HOME;
        volatile int songsPage = 0;
        volatile int likedPage = 0;
        volatile int albumsPage = 0;
        volatile int albumDetailPage = 0;
        volatile int lyricsPage = -1; // -1 = live line-by-line auto-scroll
        volatile int listenAgainOffset = 0;
        volatile GmusTagTaxonomy.FilterChip filterChip = GmusTagTaxonomy.FilterChip.ALL;
        volatile String searchQuery = "";
        volatile char songsLetterFilter = 0; // 0 = none, '#' = non-A-Z, 'A'..'Z' = exact letter filter
        volatile long recSeed = 1L;
        volatile SongCatalog.AlbumInfo openedAlbum = null;
        volatile MusicStatsRepository.PlayerMusicStatsView cachedStatsView = null;

        // Safe slot snapshots for custom click keys (never embed arbitrary song/album titles in keys)
        volatile List<Song> homeCardSongs = List.of();
        volatile List<Song> homeRecSongs = List.of();
        volatile List<Song> displayedSongs = List.of();
        volatile List<Song> displayedLiked = List.of();
        volatile List<Song> allLikedPlaylist = List.of();
        volatile List<SongCatalog.AlbumInfo> displayedAlbums = List.of();
        volatile List<String> statSongTitles = List.of();
    }

    static final class HubSession {
        final long initialOpenedAt;
        final long lastActivityAt;
        volatile long lastCheckAt = 0L;
        volatile boolean closed = false;
        volatile String lastKey = "";

        HubSession(long initialOpenedAt, long lastActivityAt) {
            this.initialOpenedAt = initialOpenedAt;
            this.lastActivityAt = lastActivityAt;
        }
    }

    private PlayerUiState stateOf(UUID uuid) {
        return uiStates.computeIfAbsent(uuid, k -> new PlayerUiState());
    }

    public void startHubRefresher(Object plugin, ProxyServer server) {
        this.server = server;
        if (refreshTask != null) {
            refreshTask.cancel();
        }
        refreshTask = server.getScheduler()
                .buildTask(plugin, this::refreshOpenSessions)
                .delay(LIVE_REFRESH_MS, TimeUnit.MILLISECONDS)
                .repeat(LIVE_REFRESH_MS, TimeUnit.MILLISECONDS)
                .schedule();
    }

    public void shutdown() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        activeSessions.clear();
        closeGenerations.clear();
        uiStates.clear();
    }

    long getCloseGeneration(UUID uuid) {
        if (uuid == null) return 0L;
        AtomicLong counter = closeGenerations.get(uuid);
        return counter != null ? counter.get() : 0L;
    }

    void runWithCloseGuard(UUID uuid, long expectedGen, Runnable action) {
        CloseGuard prev = ACTIVE_CLOSE_GUARD.get();
        ACTIVE_CLOSE_GUARD.set(new CloseGuard(uuid, expectedGen));
        try {
            action.run();
        } finally {
            if (prev == null) {
                ACTIVE_CLOSE_GUARD.remove();
            } else {
                ACTIVE_CLOSE_GUARD.set(prev);
            }
        }
    }

    private boolean isGuardSuperseded(UUID uuid) {
        CloseGuard guard = ACTIVE_CLOSE_GUARD.get();
        return guard != null && guard.uuid().equals(uuid) && getCloseGeneration(uuid) != guard.expectedGen();
    }

    /**
     * Lock-free immediate close signal invoked directly on the Netty thread when the client
     * sends {@code gahvila:music/close} (from ESC or the Close button). Prevents any queued
     * click task or in-flight live-refresh tick from sending another {@code ShowDialog}.
     */
    HubSession markExplicitClose(UUID uuid) {
        if (uuid == null) return null;
        closeGenerations.computeIfAbsent(uuid, k -> new AtomicLong()).incrementAndGet();
        HubSession session = activeSessions.remove(uuid);
        if (session != null) {
            session.closed = true;
        }
        return session;
    }

    public void onHubCloseSignal(UUID uuid, boolean respectGrace) {
        if (uuid == null) return;
        HubSession session = activeSessions.get(uuid);
        if (session == null) return;
        if (respectGrace && System.currentTimeMillis() - session.initialOpenedAt < HUB_CLOSE_GRACE_MS) {
            return;
        }
        session.closed = true;
        activeSessions.remove(uuid, session);
    }

    public boolean hasHubOpen(UUID uuid) {
        return uuid != null && activeSessions.containsKey(uuid);
    }

    public boolean hasAnyHubOpen() {
        return !activeSessions.isEmpty();
    }

    private void stopHub(Player player) {
        HubSession session = activeSessions.remove(player.getUniqueId());
        if (session != null) {
            session.closed = true;
            synchronized (session) {
                // barrier
            }
        }
    }

    private void refreshOpenSessions() {
        if (server == null || activeSessions.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, HubSession> entry : activeSessions.entrySet()) {
            UUID uuid = entry.getKey();
            HubSession session = entry.getValue();
            try {
                if (session.closed) {
                    activeSessions.remove(uuid, session);
                    continue;
                }
                Optional<Player> opt = server.getPlayer(uuid);
                if (opt.isEmpty() || !opt.get().isActive()
                        || now - session.lastActivityAt > HUB_MAX_SESSION_MS
                        || !musicManager.isPackEnabled(uuid)) {
                    session.closed = true;
                    activeSessions.remove(uuid, session);
                    continue;
                }
                PlayerUiState st = stateOf(uuid);
                long minInterval = (st.tab == AppTab.LYRICS) ? LIVE_REFRESH_MS : STANDARD_REFRESH_MS;
                if (now - session.lastCheckAt < minInterval - 10L) {
                    continue;
                }
                session.lastCheckAt = now;
                Player player = opt.get();
                if (PacketEvents.getAPI().getPlayerManager().getConnectionState(player) != ConnectionState.PLAY) {
                    session.closed = true;
                    activeSessions.remove(uuid, session);
                    continue;
                }
                synchronized (session) {
                    if (session.closed || activeSessions.get(uuid) != session) continue;
                    RenderedApp rendered = buildDesktopApp(player, st);
                    // Re-check after buildDesktopApp in case ESC/close arrived mid-render
                    if (session.closed || activeSessions.get(uuid) != session) continue;
                    if (rendered.key().equals(session.lastKey)) continue;
                    session.lastKey = rendered.key();
                    sendSilently(player, rendered.dialog());
                }
            } catch (Exception ignored) {
                session.closed = true;
                activeSessions.remove(uuid, session);
            }
        }
    }

    private void presentApp(Player player) {
        if (player == null || !player.isActive()) return;
        if (!checkPack(player)) return;
        UUID uuid = player.getUniqueId();
        if (isGuardSuperseded(uuid)) return;

        long now = System.currentTimeMillis();
        HubSession existing = activeSessions.get(uuid);
        // Only apply close-input grace period on initial open, never re-arm it on in-app clicks
        long initialOpenedAt = (existing != null && !existing.closed) ? existing.initialOpenedAt : now;
        HubSession session = new HubSession(initialOpenedAt, now);
        HubSession previous = activeSessions.put(uuid, session);
        if (previous != null) {
            previous.closed = true;
            synchronized (previous) {
                // wait for any in-flight refresh of old session
            }
        }
        synchronized (session) {
            if (session.closed || activeSessions.get(uuid) != session || isGuardSuperseded(uuid)) {
                session.closed = true;
                activeSessions.remove(uuid, session);
                return;
            }
            RenderedApp rendered = buildDesktopApp(player, stateOf(uuid));
            if (session.closed || activeSessions.get(uuid) != session || isGuardSuperseded(uuid)) {
                session.closed = true;
                activeSessions.remove(uuid, session);
                return;
            }
            session.lastKey = rendered.key();
            sendSilently(player, rendered.dialog());
        }
    }

    // =====================================================================
    // Public Navigation API (100% compatible with VelocityMusicCommand)
    // =====================================================================

    public void showHub(Player player) {
        if (player == null || !player.isActive()) return;
        stateOf(player.getUniqueId()).tab = AppTab.HOME;
        presentApp(player);
    }

    public void showCurrentTab(Player player) {
        if (player == null || !player.isActive()) return;
        presentApp(player);
    }

    public void showSongs(Player player, int page) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.SONGS;
        st.songsPage = Math.max(0, page);
        presentApp(player);
    }

    public void showLiked(Player player, int page) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.LIKED;
        st.likedPage = Math.max(0, page);
        presentApp(player);
    }

    public void showAlbums(Player player, int page) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.ALBUMS;
        st.albumsPage = Math.max(0, page);
        presentApp(player);
    }

    public void showAlbumDetail(Player player, SongCatalog.AlbumInfo album, int page) {
        if (player == null || !player.isActive()) return;
        if (album == null) {
            showAlbums(player, 0);
            return;
        }
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.ALBUM_DETAIL;
        st.openedAlbum = album;
        st.albumDetailPage = Math.max(0, page);
        presentApp(player);
    }

    public void showLyrics(Player player, int requestedPage) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.LYRICS;
        st.lyricsPage = requestedPage;
        presentApp(player);
    }

    public void showPersonalStats(Player player) {
        if (player == null || !player.isActive()) return;
        if (!checkPack(player)) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.tab = AppTab.STATS;
        presentApp(player);

        VelocityMusicStatsManager statsManager = musicManager.getStatsManager();
        if (statsManager != null) {
            UUID uuid = player.getUniqueId();
            long statsCloseGen = getCloseGeneration(uuid);
            statsManager.loadPlayerStatsAsync(player).thenAccept(view -> {
                if (!player.isActive()) return;
                st.cachedStatsView = view;
                if (view.topAlbum() != null && !view.topAlbum().name().isBlank()) {
                    lastStatsTopAlbum.put(uuid, view.topAlbum().name());
                } else {
                    lastStatsTopAlbum.remove(uuid);
                }
                if (st.tab == AppTab.STATS && hasHubOpen(uuid) && getCloseGeneration(uuid) == statsCloseGen) {
                    runWithCloseGuard(uuid, statsCloseGen, () -> presentApp(player));
                }
            });
        }
    }

    public void setFilterChip(Player player, GmusTagTaxonomy.FilterChip chip) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.filterChip = (st.filterChip == chip && chip != GmusTagTaxonomy.FilterChip.ALL)
                ? GmusTagTaxonomy.FilterChip.ALL
                : (chip != null ? chip : GmusTagTaxonomy.FilterChip.ALL);
        st.songsPage = 0;
        st.songsLetterFilter = 0;
        st.listenAgainOffset = 0;
        presentApp(player);
    }

    public void toggleSongsLetter(Player player, char letter) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        char normalized = (letter == '#') ? '#' : Character.toUpperCase(letter);
        if (normalized != '#' && (normalized < 'A' || normalized > 'Z')) {
            st.songsLetterFilter = 0;
            st.songsPage = 0;
            presentApp(player);
            return;
        }
        if (st.songsLetterFilter == normalized) {
            // Re-clicking active letter clears the filter and lands on that letter's page in the full list
            st.songsLetterFilter = 0;
            MusicSorting sort = musicManager.getSorting(player);
            List<Song> base = filterSongs(musicManager.getSongsSorted(player), st.filterChip, st.searchQuery);
            int targetPage = 0;
            for (int i = 0; i < base.size(); i++) {
                String keyText = (sort == MusicSorting.ARTIST)
                        ? musicManager.getSongArtist(base.get(i))
                        : base.get(i).getMetadata().getTitle();
                if (bucketLetter(keyText) == normalized) {
                    targetPage = i / SONGS_PER_PAGE;
                    break;
                }
            }
            st.songsPage = targetPage;
        } else {
            st.songsLetterFilter = normalized;
            st.songsPage = 0;
        }
        st.tab = AppTab.SONGS;
        presentApp(player);
    }

    public void clearSongsLetterFilter(UUID uuid) {
        if (uuid != null) {
            stateOf(uuid).songsLetterFilter = 0;
        }
    }

    public void setSearchQuery(Player player, String query) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.searchQuery = query != null ? query.trim() : "";
        st.songsPage = 0;
        st.songsLetterFilter = 0;
        st.albumsPage = 0;
        if (!st.searchQuery.isEmpty() && st.tab != AppTab.ALBUMS) {
            st.tab = AppTab.SONGS;
        }
        presentApp(player);
    }

    public void clearSearchQuery(Player player) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.searchQuery = "";
        st.songsPage = 0;
        st.songsLetterFilter = 0;
        st.albumsPage = 0;
        presentApp(player);
    }

    public void pageListenAgain(Player player, int delta) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.listenAgainOffset = Math.max(0, st.listenAgainOffset + delta * HOME_CARDS_COUNT);
        presentApp(player);
    }

    public void refreshRecommendations(Player player) {
        if (player == null || !player.isActive()) return;
        PlayerUiState st = stateOf(player.getUniqueId());
        st.recSeed = st.recSeed + 1L;
        presentApp(player);
    }

    /**
     * Opens a compact native Minecraft text input dialog to search songs, albums, and artists.
     */
    public void showSearchDialog(Player player) {
        if (player == null || !player.isActive()) return;
        if (!checkPack(player)) return;
        stopHub(player);

        Language lang = GahvilaLang.get(player.getUniqueId());
        String currentQuery = stateOf(player.getUniqueId()).searchQuery;

        List<DialogBody> bodies = List.of(
                VelocityDialogHelper.plainBody(toMM(lang.pick(
                        "<gray>Kirjoita kappaleen, artistin, albumin tai tagin nimi:</gray>",
                        "<gray>Type a song title, artist, album, or tag:</gray>")))
        );

        Input queryInput = new Input(
                "query",
                new TextInputControl(
                        220,
                        Component.text(lang.pick("Hakusana", "Search query")),
                        false,
                        currentQuery != null ? currentQuery : "",
                        64,
                        null
                )
        );

        ActionButton searchBtn = new ActionButton(
                new CommonButtonData(
                        toMM(lang.pick("<aqua><b>Hae</b></aqua>", "<aqua><b>Search</b></aqua>")),
                        Component.empty(),
                        150
                ),
                new DynamicCustomAction(new ResourceLocation(VelocityDialogHelper.NAMESPACE, "music/search_submit"), null)
        );
        ActionButton clearBtn = VelocityDialogHelper.customButton(
                toMM(lang.pick("Tyhjennä haku", "Clear search")),
                Component.empty(),
                150,
                "music/search_clear"
        );
        ActionButton backBtn = VelocityDialogHelper.customButton(
                GahvilaLang.mm(lang, LangKey.UI_BACK),
                Component.empty(),
                150,
                "music/return_current"
        );

        CommonDialogData data = new CommonDialogData(
                toMM(lang.pick("<b>Musiikki | Haku</b>", "<b>Music | Search</b>")),
                Component.empty(),
                true,
                false,
                DialogAction.NONE,
                bodies,
                List.of(queryInput)
        );
        List<ActionButton> buttons = currentQuery != null && !currentQuery.isEmpty()
                ? List.of(searchBtn, clearBtn)
                : List.of(searchBtn);
        send(player, new MultiActionDialog(data, buttons, backBtn, buttons.size()));
    }

    // --- Slot Lookup Accessors ---

    public Song getHomeCardSong(UUID uuid, int slot) {
        List<Song> list = stateOf(uuid).homeCardSongs;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public Song getHomeRecSong(UUID uuid, int slot) {
        List<Song> list = stateOf(uuid).homeRecSongs;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public List<Song> getHomeRecSongs(UUID uuid) {
        return stateOf(uuid).homeRecSongs;
    }

    public Song getDisplayedSong(UUID uuid, int slot) {
        List<Song> list = stateOf(uuid).displayedSongs;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public Song getDisplayedLikedSong(UUID uuid, int slot) {
        List<Song> list = stateOf(uuid).displayedLiked;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public List<Song> getAllLikedPlaylist(UUID uuid) {
        return stateOf(uuid).allLikedPlaylist;
    }

    public SongCatalog.AlbumInfo getDisplayedAlbum(UUID uuid, int slot) {
        List<SongCatalog.AlbumInfo> list = stateOf(uuid).displayedAlbums;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public SongCatalog.AlbumInfo getLastOpenedAlbum(UUID uuid) {
        return stateOf(uuid).openedAlbum;
    }

    public int getLastAlbumDetailPage(UUID uuid) {
        return stateOf(uuid).albumDetailPage;
    }

    public int getLastLyricsPage(UUID uuid) {
        return stateOf(uuid).lyricsPage;
    }

    public String getStatSongTitle(UUID uuid, int slot) {
        List<String> list = stateOf(uuid).statSongTitles;
        return (slot >= 0 && slot < list.size()) ? list.get(slot) : null;
    }

    public String getLastStatsTopAlbum(UUID uuid) {
        return uuid != null ? lastStatsTopAlbum.get(uuid) : null;
    }

    // =====================================================================
    // Core 3-Zone Desktop Renderer (17 lines, 340x156px, 0.0px shift)
    // =====================================================================

    private record RenderedApp(String key, Dialog dialog) {}

    private record MeasuredLine(Component component, int px) {
        static final MeasuredLine EMPTY = new MeasuredLine(Component.empty(), 0);
    }

    private RenderedApp buildDesktopApp(Player player, PlayerUiState st) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        SongPlayer sp = musicManager.getSongPlayer(player);
        boolean radio = musicManager.getRadioEnabled(player);
        SongPlayer source = (sp != null && sp.getCurrentSong() != null)
                ? sp
                : (radio ? musicManager.getRadioPlayer() : null);
        Song activeSong = source != null ? source.getCurrentSong() : null;
        boolean activelyPlaying = activeSong != null && source != null && source.isPlaying();
        boolean seekable = activeSong != null && ((source == sp) || player.hasPermission("music.admin.radioskip"));
        int volume = musicManager.getVolume(player);

        // If on LYRICS tab but song has no lyrics anymore, gracefully switch back to HOME
        AppTab activeTab = st.tab;
        if (activeTab == AppTab.LYRICS && !hasLyrics(activeSong)) {
            activeTab = AppTab.HOME;
            st.tab = AppTab.HOME;
        }

        // Calm 1s update cadence synced to track playtime across all tabs (reduces packet churn & ESC race window)
        long animStep = activelyPlaying ? source.getSongPlaytime() : 0L;
        int discFrame = activelyPlaying ? (int) (Math.floorMod(animStep, 4L)) : 4;

        TextColor songAccent = activeSong != null
                ? (source == sp ? getSongAccentColor(activeSong) : NamedTextColor.YELLOW)
                : ACCENT_IDLE;
        TextColor frameAccent = (activeSong != null && !activelyPlaying && source == sp)
                ? NamedTextColor.GRAY
                : songAccent;
        NamedTextColor barColor = activeSong == null
                ? NamedTextColor.GRAY
                : (source == sp ? (activelyPlaying ? NamedTextColor.AQUA : NamedTextColor.GRAY) : NamedTextColor.YELLOW);

        // Build 13 left-sidebar lines (each exact <= 70px)
        MeasuredLine[] sidebar = buildSidebarLines(player, st, activeTab, activeSong, activelyPlaying, barColor, lang);

        // Build 13 main-pane lines (each exact <= 244px) + view-specific diff key
        StringBuilder viewKey = new StringBuilder();
        MeasuredLine[] main = switch (activeTab) {
            case HOME -> buildHomePane(player, st, activeSong, activelyPlaying, lang, viewKey);
            case SONGS -> buildSongsPane(player, st, activeSong, activelyPlaying, lang, viewKey);
            case LIKED -> buildLikedPane(player, st, activeSong, activelyPlaying, lang, viewKey);
            case ALBUMS -> buildAlbumsPane(player, st, lang, viewKey);
            case ALBUM_DETAIL -> buildAlbumDetailPane(player, st, activeSong, activelyPlaying, lang, viewKey);
            case LYRICS -> buildLyricsPane(player, st, source, activeSong, activelyPlaying, seekable, lang, viewKey);
            case STATS -> buildStatsPane(player, st, lang, viewKey);
        };

        // Compose all 17 lines of the 3-zone desktop window
        TextComponent.Builder full = Component.text();

        // Line 0: 340x156 3-zone desktop frame + song-tinted top accent strip (self-centered!)
        full.append(buildDesktopAppBackdrop(frameAccent));

        // Lines 1..13: Exact 326px width = [70px Sidebar] + [12px Gutter] + [244px Main Pane]
        for (int i = 0; i < 13; i++) {
            full.append(Component.newline());
            TextComponent.Builder row = Component.text();
            MeasuredLine sLine = (i < sidebar.length && sidebar[i] != null) ? sidebar[i] : MeasuredLine.EMPTY;
            MeasuredLine mLine = (i < main.length && main[i] != null) ? main[i] : MeasuredLine.EMPTY;
            appendFixedCol(row, sLine.component(), sLine.px(), SIDEBAR_PX);
            DualLineActionBarComposer.appendSpaceShift(row, SIDEBAR_GUTTER_PX);
            appendFixedCol(row, mLine.component(), mLine.px(), MAIN_PX);
            full.append(row.build());
        }

        // Line 14: Spacer over horizontal dock divider (y = 130)
        full.append(Component.newline()).append(Component.text(" "));

        // Line 15: Full-width 326px SoundCloud Waveform Seek Bar
        long pos = (source != null && activeSong != null) ? source.getSongPlaytime() : 0L;
        long dur = (source != null && activeSong != null) ? source.getSongDuration() : 0L;
        full.append(Component.newline())
                .append(buildDockSeekBar(activeSong, pos, dur, barColor, seekable, lang));

        // Line 16: Full-width 326px Persistent Bottom Player Controls Dock
        boolean liked = activeSong != null && isSongLiked(player.getUniqueId(), activeSong);
        boolean auto = musicManager.getAutoEnabled(player);
        Song nextQueued = (source != null && source.getQueue() != null) ? source.getQueue().peek() : null;
        full.append(Component.newline())
                .append(buildDockControlsBar(player, activeSong, nextQueued, source == sp, activelyPlaying, radio, discFrame,
                        songAccent, liked, auto, volume, lang));

        List<DialogBody> bodies = List.of(new PlainMessageDialogBody(new PlainMessage(full.build(), APP_BODY_WIDTH)));
        ActionButton closeBtn = VelocityDialogHelper.customButton(
                GahvilaLang.mm(lang, LangKey.UI_CLOSE_MENU), Component.empty(), EXIT_WIDTH, "music/close");
        Component title = buildAppTitle(activeTab, st, lang);
        Dialog dialog = new NoticeDialog(
                new CommonDialogData(title, Component.empty(), true, false, DialogAction.NONE, bodies, Collections.emptyList()),
                closeBtn
        );

        String activeTitle = (activeSong != null && activeSong.getMetadata() != null) ? activeSong.getMetadata().getTitle() : "";
        String nextTitle = (nextQueued != null && nextQueued.getMetadata() != null) ? nextQueued.getMetadata().getTitle() : "";
        String key = lang.code()
                + "|" + activeTab.name()
                + "|" + activeTitle
                + "|" + nextTitle
                + "|" + activelyPlaying
                + "|" + pos + "/" + dur
                + "|" + animStep
                + "|" + volume
                + "|" + liked
                + "|" + radio
                + "|" + musicManager.getSpeakerEnabled(player)
                + "|" + auto
                + "|" + musicManager.getCrossfadeEnabled(player)
                + "|" + musicManager.getLyricsMode(player).name()
                + "|" + st.filterChip.id()
                + "|" + st.searchQuery
                + "|" + viewKey;

        return new RenderedApp(key, dialog);
    }

    private Component buildAppTitle(AppTab tab, PlayerUiState st, Language lang) {
        return switch (tab) {
            case HOME -> GahvilaLang.mm(lang, LangKey.MUSIC_TITLE_MAIN);
            case SONGS -> toMM(lang.pick("<b>Musiikki | Kappaleet</b>", "<b>Music | Songs</b>"));
            case LIKED -> toMM(lang.pick("<b>Musiikki | Suosikit</b>", "<b>Music | Liked</b>"));
            case ALBUMS -> toMM(lang.pick("<b>Musiikki | Albumit</b>", "<b>Music | Albums</b>"));
            case ALBUM_DETAIL -> {
                String name = st.openedAlbum != null ? SongCatalog.truncateText(st.openedAlbum.name(), 24) : "";
                yield toMM("<b>" + lang.pick("Albumi", "Album") + " | " + esc(name) + "</b>");
            }
            case LYRICS -> toMM(lang.pick("<b>Musiikki | Lyriikat</b>", "<b>Music | Lyrics</b>"));
            case STATS -> toMM(lang.pick("<b>Musiikki | Tilastot</b>", "<b>Music | Stats</b>"));
        };
    }

    // =====================================================================
    // Zone 1: Left Sidebar (13 fixed rows, each <= 70px)
    // =====================================================================

    private MeasuredLine[] buildSidebarLines(
            Player player,
            PlayerUiState st,
            AppTab activeTab,
            Song activeSong,
            boolean activelyPlaying,
            NamedTextColor barColor,
            Language lang
    ) {
        MeasuredLine[] out = new MeasuredLine[13];
        UUID uuid = player.getUniqueId();

        // Row 0: Brand / Mini live EQ header (3 bars * 3px = 9px == ICON_PX so text aligns vertically with nav below!)
        if (activelyPlaying && activeSong != null) {
            SongPlayer sp = musicManager.getSongPlayer(player);
            SongPlayer src = (sp != null && sp.getCurrentSong() != null) ? sp : musicManager.getRadioPlayer();
            int[] eq = src != null ? MusicWaveformAnalyzer.sampleLiveEqLevels(activeSong, src.getTick(), 3) : new int[3];
            TextComponent.Builder brand = Component.text();
            brand.append(buildMiniEq(eq, barColor)).append(Component.text(" "));
            String titleStr = lang.pick("Musiikki", "Music");
            brand.append(toMM("<white><b>" + titleStr + "</b></white>"));
            int px = eq.length * 3 + 4 + exactPx(titleStr, true);
            out[0] = new MeasuredLine(
                    brand.build().clickEvent(customClick("music/tab/home")),
                    px
            );
        } else {
            String titleStr = lang.pick("Musiikki", "Music");
            Component brand = Component.text()
                    .append(pixelIcon(ICO_SONGS, NamedTextColor.AQUA))
                    .append(Component.text(" "))
                    .append(toMM("<white><b>" + titleStr + "</b></white>"))
                    .build()
                    .clickEvent(customClick("music/tab/home"));
            out[0] = new MeasuredLine(brand, ICON_PX + 4 + exactPx(titleStr, true));
        }

        // Rows 1..6: All 6 Navigation Views cleanly grouped above the divider
        out[1] = sidebarNavItem(ICO_HOME, lang.pick("Koti", "Home"), activeTab == AppTab.HOME, "music/tab/home",
                lang.pick("<gray>Suositukset ja viimeisimmät</gray>", "<gray>Home, Listen again & Picks</gray>"));
        out[2] = sidebarNavItem(ICO_SONGS, lang.pick("Kappaleet", "Songs"), activeTab == AppTab.SONGS, "music/tab/songs",
                lang.pick("<gray>Selaa ja hae kaikkia kappaleita</gray>", "<gray>Browse and search all tracks</gray>"));
        boolean viewingAlbumDetail = activeTab == AppTab.ALBUM_DETAIL;
        out[3] = sidebarNavItem(
                ICO_ALBUMS,
                lang.pick("Albumit", "Albums"),
                activeTab == AppTab.ALBUMS || viewingAlbumDetail,
                "music/tab/albums",
                viewingAlbumDetail
                        ? lang.pick("<gray>Palaa albumilistaan</gray>", "<gray>Back to albums</gray>")
                        : lang.pick("<gray>Selaa albumeita</gray>", "<gray>Browse albums</gray>"),
                (activeTab == AppTab.ALBUMS || viewingAlbumDetail) ? NamedTextColor.AQUA : NamedTextColor.GRAY,
                viewingAlbumDetail
        );

        int likedCount = getLikedSongsCount(uuid);
        out[4] = sidebarNavItem(
                ICO_HEART_FILLED,
                lang.pick("Suosikit", "Liked"),
                activeTab == AppTab.LIKED,
                "music/tab/liked",
                lang.pick("<white><b>Tykätyt kappaleet</b></white> <gray>(" + likedCount + ")</gray>",
                        "<white><b>Liked Songs</b></white> <gray>(" + likedCount + ")</gray>"),
                activeTab == AppTab.LIKED ? HEART_RED : (likedCount > 0 ? HEART_MUTED : NamedTextColor.GRAY)
        );

        boolean canLyrics = hasLyrics(activeSong);
        out[5] = sidebarNavItem(
                ICO_LYRICS,
                lang.pick("Lyriikat", "Lyrics"),
                activeTab == AppTab.LYRICS,
                canLyrics ? "music/tab/lyrics" : null,
                canLyrics
                        ? lang.pick("<gray>Avaa live-lyriikat</gray>", "<gray>Open live synced lyrics</gray>")
                        : lang.pick("<gray>Nykyisessä kappaleessa ei ole lyriikoita</gray>", "<gray>Current track has no synced lyrics</gray>"),
                activeTab == AppTab.LYRICS ? NamedTextColor.AQUA : (canLyrics ? NamedTextColor.GRAY : MUTED_ICON)
        );

        out[6] = sidebarNavItem(ICO_STATS, lang.pick("Tilastot", "Stats"), activeTab == AppTab.STATS, "music/tab/stats",
                lang.pick("<gray>Kuunteluaika ja suosikit</gray>", "<gray>Listening time and top tracks</gray>"));

        // Row 7: Blank spacer directly over sidebar hairline (y = 76) separating Views above from Toggles below
        out[7] = MeasuredLine.EMPTY;

        // Rows 8..12: All 5 on/off mode toggles cleanly grouped below the divider
        boolean radio = musicManager.getRadioEnabled(player);
        out[8] = sidebarToggleItem(ICO_RADIO, "Radio", radio, "music/toggle/radio",
                "<white><b>Radio:</b></white> " + onOff(radio, lang) + "<br><gray>"
                        + lang.pick("Palvelimen yhteinen radio", "Shared server radio") + "</gray>");

        boolean speaker = musicManager.getSpeakerEnabled(player);
        out[9] = sidebarToggleItem(ICO_SPEAKER, lang.pick("Kaiutin", "Speaker"), speaker, "music/toggle/speaker",
                "<white><b>" + lang.pick("Kaiutintila:", "Speaker mode:") + "</b></white> " + onOff(speaker, lang)
                        + "<br><gray>" + lang.pick("Lähistön pelaajat kuulevat musiikkisi", "Nearby players hear your music") + "</gray>");

        boolean auto = musicManager.getAutoEnabled(player);
        out[10] = sidebarToggleItem(ICO_SHUFFLE, lang.pick("Jatkuva", "Autoplay"), auto, "music/toggle/auto",
                "<white><b>" + lang.pick("Jatkuva toisto:", "Autoplay:") + "</b></white> " + onOff(auto, lang)
                        + "<br><gray>" + lang.pick("Soittaa seuraavat kappaleet automaattisesti", "Plays upcoming tracks automatically") + "</gray>");

        boolean xfade = musicManager.getCrossfadeEnabled(player);
        out[11] = sidebarToggleItem(ICO_CROSSFADE, "Crossfade", xfade, "music/toggle/crossfade",
                "<white><b>Crossfade:</b></white> " + onOff(xfade, lang)
                        + "<br><gray>" + lang.pick("Kappaleiden välinen häivytys", "Smooth fade between tracks") + "</gray>");

        boolean lyricsHudOn = musicManager.getLyricsMode(player).isEnabled();
        out[12] = sidebarToggleItem(ICO_SONGS, lang.pick("Lyriikat HUD", "Lyrics HUD"), lyricsHudOn, "music/toggle/lyrics_mode",
                "<white><b>" + lang.pick("Lyriikat HUD:", "Lyrics HUD:") + "</b></white> " + onOff(lyricsHudOn, lang)
                        + "<br><gray>" + lang.pick("Näyttää live-lyriikat toimintapalkissa", "Shows live synced lyrics in the action bar") + "</gray>");

        return out;
    }

    private MeasuredLine sidebarNavItem(char icon, String label, boolean active, String clickKey, String tooltipMm) {
        return sidebarNavItem(icon, label, active, clickKey, tooltipMm, active ? NamedTextColor.AQUA : NamedTextColor.GRAY, false);
    }

    private MeasuredLine sidebarNavItem(char icon, String label, boolean active, String clickKey, String tooltipMm, TextColor iconColor) {
        return sidebarNavItem(icon, label, active, clickKey, tooltipMm, iconColor, false);
    }

    private MeasuredLine sidebarNavItem(char icon, String label, boolean active, String clickKey, String tooltipMm, TextColor iconColor, boolean clickableWhenActive) {
        String safe = SmallcapsFont.fitPx(label, SIDEBAR_PX - ICON_PX - 4, false);
        Component textComp = active
                ? SmallcapsFont.mm("<white><u>" + esc(safe) + "</u></white>")
                : SmallcapsFont.mm((clickKey == null ? "<dark_gray>" : "<gray>") + esc(safe) + (clickKey == null ? "</dark_gray>" : "</gray>"));
        Component item = Component.text()
                .append(pixelIcon(icon, iconColor))
                .append(Component.text(" "))
                .append(textComp)
                .build()
                .hoverEvent(HoverEvent.showText(toMM(tooltipMm)));
        if (clickKey != null && (!active || clickableWhenActive)) {
            item = item.clickEvent(customClick(clickKey));
        }
        return new MeasuredLine(item, ICON_PX + 4 + scPx(safe, false));
    }

    private MeasuredLine sidebarToggleItem(char icon, String label, boolean enabled, String clickKey, String tooltipMm) {
        String safe = SmallcapsFont.fitPx(label, SIDEBAR_PX - ICON_PX - 4, false);
        TextColor color = enabled ? NamedTextColor.GREEN : NamedTextColor.GRAY;
        Component item = Component.text()
                .append(pixelIcon(icon, enabled ? NamedTextColor.GREEN : MUTED_ICON))
                .append(Component.text(" "))
                .append(SmallcapsFont.text(safe, color))
                .build()
                .hoverEvent(HoverEvent.showText(toMM(tooltipMm)))
                .clickEvent(customClick(clickKey));
        return new MeasuredLine(item, ICON_PX + 4 + scPx(safe, false));
    }

    // =====================================================================
    // Zone 2 Views (each returns exactly 13 lines, each <= 244px)
    // =====================================================================

    private MeasuredLine[] buildHomePane(
            Player player,
            PlayerUiState st,
            Song activeSong,
            boolean activelyPlaying,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        UUID uuid = player.getUniqueId();
        List<Song> allSongs = musicManager.getSongs();
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
        MusicRecommendationEngine.TasteContext taste = statsMgr != null
                ? statsMgr.getTasteContext(uuid, activeSong)
                : MusicRecommendationEngine.TasteContext.empty(activeSong);

        // Row 0: Search bar pill
        lines[0] = buildSearchHeaderRow(st, lang, null, 0);

        // Row 1: Personalized mood / genre filter chips tailored to player's listening history
        List<MusicRecommendationEngine.RankedChip> chips = MusicRecommendationEngine.selectPersonalizedChips(
                allSongs, taste, st.filterChip, lang, MAIN_PX, scPx(" · ", false));
        lines[1] = buildFilterChipsRow(chips, st.filterChip, lang);

        // Build "Listen again" pool (recent + liked + fallback catalog) filtered by active chip
        List<Song> listenAgainPool = buildListenAgainPool(allSongs, taste, st.filterChip);
        int maxOffset = Math.max(0, ((Math.max(1, listenAgainPool.size()) - 1) / HOME_CARDS_COUNT) * HOME_CARDS_COUNT);
        int offset = Math.min(st.listenAgainOffset, maxOffset);
        st.listenAgainOffset = offset;

        List<Song> cards = new ArrayList<>(HOME_CARDS_COUNT);
        for (int i = offset; i < Math.min(offset + HOME_CARDS_COUNT, listenAgainPool.size()); i++) {
            cards.add(listenAgainPool.get(i));
        }
        st.homeCardSongs = cards;

        // Row 2: "Kuuntele uudelleen" header (crisp smallcaps) + < > carousel arrows
        boolean hasHistory = !taste.recentKeys().isEmpty() || !taste.likedKeys().isEmpty();
        String sec1Title = hasHistory
                ? lang.pick("Kuuntele uudelleen", "Listen again")
                : lang.pick("Poimintoja sinulle", "Quick picks");
        boolean canPrevCards = offset > 0;
        boolean canNextCards = offset + HOME_CARDS_COUNT < listenAgainPool.size();
        Component prevArrow = SmallcapsFont.mm(canPrevCards ? "<white><</white>" : "<dark_gray><</dark_gray>");
        Component nextArrow = SmallcapsFont.mm(canNextCards ? "<white>></white>" : "<dark_gray>></dark_gray>");
        if (canPrevCards) prevArrow = prevArrow.clickEvent(customClick("music/home_cards/prev"));
        if (canNextCards) nextArrow = nextArrow.clickEvent(customClick("music/home_cards/next"));

        // < (4px) + 6px gap + > (4px) = exact 14px (crisp regular white smallcaps — no bold smearing!)
        TextComponent.Builder sec1 = Component.text();
        int sec1TitlePx = scPx(sec1Title, false);
        appendFixedCol(sec1, SmallcapsFont.mm("<white>" + sec1Title + "</white>"), sec1TitlePx, MAIN_PX - 14);
        sec1.append(prevArrow);
        DualLineActionBarComposer.appendSpaceShift(sec1, 6);
        sec1.append(nextArrow);
        lines[2] = new MeasuredLine(sec1.build(), MAIN_PX);

        // Row 3: 4 procedural color-tinted Minecraft disc cards (55px each + 8px gap = 244px exact!)
        // Rows 4..5: empty (covered vertically by the 24px-tall disc cards!)
        TextComponent.Builder cardsRow = Component.text();
        TextComponent.Builder titlesRow = Component.text();
        TextComponent.Builder artistsRow = Component.text();
        for (int i = 0; i < HOME_CARDS_COUNT; i++) {
            if (i > 0) {
                DualLineActionBarComposer.appendSpaceShift(cardsRow, 8);
                DualLineActionBarComposer.appendSpaceShift(titlesRow, 8);
                DualLineActionBarComposer.appendSpaceShift(artistsRow, 8);
            }
            if (i >= cards.size()) {
                DualLineActionBarComposer.appendSpaceShift(cardsRow, 55);
                DualLineActionBarComposer.appendSpaceShift(titlesRow, 55);
                DualLineActionBarComposer.appendSpaceShift(artistsRow, 55);
                continue;
            }
            Song cardSong = cards.get(i);
            String title = cardSong.getMetadata().getTitle();
            String artist = musicManager.getSongArtist(cardSong);
            GmusCoverArt cover = resolveCoverArt(cardSong);
            TextColor color = cover != null ? TextColor.color(cover.accentRgb()) : getColorFromTitle(title);
            boolean isCurrent = cardSong == activeSong;

            Component tip = toMM(songInfoTooltip(cardSong, lang) + "<br>"
                    + trackClickActionHint(isCurrent, activelyPlaying, lang));
            ClickEvent click = customClick("music/home_card/" + i);

            TextComponent.Builder tile = Component.text();
            tile.append(Component.text(String.valueOf(GLYPH_CARD_BG))
                    .font(MUSIC_UI_FONT)
                    .color(NamedTextColor.WHITE)
                    .shadowColor(ShadowColor.none()));
            DualLineActionBarComposer.appendSpaceShift(tile, -55);
            if (cover != null) {
                tile.append(Component.text(String.valueOf(GLYPH_CARD_ACCENT))
                        .font(MUSIC_UI_FONT)
                        .color(color)
                        .shadowColor(ShadowColor.none()));
                DualLineActionBarComposer.appendSpaceShift(tile, -55);
                tile.append(Component.text(String.valueOf(GLYPH_CARD_SLEEVE))
                        .font(MUSIC_UI_FONT)
                        .color(NamedTextColor.WHITE)
                        .shadowColor(ShadowColor.none()));
                DualLineActionBarComposer.appendSpaceShift(tile, -55);
                DualLineActionBarComposer.appendSpaceShift(tile, 16);
                tile.append(MusicCoverArtRenderer.renderCard16(cover));
                DualLineActionBarComposer.appendSpaceShift(tile, 23);
            } else {
                tile.append(Component.text(String.valueOf(GLYPH_CARD_DISC))
                        .font(MUSIC_UI_FONT)
                        .color(color)
                        .shadowColor(ShadowColor.none()));
            }
            cardsRow.append(tile.build().hoverEvent(HoverEvent.showText(tip)).clickEvent(click));

            String shownTitle = fitExactPx(title, 54, false);
            Component tComp = toMM((isCurrent ? "<aqua>" : "<white>") + esc(shownTitle) + (isCurrent ? "</aqua>" : "</white>"))
                    .hoverEvent(HoverEvent.showText(tip))
                    .clickEvent(click);
            appendFixedCol(titlesRow, tComp, exactPx(shownTitle, false), 55);

            String shownArtist = fitExactPx(artist, 54, false);
            Component aComp = shownArtist.isEmpty()
                    ? Component.empty()
                    : toMM("<gray>" + esc(shownArtist) + "</gray>");
            appendFixedCol(artistsRow, aComp, exactPx(shownArtist, false), 55);
        }
        lines[3] = new MeasuredLine(cardsRow.build(), MAIN_PX);
        lines[4] = MeasuredLine.EMPTY;
        lines[5] = MeasuredLine.EMPTY;
        lines[6] = new MeasuredLine(titlesRow.build(), MAIN_PX);
        lines[7] = new MeasuredLine(artistsRow.build(), MAIN_PX);

        // Row 8: "Sinulle suositellut" + Play all + Refresh
        List<Song> recs = MusicRecommendationEngine.recommend(allSongs, taste, st.filterChip, HOME_RECS_COUNT, st.recSeed);
        st.homeRecSongs = recs;

        String recHeader = lang.pick("Sinulle suositellut", "Recommended for you");
        String playAllLabel = lang.pick("Soita", "Play");
        String refreshLabel = lang.pick("Uusi", "More");
        int rightCtrlPx = ICON_PX + 3 + scPx(playAllLabel, false) + 7 + scPx(refreshLabel, false);

        TextComponent.Builder sec2 = Component.text();
        appendFixedCol(sec2, SmallcapsFont.mm("<white>" + recHeader + "</white>"), scPx(recHeader, false), MAIN_PX - rightCtrlPx);
        TextComponent.Builder playAllB = Component.text();
        playAllB.append(pixelIcon(ICO_PLAY, NamedTextColor.GREEN));
        DualLineActionBarComposer.appendSpaceShift(playAllB, 3);
        playAllB.append(SmallcapsFont.mm("<green>" + playAllLabel + "</green>"));
        Component playAllBtn = playAllB.build()
                .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Soita kaikki suositukset</gray>", "<gray>Play all recommendations</gray>"))))
                .clickEvent(customClick("music/home_rec_play_all"));
        Component refreshBtn = SmallcapsFont.mm("<gray><u>" + refreshLabel + "</u></gray>")
                .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Näytä uusia suosituksia</gray>", "<gray>Refresh recommendations</gray>"))))
                .clickEvent(customClick("music/home_rec_refresh"));
        sec2.append(playAllBtn);
        DualLineActionBarComposer.appendSpaceShift(sec2, 7);
        sec2.append(refreshBtn);
        lines[8] = new MeasuredLine(sec2.build(), MAIN_PX);

        // Rows 9..12: 4 clickable recommended track rows
        for (int i = 0; i < HOME_RECS_COUNT; i++) {
            if (i < recs.size()) {
                lines[9 + i] = buildTrackRow244(recs.get(i), recs.get(i) == activeSong, activelyPlaying, lang, "music/home_rec/" + i, true);
            } else if (i == 0) {
                String noneMsg = lang.pick("Ei osumia tällä suodattimella.", "No tracks match this filter.");
                lines[9] = new MeasuredLine(toMM("<gray>" + noneMsg + "</gray>"), exactPx(noneMsg, false));
            } else {
                lines[9 + i] = MeasuredLine.EMPTY;
            }
        }

        keyOut.append("home:").append(offset).append(':').append(st.recSeed).append(':').append(cards.size()).append(':').append(recs.size());
        return lines;
    }

    private MeasuredLine[] buildSongsPane(
            Player player,
            PlayerUiState st,
            Song activeSong,
            boolean activelyPlaying,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        MusicSorting sort = musicManager.getSorting(player);
        boolean supportsLetterJump = (sort == MusicSorting.ALPHABETICAL || sort == MusicSorting.ARTIST);
        if (!supportsLetterJump && st.songsLetterFilter != 0) {
            st.songsLetterFilter = 0;
        }

        List<Song> baseFiltered = filterSongs(musicManager.getSongsSorted(player), st.filterChip, st.searchQuery);
        char activeLetter = supportsLetterJump ? st.songsLetterFilter : 0;
        List<Song> filtered;
        if (activeLetter != 0) {
            List<Song> byLetter = new ArrayList<>();
            for (Song s : baseFiltered) {
                String keyText = (sort == MusicSorting.ARTIST)
                        ? musicManager.getSongArtist(s)
                        : s.getMetadata().getTitle();
                if (bucketLetter(keyText) == activeLetter) {
                    byLetter.add(s);
                }
            }
            if (byLetter.isEmpty()) {
                // Auto-clear stale letter filter if catalog/filter changed
                st.songsLetterFilter = 0;
                activeLetter = 0;
                filtered = baseFiltered;
            } else {
                filtered = byLetter;
            }
        } else {
            filtered = baseFiltered;
        }

        int totalPages = Math.max(1, (int) Math.ceil(filtered.size() / (double) SONGS_PER_PAGE));
        int page = Math.max(0, Math.min(st.songsPage, totalPages - 1));
        st.songsPage = page;
        musicManager.setPage(player, page);

        int start = page * SONGS_PER_PAGE;
        int end = Math.min(start + SONGS_PER_PAGE, filtered.size());
        List<Song> slice = new ArrayList<>(Math.max(0, end - start));
        for (int i = start; i < end; i++) {
            slice.add(filtered.get(i));
        }
        st.displayedSongs = slice;

        // Row 0: Search bar + inline sort button (smallcaps sort badge -> more room for search!)
        String sortLabel = sort.getDisplayName(lang);
        int sortPx = ICON_PX + 3 + scPx(sortLabel, false);
        TextComponent.Builder sortB = Component.text();
        sortB.append(pixelIcon(ICO_SORT, NamedTextColor.WHITE));
        DualLineActionBarComposer.appendSpaceShift(sortB, 3);
        sortB.append(SmallcapsFont.mm("<yellow>" + sortLabel + "</yellow>"));
        Component sortBtn = sortB.build()
                .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                        "<white><b>Vaihda järjestystä</b></white><br><gray>Nykyinen: <yellow>" + sortLabel + "</yellow></gray>",
                        "<white><b>Change sort</b></white><br><gray>Current: <yellow>" + sortLabel + "</yellow></gray>"))))
                .clickEvent(customClick("music/sort_list"));
        lines[0] = buildSearchHeaderRow(st, lang, sortBtn, sortPx);

        // Row 1: Personalized mood / genre filter chips (consistent with Home!)
        List<Song> allSongs = musicManager.getSongs();
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
        MusicRecommendationEngine.TasteContext taste = statsMgr != null
                ? statsMgr.getTasteContext(player.getUniqueId(), activeSong)
                : MusicRecommendationEngine.TasteContext.empty(activeSong);
        List<MusicRecommendationEngine.RankedChip> chips = MusicRecommendationEngine.selectPersonalizedChips(
                allSongs, taste, st.filterChip, lang, MAIN_PX, scPx(" · ", false));
        lines[1] = buildFilterChipsRow(chips, st.filterChip, lang);

        // Rows 2..10: 9 pixel-aligned clickable track rows
        for (int slot = 0; slot < SONGS_PER_PAGE; slot++) {
            if (slot < slice.size()) {
                Song song = slice.get(slot);
                lines[2 + slot] = buildTrackRow244(song, song == activeSong, activelyPlaying, lang, "music/play_slot/" + slot, false);
            } else if (filtered.isEmpty() && slot == 3) {
                String msg = lang.pick("Ei hakutuloksia.", "No matching songs.");
                lines[2 + slot] = new MeasuredLine(toMM("<gray>" + msg + "</gray>"), exactPx(msg, false));
            } else {
                lines[2 + slot] = MeasuredLine.EMPTY;
            }
        }

        // Row 11: # A-Z instant letter filter (Alphabetical/Artist) or fixed milestones
        lines[11] = buildSongsQuickJumpRow(baseFiltered, slice, page, totalPages, sort, activeLetter, lang);

        // Row 12: Fixed-width pager + track count
        String countStr = (activeLetter != 0 ? (activeLetter + ": ") : "") + filtered.size() + " " + lang.pick("kpl", "tracks");
        lines[12] = buildPaneFooterRow(page, totalPages, "music/songs_page/", countStr, lang);

        keyOut.append("songs:").append(sort.name()).append(':').append(activeLetter).append(':')
                .append(page).append('/').append(totalPages).append(':').append(filtered.size());
        return lines;
    }

    private MeasuredLine[] buildLikedPane(
            Player player,
            PlayerUiState st,
            Song activeSong,
            boolean activelyPlaying,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        List<Song> likedSongs = resolveLikedSongs(player.getUniqueId());
        st.allLikedPlaylist = likedSongs;

        int totalPages = Math.max(1, (int) Math.ceil(likedSongs.size() / (double) LIKED_PER_PAGE));
        int page = Math.max(0, Math.min(st.likedPage, totalPages - 1));
        st.likedPage = page;

        int start = page * LIKED_PER_PAGE;
        int end = Math.min(start + LIKED_PER_PAGE, likedSongs.size());
        List<Song> slice = new ArrayList<>(Math.max(0, end - start));
        for (int i = start; i < end; i++) {
            slice.add(likedSongs.get(i));
        }
        st.displayedLiked = slice;

        // Row 0: Header + Play all + Shuffle (crisp regular white smallcaps)
        String headerText = lang.pick("Suosikit", "Liked Songs") + " (" + likedSongs.size() + ")";
        TextComponent.Builder hRow = Component.text();
        hRow.append(pixelIcon(ICO_HEART_FILLED, HEART_RED))
                .append(Component.text(" "))
                .append(SmallcapsFont.mm("<white>" + headerText + "</white>"));
        int leftPx = ICON_PX + 4 + scPx(headerText, false);

        if (!likedSongs.isEmpty()) {
            String playLbl = lang.pick("Soita", "Play");
            String shufLbl = lang.pick("Sekoita", "Shuffle");
            int rightPx = ICON_PX + 3 + scPx(playLbl, false) + 7 + ICON_PX + 3 + scPx(shufLbl, false);
            if (leftPx < MAIN_PX - rightPx) {
                DualLineActionBarComposer.appendSpaceShift(hRow, MAIN_PX - rightPx - leftPx);
            }
            TextComponent.Builder playB = Component.text();
            playB.append(pixelIcon(ICO_PLAY, NamedTextColor.GREEN));
            DualLineActionBarComposer.appendSpaceShift(playB, 3);
            playB.append(SmallcapsFont.mm("<green>" + playLbl + "</green>"));
            hRow.append(playB.build()
                    .clickEvent(customClick("music/liked_play_all"))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Soita kaikki suosikit</gray>", "<gray>Play all liked songs</gray>")))));
            DualLineActionBarComposer.appendSpaceShift(hRow, 7);
            TextComponent.Builder shufB = Component.text();
            shufB.append(pixelIcon(ICO_SHUFFLE, NamedTextColor.AQUA));
            DualLineActionBarComposer.appendSpaceShift(shufB, 3);
            shufB.append(SmallcapsFont.mm("<aqua>" + shufLbl + "</aqua>"));
            hRow.append(shufB.build()
                    .clickEvent(customClick("music/liked_shuffle"))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Sekoita suosikit</gray>", "<gray>Shuffle liked songs</gray>")))));
            lines[0] = new MeasuredLine(hRow.build(), MAIN_PX);
        } else {
            lines[0] = new MeasuredLine(hRow.build(), leftPx);
        }

        // Row 1: Hairline divider
        lines[1] = buildMainPaneDivider();

        // Rows 2..11: 10 liked song rows with inline heart toggle
        for (int slot = 0; slot < LIKED_PER_PAGE; slot++) {
            if (slot < slice.size()) {
                Song song = slice.get(slot);
                boolean isCurrent = song == activeSong;
                lines[2 + slot] = buildLikedTrackRow244(song, isCurrent, activelyPlaying, lang, slot);
            } else if (likedSongs.isEmpty() && slot == 3) {
                String empty = fitExactPx(
                        lang.pick("Klikkaa ♥ alapalkissa lisätäksesi suosikkeja!", "Click ♥ on the player bar to like songs!"),
                        MAIN_PX,
                        false
                );
                lines[2 + slot] = new MeasuredLine(toMM("<gray>" + esc(empty) + "</gray>"), exactPx(empty, false));
            } else {
                lines[2 + slot] = MeasuredLine.EMPTY;
            }
        }

        // Row 12: Pager
        lines[12] = buildPaneFooterRow(page, totalPages, "music/liked_page/",
                likedSongs.size() + " " + lang.pick("kpl", "tracks"), lang);

        keyOut.append("liked:").append(page).append(':').append(likedSongs.size());
        return lines;
    }

    private MeasuredLine[] buildAlbumsPane(
            Player player,
            PlayerUiState st,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        List<SongCatalog.AlbumInfo> allAlbums = musicManager.getAlbums();
        String q = st.searchQuery != null ? st.searchQuery.toLowerCase(Locale.ROOT) : "";
        List<SongCatalog.AlbumInfo> filtered = q.isEmpty() ? allAlbums : allAlbums.stream()
                .filter(a -> a.name().toLowerCase(Locale.ROOT).contains(q)
                        || a.primaryArtist().toLowerCase(Locale.ROOT).contains(q))
                .toList();

        int totalPages = Math.max(1, (int) Math.ceil(filtered.size() / (double) ALBUMS_PER_PAGE));
        int page = Math.max(0, Math.min(st.albumsPage, totalPages - 1));
        st.albumsPage = page;

        int start = page * ALBUMS_PER_PAGE;
        int end = Math.min(start + ALBUMS_PER_PAGE, filtered.size());
        List<SongCatalog.AlbumInfo> slice = new ArrayList<>(Math.max(0, end - start));
        for (int i = start; i < end; i++) {
            slice.add(filtered.get(i));
        }
        st.displayedAlbums = slice;

        String countLbl = filtered.size() + " " + lang.pick("albumia", "albums");
        lines[0] = buildSearchHeaderRow(st, lang, SmallcapsFont.mm("<gray>" + countLbl + "</gray>"), scPx(countLbl, false));
        lines[1] = buildMainPaneDivider();

        for (int slot = 0; slot < ALBUMS_PER_PAGE; slot++) {
            if (slot < slice.size()) {
                SongCatalog.AlbumInfo album = slice.get(slot);
                String shownName = fitExactPx(album.name(), 96, false);
                String shownArtist = fitExactPx(album.primaryArtist(), 60, false);
                String countStr = SmallcapsFont.fitPx(album.trackCount() + " " + lang.pick("kpl", "tr"), 30, false);
                String durStr = SmallcapsFont.fitPx(album.formattedTotalDuration(), 36, false);

                // Exact column sum: 12 + 100 + 64 + 32 + 36 = 244px (smallcaps metadata frees +4px for album name!)
                TextComponent.Builder row = Component.text();
                GmusCoverArt albumCover = resolveAlbumCoverArt(album);
                if (albumCover != null) {
                    appendFixedCol(row, MusicCoverArtRenderer.renderList8(albumCover), 8, 12);
                } else {
                    appendFixedCol(row, pixelIcon(ICO_ALBUMS, getColorFromTitle(album.name())), ICON_PX, 12);
                }
                appendFixedCol(row, toMM("<white>" + esc(shownName) + "</white>"), exactPx(shownName, false), 100);
                appendFixedCol(row, shownArtist.isEmpty() ? Component.empty() : toMM("<gray>" + esc(shownArtist) + "</gray>"),
                        exactPx(shownArtist, false), 64);
                appendFixedCol(row, SmallcapsFont.mm("<dark_gray>" + esc(countStr) + "</dark_gray>"), scPx(countStr, false), 32);

                int durPx = scPx(durStr, false);
                if (durPx < 36) DualLineActionBarComposer.appendSpaceShift(row, 36 - durPx);
                row.append(SmallcapsFont.mm("<gray>" + esc(durStr) + "</gray>"));

                Component clickable = row.build()
                        .hoverEvent(HoverEvent.showText(toMM(buildAlbumTooltip(album, lang))))
                        .clickEvent(customClick("music/album_slot/" + slot));
                lines[2 + slot] = new MeasuredLine(clickable, MAIN_PX);
            } else if (filtered.isEmpty() && slot == 3) {
                String empty = lang.pick("Ei albumeja.", "No albums found.");
                lines[2 + slot] = new MeasuredLine(toMM("<gray>" + empty + "</gray>"), exactPx(empty, false));
            } else {
                lines[2 + slot] = MeasuredLine.EMPTY;
            }
        }

        lines[12] = buildPaneFooterRow(page, totalPages, "music/albums/", countLbl, lang);
        keyOut.append("albums:").append(page).append(':').append(filtered.size());
        return lines;
    }

    private MeasuredLine[] buildAlbumDetailPane(
            Player player,
            PlayerUiState st,
            Song activeSong,
            boolean activelyPlaying,
            Language lang,
            StringBuilder keyOut
    ) {
        SongCatalog.AlbumInfo album = st.openedAlbum;
        if (album == null) {
            return buildAlbumsPane(player, st, lang, keyOut);
        }
        MeasuredLine[] lines = new MeasuredLine[13];
        List<Song> tracks = album.tracks();
        int totalPages = Math.max(1, (int) Math.ceil(tracks.size() / (double) ALBUM_TRACKS_PER_PAGE));
        int page = Math.max(0, Math.min(st.albumDetailPage, totalPages - 1));
        st.albumDetailPage = page;

        String activeTitle = (activeSong != null && activeSong.getMetadata() != null)
                ? activeSong.getMetadata().getTitle() : null;
        TextColor albumColor = getColorFromTitle(album.name());

        // Row 0: [10x10 Cover or Disc] Album Name - Artist (strictly <= MAIN_PX, exact 13px icon slot)
        GmusCoverArt albumCover = resolveAlbumCoverArt(album);
        String shownAlb = fitExactPx(album.name(), 132, true);
        TextComponent.Builder h0 = Component.text();
        if (albumCover != null) {
            h0.append(MusicCoverArtRenderer.renderDock10(albumCover));
            DualLineActionBarComposer.appendSpaceShift(h0, 3);
        } else {
            h0.append(pixelIcon(ICO_ALBUMS, albumColor))
                    .append(Component.text(" "));
        }
        h0.append(toMM("<white><b>" + esc(shownAlb) + "</b></white>"));
        int h0Px = ICON_PX + 4 + exactPx(shownAlb, true);
        int artBudget = MAIN_PX - h0Px - exactPx(" - ", false);
        if (artBudget >= 18) {
            String shownArt = fitExactPx(album.primaryArtist(), artBudget, false);
            if (!shownArt.isEmpty()) {
                h0.append(toMM(" <gray>- " + esc(shownArt) + "</gray>"));
                h0Px += exactPx(" - " + shownArt, false);
            }
        }
        lines[0] = new MeasuredLine(h0.build(), h0Px);

        // Row 1: Inline album controls (Play · Shuffle · Queue · Back) in crisp smallcaps
        String playLbl = lang.pick("Soita", "Play");
        String shufLbl = lang.pick("Sekoita", "Shuffle");
        String queueLbl = lang.pick("+ Jono", "+ Queue");
        String backLbl = lang.pick("< Albumit", "< Albums");
        int sepPx = scPx("  ·  ", false);
        TextComponent.Builder act = Component.text();
        TextComponent.Builder pBtn = Component.text();
        pBtn.append(pixelIcon(ICO_PLAY, NamedTextColor.GREEN));
        DualLineActionBarComposer.appendSpaceShift(pBtn, 3);
        pBtn.append(SmallcapsFont.mm("<green>" + playLbl + "</green>"));
        act.append(pBtn.build()
                .clickEvent(customClick("music/album_play_current"))
                .hoverEvent(HoverEvent.showText(toMM(lang.pick("<aqua>Saumaton toisto alusta</aqua>", "<aqua>Gapless playback from #1</aqua>")))));
        act.append(SmallcapsFont.mm("  <dark_gray>·</dark_gray>  "));
        TextComponent.Builder sBtn = Component.text();
        sBtn.append(pixelIcon(ICO_SHUFFLE, NamedTextColor.AQUA));
        DualLineActionBarComposer.appendSpaceShift(sBtn, 3);
        sBtn.append(SmallcapsFont.mm("<aqua>" + shufLbl + "</aqua>"));
        act.append(sBtn.build().clickEvent(customClick("music/album_shuffle_current")));
        act.append(SmallcapsFont.mm("  <dark_gray>·</dark_gray>  "));
        act.append(SmallcapsFont.mm("<white>" + queueLbl + "</white>")
                .clickEvent(customClick("music/album_queue_current")));
        act.append(SmallcapsFont.mm("  <dark_gray>·</dark_gray>  "));
        act.append(SmallcapsFont.mm("<gray><u>" + backLbl + "</u></gray>")
                .clickEvent(customClick("music/tab/albums")));
        int actPx = ICON_PX + 3 + scPx(playLbl, false) + sepPx
                + ICON_PX + 3 + scPx(shufLbl, false) + sepPx
                + scPx(queueLbl, false) + sepPx + scPx(backLbl, false);
        lines[1] = new MeasuredLine(act.build(), actPx);

        // Rows 2..11: 10 clickable numbered tracks
        int start = page * ALBUM_TRACKS_PER_PAGE;
        int end = Math.min(start + ALBUM_TRACKS_PER_PAGE, tracks.size());
        for (int slot = 0; slot < ALBUM_TRACKS_PER_PAGE; slot++) {
            int trackIdx = start + slot;
            if (trackIdx >= end) {
                lines[2 + slot] = MeasuredLine.EMPTY;
                continue;
            }
            Song song = tracks.get(trackIdx);
            String title = song.getMetadata().getTitle();
            int num = album.displayTrackNumber(song);
            boolean isCurrent = activeTitle != null && activeTitle.equalsIgnoreCase(title);
            boolean lyrics = hasLyrics(song);
            String shownTitle = fitExactPx(title, 174, false);
            String durStr = SmallcapsFont.fitPx(VelocityMusicManager.songLength(song), 32, false);

            // Exact column sum: 22 + 178 + 12 + 32 = 244px
            TextComponent.Builder row = Component.text();
            if (isCurrent) {
                appendFixedCol(row, pixelIcon(activelyPlaying ? ICO_PAUSE : ICO_PLAY,
                        activelyPlaying ? NamedTextColor.AQUA : NamedTextColor.YELLOW), ICON_PX, 22);
            } else {
                String numStr = SmallcapsFont.fitPx("#" + num, 20, false);
                appendFixedCol(row, SmallcapsFont.mm("<dark_gray>" + esc(numStr) + "</dark_gray>"), scPx(numStr, false), 22);
            }
            appendFixedCol(row, toMM((isCurrent ? "<aqua>" : "<white>") + esc(shownTitle) + (isCurrent ? "</aqua>" : "</white>")),
                    exactPx(shownTitle, false), 178);
            if (lyrics) {
                appendFixedCol(row, pixelIcon(ICO_LYRICS, NamedTextColor.AQUA), ICON_PX, 12);
            } else {
                DualLineActionBarComposer.appendSpaceShift(row, 12);
            }
            int durPx = scPx(durStr, false);
            if (durPx < 32) DualLineActionBarComposer.appendSpaceShift(row, 32 - durPx);
            row.append(SmallcapsFont.mm("<dark_gray>" + esc(durStr) + "</dark_gray>"));

            String albHint = isCurrent
                    ? trackClickActionHint(true, activelyPlaying, lang)
                    : "<gray>" + lang.pick("Klikkaa soittaaksesi tästä eteenpäin", "Click to play from here") + "</gray>";
            Component clickable = row.build()
                    .hoverEvent(HoverEvent.showText(toMM(songInfoTooltip(song, lang) + "<br>" + albHint)))
                    .clickEvent(customClick("music/album_track/" + trackIdx));
            lines[2 + slot] = new MeasuredLine(clickable, MAIN_PX);
        }

        // Row 12: Pager + summary
        String meta = album.trackCount() + " " + lang.pick("kpl", "tr") + " · " + album.formattedTotalDuration();
        lines[12] = buildPaneFooterRow(page, totalPages, "music/album_detail_page/", meta, lang);
        keyOut.append("albdet:").append(album.name()).append(':').append(page);
        return lines;
    }

    private MeasuredLine[] buildLyricsPane(
            Player player,
            PlayerUiState st,
            SongPlayer source,
            Song song,
            boolean playing,
            boolean seekable,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        GmusTimelineData data = song.getTimelineData();
        List<GmusLyricLine> lyrics = data.lyrics();
        MusicLyricEvent liveSnap = playing ? source.getActiveLyricSnapshot() : null;
        long currentUs = (liveSnap != null && liveSnap.song() == song)
                ? Math.max(0L, liveSnap.positionUs())
                : Math.max(0L, source.getTick()) * 1000L;
        int activeIdx = data.findLatestLyricIndexAt(currentUs);

        int totalPages = Math.max(1, (int) Math.ceil(lyrics.size() / (double) LYRICS_PER_PAGE));
        boolean autoFollow = st.lyricsPage < 0;
        int windowStart;
        int displayPage;
        if (autoFollow) {
            int maxStart = Math.max(0, lyrics.size() - LYRICS_PER_PAGE);
            windowStart = activeIdx < 0 ? 0 : Math.max(0, Math.min(activeIdx - 3, maxStart));
            displayPage = activeIdx >= 0 ? Math.min(totalPages - 1, activeIdx / LYRICS_PER_PAGE) : 0;
        } else {
            displayPage = Math.max(0, Math.min(st.lyricsPage, totalPages - 1));
            windowStart = displayPage * LYRICS_PER_PAGE;
        }

        // Row 0: [10x10 Cover if present] Song Title + Live badge (smallcaps badge + exact 9px icon)
        String badgeText = autoFollow
                ? (playing ? "Live" : lang.pick("Tauolla", "Paused"))
                : "Live";
        int badgePx = ICON_PX + 3 + scPx(badgeText, false);
        GmusCoverArt lyricsCover = resolveCoverArt(song);
        int coverSlotPx = lyricsCover != null ? 13 : 0; // 10px cover + 3px gap
        String shownTitle = fitExactPx(song.getMetadata().getTitle(), MAIN_PX - badgePx - coverSlotPx - 6, true);
        TextComponent.Builder h0 = Component.text();
        if (lyricsCover != null) {
            h0.append(MusicCoverArtRenderer.renderDock10(lyricsCover));
            DualLineActionBarComposer.appendSpaceShift(h0, 3);
        }
        appendFixedCol(h0, toMM("<white><b>" + esc(shownTitle) + "</b></white>"), exactPx(shownTitle, true), MAIN_PX - badgePx - coverSlotPx);
        Component badgeIcon = pixelIcon(playing ? ICO_PLAY : ICO_PAUSE, autoFollow ? (playing ? NamedTextColor.AQUA : NamedTextColor.YELLOW) : NamedTextColor.YELLOW);
        if (autoFollow) {
            h0.append(badgeIcon);
            DualLineActionBarComposer.appendSpaceShift(h0, 3);
            h0.append(SmallcapsFont.mm(playing ? "<aqua>" + badgeText + "</aqua>" : "<yellow>" + badgeText + "</yellow>"));
        } else {
            TextComponent.Builder liveB = Component.text();
            liveB.append(badgeIcon);
            DualLineActionBarComposer.appendSpaceShift(liveB, 3);
            liveB.append(SmallcapsFont.mm("<yellow><u>" + badgeText + "</u></yellow>"));
            h0.append(liveB.build()
                    .clickEvent(customClick("music/lyrics_view"))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Palaa live-seurantaan</gray>", "<gray>Resume live auto-scroll</gray>")))));
        }
        lines[0] = new MeasuredLine(h0.build(), MAIN_PX);

        // Row 1: Hairline divider
        lines[1] = buildMainPaneDivider();

        // Rows 2..11: 10 live rolling karaoke lines (word-by-word for word-synced .gmus, 5Hz letter sweep fallback)
        String activeKaraokeKey = "";
        int end = Math.min(windowStart + LYRICS_PER_PAGE, lyrics.size());
        for (int slot = 0; slot < LYRICS_PER_PAGE; slot++) {
            int idx = windowStart + slot;
            if (idx >= end) {
                lines[2 + slot] = MeasuredLine.EMPTY;
                continue;
            }
            GmusLyricLine line = lyrics.get(idx);
            String text = (line.text() != null && !line.text().isBlank()) ? line.text().trim() : "♪";
            boolean isActive = (idx == activeIdx);
            long lineMs = Math.max(0L, line.timeUs() / 1000L);
            long lineSec = lineMs / 1000L;

            Component row;
            int rowPx;
            if (isActive) {
                int maxActivePx = MAIN_PX - ICON_PX - 4;
                StringBuilder kKey = new StringBuilder();
                MeasuredLine activeLine = buildActiveKaraokeLyricLine(
                        line, data.getLyricLineEndUs(idx), currentUs, maxActivePx, kKey);
                activeKaraokeKey = kKey.toString();
                TextColor iconCol = line.isChorus() ? LYRIC_CHORUS_SUNG : LYRIC_VERSE_SUNG;
                row = Component.text()
                        .append(pixelIcon(ICO_PLAY, iconCol))
                        .append(Component.text(" "))
                        .append(activeLine.component())
                        .build();
                rowPx = ICON_PX + 4 + activeLine.px();
            } else {
                String shown = fitExactPx(text, MAIN_PX, false);
                if (activeIdx >= 0 && idx == activeIdx - 1) {
                    row = toMM("<gray>" + esc(shown) + "</gray>");
                } else if (activeIdx >= 0 && idx < activeIdx - 1) {
                    row = toMM("<dark_gray>" + esc(shown) + "</dark_gray>");
                } else if ((activeIdx >= 0 && idx == activeIdx + 1) || (activeIdx < 0 && idx == 0)) {
                    row = toMM("<white>" + esc(shown) + "</white>");
                } else {
                    row = toMM("<gray>" + esc(shown) + "</gray>");
                }
                rowPx = exactPx(shown, false);
            }

            if (seekable) {
                row = row
                        .hoverEvent(HoverEvent.showText(toMM(
                                "<white><b>" + compactTime(lineSec) + "</b></white><br><gray>"
                                        + lang.pick("Klikkaa hypätäksesi tähän riviin", "Click to jump to this line") + "</gray>")))
                        .clickEvent(customClick("music/seek_lyrics_ms/" + lineMs));
            }
            lines[2 + slot] = new MeasuredLine(row, rowPx);
        }

        // Row 12: Pager + line counter
        String lineMeta = (Math.max(0, activeIdx) + 1) + "/" + lyrics.size();
        lines[12] = buildPaneFooterRow(displayPage, totalPages, "music/lyrics_page/", lineMeta, lang);

        keyOut.append("lyr:").append(activeIdx).append(':').append(windowStart)
                .append(':').append(st.lyricsPage).append(':').append(activeKaraokeKey);
        return lines;
    }

    /**
     * Renders the currently active lyric row with smooth 10Hz letter-by-letter karaoke sweep:
     * <ul>
     *   <li>Word-synced {@code .gmus} lines sweep smoothly character-by-character across each active word
     *       using its exact word timestamps, with a glowing white/pale-accent sweep tip.</li>
     *   <li>Line-synced lines sweep smoothly character-by-character across the full line duration.</li>
     * </ul>
     * Always emits at most 4 {@link TextComponent} spans and preserves exact pixel width for 0.0px shift.
     */
    private static MeasuredLine buildActiveKaraokeLyricLine(
            GmusLyricLine line,
            long lineEndUs,
            long nowUs,
            int maxPx,
            StringBuilder keyOut
    ) {
        TextColor sungCol = line.isChorus() ? LYRIC_CHORUS_SUNG : LYRIC_VERSE_SUNG;
        TextColor glowCol = line.isChorus() ? LYRIC_CHORUS_GLOW : LYRIC_VERSE_GLOW;
        TextColor unreadCol = line.isChorus() ? LYRIC_CHORUS_UNREAD : LYRIC_VERSE_UNREAD;

        if (line.isClear()) {
            keyOut.append("clr");
            return new MeasuredLine(Component.text("♪", sungCol), exactPx("♪", false));
        }

        // 1. Word-synced karaoke: sweep letter-by-letter across the active word using exact word timings
        if (line.hasWords()) {
            var words = line.words();
            int activeWordIdx = line.findActiveWordIndex(nowUs);
            StringBuilder raw = new StringBuilder();
            int[] wordStarts = new int[words.size()];
            int[] wordEnds = new int[words.size()];
            for (int i = 0; i < words.size(); i++) {
                wordStarts[i] = raw.length();
                String wt = words.get(i).text();
                if (wt != null && !wt.isEmpty()) {
                    raw.append(wt);
                }
                wordEnds[i] = raw.length();
            }
            String fullRaw = raw.toString();
            int leadTrim = 0;
            while (leadTrim < fullRaw.length() && Character.isWhitespace(fullRaw.charAt(leadTrim))) {
                leadTrim++;
            }
            String trimmed = fullRaw.trim();
            if (trimmed.isEmpty()) {
                keyOut.append("w-1");
                return new MeasuredLine(Component.text("♪", sungCol), exactPx("♪", false));
            }
            String shown = fitExactPx(trimmed, maxPx, false);
            int len = shown.length();

            int litCharEnd;
            boolean sweepFinished = false;
            if (activeWordIdx < 0) {
                litCharEnd = 0;
            } else {
                int wStartChar = Math.max(0, Math.min(len, wordStarts[activeWordIdx] - leadTrim));
                int wEndChar = Math.max(wStartChar, Math.min(len, wordEnds[activeWordIdx] - leadTrim));
                while (wEndChar > wStartChar && Character.isWhitespace(shown.charAt(wEndChar - 1))) {
                    wEndChar--;
                }
                long safeLineEndUs = Math.max(line.timeUs() + 1L, lineEndUs);
                long wStartUs = line.wordStartUs(activeWordIdx);
                long wEndUs = line.wordEndUs(activeWordIdx, safeLineEndUs);
                if (nowUs >= wEndUs) {
                    litCharEnd = wEndChar;
                    sweepFinished = true;
                } else {
                    int wordCpCount = shown.codePointCount(wStartChar, wEndChar);
                    float wProg = Math.max(0.0f, Math.min(1.0f, (nowUs - wStartUs) / (float) Math.max(1L, wEndUs - wStartUs)));
                    int wordLitCp = Math.max(1, Math.min(wordCpCount, (int) Math.ceil(wProg * wordCpCount)));
                    litCharEnd = (wordCpCount > 0) ? shown.offsetByCodePoints(wStartChar, wordLitCp) : wEndChar;
                }
            }

            int litCp = shown.codePointCount(0, litCharEnd);
            keyOut.append('w').append(activeWordIdx).append('c').append(litCp).append(sweepFinished ? 'd' : 'a');
            return buildSweepKaraoke(shown, litCp, sweepFinished, sungCol, glowCol, unreadCol);
        }

        // 2. Line-synced fallback: smooth 10Hz letter-by-letter sweep across line duration
        String text = (line.text() != null && !line.text().isBlank()) ? line.text().trim() : "♪";
        if ("♪".equals(text)) {
            keyOut.append("note");
            return new MeasuredLine(Component.text("♪", sungCol), exactPx("♪", false));
        }
        String shown = fitExactPx(text, maxPx, false);
        int totalCp = shown.codePointCount(0, shown.length());
        long startUs = line.timeUs();
        long durUs = Math.max(250_000L, lineEndUs - startUs);
        float progress = Math.max(0.0f, Math.min(1.0f, (nowUs - startUs) / (float) durUs));
        int litCp = Math.max(0, Math.min(totalCp, (int) Math.ceil(progress * totalCp)));
        boolean sweepFinished = progress >= 1.0f;

        keyOut.append('c').append(litCp).append(sweepFinished ? 'd' : 'a');
        return buildSweepKaraoke(shown, litCp, sweepFinished, sungCol, glowCol, unreadCol);
    }

    private static MeasuredLine buildSweepKaraoke(
            String shown,
            int litCp,
            boolean sweepFinished,
            TextColor sungCol,
            TextColor glowCol,
            TextColor unreadCol
    ) {
        int totalCp = shown.codePointCount(0, shown.length());
        int clampedLit = Math.max(0, Math.min(totalCp, litCp));
        int activeEnd = shown.offsetByCodePoints(0, clampedLit);

        TextComponent.Builder b = Component.text();
        if (sweepFinished || clampedLit <= 0) {
            if (activeEnd > 0) {
                b.append(Component.text(shown.substring(0, activeEnd), sungCol));
            }
            if (activeEnd < shown.length()) {
                b.append(Component.text(shown.substring(activeEnd), unreadCol));
            }
            return new MeasuredLine(b.build(), exactPx(shown, false));
        }

        // Smooth 2-char luminous frontier: [sung] -> [1-char soft glow] -> [1-char crisp white tip] -> [unread]
        int tipStartCp = Math.max(0, clampedLit - 1);
        int glowStartCp = Math.max(0, clampedLit - 2);
        int glowStart = shown.offsetByCodePoints(0, glowStartCp);
        int tipStart = shown.offsetByCodePoints(0, tipStartCp);

        if (glowStart > 0) {
            b.append(Component.text(shown.substring(0, glowStart), sungCol));
        }
        if (tipStart > glowStart) {
            b.append(Component.text(shown.substring(glowStart, tipStart), glowCol));
        }
        if (activeEnd > tipStart) {
            b.append(Component.text(shown.substring(tipStart, activeEnd), NamedTextColor.WHITE));
        }
        if (activeEnd < shown.length()) {
            b.append(Component.text(shown.substring(activeEnd), unreadCol));
        }
        return new MeasuredLine(b.build(), exactPx(shown, false));
    }

    private MeasuredLine[] buildStatsPane(
            Player player,
            PlayerUiState st,
            Language lang,
            StringBuilder keyOut
    ) {
        MeasuredLine[] lines = new MeasuredLine[13];
        MusicStatsRepository.PlayerMusicStatsView view = st.cachedStatsView;
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();

        String title = lang.pick("Omat musiikkitilastot", "Your Music Stats");
        lines[0] = new MeasuredLine(
                Component.text().append(pixelIcon(ICO_STATS, NamedTextColor.YELLOW))
                        .append(Component.text(" "))
                        .append(SmallcapsFont.mm("<white>" + title + "</white>")).build(),
                ICON_PX + 4 + scPx(title, false)
        );
        lines[1] = buildMainPaneDivider();

        if (view == null) {
            String loading = lang.pick("Ladataan tilastoja...", "Loading stats...");
            lines[3] = new MeasuredLine(SmallcapsFont.mm("<gray>" + loading + "</gray>"), scPx(loading, false));
            for (int i = 2; i < 13; i++) {
                if (lines[i] == null) lines[i] = MeasuredLine.EMPTY;
            }
            keyOut.append("stats:loading");
            return lines;
        }

        MusicStatsRepository.PlayerMusicStats s = view.summary();
        int catalogSize = Math.max(0, musicManager.getSongs().size());
        int unique = Math.min(s.uniqueSongs(), catalogSize > 0 ? catalogSize : s.uniqueSongs());
        int pct = catalogSize > 0 ? Math.min(100, (int) Math.round((unique * 100.0) / catalogSize)) : 0;
        int activeStreak = VelocityMusicStatsManager.getEffectiveCurrentStreak(s.currentStreak(), s.lastListenDay());

        // Row 2: Total listen time + streak (smallcaps metadata)
        String dayUnit = lang.pick(" pv", " d");
        String durLabel = VelocityMusicStatsManager.formatDuration(s.totalSeconds(), lang);
        String r2Plain = lang.pick("Aika: ", "Time: ") + durLabel
                + " · " + lang.pick("Putki: ", "Streak: ") + activeStreak + dayUnit;
        lines[2] = new MeasuredLine(
                SmallcapsFont.mm("<gray>" + lang.pick("Aika: ", "Time: ") + "</gray><yellow>"
                        + durLabel
                        + "</yellow> <dark_gray>·</dark_gray> <gray>" + lang.pick("Putki: ", "Streak: ")
                        + "</gray><yellow>" + activeStreak + dayUnit + "</yellow>"),
                scPx(r2Plain, false)
        );

        // Row 3: Plays + Discovered (clamped <= MAIN_PX in smallcaps)
        String r3Plain = SmallcapsFont.fitPx(
                lang.pick("Toistot: ", "Plays: ") + s.totalPlays()
                        + " · " + lang.pick("Löydetyt: ", "Found: ") + unique + "/" + catalogSize + " (" + pct + "%)",
                MAIN_PX, false
        );
        lines[3] = new MeasuredLine(
                SmallcapsFont.mm("<gray>" + esc(r3Plain) + "</gray>"),
                scPx(r3Plain, false)
        );

        // Row 4: Top Artist & clickable Top Album (smallcaps labels, default font values for Unicode fidelity)
        TextComponent.Builder r4 = Component.text();
        int r4Px = 0;
        if (view.topArtist() != null && !view.topArtist().name().isBlank()) {
            String aLbl = lang.pick("Artisti: ", "Artist: ");
            String aVal = fitExactPx(view.topArtist().name(), 80, false);
            r4.append(SmallcapsFont.mm("<gray>" + aLbl + "</gray>"))
                    .append(toMM("<white>" + esc(aVal) + "</white>"));
            r4Px += scPx(aLbl, false) + exactPx(aVal, false);
        }
        if (view.topAlbum() != null && !view.topAlbum().name().isBlank()) {
            String topAlb = view.topAlbum().name();
            String alLbl = lang.pick("Albumi: ", "Album: ");
            int sepNeeded = r4Px > 0 ? scPx(" · ", false) : 0;
            int alBudget = MAIN_PX - r4Px - sepNeeded - scPx(alLbl, false);
            if (alBudget >= 24) {
                if (r4Px > 0) {
                    r4.append(SmallcapsFont.mm(" <dark_gray>·</dark_gray> "));
                    r4Px += sepNeeded;
                }
                String alVal = fitExactPx(topAlb, alBudget, false);
                r4.append(SmallcapsFont.mm("<gray>" + alLbl + "</gray>"))
                        .append(toMM("<yellow><u>" + esc(alVal) + "</u></yellow>")
                                .hoverEvent(HoverEvent.showText(toMM("<white><b>" + esc(topAlb) + "</b></white><br><gray>"
                                        + lang.pick("Klikkaa avataksesi albumin", "Click to open album") + "</gray>")))
                                .clickEvent(customClick("music/stats_top_album")));
                r4Px += scPx(alLbl, false) + exactPx(alVal, false);
            }
        }
        lines[4] = r4Px > 0 ? new MeasuredLine(r4.build(), r4Px) : MeasuredLine.EMPTY;

        // Row 5: Visualizer particle unlock progress / clickable link (smallcaps)
        if (statsMgr != null && statsMgr.getUnlockConfig().enabled()) {
            var ucfg = statsMgr.getUnlockConfig();
            boolean unlocked = s.visualizerUnlocked() || player.hasPermission(ucfg.permissionNode());
            if (unlocked) {
                String txt = lang.pick("Visualisoija-partikkeli: avattu", "Visualizer particle: unlocked");
                Component vis = SmallcapsFont.mm("<gray>" + lang.pick("Visualisoija-partikkeli: ", "Visualizer particle: ")
                        + "</gray><green><u>" + lang.pick("avattu", "unlocked") + "</u></green>")
                        .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                                "<gray>Klikkaa avataksesi partikkelivalikon</gray>",
                                "<gray>Click to open particles menu</gray>"))))
                        .clickEvent(customClick("profile/particles"));
                lines[5] = new MeasuredLine(vis, scPx(txt, false));
            } else {
                long curMin = Math.min(ucfg.requiredListenSeconds(), s.totalSeconds()) / 60;
                long reqMin = Math.max(1L, ucfg.requiredListenSeconds() / 60);
                String txt = SmallcapsFont.fitPx(
                        lang.pick("Visualisoija: ", "Visualizer: ") + curMin + "/" + reqMin + "m · "
                                + Math.min(ucfg.requiredUniqueSongs(), s.uniqueSongs()) + "/" + ucfg.requiredUniqueSongs() + " · "
                                + Math.min(ucfg.requiredPlays(), s.totalPlays()) + "/" + ucfg.requiredPlays(),
                        MAIN_PX, false
                );
                lines[5] = new MeasuredLine(SmallcapsFont.mm("<gray>" + esc(txt) + "</gray>"), scPx(txt, false));
            }
        } else {
            lines[5] = MeasuredLine.EMPTY;
        }

        // Row 6: Hairline divider
        lines[6] = buildMainPaneDivider();

        // Row 7: Top 5 songs header
        String topHdr = lang.pick("Eniten soitetut", "Top Songs");
        lines[7] = new MeasuredLine(SmallcapsFont.mm("<white>" + topHdr + "</white>"), scPx(topHdr, false));

        // Rows 8..12: Top 5 clickable songs (with 8x8 cover thumbnails!)
        List<MusicStatsRepository.SongStatEntry> top = view.topSongs();
        Map<String, Song> catalogByKey = new HashMap<>();
        Map<String, Song> catalogByTitle = new HashMap<>();
        if (!top.isEmpty()) {
            for (Song cs : musicManager.getSongs()) {
                String ck = MusicRecommendationEngine.canonicalSongKey(cs);
                if (!ck.isEmpty()) catalogByKey.putIfAbsent(ck, cs);
                String ct = cs.getMetadata() != null ? cs.getMetadata().getTitle() : null;
                if (ct != null && !ct.isBlank()) {
                    catalogByTitle.putIfAbsent(ct.trim().toLowerCase(Locale.ROOT), cs);
                }
            }
        }
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            if (i < top.size()) {
                MusicStatsRepository.SongStatEntry entry = top.get(i);
                String t = entry.title().isBlank() ? entry.songKey() : entry.title();
                titles.add(t);
                Song matched = (entry.songKey() != null && !entry.songKey().isBlank())
                        ? catalogByKey.get(entry.songKey())
                        : null;
                if (matched == null && t != null && !t.isBlank()) {
                    matched = catalogByTitle.get(t.trim().toLowerCase(Locale.ROOT));
                }
                GmusCoverArt cover = resolveCoverArt(matched);

                String shownT = fitExactPx(t, 118, false);
                String shownA = fitExactPx(entry.author(), 66, false);
                String playsStr = SmallcapsFont.fitPx(entry.playCount() + "x", 28, false);

                // Exact column sum: 13 + 11 + 122 + 70 + 28 = 244px
                TextComponent.Builder row = Component.text();
                String rankStr = (i + 1) + ".";
                appendFixedCol(row, SmallcapsFont.mm("<yellow>" + rankStr + "</yellow>"), scPx(rankStr, false), 13);
                if (cover != null) {
                    appendFixedCol(row, MusicCoverArtRenderer.renderList8(cover), 8, 11);
                } else {
                    appendFixedCol(row, pixelIcon(ICO_SONGS, getColorFromTitle(t)), ICON_PX, 11);
                }
                appendFixedCol(row, toMM("<white>" + esc(shownT) + "</white>"), exactPx(shownT, false), 122);
                appendFixedCol(row, shownA.isEmpty() ? Component.empty() : toMM("<gray>" + esc(shownA) + "</gray>"),
                        exactPx(shownA, false), 70);
                int pPx = scPx(playsStr, false);
                if (pPx < 28) DualLineActionBarComposer.appendSpaceShift(row, 28 - pPx);
                row.append(SmallcapsFont.mm("<dark_gray>" + esc(playsStr) + "</dark_gray>"));

                Component clickable = row.build()
                        .hoverEvent(HoverEvent.showText(toMM("<white><b>" + esc(t) + "</b></white><br><gray>"
                                + lang.pick("Toistot: ", "Plays: ") + "<yellow>" + entry.playCount() + "</yellow> · "
                                + VelocityMusicStatsManager.formatDuration(entry.listenSeconds(), lang) + "</gray><br><gray>"
                                + lang.pick("Klikkaa soittaaksesi", "Click to play") + "</gray>")))
                        .clickEvent(customClick("music/play_stat/" + i));
                lines[8 + i] = new MeasuredLine(clickable, MAIN_PX);
            } else if (top.isEmpty() && i == 0) {
                String none = lang.pick("Ei vielä kuunneltuja kappaleita.", "No songs played yet.");
                lines[8] = new MeasuredLine(toMM("<gray>" + none + "</gray>"), exactPx(none, false));
            } else {
                lines[8 + i] = MeasuredLine.EMPTY;
            }
        }
        st.statSongTitles = titles;
        keyOut.append("stats:").append(s.totalSeconds()).append(':').append(s.totalPlays()).append(':').append(top.size());
        return lines;
    }

    // =====================================================================
    // Zone 3: Persistent Full-Width Bottom Player Dock (326px exact)
    // =====================================================================

    private Component buildDockSeekBar(
            Song song,
            long position,
            long duration,
            NamedTextColor barColor,
            boolean seekable,
            Language lang
    ) {
        TextComponent.Builder bar = Component.text();
        boolean canSeek = song != null && seekable && duration > 0;
        long maxSeekSec = Math.max(0L, duration - 1L);

        // Left -5s nudge (exact 9px: smallcaps « is 6px + 3px space)
        if (canSeek) {
            long back5 = Math.max(0L, position - 5L);
            Component backBtn = SmallcapsFont.text("«", position > 0 ? NamedTextColor.GRAY : NamedTextColor.DARK_GRAY)
                    .hoverEvent(HoverEvent.showText(toMM(
                            "<white><b>-5s</b></white> <dark_gray>(</dark_gray><gray>" + compactTime(back5) + "</gray><dark_gray>)</dark_gray><br><gray>"
                                    + lang.pick("Klikkaa kelataksesi taaksepäin", "Click to rewind 5 seconds") + "</gray>")))
                    .clickEvent(customClick("music/seek/" + back5));
            bar.append(backBtn);
            DualLineActionBarComposer.appendSpaceShift(bar, 3);
        } else {
            DualLineActionBarComposer.appendSpaceShift(bar, 9);
        }

        // Center 110-bar SoundCloud pixel waveform (exact 221px!)
        if (song != null && duration > 0) {
            double fraction = Math.max(0.0, Math.min(1.0, position / (double) duration));
            int knob = Math.min(DOCK_WAVEFORM_SEGMENTS - 1, (int) (fraction * DOCK_WAVEFORM_SEGMENTS));
            byte[] waveform = MusicWaveformAnalyzer.getWaveform(song, DOCK_WAVEFORM_SEGMENTS);

            for (int i = 0; i < DOCK_WAVEFORM_SEGMENTS; i++) {
                Component seg;
                if (i == knob) {
                    seg = Component.text(String.valueOf(GLYPH_PLAYHEAD))
                            .font(MUSIC_UI_FONT)
                            .color(NamedTextColor.WHITE)
                            .shadowColor(ShadowColor.none());
                } else {
                    int level = (i < waveform.length) ? Math.max(0, Math.min(7, waveform[i])) : 2;
                    TextColor segColor = i < knob ? barColor : WAVEFORM_EMPTY;
                    seg = Component.text(String.valueOf((char) (GLYPH_WAVEFORM_BASE + level)))
                            .font(MUSIC_UI_FONT)
                            .color(segColor)
                            .shadowColor(ShadowColor.none());
                }
                if (canSeek) {
                    long targetSec = (i == 0)
                            ? 0L
                            : Math.min(maxSeekSec, Math.round((i / (double) (DOCK_WAVEFORM_SEGMENTS - 1)) * duration));
                    StringBuilder tip = new StringBuilder();
                    tip.append("<white><b>").append(compactTime(targetSec)).append("</b></white>")
                            .append(" <dark_gray>/</dark_gray> <gray>").append(compactTime(duration)).append("</gray>");
                    String lyrPrev = findLyricPreview(song, targetSec);
                    if (lyrPrev != null) {
                        tip.append("<br><aqua>\"").append(esc(fitExactPx(lyrPrev, 180, false))).append("\"</aqua>");
                    }
                    tip.append("<br><gray>").append(lang.pick("Klikkaa siirtyäksesi", "Click to seek")).append("</gray>");
                    seg = seg.hoverEvent(HoverEvent.showText(toMM(tip.toString())))
                            .clickEvent(customClick("music/seek/" + targetSec));
                }
                bar.append(seg);
            }
        } else {
            // Idle flat rail (110 * 2px + 1px = exact 221px!)
            String flat = String.valueOf((char) (GLYPH_WAVEFORM_BASE + 1)).repeat(DOCK_WAVEFORM_SEGMENTS);
            bar.append(Component.text(flat)
                    .font(MUSIC_UI_FONT)
                    .color(WAVEFORM_IDLE)
                    .shadowColor(ShadowColor.none()));
            DualLineActionBarComposer.appendSpaceShift(bar, 1);
        }

        // Right +5s nudge (exact 9px: 3px space + smallcaps » is 6px)
        if (canSeek) {
            long fwd5 = Math.min(maxSeekSec, position + 5L);
            DualLineActionBarComposer.appendSpaceShift(bar, 3);
            Component fwdBtn = SmallcapsFont.text("»", position < maxSeekSec ? NamedTextColor.GRAY : NamedTextColor.DARK_GRAY)
                    .hoverEvent(HoverEvent.showText(toMM(
                            "<white><b>+5s</b></white> <dark_gray>(</dark_gray><gray>" + compactTime(fwd5) + "</gray><dark_gray>)</dark_gray><br><gray>"
                                    + lang.pick("Klikkaa kelataksesi eteenpäin", "Click to skip forward 5 seconds") + "</gray>")))
                    .clickEvent(customClick("music/seek/" + fwd5));
            bar.append(fwdBtn);
        } else {
            DualLineActionBarComposer.appendSpaceShift(bar, 9);
        }

        // Exact 61px right-aligned tabular smallcaps clock -> 9 + 247 (123 bars) + 9 + 61 = 326px exact!
        String posStr = song != null ? compactTime(position) : "0:00";
        String durStr = song != null ? compactTime(duration) : "0:00";
        String fullTime = posStr + " / " + durStr;
        int timePx = scPx(fullTime, false);
        int clockPad = Math.max(1, 61 - timePx);
        DualLineActionBarComposer.appendSpaceShift(bar, clockPad);
        bar.append(SmallcapsFont.mm((song != null ? "<white>" : "<dark_gray>") + posStr
                + (song != null ? "</white>" : "</dark_gray>")
                + "<dark_gray> / " + durStr + "</dark_gray>"));
        return bar.build();
    }

    private Component buildDockControlsBar(
            Player player,
            Song song,
            Song nextQueued,
            boolean isPersonal,
            boolean playing,
            boolean radio,
            int discFrame,
            TextColor songAccent,
            boolean liked,
            boolean auto,
            int volume,
            Language lang
    ) {
        TextComponent.Builder dock = Component.text();
        boolean hasSong = song != null;

        String dockClickTarget = !hasSong ? null : (hasLyrics(song)
                ? "music/tab/lyrics"
                : (song.getMetadata().getAlbum() != null && !song.getMetadata().getAlbum().isBlank()
                        ? "music/album_current" : null));
        Component dockSongTip = hasSong ? toMM(songInfoTooltip(song, lang)) : null;

        // ---- Left Zone (158px exact): [Cover/Disc 11px] [3px] [Title 123px] [4px] [Heart 9px] [8px group break] ----
        GmusCoverArt activeCover = hasSong ? resolveCoverArt(song) : null;
        if (activeCover != null) {
            Component miniCover = MusicCoverArtRenderer.renderDock10(activeCover)
                    .hoverEvent(HoverEvent.showText(dockSongTip));
            if (dockClickTarget != null) {
                miniCover = miniCover.clickEvent(customClick(dockClickTarget));
            }
            dock.append(miniCover);
            DualLineActionBarComposer.appendSpaceShift(dock, 1); // 10px + 1px = exact 11px matching disc
        } else {
            Component disc = Component.text(String.valueOf((char) (GLYPH_DISC_BASE + (hasSong ? discFrame : 4))))
                    .font(MUSIC_UI_FONT)
                    .color(hasSong ? (playing ? songAccent : NamedTextColor.GRAY) : MUTED_ICON)
                    .shadowColor(ShadowColor.none());
            if (hasSong) {
                disc = disc.hoverEvent(HoverEvent.showText(dockSongTip));
                if (dockClickTarget != null) {
                    disc = disc.clickEvent(customClick(dockClickTarget));
                }
            }
            dock.append(disc);
        }
        DualLineActionBarComposer.appendSpaceShift(dock, 3);

        final int dockTitlePx = 123;
        if (hasSong) {
            String rawTitle = song.getMetadata().getTitle();
            String artist = musicManager.getSongArtist(song);
            // Only append " - Artist" when enough room remains to actually show the artist cleanly
            boolean includeArtist = !artist.isBlank()
                    && (exactPx(rawTitle, false) + exactPx(" - ", false) + 20 <= dockTitlePx);
            String combined = includeArtist ? (rawTitle + " - " + artist) : rawTitle;
            String shown = fitExactPx(combined, dockTitlePx, false);
            int dashIdx = includeArtist ? shown.indexOf(" - ") : -1;
            Component infoComp;
            if (dashIdx > 0) {
                infoComp = toMM("<white>" + esc(shown.substring(0, dashIdx)) + "</white><gray>"
                        + esc(shown.substring(dashIdx)) + "</gray>");
            } else {
                infoComp = toMM("<white>" + esc(shown) + "</white>");
            }
            infoComp = infoComp.hoverEvent(HoverEvent.showText(dockSongTip));
            if (dockClickTarget != null) {
                infoComp = infoComp.clickEvent(customClick(dockClickTarget));
            }
            appendFixedCol(dock, infoComp, exactPx(shown, false), dockTitlePx);
        } else {
            String idle = radio
                    ? lang.pick("Radio odottaa...", "Radio waiting...")
                    : lang.pick("Ei soi mitään", "Nothing playing");
            appendFixedCol(dock, toMM("<gray>" + idle + "</gray>"), exactPx(idle, false), dockTitlePx);
        }

        DualLineActionBarComposer.appendSpaceShift(dock, 4);
        if (hasSong) {
            Component heart = pixelIcon(liked ? ICO_HEART_FILLED : ICO_HEART_EMPTY, liked ? HEART_RED : NamedTextColor.GRAY)
                    .hoverEvent(HoverEvent.showText(toMM(liked
                            ? lang.pick("<red>Poista suosikeista</red>", "<red>Remove from Liked</red>")
                            : lang.pick("<white>Lisää suosikkeihin</white>", "<white>Add to Liked Songs</white>"))))
                    .clickEvent(customClick("music/toggle_like"));
            dock.append(heart);
        } else {
            dock.append(pixelIcon(ICO_HEART_EMPTY, MUTED_ICON));
        }
        DualLineActionBarComposer.appendSpaceShift(dock, 8);

        // ---- Center Zone (65px exact): 🔀(9) +3 + ⏮(9) +3 + ▶/⏸(9) +3 + ⏭(9) +3 + ⏹(9) +8 ----
        Component shufBtn = pixelIcon(ICO_SHUFFLE, auto ? NamedTextColor.GREEN : NamedTextColor.GRAY)
                .hoverEvent(HoverEvent.showText(toMM("<white><b>" + lang.pick("Jatkuva toisto:", "Autoplay:") + "</b></white> " + onOff(auto, lang))))
                .clickEvent(customClick("music/toggle/auto"));
        dock.append(shufBtn);
        DualLineActionBarComposer.appendSpaceShift(dock, 3);

        Component prevBtn = pixelIcon(ICO_PREV, isPersonal ? NamedTextColor.WHITE : MUTED_ICON);
        if (isPersonal) {
            prevBtn = prevBtn.hoverEvent(HoverEvent.showText(toMM(lang.pick("<white><b>Alkuun</b></white>", "<white><b>Restart</b></white>"))))
                    .clickEvent(customClick("music/dock_restart"));
        }
        dock.append(prevBtn);
        DualLineActionBarComposer.appendSpaceShift(dock, 3);

        char ppIcon = (isPersonal && playing) ? ICO_PAUSE : ICO_PLAY;
        TextColor ppColor = !isPersonal ? MUTED_ICON : (playing ? NamedTextColor.AQUA : NamedTextColor.WHITE);
        Component ppBtn = pixelIcon(ppIcon, ppColor);
        if (isPersonal) {
            ppBtn = ppBtn.hoverEvent(HoverEvent.showText(toMM(playing
                            ? lang.pick("<white><b>Tauko</b></white>", "<white><b>Pause</b></white>")
                            : lang.pick("<white><b>Jatka</b></white>", "<white><b>Resume</b></white>"))))
                    .clickEvent(customClick("music/dock_pause"));
        }
        dock.append(ppBtn);
        DualLineActionBarComposer.appendSpaceShift(dock, 3);

        boolean canSkip = isPersonal || (radio && player.hasPermission("music.admin.radioskip"));
        Component nextBtn = pixelIcon(ICO_NEXT, canSkip ? NamedTextColor.WHITE : MUTED_ICON);
        if (canSkip) {
            StringBuilder skipTip = new StringBuilder(lang.pick("<white><b>Ohita</b></white>", "<white><b>Skip</b></white>"));
            if (nextQueued != null && nextQueued.getMetadata() != null) {
                String nTitle = nextQueued.getMetadata().getTitle();
                String nArtist = musicManager.getSongArtist(nextQueued);
                skipTip.append("<br><gray>").append(lang.pick("Seuraavaksi:", "Up next:")).append("</gray> <white>")
                        .append(esc(fitExactPx(nTitle, 160, false))).append("</white>");
                if (!nArtist.isBlank()) {
                    skipTip.append("<br><gray>").append(esc(fitExactPx(nArtist, 160, false))).append("</gray>");
                }
            } else if (isPersonal && auto) {
                skipTip.append("<br><gray>").append(lang.pick("Jatkuva toisto arpoo seuraavan", "Autoplay picks next track")).append("</gray>");
            }
            nextBtn = nextBtn.hoverEvent(HoverEvent.showText(toMM(skipTip.toString())))
                    .clickEvent(customClick("music/dock_skip"));
        }
        dock.append(nextBtn);
        DualLineActionBarComposer.appendSpaceShift(dock, 3);

        boolean anything = isPersonal || radio;
        Component stopBtn = pixelIcon(ICO_STOP, anything ? NamedTextColor.RED : MUTED_ICON);
        if (anything) {
            stopBtn = stopBtn.hoverEvent(HoverEvent.showText(toMM(lang.pick("<red><b>Lopeta</b></red>", "<red><b>Stop</b></red>"))))
                    .clickEvent(customClick("music/dock_stop"));
        }
        dock.append(stopBtn);
        DualLineActionBarComposer.appendSpaceShift(dock, 8);

        // ---- Right Zone (103px exact): 🔊(9) +4 + Slider(41) +5 + RegularSmallcapsVol(24) +11 + Lyrics(9) ----
        dock.append(pixelIcon(ICO_SPEAKER, NamedTextColor.GRAY)
                .hoverEvent(HoverEvent.showText(toMM("<gray>" + lang.pick("Äänenvoimakkuus:", "Volume:") + "</gray> <white><b>" + volume + "/10</b></white>"))));
        DualLineActionBarComposer.appendSpaceShift(dock, 4);

        for (int level = 1; level <= 10; level++) {
            if (level > 1) {
                DualLineActionBarComposer.appendSpaceShift(dock, -1);
            }
            char glyph;
            TextColor color;
            if (level == volume) {
                glyph = GLYPH_VOL_KNOB;
                color = NamedTextColor.WHITE;
            } else {
                glyph = level == 1 ? GLYPH_VOL_LEFT : (level == 10 ? GLYPH_VOL_RIGHT : GLYPH_VOL_MID);
                color = level < volume ? NamedTextColor.AQUA : VOL_RAIL_EMPTY;
            }
            dock.append(Component.text(String.valueOf(glyph))
                    .font(MUSIC_UI_FONT)
                    .color(color)
                    .shadowColor(ShadowColor.none())
                    .hoverEvent(HoverEvent.showText(toMM(
                            "<white><b>" + level + "/10</b></white><br><gray>"
                                    + lang.pick("Klikkaa asettaaksesi äänenvoimakkuuden", "Click to set volume") + "</gray>")))
                    .clickEvent(customClick("music/volume/" + level)));
        }

        DualLineActionBarComposer.appendSpaceShift(dock, 5);
        dock.append(SmallcapsFont.mm("<white>" + volume + "/10</white>"));
        if (volume < 10) {
            DualLineActionBarComposer.appendSpaceShift(dock, 5);
        }
        DualLineActionBarComposer.appendSpaceShift(dock, 11);

        boolean canLyr = hasLyrics(song);
        Component lyrBtn = pixelIcon(ICO_LYRICS, canLyr ? NamedTextColor.AQUA : MUTED_ICON);
        if (canLyr) {
            lyrBtn = lyrBtn.hoverEvent(HoverEvent.showText(toMM(lang.pick("<aqua>Avaa live-lyriikat</aqua>", "<aqua>Open live lyrics</aqua>"))))
                    .clickEvent(customClick("music/tab/lyrics"));
        }
        dock.append(lyrBtn);

        return dock.build();
    }

    // =====================================================================
    // Reusable Main-Pane Row Builders (all exact 244px)
    // =====================================================================

    private MeasuredLine buildSearchHeaderRow(PlayerUiState st, Language lang, Component rightWidget, int rightPx) {
        TextComponent.Builder row = Component.text();
        String query = st.searchQuery != null ? st.searchQuery : "";
        boolean hasQuery = !query.isEmpty();

        int maxSearchPx = rightWidget != null ? Math.max(80, MAIN_PX - rightPx - 8) : MAIN_PX;
        int curPx = 0;

        if (hasQuery) {
            String shown = fitExactPx("\"" + query + "\"", maxSearchPx - ICON_PX * 2 - 10, false);
            Component searchComp = Component.text()
                    .append(pixelIcon(ICO_SEARCH, NamedTextColor.AQUA))
                    .append(Component.text(" "))
                    .append(toMM("<aqua>" + esc(shown) + "</aqua>"))
                    .build()
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Klikkaa muokataksesi hakua</gray>", "<gray>Click to edit search</gray>"))))
                    .clickEvent(customClick("music/search_open"));
            Component clearBtn = pixelIcon(ICO_CLEAR, NamedTextColor.RED)
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<red>Tyhjennä haku</red>", "<red>Clear search</red>"))))
                    .clickEvent(customClick("music/search_clear"));
            row.append(searchComp).append(Component.text(" ")).append(clearBtn);
            curPx = ICON_PX + 4 + exactPx(shown, false) + 4 + ICON_PX;
        } else {
            String placeholder = SmallcapsFont.fitPx(
                    lang.pick("Hae kappaleita, albumeita, artisteja...", "Search songs, albums, artists..."),
                    maxSearchPx - ICON_PX - 4,
                    false
            );
            Component searchComp = Component.text()
                    .append(pixelIcon(ICO_SEARCH, NamedTextColor.GRAY))
                    .append(Component.text(" "))
                    .append(SmallcapsFont.mm("<gray>" + esc(placeholder) + "</gray>"))
                    .build()
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick(
                            "<white><b>Hae kirjastosta</b></white><br><gray>Klikkaa avataksesi hakukentän</gray>",
                            "<white><b>Search library</b></white><br><gray>Click to open search input</gray>"))))
                    .clickEvent(customClick("music/search_open"));
            row.append(searchComp);
            curPx = ICON_PX + 4 + scPx(placeholder, false);
        }

        if (rightWidget != null) {
            int pad = MAIN_PX - rightPx - curPx;
            if (pad > 0) {
                DualLineActionBarComposer.appendSpaceShift(row, pad);
            }
            row.append(rightWidget);
            return new MeasuredLine(row.build(), Math.max(MAIN_PX, curPx + rightPx));
        }
        return new MeasuredLine(row.build(), curPx);
    }

    private MeasuredLine buildFilterChipsRow(
            List<MusicRecommendationEngine.RankedChip> chips,
            GmusTagTaxonomy.FilterChip active,
            Language lang
    ) {
        TextComponent.Builder row = Component.text();
        int px = 0;
        int sepPx = scPx(" · ", false);
        for (int i = 0; i < chips.size(); i++) {
            MusicRecommendationEngine.RankedChip ranked = chips.get(i);
            GmusTagTaxonomy.FilterChip chip = ranked.chip();
            if (i > 0) {
                row.append(SmallcapsFont.mm(" <dark_gray>·</dark_gray> "));
                px += sepPx;
            }
            String lbl = chip.label(lang);
            boolean isOn = chip == active;
            Component chipComp = isOn
                    ? SmallcapsFont.mm("<aqua><u>" + lbl + "</u></aqua>")
                    : SmallcapsFont.mm("<gray>" + lbl + "</gray>");
            StringBuilder tip = new StringBuilder();
            tip.append("<white><b>").append(lbl).append("</b></white>")
                    .append(" <dark_gray>(</dark_gray><gray>")
                    .append(ranked.matchCount()).append(' ').append(lang.pick("kpl", "tracks"))
                    .append("</gray><dark_gray>)</dark_gray>");
            if (ranked.personalized()) {
                tip.append("<br><aqua>").append(lang.pick("Perustuu kuunteluhistoriaasi", "Based on your listening")).append("</aqua>");
            } else {
                tip.append("<br><gray>").append(lang.pick("Klikkaa suodattaaksesi kappaleet", "Click to filter tracks")).append("</gray>");
            }
            chipComp = chipComp
                    .hoverEvent(HoverEvent.showText(toMM(tip.toString())))
                    .clickEvent(customClick("music/filter/" + chip.id()));
            row.append(chipComp);
            px += scPx(lbl, false);
        }
        return new MeasuredLine(row.build(), px);
    }

    private MeasuredLine buildTrackRow244(Song song, boolean isCurrent, boolean activelyPlaying, Language lang, String clickKey, boolean showTagBadge) {
        String rawTitle = song.getMetadata().getTitle();
        String shownTitle = fitExactPx(rawTitle, 110, false);
        String rawArtist = musicManager.getSongArtist(song);
        String shownArtist = fitExactPx(rawArtist, 72, false);
        String durStr = SmallcapsFont.fitPx(VelocityMusicManager.songLength(song), 32, false);
        boolean lyrics = hasLyrics(song);

        TextComponent.Builder row = Component.text();
        // Col 1: Fixed 12px icon slot (pause/play on active track, 8x8 album cover or colored note otherwise)
        GmusCoverArt cover = isCurrent ? null : resolveCoverArt(song);
        if (cover != null) {
            appendFixedCol(row, MusicCoverArtRenderer.renderList8(cover), 8, 12);
        } else {
            appendFixedCol(row,
                    pixelIcon(isCurrent ? (activelyPlaying ? ICO_PAUSE : ICO_PLAY) : ICO_SONGS,
                            isCurrent ? (activelyPlaying ? NamedTextColor.AQUA : NamedTextColor.YELLOW) : getColorFromTitle(rawTitle)),
                    ICON_PX, 12);
        }
        // Col 2: Title (114px)
        appendFixedCol(row,
                toMM((isCurrent ? "<aqua>" : "<white>") + esc(shownTitle) + (isCurrent ? "</aqua>" : "</white>")),
                exactPx(shownTitle, false), 114);
        // Col 3: Artist (74px)
        appendFixedCol(row,
                shownArtist.isEmpty() ? Component.empty() : toMM("<gray>" + esc(shownArtist) + "</gray>"),
                exactPx(shownArtist, false), 74);
        // Col 4: Lyrics indicator (12px)
        if (lyrics) {
            appendFixedCol(row, pixelIcon(ICO_LYRICS, NamedTextColor.AQUA), ICON_PX, 12);
        } else {
            DualLineActionBarComposer.appendSpaceShift(row, 12);
        }
        // Col 5: Right-aligned tabular smallcaps duration (32px) -> total 12+114+74+12+32 = 244px exact!
        int durPx = scPx(durStr, false);
        if (durPx < 32) DualLineActionBarComposer.appendSpaceShift(row, 32 - durPx);
        row.append(SmallcapsFont.mm("<dark_gray>" + esc(durStr) + "</dark_gray>"));

        StringBuilder tip = new StringBuilder(songInfoTooltip(song, lang));
        if (showTagBadge) {
            String primaryTag = GmusTagTaxonomy.primaryDisplayTag(song, lang);
            if (primaryTag != null && !primaryTag.isBlank()) {
                tip.append("<br><yellow>#").append(esc(primaryTag)).append("</yellow>");
            }
        }
        tip.append("<br>").append(trackClickActionHint(isCurrent, activelyPlaying, lang));

        Component clickable = row.build()
                .hoverEvent(HoverEvent.showText(toMM(tip.toString())))
                .clickEvent(customClick(clickKey));
        return new MeasuredLine(clickable, MAIN_PX);
    }

    private MeasuredLine buildLikedTrackRow244(Song song, boolean isCurrent, boolean activelyPlaying, Language lang, int slot) {
        String rawTitle = song.getMetadata().getTitle();
        String shownTitle = fitExactPx(rawTitle, 102, false);
        String rawArtist = musicManager.getSongArtist(song);
        String shownArtist = fitExactPx(rawArtist, 68, false);
        String durStr = SmallcapsFont.fitPx(VelocityMusicManager.songLength(song), 32, false);

        TextComponent.Builder row = Component.text();
        // Col 1: Heart (clickable to unlike!) (11px)
        Component heart = pixelIcon(ICO_HEART_FILLED, HEART_RED)
                .hoverEvent(HoverEvent.showText(toMM(lang.pick("<red>Poista suosikeista</red>", "<red>Remove from Liked</red>"))))
                .clickEvent(customClick("music/unlike_slot/" + slot));
        appendFixedCol(row, heart, ICON_PX, 11);

        // Col 2..6: Clickable track body (11 + 106 + 72 + 12 + 32 = 233px -> total 244px exact!)
        TextComponent.Builder trackPart = Component.text();
        GmusCoverArt cover = isCurrent ? null : resolveCoverArt(song);
        if (cover != null) {
            appendFixedCol(trackPart, MusicCoverArtRenderer.renderList8(cover), 8, 11);
        } else {
            appendFixedCol(trackPart,
                    pixelIcon(isCurrent ? (activelyPlaying ? ICO_PAUSE : ICO_PLAY) : ICO_SONGS,
                            isCurrent ? (activelyPlaying ? NamedTextColor.AQUA : NamedTextColor.YELLOW) : getColorFromTitle(rawTitle)),
                    ICON_PX, 11);
        }
        appendFixedCol(trackPart,
                toMM((isCurrent ? "<aqua>" : "<white>") + esc(shownTitle) + (isCurrent ? "</aqua>" : "</white>")),
                exactPx(shownTitle, false), 106);
        appendFixedCol(trackPart,
                shownArtist.isEmpty() ? Component.empty() : toMM("<gray>" + esc(shownArtist) + "</gray>"),
                exactPx(shownArtist, false), 72);
        if (hasLyrics(song)) {
            appendFixedCol(trackPart, pixelIcon(ICO_LYRICS, NamedTextColor.AQUA), ICON_PX, 12);
        } else {
            DualLineActionBarComposer.appendSpaceShift(trackPart, 12);
        }
        int durPx = scPx(durStr, false);
        if (durPx < 32) DualLineActionBarComposer.appendSpaceShift(trackPart, 32 - durPx);
        trackPart.append(SmallcapsFont.mm("<dark_gray>" + esc(durStr) + "</dark_gray>"));

        String likedHint = isCurrent
                ? trackClickActionHint(true, activelyPlaying, lang)
                : "<gray>" + lang.pick("Klikkaa soittaaksesi suosikeista", "Click to play from Liked") + "</gray>";
        row.append(trackPart.build()
                .hoverEvent(HoverEvent.showText(toMM(songInfoTooltip(song, lang) + "<br>" + likedHint)))
                .clickEvent(customClick("music/play_liked/" + slot)));

        return new MeasuredLine(row.build(), MAIN_PX);
    }

    private static String trackClickActionHint(boolean isCurrent, boolean activelyPlaying, Language lang) {
        if (!isCurrent) {
            return "<gray>" + lang.pick("Klikkaa soittaaksesi", "Click to play") + "</gray>";
        }
        return activelyPlaying
                ? "<aqua>" + lang.pick("Soi nyt", "Playing now") + "</aqua><br><gray>"
                        + lang.pick("Klikkaa laittaaksesi tauolle", "Click to pause") + "</gray>"
                : "<yellow>" + lang.pick("Tauolla", "Paused") + "</yellow><br><gray>"
                        + lang.pick("Klikkaa jatkaaksesi toistoa", "Click to resume") + "</gray>";
    }

    private static char bucketLetter(String raw) {
        if (raw == null || raw.isBlank()) return '#';
        String trimmed = raw.trim();
        String norm = Normalizer.normalize(trimmed, Normalizer.Form.NFD);
        for (int i = 0; i < norm.length(); i++) {
            char c = norm.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            char upper = Character.toUpperCase(c);
            if (upper >= 'A' && upper <= 'Z') {
                return upper;
            }
            return '#';
        }
        return '#';
    }

    private MeasuredLine buildSongsQuickJumpRow(
            List<Song> baseSongs,
            List<Song> pageSlice,
            int page,
            int totalPages,
            MusicSorting sort,
            char activeLetter,
            Language lang
    ) {
        if (sort == MusicSorting.ALPHABETICAL || sort == MusicSorting.ARTIST) {
            int[] letterCounts = new int[AZ_LETTERS.length()];
            for (Song s : baseSongs) {
                String keyText = (sort == MusicSorting.ARTIST) ? musicManager.getSongArtist(s) : s.getMetadata().getTitle();
                char b = bucketLetter(keyText);
                int idx = (b == '#') ? 0 : (1 + (b - 'A'));
                if (idx >= 0 && idx < letterCounts.length) {
                    letterCounts[idx]++;
                }
            }

            boolean[] visibleOnPage = new boolean[AZ_LETTERS.length()];
            if (activeLetter == 0) {
                for (Song s : pageSlice) {
                    String keyText = (sort == MusicSorting.ARTIST) ? musicManager.getSongArtist(s) : s.getMetadata().getTitle();
                    char b = bucketLetter(keyText);
                    int idx = (b == '#') ? 0 : (1 + (b - 'A'));
                    if (idx >= 0 && idx < visibleOnPage.length) {
                        visibleOnPage[idx] = true;
                    }
                }
            }

            // Compact 27-item (# A-Z) smallcaps strip with exact 3px gaps -> 216px <= 244px exact!
            TextComponent.Builder az = Component.text();
            int px = 0;
            for (int i = 0; i < AZ_LETTERS.length(); i++) {
                if (i > 0) {
                    DualLineActionBarComposer.appendSpaceShift(az, 3);
                    px += 3;
                }
                char letter = AZ_LETTERS.charAt(i);
                int count = letterCounts[i];
                String routeSuffix = (letter == '#') ? "num" : String.valueOf(Character.toLowerCase(letter));
                if (count == 0 && letter != activeLetter) {
                    az.append(SmallcapsFont.text(String.valueOf(letter), DISABLED_LETTER).shadowColor(ShadowColor.none()));
                } else if (letter == activeLetter) {
                    az.append(SmallcapsFont.mm("<yellow><u>" + letter + "</u></yellow>")
                            .hoverEvent(HoverEvent.showText(toMM("<yellow><b>" + letter + "</b></yellow> <gray>("
                                    + count + " " + lang.pick("kpl", "tracks") + ")</gray><br><gray>"
                                    + lang.pick("Klikkaa poistaaksesi suodattimen", "Click to clear letter filter") + "</gray>")))
                            .clickEvent(customClick("music/songs_letter/" + routeSuffix)));
                } else {
                    String colorTag = visibleOnPage[i] ? "white" : "gray";
                    az.append(SmallcapsFont.mm("<" + colorTag + ">" + letter + "</" + colorTag + ">")
                            .hoverEvent(HoverEvent.showText(toMM("<white><b>" + letter + "</b></white> <gray>("
                                    + count + " " + lang.pick("kpl", "tracks") + ")</gray><br><gray>"
                                    + lang.pick("Klikkaa suodattaaksesi", "Click to filter by ")
                                    + (lang == Language.EN ? letter : "") + "</gray>")))
                            .clickEvent(customClick("music/songs_letter/" + routeSuffix)));
                }
                px += scPx(String.valueOf(letter), false);
            }
            return new MeasuredLine(az.build(), px);
        }

        // Fixed page milestone landmarks (0px shift across all pages, crisp smallcaps)
        List<Integer> milestones = new ArrayList<>();
        if (totalPages <= 9) {
            for (int p = 0; p < totalPages; p++) milestones.add(p);
        } else {
            int count = 9;
            for (int i = 0; i < count; i++) {
                int p = (int) Math.round(i * (double) (totalPages - 1) / (count - 1));
                if (milestones.isEmpty() || milestones.get(milestones.size() - 1) != p) {
                    milestones.add(p);
                }
            }
        }
        int activeIdx = 0;
        for (int i = 0; i < milestones.size(); i++) {
            if (milestones.get(i) <= page) activeIdx = i;
        }
        TextComponent.Builder row = Component.text();
        int px = 0;
        for (int i = 0; i < milestones.size(); i++) {
            if (i > 0) {
                DualLineActionBarComposer.appendSpaceShift(row, 10);
                px += 10;
            }
            int p = milestones.get(i);
            String num = String.valueOf(p + 1);
            if (p == page) {
                row.append(SmallcapsFont.mm("<yellow><u>" + num + "</u></yellow>"));
            } else {
                String tag = (i == activeIdx) ? "white" : "gray";
                row.append(SmallcapsFont.mm("<" + tag + ">" + num + "</" + tag + ">")
                        .hoverEvent(HoverEvent.showText(toMM("<gray>" + lang.pick("Sivu", "Page") + " <white><b>" + num + "</b></white></gray>")))
                        .clickEvent(customClick("music/songs_page/" + p)));
            }
            px += scPx(num, false);
        }
        return new MeasuredLine(row.build(), px);
    }

    private MeasuredLine buildPaneFooterRow(int page, int totalPages, String keyPrefix, String rightMeta, Language lang) {
        TextComponent.Builder p = Component.text();
        boolean canPrev = page > 0;
        boolean canNext = page + 1 < totalPages;
        int jumpBack = Math.max(0, page - 5);
        int jumpFwd = Math.min(totalPages - 1, page + 5);

        Component fastBack = SmallcapsFont.mm(canPrev ? "<gray>«</gray>" : "<dark_gray>«</dark_gray>");
        Component prev = SmallcapsFont.mm(canPrev ? "<green><</green>" : "<dark_gray><</dark_gray>");
        Component next = SmallcapsFont.mm(canNext ? "<green>></green>" : "<dark_gray>></dark_gray>");
        Component fastFwd = SmallcapsFont.mm(canNext ? "<gray>»</gray>" : "<dark_gray>»</dark_gray>");

        if (canPrev) {
            fastBack = fastBack.clickEvent(customClick(keyPrefix + jumpBack))
                    .hoverEvent(HoverEvent.showText(toMM("<gray>" + lang.pick("Sivu", "Page") + " " + (jumpBack + 1) + "</gray>")));
            prev = prev.clickEvent(customClick(keyPrefix + (page - 1)))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Edellinen sivu</gray>", "<gray>Previous page</gray>"))));
        }
        if (canNext) {
            next = next.clickEvent(customClick(keyPrefix + (page + 1)))
                    .hoverEvent(HoverEvent.showText(toMM(lang.pick("<gray>Seuraava sivu</gray>", "<gray>Next page</gray>"))));
            fastFwd = fastFwd.clickEvent(customClick(keyPrefix + jumpFwd))
                    .hoverEvent(HoverEvent.showText(toMM("<gray>" + lang.pick("Sivu", "Page") + " " + (jumpFwd + 1) + "</gray>")));
        }

        String pageStr = String.valueOf(page + 1);
        String totalStr = String.valueOf(totalPages);
        int missingDigits = Math.max(0, totalStr.length() - pageStr.length());

        // Exact regular smallcaps spacing: « (6) + 6 + < (4) + 6 + digits(5*n) + /(4) + total(5*n) + 6 + > (4) + 6 + » (6)
        p.append(fastBack);
        DualLineActionBarComposer.appendSpaceShift(p, 6);
        p.append(prev);
        DualLineActionBarComposer.appendSpaceShift(p, 6);
        if (missingDigits > 0) {
            DualLineActionBarComposer.appendSpaceShift(p, missingDigits * 5);
        }
        p.append(SmallcapsFont.mm("<yellow>" + pageStr + "</yellow><dark_gray>/</dark_gray><gray>" + totalStr + "</gray>"));
        DualLineActionBarComposer.appendSpaceShift(p, 6);
        p.append(next);
        DualLineActionBarComposer.appendSpaceShift(p, 6);
        p.append(fastFwd);

        int pagerPx = scPx("«", false) + 6 + scPx("<", false) + 6
                + (totalStr.length() * 5) + scPx("/" + totalStr, false)
                + 6 + scPx(">", false) + 6 + scPx("»", false);

        if (rightMeta != null && !rightMeta.isBlank()) {
            int maxMetaPx = Math.max(0, MAIN_PX - pagerPx - 4);
            String shownMeta = SmallcapsFont.fitPx(rightMeta, maxMetaPx, false);
            if (!shownMeta.isEmpty()) {
                int metaPx = scPx(shownMeta, false);
                int pad = MAIN_PX - metaPx - pagerPx;
                if (pad > 0) {
                    DualLineActionBarComposer.appendSpaceShift(p, pad);
                }
                p.append(SmallcapsFont.mm("<dark_gray>" + esc(shownMeta) + "</dark_gray>"));
                return new MeasuredLine(p.build(), MAIN_PX);
            }
        }
        return new MeasuredLine(p.build(), pagerPx);
    }

    // =====================================================================
    // Data Helpers (Filtering, Listen Again, Liked Songs)
    // =====================================================================

    private List<Song> filterSongs(List<Song> songs, GmusTagTaxonomy.FilterChip chip, String query) {
        String q = query != null ? query.trim().toLowerCase(Locale.ROOT) : "";
        boolean hasChip = chip != null && chip != GmusTagTaxonomy.FilterChip.ALL;
        if (!hasChip && q.isEmpty()) {
            return songs;
        }
        List<Song> out = new ArrayList<>();
        for (Song song : songs) {
            if (hasChip && !GmusTagTaxonomy.matchesChip(song, chip)) {
                continue;
            }
            if (!q.isEmpty() && !matchesSearch(song, q)) {
                continue;
            }
            out.add(song);
        }
        return out;
    }

    private boolean matchesSearch(Song song, String qLower) {
        String title = song.getMetadata().getTitle();
        if (title != null && title.toLowerCase(Locale.ROOT).contains(qLower)) return true;
        String artist = musicManager.getSongArtist(song);
        if (artist != null && artist.toLowerCase(Locale.ROOT).contains(qLower)) return true;
        String album = song.getMetadata().getAlbum();
        if (album != null && album.toLowerCase(Locale.ROOT).contains(qLower)) return true;
        for (String tag : GmusTagTaxonomy.extractNormalizedTags(song)) {
            if (tag.contains(qLower)) return true;
        }
        return false;
    }

    private List<Song> buildListenAgainPool(
            List<Song> catalog,
            MusicRecommendationEngine.TasteContext taste,
            GmusTagTaxonomy.FilterChip chip
    ) {
        Map<String, Song> byKey = new HashMap<>(catalog.size() * 2);
        for (Song s : catalog) {
            String k = MusicRecommendationEngine.canonicalSongKey(s);
            if (!k.isEmpty()) byKey.putIfAbsent(k, s);
        }
        Set<Song> pool = new LinkedHashSet<>();
        if (taste != null) {
            for (String rk : taste.recentKeys()) {
                Song s = byKey.get(rk);
                if (s != null && GmusTagTaxonomy.matchesChip(s, chip)) pool.add(s);
            }
            for (String lk : taste.likedKeys()) {
                Song s = byKey.get(lk);
                if (s != null && GmusTagTaxonomy.matchesChip(s, chip)) pool.add(s);
            }
        }
        // Pad up to 16 cards with catalog tracks (preferring lyric/gmus tracks) so Home always looks vibrant
        if (pool.size() < 16) {
            for (Song s : catalog) {
                if (pool.size() >= 16) break;
                if (GmusTagTaxonomy.matchesChip(s, chip) && hasLyrics(s)) {
                    pool.add(s);
                }
            }
            for (Song s : catalog) {
                if (pool.size() >= 16) break;
                if (GmusTagTaxonomy.matchesChip(s, chip)) {
                    pool.add(s);
                }
            }
        }
        return new ArrayList<>(pool);
    }

    private List<Song> resolveLikedSongs(UUID uuid) {
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
        if (statsMgr == null) return List.of();
        List<String> keys = statsMgr.getLikedSongKeys(uuid);
        if (keys.isEmpty()) return List.of();

        Map<String, Song> byKey = new HashMap<>();
        for (Song s : musicManager.getSongs()) {
            String k = MusicRecommendationEngine.canonicalSongKey(s);
            if (!k.isEmpty()) byKey.putIfAbsent(k, s);
        }
        List<Song> out = new ArrayList<>(keys.size());
        for (String key : keys) {
            Song s = byKey.get(key);
            if (s != null) out.add(s);
        }
        return out;
    }

    private int getLikedSongsCount(UUID uuid) {
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
        return statsMgr != null ? statsMgr.getLikedSongKeys(uuid).size() : 0;
    }

    private boolean isSongLiked(UUID uuid, Song song) {
        VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
        return statsMgr != null && statsMgr.isLiked(uuid, song);
    }

    // =====================================================================
    // Standalone Other-Player Stats Lookup (/music stats <player>)
    // =====================================================================

    public void showPlayerStats(Player viewer, String targetName) {
        if (viewer == null || targetName == null || targetName.isBlank()) return;
        if (viewer.getUsername().equalsIgnoreCase(targetName.trim())) {
            showPersonalStats(viewer);
            return;
        }
        stopHub(viewer);
        Language lang = GahvilaLang.get(viewer.getUniqueId());
        VelocityMusicStatsManager statsManager = musicManager.getStatsManager();
        if (statsManager == null) {
            viewer.sendMessage(toMM(lang.pick("<red>Musiikkitilastot eivät ole käytettävissä.</red>", "<red>Music stats are currently unavailable.</red>")));
            return;
        }
        statsManager.loadStatsByUsernameAsync(targetName.trim()).thenAccept(opt -> {
            if (!viewer.isActive()) return;
            if (opt.isEmpty()) {
                viewer.sendMessage(toMM(lang.pick(
                        "<red>Pelaajan <yellow>" + esc(targetName.trim()) + "</yellow> tilastoja ei löytynyt.</red>",
                        "<red>No music stats found for <yellow>" + esc(targetName.trim()) + "</yellow>.</red>")));
                return;
            }
            sendSilently(viewer, buildOtherPlayerStatsDialog(viewer, opt.get()));
        });
    }

    private Dialog buildOtherPlayerStatsDialog(Player viewer, MusicStatsRepository.PlayerMusicStatsView view) {
        Language lang = GahvilaLang.get(viewer.getUniqueId());
        MusicStatsRepository.PlayerMusicStats s = view.summary();
        int catalogSize = Math.max(0, musicManager.getSongs().size());
        int unique = Math.min(s.uniqueSongs(), catalogSize > 0 ? catalogSize : s.uniqueSongs());
        int activeStreak = VelocityMusicStatsManager.getEffectiveCurrentStreak(s.currentStreak(), s.lastListenDay());
        String dayUnit = lang.pick(" pv", " d");

        List<DialogBody> bodies = new ArrayList<>();
        bodies.add(plainBody(lang.pick("Kuunteluaika: ", "Listening time: ") + "<yellow>" + VelocityMusicStatsManager.formatDuration(s.totalSeconds(), lang) + "</yellow>"));
        bodies.add(plainBody(lang.pick("Toistot: ", "Plays: ") + "<yellow>" + s.totalPlays() + "</yellow> <dark_gray>|</dark_gray> "
                + lang.pick("Löydetyt: ", "Discovered: ") + "<yellow>" + unique + "</yellow><dark_gray>/</dark_gray><yellow>" + catalogSize + "</yellow>"));
        bodies.add(plainBody(lang.pick("Kuunteluputki: ", "Streak: ") + "<yellow>" + activeStreak + dayUnit + "</yellow> <dark_gray>(</dark_gray><gray>"
                + lang.pick("ennätys", "best") + "</gray> <yellow>" + s.bestStreak() + dayUnit + "</yellow><dark_gray>)</dark_gray>"));
        bodies.add(plainBody(DIVIDER_MM));

        List<ActionButton> buttons = new ArrayList<>();
        int rank = 1;
        for (MusicStatsRepository.SongStatEntry entry : view.topSongs()) {
            String t = entry.title().isBlank() ? entry.songKey() : entry.title();
            buttons.add(createButton(
                    toMM("<yellow>" + (rank++) + ".</yellow> <u>" + esc(fitExactPx(t, 120, false)) + "</u>"),
                    toMM(esc(t) + "<br><gray>" + lang.pick("Toistot:", "Plays:") + "</gray> <yellow>" + entry.playCount() + "</yellow>"),
                    EXIT_WIDTH,
                    "/music click play_stats " + t
            ));
        }
        Component title = toMM(lang.pick("<b>Musiikki | Tilastot</b>", "<b>Music | Stats</b>")
                + " <dark_gray>(<yellow>" + esc(s.username().isBlank() ? lang.pick("Pelaaja", "Player") : s.username()) + "</yellow><dark_gray>)</dark_gray>");
        ActionButton exitBtn = createButton(GahvilaLang.mm(lang, LangKey.UI_MAIN_MENU), Component.empty(), EXIT_WIDTH, "/music click hub");
        return buttons.isEmpty()
                ? new NoticeDialog(new CommonDialogData(title, Component.empty(), true, false, DialogAction.NONE, bodies, Collections.emptyList()), exitBtn)
                : multiAction(title, bodies, buttons, exitBtn, 1);
    }

    // =====================================================================
    // Closing & Low-Level Helpers
    // =====================================================================

    public void close(Player player) {
        close(player, null);
    }

    void close(Player player, HubSession closingSession) {
        if (player == null) return;
        HubSession removed = activeSessions.remove(player.getUniqueId());
        if (removed != null) {
            removed.closed = true;
        }
        if (closingSession != null) {
            closingSession.closed = true;
            synchronized (closingSession) {
                // barrier: wait for any in-flight ShowDialog to finish so ClearDialog is always sent last
            }
        }
        if (removed != null && removed != closingSession) {
            synchronized (removed) {
                // barrier
            }
        }
        VelocityDialogHelper.closeDialog(player);
    }

    private static Component buildDesktopAppBackdrop(TextColor accentColor) {
        TextComponent.Builder b = Component.text();
        b.append(Component.text(String.valueOf(GLYPH_APP_LEFT))
                .font(MUSIC_UI_FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()));
        DualLineActionBarComposer.appendSpaceShift(b, -1);
        b.append(Component.text(String.valueOf(GLYPH_APP_RIGHT))
                .font(MUSIC_UI_FONT).color(NamedTextColor.WHITE).shadowColor(ShadowColor.none()));
        DualLineActionBarComposer.appendSpaceShift(b, -APP_PANEL_ADVANCE_PX);
        b.append(Component.text(String.valueOf(GLYPH_APP_ACCENT_LEFT))
                .font(MUSIC_UI_FONT).color(accentColor).shadowColor(ShadowColor.none()));
        DualLineActionBarComposer.appendSpaceShift(b, -1);
        b.append(Component.text(String.valueOf(GLYPH_APP_ACCENT_RIGHT))
                .font(MUSIC_UI_FONT).color(accentColor).shadowColor(ShadowColor.none()));
        // Trim trailing +1px glyph spacing so Line 0 advance == exact 340px (even!) matching (340 - 326)/2 = 7.0px
        DualLineActionBarComposer.appendSpaceShift(b, -1);
        return b.build();
    }

    private static MeasuredLine buildMainPaneDivider() {
        // Each 122px divider glyph has 123px advance: 123 - 2 + 123 = exact 244px (MAIN_PX)!
        TextComponent.Builder b = Component.text();
        b.append(Component.text(String.valueOf(GLYPH_MAIN_DIVIDER))
                .font(MUSIC_UI_FONT).color(DIVIDER_COLOR).shadowColor(ShadowColor.none()));
        DualLineActionBarComposer.appendSpaceShift(b, -2);
        b.append(Component.text(String.valueOf(GLYPH_MAIN_DIVIDER))
                .font(MUSIC_UI_FONT).color(DIVIDER_COLOR).shadowColor(ShadowColor.none()));
        return new MeasuredLine(b.build(), MAIN_PX);
    }

    private static Component buildMiniEq(int[] levels, TextColor color) {
        TextComponent.Builder b = Component.text();
        for (int lv : levels) {
            int clamped = Math.max(0, Math.min(7, lv));
            b.append(Component.text(String.valueOf((char) (GLYPH_EQ_BASE + clamped)))
                    .font(MUSIC_UI_FONT).color(color).shadowColor(ShadowColor.none()));
        }
        return b.build();
    }

    private static Component pixelIcon(char glyph, TextColor color) {
        return Component.text(String.valueOf(glyph))
                .font(MUSIC_UI_FONT)
                .color(color)
                .shadowColor(ShadowColor.none());
    }

    private static ClickEvent customClick(String path) {
        return ClickEvent.custom(Key.key(VelocityDialogHelper.NAMESPACE, path));
    }

    private static void appendFixedCol(TextComponent.Builder row, Component comp, int actualPx, int targetPx) {
        row.append(comp);
        if (actualPx < targetPx) {
            DualLineActionBarComposer.appendSpaceShift(row, targetPx - actualPx);
        }
    }

    private static int exactPx(String text, boolean bold) {
        return DualLineActionBarComposer.defaultFontStringPx(text, bold);
    }

    private static int scPx(String text, boolean bold) {
        return SmallcapsFont.stringPx(text, bold);
    }

    private static String fitExactPx(String text, int maxPx, boolean bold) {
        if (text == null || text.isEmpty()) return "";
        String t = text.trim();
        if (exactPx(t, bold) <= maxPx) {
            return t;
        }
        int ellipsisPx = exactPx("...", bold);
        int px = 0;
        int end = 0;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            int w = DualLineActionBarComposer.defaultFontCodePointPx(cp) + (bold ? 1 : 0);
            if (px + w + ellipsisPx > maxPx) break;
            px += w;
            i += Character.charCount(cp);
            end = i;
        }
        String prefix = SmallcapsFont.trimTrailingDelimiters(t.substring(0, end));
        return (prefix.isEmpty() ? t.substring(0, end).trim() : prefix) + "...";
    }

    private String songInfoTooltip(Song song, Language lang) {
        String title = song.getMetadata().getTitle();
        String artist = musicManager.getSongArtist(song);
        String album = song.getMetadata().getAlbum() != null ? song.getMetadata().getAlbum().trim() : "";
        String fraction = album.isBlank() ? "" : musicManager.formatAlbumTrackFraction(song);

        StringBuilder sb = new StringBuilder();
        sb.append("<white><b>").append(esc(title)).append("</b></white>");
        if (!artist.isBlank()) {
            sb.append("<br><gray>").append(esc(artist)).append("</gray>");
        }
        if (!album.isBlank()) {
            sb.append("<br><gray>").append(esc(album)).append("</gray>");
            if (!fraction.isEmpty()) {
                sb.append(" <dark_gray>#").append(fraction).append("</dark_gray>");
            }
        }
        sb.append("<br><gray>").append(lang.pick("Pituus:", "Length:")).append("</gray> <white><b>")
                .append(VelocityMusicManager.songLength(song)).append("</b></white>");
        if (hasLyrics(song)) {
            sb.append(" <dark_gray>•</dark_gray> <aqua>").append(lang.pick("Lyriikat", "Lyrics")).append("</aqua>");
        }
        return sb.toString();
    }

    private String buildAlbumTooltip(SongCatalog.AlbumInfo album, Language lang) {
        StringBuilder tip = new StringBuilder();
        tip.append("<white><b>").append(esc(album.name())).append("</b></white>");
        if (!album.primaryArtist().isBlank()) {
            tip.append("<br><gray>").append(esc(album.primaryArtist())).append("</gray>");
        }
        tip.append("<br><gray>").append(album.trackCount()).append(" ").append(lang.pick("kappaletta", "tracks")).append(" • ")
                .append(album.formattedTotalDuration()).append("</gray>");
        if (album.hasLyrics()) {
            tip.append(" <dark_gray>•</dark_gray> <aqua>").append(lang.pick("Lyriikat", "Lyrics")).append("</aqua>");
        }
        List<Song> tracks = album.tracks();
        int previewCount = Math.min(5, tracks.size());
        if (previewCount > 0) {
            tip.append("<br>");
            for (int t = 0; t < previewCount; t++) {
                Song s = tracks.get(t);
                int num = album.displayTrackNumber(s);
                tip.append("<br><dark_gray>#").append(num).append("</dark_gray> <gray>")
                        .append(esc(SongCatalog.truncateText(s.getMetadata().getTitle(), 32)))
                        .append("</gray> <dark_gray>(").append(VelocityMusicManager.songLength(s)).append(")</dark_gray>");
            }
            if (tracks.size() > previewCount) {
                tip.append("<br><dark_gray>").append(lang.pick("... ja +", "... and +"))
                        .append(tracks.size() - previewCount).append(lang.pick(" muuta", " more")).append("</dark_gray>");
            }
        }
        return tip.toString();
    }

    private static String findLyricPreview(Song song, long targetSeconds) {
        if (!hasLyrics(song)) return null;
        GmusTimelineData data = song.getTimelineData();
        long targetUs = targetSeconds * 1_000_000L;
        int idx = data.findLatestLyricIndexAt(targetUs);
        if (idx >= 0) {
            long endUs = data.getLyricLineEndUs(idx);
            if (targetUs <= endUs + 500_000L) {
                GmusLyricLine line = data.lyrics().get(idx);
                if (line.text() != null && !line.text().isBlank()) {
                    return line.text().trim();
                }
            }
        }
        int nextIdx = idx + 1;
        if (nextIdx >= 0 && nextIdx < data.lyrics().size()) {
            GmusLyricLine nextLine = data.lyrics().get(nextIdx);
            if (nextLine.timeUs() - targetUs <= 3_000_000L
                    && nextLine.text() != null && !nextLine.text().isBlank()) {
                return nextLine.text().trim();
            }
        }
        return null;
    }

    private boolean checkPack(Player player) {
        if (!musicManager.isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    PACK_REQUIRED_MM,
                    "Gahvila pack is not enabled. Enable it with <yellow>/profile</yellow>.")));
            return false;
        }
        return true;
    }

    private static MultiActionDialog multiAction(Component title, List<DialogBody> body, List<ActionButton> buttons, ActionButton exitButton, int columns) {
        CommonDialogData commonData = new CommonDialogData(
                title, Component.empty(), true, false, DialogAction.NONE, body, Collections.emptyList());
        return new MultiActionDialog(commonData, buttons, exitButton, columns);
    }

    private static void send(Player player, Dialog dialog) {
        WrapperPlayServerShowDialog packet = new WrapperPlayServerShowDialog(dialog);
        packet.setServerVersion(ServerVersion.V_26_3);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, packet);
    }

    private static void sendSilently(Player player, Dialog dialog) {
        WrapperPlayServerShowDialog packet = new WrapperPlayServerShowDialog(dialog);
        packet.setServerVersion(ServerVersion.V_26_3);
        PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, packet);
    }

    private static ActionButton createButton(Component label, Component tooltip, int width, String command) {
        CommonButtonData btnData = new CommonButtonData(label, tooltip, width);
        StaticAction action = new StaticAction(new RunCommandClickEvent(command));
        return new ActionButton(btnData, action);
    }

    private static DialogBody plainBody(String mm) {
        return new PlainMessageDialogBody(new PlainMessage(toMM(mm), 300));
    }

    private static String esc(String text) {
        return VelocityMusicManager.escapeMm(text);
    }

    private static boolean hasLyrics(Song song) {
        return song != null
                && song.isTimelineSong()
                && song.getTimelineData() != null
                && song.getTimelineData().hasLyrics();
    }

    private static String onOff(boolean value, Language lang) {
        return value
                ? lang.pick("<green>päällä</green>", "<green>on</green>")
                : lang.pick("<red>pois päältä</red>", "<red>off</red>");
    }

    private static String compactTime(long seconds) {
        long s = Math.max(0, seconds);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) {
            return h + ":" + (m < 10 ? "0" : "") + m + ":" + (sec < 10 ? "0" : "") + sec;
        }
        return m + ":" + (sec < 10 ? "0" : "") + sec;
    }

    private GmusCoverArt resolveCoverArt(Song song) {
        if (song == null || song.getMetadata() == null) {
            return null;
        }
        GmusCoverArt direct = song.getMetadata().getCoverArt();
        if (direct != null) {
            return direct;
        }
        return resolveAlbumCoverArt(musicManager.getAlbumForSong(song));
    }

    private GmusCoverArt resolveAlbumCoverArt(SongCatalog.AlbumInfo album) {
        if (album == null) {
            return null;
        }
        for (Song sibling : album.tracks()) {
            if (sibling != null && sibling.getMetadata() != null && sibling.getMetadata().getCoverArt() != null) {
                return sibling.getMetadata().getCoverArt();
            }
        }
        return null;
    }

    private TextColor getSongAccentColor(Song song) {
        GmusCoverArt cover = resolveCoverArt(song);
        if (cover != null) {
            return TextColor.color(cover.accentRgb());
        }
        String title = (song != null && song.getMetadata() != null) ? song.getMetadata().getTitle() : "";
        return getColorFromTitle(title);
    }

    private TextColor getColorFromTitle(String title) {
        int hash = title.hashCode();
        float hue = (hash & 0xFFFFFFF) / (float) 0xFFFFFFF;
        Color color = Color.getHSBColor(hue, 1.0f, 1.0f);
        return TextColor.color(color.getRed(), color.getGreen(), color.getBlue());
    }
}
