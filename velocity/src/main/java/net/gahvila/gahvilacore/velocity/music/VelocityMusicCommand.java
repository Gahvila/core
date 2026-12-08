package net.gahvila.gahvilacore.velocity.music;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.nbt.NBT;
import com.github.retrooper.packetevents.protocol.nbt.NBTCompound;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommand;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientChatCommandUnsigned;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCustomClickAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.LiteralMessage;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.music.GmusTagTaxonomy;
import net.gahvila.gahvilacore.music.MusicLyricsMode;
import net.gahvila.gahvilacore.music.MusicSorting;
import net.gahvila.gahvilacore.music.SongCatalog;
import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.dialog.VelocityDialogHelper;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityMusicCommand extends PacketListenerAbstract {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityMusicManager musicManager;
    private final VelocityMusicDialogMenu dialogMenu;

    public VelocityMusicCommand(GahvilaCoreVelocity plugin, ProxyServer server, VelocityMusicManager musicManager, VelocityMusicDialogMenu dialogMenu) {
        super(PacketListenerPriority.HIGH);
        this.plugin = plugin;
        this.server = server;
        this.musicManager = musicManager;
        this.dialogMenu = dialogMenu;
    }

    private boolean isPackEnabled(Player player) {
        return musicManager.isPackEnabled(player.getUniqueId());
    }

    private void sendPackRequiredMessage(Player player) {
        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                "<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>",
                "<red>You don't have the Gahvila pack enabled. Enable it in profile settings (<yellow>/profile</yellow>) to listen to music.</red>")));
    }

    public void register() {
        CommandManager cmdMgr = server.getCommandManager();
        LiteralCommandNode<CommandSource> node = createCommandNode();
        cmdMgr.register(cmdMgr.metaBuilder("music").build(), new BrigadierCommand(node));
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }

    // ------------------------------------------------------------------
    // Live hub: detect when the hub is no longer on screen so the
    // auto-refresh never re-opens a menu the player already left.
    // ------------------------------------------------------------------

    /** Client-side signals that can only happen when no dialog is open. */
    private void detectHubClosedByInput(PacketReceiveEvent event, PacketTypeCommon type) {
        if (event.getUser() == null) return;
        UUID uuid = event.getUser().getUUID();
        if (!dialogMenu.hasHubOpen(uuid)) return;

        if (type == PacketType.Play.Client.PLAYER_ROTATION
                || type == PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION
                || type == PacketType.Play.Client.ANIMATION
                || type == PacketType.Play.Client.PLAYER_DIGGING
                || type == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT
                || type == PacketType.Play.Client.USE_ITEM
                || type == PacketType.Play.Client.INTERACT_ENTITY
                || type == PacketType.Play.Client.HELD_ITEM_CHANGE
                || type == PacketType.Play.Client.CHAT_MESSAGE
                || type == PacketType.Play.Client.CLICK_WINDOW
                || type == PacketType.Play.Client.CLOSE_WINDOW) {
            dialogMenu.onHubCloseSignal(uuid, true);
        } else if (type == PacketType.Play.Client.PLAYER_INPUT) {
            try {
                WrapperPlayClientPlayerInput input = new WrapperPlayClientPlayerInput(event);
                // Movement keys are always released while a screen is open.
                // (Sneak/sprint are ignored because of toggle-sneak/sprint.)
                if (input.isForward() || input.isBackward() || input.isLeft() || input.isRight() || input.isJump()) {
                    dialogMenu.onHubCloseSignal(uuid, true);
                }
            } catch (Exception ignored) {}
        }
    }

    /** Server-side signals that replace whatever screen the player had open. */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!dialogMenu.hasAnyHubOpen()) return;
        if (event.getUser() == null) return;
        UUID uuid = event.getUser().getUUID();
        if (!dialogMenu.hasHubOpen(uuid)) return;

        var type = event.getPacketType();
        // The hub itself is sent silently, so any dialog seen here is a different screen.
        if (type == PacketType.Play.Server.SHOW_DIALOG
                || type == PacketType.Play.Server.CLEAR_DIALOG
                || type == PacketType.Play.Server.OPEN_WINDOW
                || type == PacketType.Play.Server.OPEN_HORSE_WINDOW
                || type == PacketType.Play.Server.OPEN_BOOK
                || type == PacketType.Play.Server.OPEN_SIGN_EDITOR
                || type == PacketType.Play.Server.JOIN_GAME
                || type == PacketType.Play.Server.RESPAWN
                || type == PacketType.Play.Server.CONFIGURATION_START
                || type == PacketType.Play.Server.DEATH_COMBAT_EVENT) {
            dialogMenu.onHubCloseSignal(uuid, false);
        }
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        var type = event.getPacketType();
        if (dialogMenu.hasAnyHubOpen()) {
            detectHubClosedByInput(event, type);
        }
        if (type == PacketType.Play.Client.CHAT_COMMAND) {
            try {
                WrapperPlayClientChatCommand wrapper = new WrapperPlayClientChatCommand(event);
                handleInboundCommand(event, wrapper.getCommand());
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CHAT_COMMAND_UNSIGNED) {
            try {
                WrapperPlayClientChatCommandUnsigned wrapper = new WrapperPlayClientChatCommandUnsigned(event);
                handleInboundCommand(event, wrapper.getCommand());
            } catch (Exception ignored) {}
        } else if (type == PacketType.Play.Client.CUSTOM_CLICK_ACTION) {
            try {
                WrapperPlayClientCustomClickAction wrapper = new WrapperPlayClientCustomClickAction(event);
                if (wrapper.getId() != null) {
                    String namespace = wrapper.getId().getNamespace();
                    String key = wrapper.getId().getKey();
                    NBT payload = wrapper.getPayload();
                    if (VelocityDialogHelper.NAMESPACE.equals(namespace) && key != null && key.startsWith("music/")) {
                        event.setCancelled(true);
                        if (event.getPlayer() instanceof Player player) {
                            UUID uuid = player.getUniqueId();
                            if ("music/close".equals(key)) {
                                // Cancel immediately on Netty thread so live-refresh or queued clicks cannot race ESC/close
                                VelocityMusicDialogMenu.HubSession closing = dialogMenu.markExplicitClose(uuid);
                                server.getScheduler().buildTask(plugin, () -> dialogMenu.close(player, closing)).schedule();
                            } else {
                                long closeGen = dialogMenu.getCloseGeneration(uuid);
                                server.getScheduler().buildTask(plugin, () ->
                                        dialogMenu.runWithCloseGuard(uuid, closeGen, () -> handleCustomMusicClick(player, key, payload))
                                ).schedule();
                            }
                        }
                    } else if (wrapper.getId().toString().contains("music")) {
                        event.setCancelled(true);
                        if (event.getPlayer() instanceof Player player) {
                            dialogMenu.showHub(player);
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void handleCustomMusicClick(Player player, String key, NBT payload) {
        if (!player.isActive()) {
            return;
        }
        if ("music/close".equals(key)) {
            dialogMenu.close(player);
            return;
        }
        if (!isPackEnabled(player)) {
            return;
        }
        // --- Navigation Tabs ---
        if ("music/tab/home".equals(key) || "music/hub".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showHub(player);
        } else if ("music/tab/songs".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showSongs(player, musicManager.getPage(player));
        } else if ("music/tab/liked".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showLiked(player, 0);
        } else if ("music/tab/albums".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showAlbums(player, 0);
        } else if ("music/tab/lyrics".equals(key) || "music/lyrics_view".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showLyrics(player, -1);
        } else if ("music/tab/stats".equals(key) || "music/stats".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showPersonalStats(player);
        } else if ("music/return_current".equals(key)) {
            playFaintUiClick(player, 0.18f, 0.95f);
            dialogMenu.showCurrentTab(player);

        // --- Search & Mood/Genre Filter Chips ---
        } else if ("music/search_open".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            dialogMenu.showSearchDialog(player);
        } else if ("music/search_submit".equals(key)) {
            playFaintUiClick(player, 0.22f, 1.20f);
            String query = "";
            if (payload instanceof NBTCompound compound) {
                String val = compound.getStringTagValueOrNull("query");
                if (val != null) query = val;
            }
            dialogMenu.setSearchQuery(player, query);
        } else if ("music/search_clear".equals(key)) {
            playFaintUiClick(player, 0.18f, 0.90f);
            dialogMenu.clearSearchQuery(player);
        } else if (key.startsWith("music/filter/")) {
            playFaintUiClick(player, 0.18f, 1.25f);
            String chipId = key.substring("music/filter/".length());
            dialogMenu.setFilterChip(player, GmusTagTaxonomy.FilterChip.fromId(chipId));

        // --- Home Disc Cards & Recommendations ---
        } else if (key.startsWith("music/home_card/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int slot = parseIntOr(key.substring("music/home_card/".length()), -1);
            Song song = dialogMenu.getHomeCardSong(player.getUniqueId(), slot);
            if (song != null && song.getMetadata() != null) {
                playSingleTrackStayInApp(player, song);
            } else {
                dialogMenu.showCurrentTab(player);
            }
        } else if ("music/home_cards/prev".equals(key)) {
            playFaintUiClick(player, 0.18f, 1.05f);
            dialogMenu.pageListenAgain(player, -1);
        } else if ("music/home_cards/next".equals(key)) {
            playFaintUiClick(player, 0.18f, 1.15f);
            dialogMenu.pageListenAgain(player, 1);
        } else if (key.startsWith("music/home_rec/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int slot = parseIntOr(key.substring("music/home_rec/".length()), -1);
            Song song = dialogMenu.getHomeRecSong(player.getUniqueId(), slot);
            if (song != null && song.getMetadata() != null) {
                playSingleTrackStayInApp(player, song);
            } else {
                dialogMenu.showCurrentTab(player);
            }
        } else if ("music/home_rec_refresh".equals(key)) {
            playFaintUiClick(player, 0.18f, 1.25f);
            dialogMenu.refreshRecommendations(player);
        } else if ("music/home_rec_play_all".equals(key)) {
            playFaintUiClick(player, 0.24f, 1.20f);
            List<Song> recs = dialogMenu.getHomeRecSongs(player.getUniqueId());
            if (recs != null && !recs.isEmpty()) {
                musicManager.playSongList(player, recs, 0, false);
            }
            dialogMenu.showCurrentTab(player);

        // --- Persistent Bottom Dock Controls (stay on current tab!) ---
        } else if (key.startsWith("music/seek/")) {
            playFaintUiClick(player, 0.15f, 1.30f);
            String rawSec = key.substring("music/seek/".length());
            try {
                double targetSec = Double.parseDouble(rawSec);
                if (Double.isFinite(targetSec)) {
                    musicManager.seekSong(player, targetSec);
                }
            } catch (NumberFormatException ignored) {}
            dialogMenu.showCurrentTab(player);
        } else if (key.startsWith("music/seek_lyrics_ms/")) {
            playFaintUiClick(player, 0.15f, 1.30f);
            String rawMs = key.substring("music/seek_lyrics_ms/".length());
            try {
                long ms = Long.parseLong(rawMs);
                musicManager.seekSong(player, ms / 1000.0);
            } catch (NumberFormatException ignored) {}
            dialogMenu.showLyrics(player, -1);
        } else if (key.startsWith("music/volume/")) {
            String rawVol = key.substring("music/volume/".length());
            try {
                int vol = Integer.parseInt(rawVol);
                if (vol >= 1 && vol <= 10) {
                    musicManager.setVolume(player, vol);
                    playFaintUiClick(player, 0.16f, 0.85f + vol * 0.05f);
                }
            } catch (NumberFormatException ignored) {}
            dialogMenu.showCurrentTab(player);
        } else if ("music/dock_restart".equals(key) || "music/list_restart".equals(key) || "music/lyrics_restart".equals(key)) {
            playFaintUiClick(player, 0.22f, 1.00f);
            handleClickAction(player, "restart", "current");
        } else if ("music/dock_pause".equals(key) || "music/list_pause".equals(key) || "music/lyrics_pause".equals(key)) {
            playFaintUiClick(player, 0.22f, 1.05f);
            handleClickAction(player, "pause", "current");
        } else if ("music/dock_skip".equals(key) || "music/list_skip".equals(key) || "music/lyrics_skip".equals(key) || "music/skip_hub".equals(key)) {
            playFaintUiClick(player, 0.22f, 1.15f);
            handleClickAction(player, "skip", "current");
        } else if ("music/dock_stop".equals(key) || "music/list_stop".equals(key) || "music/lyrics_stop".equals(key)) {
            playFaintUiClick(player, 0.22f, 0.80f);
            handleClickAction(player, "stop", "current");

        // --- Sidebar Mode Toggles (stay on current tab!) ---
        } else if ("music/toggle/radio".equals(key)) {
            playFaintUiClick(player, 0.22f, musicManager.getRadioEnabled(player) ? 0.85f : 1.25f);
            handleClickAction(player, "radio", "current");
        } else if ("music/toggle/speaker".equals(key)) {
            playFaintUiClick(player, 0.22f, musicManager.getSpeakerEnabled(player) ? 0.85f : 1.25f);
            handleClickAction(player, "speaker", "current");
        } else if ("music/toggle/auto".equals(key)) {
            playFaintUiClick(player, 0.22f, musicManager.getAutoEnabled(player) ? 0.85f : 1.25f);
            handleClickAction(player, "shuffle", "current");
        } else if ("music/toggle/crossfade".equals(key)) {
            playFaintUiClick(player, 0.22f, musicManager.getCrossfadeEnabled(player) ? 0.85f : 1.25f);
            handleClickAction(player, "crossfade", "current");
        } else if ("music/toggle/lyrics_mode".equals(key)) {
            playFaintUiClick(player, 0.22f, musicManager.getLyricsMode(player).isEnabled() ? 0.85f : 1.25f);
            handleClickAction(player, "lyrics", "current");

        // --- Liked Songs (♥) ---
        } else if ("music/toggle_like".equals(key)) {
            var sp = musicManager.getSongPlayer(player);
            Song current = (sp != null && sp.getCurrentSong() != null)
                    ? sp.getCurrentSong()
                    : (musicManager.getRadioEnabled(player) && musicManager.getRadioPlayer() != null
                            ? musicManager.getRadioPlayer().getCurrentSong()
                            : null);
            VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
            if (current != null && statsMgr != null) {
                boolean likedNow = statsMgr.toggleLike(player, current);
                playFaintUiClick(player, 0.24f, likedNow ? 1.40f : 0.85f);
            }
            dialogMenu.showCurrentTab(player);
        } else if (key.startsWith("music/unlike_slot/")) {
            playFaintUiClick(player, 0.20f, 0.85f);
            int slot = parseIntOr(key.substring("music/unlike_slot/".length()), -1);
            Song song = dialogMenu.getDisplayedLikedSong(player.getUniqueId(), slot);
            VelocityMusicStatsManager statsMgr = musicManager.getStatsManager();
            if (song != null && statsMgr != null) {
                statsMgr.toggleLike(player, song);
            }
            dialogMenu.showCurrentTab(player);
        } else if (key.startsWith("music/liked_page/")) {
            playFaintUiClick(player, 0.18f, 1.10f);
            int page = parseIntOr(key.substring("music/liked_page/".length()), 0);
            dialogMenu.showLiked(player, page);
        } else if ("music/liked_play_all".equals(key)) {
            playFaintUiClick(player, 0.24f, 1.20f);
            List<Song> liked = dialogMenu.getAllLikedPlaylist(player.getUniqueId());
            if (liked != null && !liked.isEmpty()) {
                musicManager.playSongList(player, liked, 0, false);
            }
            dialogMenu.showCurrentTab(player);
        } else if ("music/liked_shuffle".equals(key)) {
            playFaintUiClick(player, 0.24f, 1.25f);
            List<Song> liked = dialogMenu.getAllLikedPlaylist(player.getUniqueId());
            if (liked != null && !liked.isEmpty()) {
                musicManager.playSongList(player, liked, 0, true);
            }
            dialogMenu.showCurrentTab(player);
        } else if (key.startsWith("music/play_liked/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int slot = parseIntOr(key.substring("music/play_liked/".length()), -1);
            Song clicked = dialogMenu.getDisplayedLikedSong(player.getUniqueId(), slot);
            if (isAlreadyCurrentPersonalTrack(player, clicked)) {
                handleClickAction(player, "pause", "current");
                return;
            }
            List<Song> allLiked = dialogMenu.getAllLikedPlaylist(player.getUniqueId());
            if (clicked != null && allLiked != null && !allLiked.isEmpty()) {
                int idx = allLiked.indexOf(clicked);
                musicManager.playSongList(player, allLiked, Math.max(0, idx), false);
            }
            dialogMenu.showCurrentTab(player);

        // --- Songs, Albums, Lyrics & Stats Slots ---
        } else if (key.startsWith("music/lyrics_page/")) {
            playFaintUiClick(player, 0.18f, 1.10f);
            int page = parseIntOr(key.substring("music/lyrics_page/".length()), 0);
            dialogMenu.showLyrics(player, page);
        } else if ("music/sort_list".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.20f);
            dialogMenu.clearSongsLetterFilter(player.getUniqueId());
            handleClickAction(player, "sort", "list");
        } else if (key.startsWith("music/songs_letter/")) {
            playFaintUiClick(player, 0.18f, 1.20f);
            String token = key.substring("music/songs_letter/".length());
            char letter = "num".equals(token) ? '#' : (token.isEmpty() ? 0 : Character.toUpperCase(token.charAt(0)));
            dialogMenu.toggleSongsLetter(player, letter);
        } else if (key.startsWith("music/songs_page/")) {
            playFaintUiClick(player, 0.18f, 1.10f);
            int page = parseIntOr(key.substring("music/songs_page/".length()), 0);
            dialogMenu.showSongs(player, page);
        } else if (key.startsWith("music/play_slot/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int slot = parseIntOr(key.substring("music/play_slot/".length()), -1);
            Song song = dialogMenu.getDisplayedSong(player.getUniqueId(), slot);
            if (song != null && song.getMetadata() != null) {
                playSingleTrackStayInApp(player, song);
            } else {
                dialogMenu.showCurrentTab(player);
            }
        } else if (key.startsWith("music/play_stat/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int slot = parseIntOr(key.substring("music/play_stat/".length()), -1);
            String title = dialogMenu.getStatSongTitle(player.getUniqueId(), slot);
            if (title != null && !title.isBlank()) {
                Song song = musicManager.getSong(title);
                if (song != null) {
                    playSingleTrackStayInApp(player, song);
                    return;
                }
            }
            dialogMenu.showCurrentTab(player);
        } else if (key.startsWith("music/albums/")) {
            playFaintUiClick(player, 0.18f, 1.10f);
            int page = parseIntOr(key.substring("music/albums/".length()), 0);
            dialogMenu.showAlbums(player, page);
        } else if (key.startsWith("music/album_slot/")) {
            playFaintUiClick(player, 0.20f, 1.15f);
            int slot = parseIntOr(key.substring("music/album_slot/".length()), -1);
            SongCatalog.AlbumInfo album = dialogMenu.getDisplayedAlbum(player.getUniqueId(), slot);
            if (album != null) {
                dialogMenu.showAlbumDetail(player, album, 0);
            } else {
                dialogMenu.showAlbums(player, 0);
            }
        } else if ("music/album_play_current".equals(key)) {
            playFaintUiClick(player, 0.24f, 1.20f);
            SongCatalog.AlbumInfo album = dialogMenu.getLastOpenedAlbum(player.getUniqueId());
            if (album != null) {
                handleClickAction(player, "album_play", "0 " + album.name());
            }
        } else if ("music/album_shuffle_current".equals(key)) {
            playFaintUiClick(player, 0.24f, 1.25f);
            SongCatalog.AlbumInfo album = dialogMenu.getLastOpenedAlbum(player.getUniqueId());
            if (album != null) {
                handleClickAction(player, "album_shuffle", album.name());
            }
        } else if ("music/album_queue_current".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            SongCatalog.AlbumInfo album = dialogMenu.getLastOpenedAlbum(player.getUniqueId());
            if (album != null) {
                handleClickAction(player, "album_queue", album.name());
            }
        } else if (key.startsWith("music/album_track/")) {
            playFaintUiClick(player, 0.24f, 1.10f);
            int idx = parseIntOr(key.substring("music/album_track/".length()), 0);
            SongCatalog.AlbumInfo album = dialogMenu.getLastOpenedAlbum(player.getUniqueId());
            if (album != null) {
                if (idx >= 0 && idx < album.tracks().size() && isAlreadyCurrentPersonalTrack(player, album.tracks().get(idx))) {
                    handleClickAction(player, "pause", "current");
                } else {
                    handleClickAction(player, "album_play", idx + " " + album.name());
                }
            }
        } else if (key.startsWith("music/album_detail_page/")) {
            playFaintUiClick(player, 0.18f, 1.10f);
            int page = parseIntOr(key.substring("music/album_detail_page/".length()), 0);
            SongCatalog.AlbumInfo album = dialogMenu.getLastOpenedAlbum(player.getUniqueId());
            if (album != null) {
                dialogMenu.showAlbumDetail(player, album, page);
            } else {
                dialogMenu.showAlbums(player, 0);
            }
        } else if ("music/album_current".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            var sp = musicManager.getSongPlayer(player);
            Song current = (sp != null && sp.getCurrentSong() != null)
                    ? sp.getCurrentSong()
                    : (musicManager.getRadioEnabled(player) && musicManager.getRadioPlayer() != null
                            ? musicManager.getRadioPlayer().getCurrentSong()
                            : null);
            String albumName = (current != null && current.getMetadata() != null) ? current.getMetadata().getAlbum() : null;
            SongCatalog.AlbumInfo album = albumName != null ? musicManager.findAlbum(albumName) : null;
            if (album != null) {
                dialogMenu.showAlbumDetail(player, album, 0);
            } else {
                dialogMenu.showCurrentTab(player);
            }
        } else if ("music/stats_top_album".equals(key)) {
            playFaintUiClick(player, 0.20f, 1.15f);
            String albumName = dialogMenu.getLastStatsTopAlbum(player.getUniqueId());
            SongCatalog.AlbumInfo album = albumName != null ? musicManager.findAlbum(albumName) : null;
            if (album != null) {
                dialogMenu.showAlbumDetail(player, album, 0);
            }
        } else {
            dialogMenu.showCurrentTab(player);
        }
    }

    private void playFaintUiClick(Player player, float volume, float pitch) {
        VelocityDialogHelper.playUiClick(player, musicManager.getPositionTracker(), volume, pitch);
    }

    private boolean isAlreadyCurrentPersonalTrack(Player player, Song target) {
        if (player == null || target == null || target.getMetadata() == null) {
            return false;
        }
        var sp = musicManager.getSongPlayer(player);
        if (sp == null || sp.getCurrentSong() == null || sp.getCurrentSong().getMetadata() == null) {
            return false;
        }
        Song current = sp.getCurrentSong();
        return current == target || current.getMetadata().getTitle().equalsIgnoreCase(target.getMetadata().getTitle());
    }

    private void playSingleTrackStayInApp(Player player, Song song) {
        if (song == null || song.getMetadata() == null) {
            dialogMenu.showCurrentTab(player);
            return;
        }
        if (isAlreadyCurrentPersonalTrack(player, song)) {
            handleClickAction(player, "pause", "current");
            return;
        }
        musicManager.createSongPlayer(player, song, 0, true);
        sendSongStartedMessage(player, song);
        dialogMenu.showCurrentTab(player);
    }

    private void handleInboundCommand(PacketReceiveEvent event, String cmd) {
        if (cmd == null || cmd.isBlank()) return;
        String clean = cmd.startsWith("/") ? cmd.substring(1).trim() : cmd.trim();
        String lowerClean = clean.toLowerCase(Locale.ROOT);
        if (lowerClean.equals("music click close")) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                VelocityMusicDialogMenu.HubSession closing = dialogMenu.markExplicitClose(player.getUniqueId());
                server.getScheduler().buildTask(plugin, () -> dialogMenu.close(player, closing)).schedule();
            }
            return;
        }
        if (!lowerClean.startsWith("music click")) {
            // Any other command means the hub is no longer the active screen
            // (chat was opened, or another menu ran a command).
            UUID uuid = event.getUser() != null ? event.getUser().getUUID() : null;
            dialogMenu.onHubCloseSignal(uuid, false);
        }
        if (clean.equalsIgnoreCase("music")) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                if (!isPackEnabled(player)) {
                    sendPackRequiredMessage(player);
                    return;
                }
                dialogMenu.showHub(player);
            }
        } else if (clean.toLowerCase(Locale.ROOT).startsWith("music ")) {
            event.setCancelled(true);
            if (event.getPlayer() instanceof Player player) {
                String sub = clean.substring("music ".length()).trim();
                handleMusicSubcommand(player, sub);
            }
        }
    }

    private void handleMusicSubcommand(Player player, String sub) {
        if (sub.toLowerCase(Locale.ROOT).startsWith("click")) {
            String cleanClick = sub.substring("click".length()).trim();
            String action;
            String args = "";
            int space = cleanClick.indexOf(' ');
            if (space == -1) {
                action = cleanClick;
            } else {
                action = cleanClick.substring(0, space);
                args = cleanClick.substring(space + 1).trim();
            }
            handleClickAction(player, action, args);
            return;
        }

        if (!isPackEnabled(player)) {
            sendPackRequiredMessage(player);
            return;
        }

        String lower = sub.toLowerCase(Locale.ROOT);
        if (lower.equals("play")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null && !sp.isPlaying()) {
                musicManager.playSong(player, sp);
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Musiikin toistoa jatketaan.", "<green>Playback resumed.")));
            } else {
                dialogMenu.showHub(player);
            }
        } else if (lower.startsWith("play ")) {
            String query = sub.substring(5).trim();
            Song song = musicManager.findSong(query);
            if (song != null) {
                musicManager.createSongPlayer(player, song, 0, true);
                sendSongStartedMessage(player, song);
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Kappaletta hakusanalla '" + VelocityMusicManager.escapeMm(query) + "' ei löytynyt.",
                        "<red>No song found matching '" + VelocityMusicManager.escapeMm(query) + "'.")));
            }
        } else if (lower.equals("album") || lower.equals("albums") || lower.equals("albumit")) {
            dialogMenu.showAlbums(player, 0);
        } else if (lower.startsWith("album ") || lower.startsWith("albums ") || lower.startsWith("albumit ")) {
            String rawArgs = sub.substring(sub.indexOf(' ') + 1).trim();
            handleAlbumCommand(player, rawArgs);
        } else if (lower.equals("pause")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null) {
                if (sp.isPlaying()) {
                    musicManager.pauseSong(player, sp);
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<yellow>Musiikki asetettu tauolle.", "<yellow>Music paused.")));
                } else {
                    musicManager.playSong(player, sp);
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Musiikin toistoa jatketaan.", "<green>Playback resumed.")));
                }
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Sinulla ei ole aktiivista kappaletta soimassa.", "<red>You have no active track playing.")));
            }
        } else if (lower.equals("stop")) {
            musicManager.clearSongPlayer(player);
            if (musicManager.getRadioEnabled(player)) {
                musicManager.setRadioEnabled(player, false);
            }
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Musiikin toisto lopetettu.", "<red>Music playback stopped.")));
        } else if (lower.startsWith("volume")) {
            String arg = sub.length() > 6 ? sub.substring(6).trim() : "";
            try {
                int vol = Integer.parseInt(arg);
                if (vol >= 1 && vol <= 10) {
                    musicManager.setVolume(player, vol);
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<green>Äänenvoimakkuus asetettu tasolle <yellow>" + vol + "/10</yellow>.",
                            "<green>Volume set to <yellow>" + vol + "/10</yellow>.")));
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Äänenvoimakkuuden tulee olla väliltä 1-10.",
                            "<red>Volume must be between 1 and 10.")));
                }
            } catch (Exception e) {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Käyttö: /music volume <1-10>",
                        "<red>Usage: /music volume <1-10>")));
            }
        } else if (lower.equals("speaker")) {
            boolean newVal = musicManager.toggleSpeakerEnabled(player);
            if (newVal) {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi.",
                        "<green>Speaker mode enabled. Nearby players on your server can now hear your music.")));
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Kaiutintila sammutettu.", "<red>Speaker mode disabled.")));
            }
        } else if (lower.equals("settings")) {
            dialogMenu.showHub(player);
        } else if (lower.equals("sort")) {
            MusicSorting sort = musicManager.cycleSorting(player);
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<green>Valikon järjestys: <yellow>" + sort.getDisplayName(GahvilaLang.get(player.getUniqueId())) + "</yellow>.",
                    "<green>Menu sort order: <yellow>" + sort.getDisplayName(GahvilaLang.get(player.getUniqueId())) + "</yellow>.")));
        } else if (lower.equals("lyrics") || lower.equals("lyriikat")) {
            MusicLyricsMode mode = musicManager.cycleLyricsMode(player);
            sendLyricsModeMessage(player, mode);
        } else if (lower.startsWith("lyrics ") || lower.startsWith("lyriikat ")) {
            String rawArg = sub.substring(sub.indexOf(' ') + 1).trim().toLowerCase(Locale.ROOT);
            MusicLyricsMode parsed = switch (rawArg) {
                case "off", "pois", "none", "false" -> MusicLyricsMode.OFF;
                case "on", "päälle", "paalle", "päällä", "paalla", "true", "actionbar", "action_bar", "action", "ab" -> MusicLyricsMode.ACTION_BAR;
                default -> null;
            };
            if (parsed != null) {
                musicManager.setLyricsMode(player, parsed);
                sendLyricsModeMessage(player, parsed);
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Käyttö: /music lyrics [pois|päälle]</red>",
                        "<red>Usage: /music lyrics [off|on]</red>")));
            }
        } else if (lower.equals("crossfade")) {
            boolean cf = musicManager.toggleCrossfade(player);
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    cf ? "<green>Crossfade kytketty päälle." : "<red>Crossfade sammutettu.",
                    cf ? "<green>Crossfade enabled." : "<red>Crossfade disabled.")));
        } else if (lower.equals("shuffle") || lower.equals("auto")) {
            boolean at = musicManager.toggleAutoEnabled(player);
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    at ? "<green>Jatkuva toisto (Shuffle) kytketty päälle." : "<red>Jatkuva toisto sammutettu.",
                    at ? "<green>Autoplay (Shuffle) enabled." : "<red>Autoplay disabled.")));
        } else if (lower.equals("skip")) {
            var sp = musicManager.getSongPlayer(player);
            if (sp != null) {
                sp.skip();
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Kappale ohitettu.", "<green>Track skipped.")));
            } else if (musicManager.getRadioEnabled(player)) {
                if (player.hasPermission("music.admin.radioskip")) {
                    var rp = musicManager.getRadioPlayer();
                    if (rp != null) {
                        rp.skip();
                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Radio-kappale ohitettu.", "<green>Radio track skipped.")));
                    }
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Sinulla ei ole oikeutta ohittaa radion kappaletta.",
                            "<red>You don't have permission to skip the radio track.")));
                }
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Sinulla ei ole aktiivista kappaletta soimassa.", "<red>You have no active track playing.")));
            }
        } else if (lower.equals("seek")) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Käyttö: /music seek <mm:ss | sekunnit | +10 | -10 | 50%></red>",
                    "<red>Usage: /music seek <mm:ss | seconds | +10 | -10 | 50%></red>")));
        } else if (lower.startsWith("seek ")) {
            executeSeekCommand(player, sub.substring(5).trim());
        } else if (lower.equals("stats") || lower.equals("tilastot")) {
            dialogMenu.showPersonalStats(player);
        } else if (lower.startsWith("stats ") || lower.startsWith("tilastot ")) {
            String target = sub.substring(sub.indexOf(' ') + 1).trim();
            dialogMenu.showPlayerStats(player, target);
        } else if (lower.equals("radio")) {
            boolean current = musicManager.getRadioEnabled(player);
            musicManager.setRadioEnabled(player, !current);
        } else if (lower.equals("reload")) {
            if (player.hasPermission("music.admin.reload")) {
                player.sendMessage(toMM("<yellow>Ladataan musiikkeja uudelleen..."));
                musicManager.loadSongs(time -> {
                    player.sendMessage(toMM("<green>Musiikit ladattu onnistuneesti (" + time + " ms)."));
                });
            } else {
                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Sinulla ei ole oikeutta tähän komentoon.",
                        "<red>You don't have permission to use this command.")));
            }
        } else {
            Song song = musicManager.findSong(sub);
            if (song != null) {
                musicManager.createSongPlayer(player, song, 0, true);
                sendSongStartedMessage(player, song);
            } else {
                dialogMenu.showHub(player);
            }
        }
    }

    private LiteralCommandNode<CommandSource> createCommandNode() {
        return LiteralArgumentBuilder.<CommandSource>literal("music")
                .executes(ctx -> {
                    if (ctx.getSource() instanceof Player player) {
                        if (!isPackEnabled(player)) {
                            sendPackRequiredMessage(player);
                            return Command.SINGLE_SUCCESS;
                        }
                        dialogMenu.showHub(player);
                    } else {
                        ctx.getSource().sendMessage(toMM("<red>Vain pelaajat voivat avata musiikkivalikon."));
                    }
                    return Command.SINGLE_SUCCESS;
                })
                // Unified internal action handler for Dialog UI clicks
                .then(LiteralArgumentBuilder.<CommandSource>literal("click")
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("action", StringArgumentType.word())
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        String action = StringArgumentType.getString(ctx, "action");
                                        handleClickAction(player, action, "");
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("args", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            if (ctx.getSource() instanceof Player player) {
                                                if (!isPackEnabled(player)) {
                                                    sendPackRequiredMessage(player);
                                                    return Command.SINGLE_SUCCESS;
                                                }
                                                String action = StringArgumentType.getString(ctx, "action");
                                                String args = StringArgumentType.getString(ctx, "args");
                                                handleClickAction(player, action, args);
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })
                                )
                        )
                )
                // --- Player Chat / Direct Commands ---
                .then(LiteralArgumentBuilder.<CommandSource>literal("play")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null && !sp.isPlaying()) {
                                    musicManager.playSong(player, sp);
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Musiikin toistoa jatketaan.", "<green>Playback resumed.")));
                                } else {
                                    dialogMenu.showHub(player);
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("title", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> {
                                    String remaining = builder.getRemaining();
                                    String query = remaining.trim().toLowerCase(Locale.ROOT);

                                    Set<String> suggestedTitles = new HashSet<>();

                                    if (query.isEmpty()) {
                                        for (Song song : musicManager.getSongs()) {
                                            String title = song.getMetadata().getTitle();
                                            if (title == null || title.isBlank()) continue;
                                            if (suggestedTitles.add(title.toLowerCase(Locale.ROOT))) {
                                                builder.suggest(title, new LiteralMessage(buildSongSuggestionTooltip(song)));
                                            }
                                        }
                                        return builder.buildFuture();
                                    }

                                    List<Song> ranked = musicManager.searchSongs(query);

                                    for (Song song : ranked) {
                                        String title = song.getMetadata().getTitle();
                                        if (title == null || title.isBlank()) continue;

                                        if (suggestedTitles.add(title.toLowerCase(Locale.ROOT))) {
                                            builder.suggest(title, new LiteralMessage(buildSongSuggestionTooltip(song)));
                                        }
                                    }

                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        String query = StringArgumentType.getString(ctx, "title");
                                        Song song = musicManager.findSong(query);
                                        if (song != null) {
                                            musicManager.createSongPlayer(player, song, 0, true);
                                            sendSongStartedMessage(player, song);
                                        } else {
                                            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<red>Kappaletta hakusanalla '" + VelocityMusicManager.escapeMm(query) + "' ei löytynyt.",
                        "<red>No song found matching '" + VelocityMusicManager.escapeMm(query) + "'.")));
                                        }
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("album")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                dialogMenu.showAlbums(player, 0);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(LiteralArgumentBuilder.<CommandSource>literal("shuffle")
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("name", StringArgumentType.greedyString())
                                        .suggests((ctx, builder) -> suggestAlbums(builder))
                                        .executes(ctx -> {
                                            if (ctx.getSource() instanceof Player player) {
                                                if (!isPackEnabled(player)) {
                                                    sendPackRequiredMessage(player);
                                                    return Command.SINGLE_SUCCESS;
                                                }
                                                executePlayAlbum(player, StringArgumentType.getString(ctx, "name"), true);
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })
                                )
                        )
                        .then(LiteralArgumentBuilder.<CommandSource>literal("queue")
                                .then(RequiredArgumentBuilder.<CommandSource, String>argument("name", StringArgumentType.greedyString())
                                        .suggests((ctx, builder) -> suggestAlbums(builder))
                                        .executes(ctx -> {
                                            if (ctx.getSource() instanceof Player player) {
                                                if (!isPackEnabled(player)) {
                                                    sendPackRequiredMessage(player);
                                                    return Command.SINGLE_SUCCESS;
                                                }
                                                executeQueueAlbum(player, StringArgumentType.getString(ctx, "name"));
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })
                                )
                        )
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("name", StringArgumentType.greedyString())
                                .suggests((ctx, builder) -> suggestAlbums(builder))
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        executePlayAlbum(player, StringArgumentType.getString(ctx, "name"), false);
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("pause")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null) {
                                    if (sp.isPlaying()) {
                                        musicManager.pauseSong(player, sp);
                                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<yellow>Musiikki asetettu tauolle.", "<yellow>Music paused.")));
                                    } else {
                                        musicManager.playSong(player, sp);
                                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Musiikin toistoa jatketaan.", "<green>Playback resumed.")));
                                    }
                                } else {
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Sinulla ei ole aktiivista kappaletta soimassa.", "<red>You have no active track playing.")));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("stop")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                musicManager.clearSongPlayer(player);
                                if (musicManager.getRadioEnabled(player)) {
                                    musicManager.setRadioEnabled(player, false);
                                }
                                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Musiikin toisto lopetettu.", "<red>Music playback stopped.")));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("volume")
                        .then(RequiredArgumentBuilder.<CommandSource, Integer>argument("level", IntegerArgumentType.integer(1, 10))
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        int vol = IntegerArgumentType.getInteger(ctx, "level");
                                        musicManager.setVolume(player, vol);
                                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<green>Äänenvoimakkuus asetettu tasolle <yellow>" + vol + "/10</yellow>.",
                            "<green>Volume set to <yellow>" + vol + "/10</yellow>.")));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("speaker")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean newVal = musicManager.toggleSpeakerEnabled(player);
                                if (newVal) {
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi.",
                        "<green>Speaker mode enabled. Nearby players on your server can now hear your music.")));
                                } else {
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Kaiutintila sammutettu.", "<red>Speaker mode disabled.")));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("stats")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                dialogMenu.showPersonalStats(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("player", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    String rem = builder.getRemaining().trim().toLowerCase(Locale.ROOT);
                                    for (Player p : server.getAllPlayers()) {
                                        if (p.getUsername().toLowerCase(Locale.ROOT).startsWith(rem)) {
                                            builder.suggest(p.getUsername());
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        dialogMenu.showPlayerStats(player, StringArgumentType.getString(ctx, "player").trim());
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("tilastot")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                dialogMenu.showPersonalStats(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("player", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    String rem = builder.getRemaining().trim().toLowerCase(Locale.ROOT);
                                    for (Player p : server.getAllPlayers()) {
                                        if (p.getUsername().toLowerCase(Locale.ROOT).startsWith(rem)) {
                                            builder.suggest(p.getUsername());
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        dialogMenu.showPlayerStats(player, StringArgumentType.getString(ctx, "player").trim());
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("settings")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                dialogMenu.showHub(player);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("sort")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                MusicSorting sort = musicManager.cycleSorting(player);
                                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<green>Valikon järjestys: <yellow>" + sort.getDisplayName(GahvilaLang.get(player.getUniqueId())) + "</yellow>.",
                    "<green>Menu sort order: <yellow>" + sort.getDisplayName(GahvilaLang.get(player.getUniqueId())) + "</yellow>.")));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("lyrics")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                MusicLyricsMode mode = musicManager.cycleLyricsMode(player);
                                sendLyricsModeMessage(player, mode);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("mode", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    builder.suggest("pois");
                                    builder.suggest("päälle");
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        String rawArg = StringArgumentType.getString(ctx, "mode").trim().toLowerCase(Locale.ROOT);
                                        MusicLyricsMode parsed = switch (rawArg) {
                                            case "off", "pois", "none", "false" -> MusicLyricsMode.OFF;
                                            case "on", "päälle", "paalle", "päällä", "paalla", "true", "actionbar", "action_bar", "action", "ab" -> MusicLyricsMode.ACTION_BAR;
                                            default -> null;
                                        };
                                        if (parsed != null) {
                                            musicManager.setLyricsMode(player, parsed);
                                            sendLyricsModeMessage(player, parsed);
                                        } else {
                                            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                                                    "<red>Käyttö: /music lyrics [pois|päälle]</red>",
                                                    "<red>Usage: /music lyrics [off|on]</red>")));
                                        }
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("crossfade")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean cf = musicManager.toggleCrossfade(player);
                                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    cf ? "<green>Crossfade kytketty päälle." : "<red>Crossfade sammutettu.",
                    cf ? "<green>Crossfade enabled." : "<red>Crossfade disabled.")));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("shuffle")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean at = musicManager.toggleAutoEnabled(player);
                                player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    at ? "<green>Jatkuva toisto (Shuffle) kytketty päälle." : "<red>Jatkuva toisto sammutettu.",
                    at ? "<green>Autoplay (Shuffle) enabled." : "<red>Autoplay disabled.")));
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("skip")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                var sp = musicManager.getSongPlayer(player);
                                if (sp != null) {
                                    sp.skip();
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Kappale ohitettu.", "<green>Track skipped.")));
                                } else if (musicManager.getRadioEnabled(player)) {
                                    if (player.hasPermission("music.admin.radioskip")) {
                                        var rp = musicManager.getRadioPlayer();
                                        if (rp != null) {
                                            rp.skip();
                                            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<green>Radio-kappale ohitettu.", "<green>Radio track skipped.")));
                                        }
                                    } else {
                                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Sinulla ei ole oikeutta ohittaa radion kappaletta.",
                            "<red>You don't have permission to skip the radio track.")));
                                    }
                                } else {
                                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Sinulla ei ole aktiivista kappaletta soimassa.", "<red>You have no active track playing.")));
                                }
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("seek")
                        .then(RequiredArgumentBuilder.<CommandSource, String>argument("time", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    String rem = builder.getRemaining().toLowerCase(Locale.ROOT);
                                    for (String s : List.of("0:00", "+10", "-10", "+30", "-30", "25%", "50%", "75%")) {
                                        if (s.startsWith(rem)) {
                                            builder.suggest(s);
                                        }
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> {
                                    if (ctx.getSource() instanceof Player player) {
                                        if (!isPackEnabled(player)) {
                                            sendPackRequiredMessage(player);
                                            return Command.SINGLE_SUCCESS;
                                        }
                                        executeSeekCommand(player, StringArgumentType.getString(ctx, "time"));
                                    }
                                    return Command.SINGLE_SUCCESS;
                                })
                        )
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("radio")
                        .executes(ctx -> {
                            if (ctx.getSource() instanceof Player player) {
                                if (!isPackEnabled(player)) {
                                    sendPackRequiredMessage(player);
                                    return Command.SINGLE_SUCCESS;
                                }
                                boolean current = musicManager.getRadioEnabled(player);
                                musicManager.setRadioEnabled(player, !current);
                            }
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .then(LiteralArgumentBuilder.<CommandSource>literal("reload")
                        .requires(src -> src.hasPermission("music.admin.reload"))
                        .executes(ctx -> {
                            ctx.getSource().sendMessage(toMM("<yellow>Ladataan musiikkeja uudelleen..."));
                            musicManager.loadSongs(time -> {
                                ctx.getSource().sendMessage(toMM("<green>Musiikit ladattu onnistuneesti (" + time + " ms)."));
                            });
                            return Command.SINGLE_SUCCESS;
                        })
                )
                .build();
    }

    public void handleClickAction(Player player, String action, String args) {
        String act = action.toLowerCase(Locale.ROOT);
        if ("close".equals(act)) {
            dialogMenu.close(player);
            return;
        }

        if (!isPackEnabled(player)) {
            sendPackRequiredMessage(player);
            return;
        }
        switch (act) {
            case "play" -> {
                Song song = musicManager.findSong(args);
                if (song != null) {
                    musicManager.createSongPlayer(player, song, 0, true);
                    sendSongStartedMessage(player, song);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Kappaletta hakusanalla '" + VelocityMusicManager.escapeMm(args) + "' ei löytynyt.",
                            "<red>No song found matching '" + VelocityMusicManager.escapeMm(args) + "'.")));
                }
                dialogMenu.showSongs(player, musicManager.getPage(player));
            }
            case "hub", "home", "refresh" -> dialogMenu.showHub(player);
            case "stats" -> dialogMenu.showPersonalStats(player);
            case "play_stats" -> {
                Song song = musicManager.findSong(args);
                if (song != null) {
                    musicManager.createSongPlayer(player, song, 0, true);
                    sendSongStartedMessage(player, song);
                    dialogMenu.showHub(player);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Kappaletta '" + VelocityMusicManager.escapeMm(args) + "' ei löydy enää kirjastosta.</red>",
                            "<red>Track '" + VelocityMusicManager.escapeMm(args) + "' is no longer in the library.</red>")));
                    dialogMenu.showPersonalStats(player);
                }
            }
            case "restart" -> {
                var sp = musicManager.getSongPlayer(player);
                Song current = sp != null ? sp.getCurrentSong() : null;
                if (current != null) {
                    sp.playSong(current);
                    musicManager.playSong(player, sp);
                }
                returnTo(player, args);
            }
            case "skip" -> {
                var sp = musicManager.getSongPlayer(player);
                if (sp != null && sp.getCurrentSong() != null) {
                    if (sp.getQueue() == null || sp.getQueue().isEmpty()) {
                        // Nothing left to play: skipping ends playback
                        musicManager.clearSongPlayer(player);
                    } else {
                        sp.skip();
                        musicManager.playSong(player, sp);
                    }
                } else if (musicManager.getRadioEnabled(player)) {
                    if (player.hasPermission("music.admin.radioskip")) {
                        var rp = musicManager.getRadioPlayer();
                        if (rp != null) {
                            rp.skip();
                        }
                    } else {
                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Sinulla ei ole oikeutta ohittaa radion kappaletta.",
                            "<red>You don't have permission to skip the radio track.")));
                    }
                }
                returnTo(player, args);
            }
            case "albums" -> {
                int page = 0;
                try {
                    if (!args.isBlank()) {
                        page = Integer.parseInt(args.trim());
                    }
                } catch (Exception ignored) {}
                dialogMenu.showAlbums(player, page);
            }
            case "album_open" -> {
                int page = 0;
                String albumName = args.trim();
                int spIdx = albumName.indexOf(' ');
                if (spIdx != -1) {
                    try {
                        page = Integer.parseInt(albumName.substring(0, spIdx).trim());
                        albumName = albumName.substring(spIdx + 1).trim();
                    } catch (Exception ignored) {}
                }
                SongCatalog.AlbumInfo album = musicManager.findAlbum(albumName);
                if (album != null) {
                    dialogMenu.showAlbumDetail(player, album, page);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Albumia '" + VelocityMusicManager.escapeMm(albumName) + "' ei löytynyt.</red>",
                            "<red>Album '" + VelocityMusicManager.escapeMm(albumName) + "' not found.</red>")));
                    dialogMenu.showAlbums(player, 0);
                }
            }
            case "album_play" -> {
                int startIndex = 0;
                String albumName = args.trim();
                int spIdx = albumName.indexOf(' ');
                if (spIdx != -1) {
                    try {
                        startIndex = Integer.parseInt(albumName.substring(0, spIdx).trim());
                        albumName = albumName.substring(spIdx + 1).trim();
                    } catch (Exception ignored) {}
                }
                SongCatalog.AlbumInfo album = musicManager.findAlbum(albumName);
                if (album != null) {
                    int clampedIdx = Math.max(0, Math.min(startIndex, album.trackCount() - 1));
                    if (musicManager.playAlbum(player, album, clampedIdx, false)) {
                        if (clampedIdx == 0) {
                            sendAlbumStartedMessage(player, album, false);
                        } else {
                            sendSongStartedMessage(player, album.tracks().get(clampedIdx));
                        }
                    }
                    dialogMenu.showAlbumDetail(player, album, clampedIdx / VelocityMusicDialogMenu.ALBUM_TRACKS_PER_PAGE);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Albumia '" + VelocityMusicManager.escapeMm(albumName) + "' ei löytynyt.</red>",
                            "<red>Album '" + VelocityMusicManager.escapeMm(albumName) + "' not found.</red>")));
                    dialogMenu.showAlbums(player, 0);
                }
            }
            case "album_shuffle" -> {
                SongCatalog.AlbumInfo album = musicManager.findAlbum(args);
                if (album != null) {
                    if (musicManager.playAlbum(player, album, 0, true)) {
                        sendAlbumStartedMessage(player, album, true);
                    }
                    dialogMenu.showAlbumDetail(player, album, 0);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Albumia '" + VelocityMusicManager.escapeMm(args) + "' ei löytynyt.</red>",
                            "<red>Album '" + VelocityMusicManager.escapeMm(args) + "' not found.</red>")));
                    dialogMenu.showAlbums(player, 0);
                }
            }
            case "album_queue" -> {
                SongCatalog.AlbumInfo album = musicManager.findAlbum(args);
                if (album != null) {
                    VelocityMusicManager.QueueAlbumResult res = musicManager.queueAlbum(player, album);
                    if (res == VelocityMusicManager.QueueAlbumResult.STARTED) {
                        sendAlbumStartedMessage(player, album, false);
                    } else if (res == VelocityMusicManager.QueueAlbumResult.QUEUED) {
                        player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                                "<green>Albumi <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + album.trackCount() + " kpl • " + album.formattedTotalDuration() + ")</gray> lisätty jonoon.</green>",
                                "<green>Album <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + album.trackCount() + " tracks • " + album.formattedTotalDuration() + ")</gray> added to queue.</green>")));
                    }
                    dialogMenu.showAlbumDetail(player, album, 0);
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                            "<red>Albumia '" + VelocityMusicManager.escapeMm(args) + "' ei löytynyt.</red>",
                            "<red>Album '" + VelocityMusicManager.escapeMm(args) + "' not found.</red>")));
                    dialogMenu.showAlbums(player, 0);
                }
            }
            case "pause" -> {
                var sp = musicManager.getSongPlayer(player);
                if (sp != null) {
                    if (sp.isPlaying()) {
                        musicManager.pauseSong(player, sp);
                    } else {
                        musicManager.playSong(player, sp);
                    }
                }
                returnTo(player, args);
            }
            case "stop" -> {
                musicManager.clearSongPlayer(player);
                if (musicManager.getRadioEnabled(player)) {
                    musicManager.setRadioEnabled(player, false);
                }
                returnTo(player, args);
            }
            case "seek" -> {
                String[] parts = args.trim().split(" ", 2);
                try {
                    double targetSec = Double.parseDouble(parts[0].trim());
                    if (Double.isFinite(targetSec)) {
                        musicManager.seekSong(player, targetSec);
                    }
                } catch (Exception ignored) {}
                returnTo(player, parts.length > 1 ? parts[1] : "hub");
            }
            case "volume" -> {
                String[] parts = args.trim().split(" ", 2);
                try {
                    int vol = Integer.parseInt(parts[0].trim());
                    musicManager.setVolume(player, vol);
                } catch (Exception ignored) {}
                returnTo(player, parts.length > 1 ? parts[1] : "settings");
            }
            case "radio" -> {
                boolean current = musicManager.getRadioEnabled(player);
                musicManager.setRadioEnabled(player, !current);
                returnTo(player, args);
            }
            case "speaker" -> {
                boolean newVal = musicManager.toggleSpeakerEnabled(player);
                if (newVal) {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                        "<green>Kaiutintila kytketty päälle. Lähistöllä samalla palvelimella olevat pelaajat kuulevat musiikkisi.",
                        "<green>Speaker mode enabled. Nearby players on your server can now hear your music.")));
                } else {
                    player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(), "<red>Kaiutintila sammutettu.", "<red>Speaker mode disabled.")));
                }
                returnTo(player, args);
            }
            case "settings" -> {
                dialogMenu.showHub(player);
            }
            case "sort" -> {
                musicManager.cycleSorting(player);
                String target = args.trim().toLowerCase(Locale.ROOT);
                if (target.equals("index") || target.equals("list")) {
                    dialogMenu.showSongs(player, 0);
                } else {
                    dialogMenu.showHub(player);
                }
            }
            case "lyrics" -> {
                musicManager.cycleLyricsMode(player);
                returnTo(player, args);
            }
            case "crossfade" -> {
                musicManager.toggleCrossfade(player);
                returnTo(player, args);
            }
            case "shuffle", "auto" -> {
                musicManager.toggleAutoEnabled(player);
                returnTo(player, args);
            }
            case "songs", "letter", "mode" -> dialogMenu.showSongs(player, musicManager.getPage(player));
            case "page" -> dialogMenu.showSongs(player, parseIntOr(args, musicManager.getPage(player)));
            case "close" -> {
                dialogMenu.close(player);
            }
        }
    }

    /**
     * Re-opens the screen a dialog click originated from. Buttons append a target token
     * ({@code hub}, {@code list}/{@code main} or {@code settings}) to their click command;
     * a missing token defaults to the Now Playing hub.
     */
    private void returnTo(Player player, String target) {
        String t = target == null ? "" : target.trim().toLowerCase(Locale.ROOT);
        switch (t) {
            case "current" -> dialogMenu.showCurrentTab(player);
            case "settings" -> dialogMenu.showHub(player);
            case "list", "main", "songs" -> dialogMenu.showSongs(player, musicManager.getPage(player));
            case "lyrics" -> dialogMenu.showLyrics(player, -1);
            default -> dialogMenu.showHub(player);
        }
    }

    private static int parseIntOr(String text, int fallback) {
        try {
            return Integer.parseInt(text == null ? "" : text.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private void executeSeekCommand(Player player, String rawArg) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        var sp = musicManager.getSongPlayer(player);
        if (sp == null || sp.getCurrentSong() == null) {
            if (musicManager.getRadioEnabled(player) && player.hasPermission("music.admin.radioskip")
                    && musicManager.getRadioPlayer() != null && musicManager.getRadioPlayer().getCurrentSong() != null) {
                sp = musicManager.getRadioPlayer();
            } else {
                player.sendMessage(toMM(lang.pick(
                        "<red>Sinulla ei ole aktiivista kappaletta soimassa.</red>",
                        "<red>You have no active track playing.</red>")));
                return;
            }
        }

        double duration = sp.getCurrentSong().getSongLengthInSeconds();
        double current = sp.getSongPlaytime();
        Double parsed = parseSeekTime(rawArg, current, duration);
        if (parsed == null) {
            player.sendMessage(toMM(lang.pick(
                    "<red>Käyttö: /music seek <mm:ss | sekunnit | +10 | -10 | 50%></red>",
                    "<red>Usage: /music seek <mm:ss | seconds | +10 | -10 | 50%></red>")));
            return;
        }

        long newPos = musicManager.seekSong(player, parsed);
        if (newPos < 0) {
            player.sendMessage(toMM(lang.pick(
                    "<red>Sinulla ei ole aktiivista kappaletta soimassa.</red>",
                    "<red>You have no active track playing.</red>")));
            return;
        }
        String formatted = formatTimestamp(newPos);
        player.sendMessage(toMM(lang.pick(
                "<white>Siirrytty kohtaan <yellow>" + formatted + "</yellow>.</white>",
                "<white>Seeked to <yellow>" + formatted + "</yellow>.</white>")));
    }

    private static Double parseSeekTime(String raw, double currentSec, double durationSec) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        try {
            if (s.endsWith("%")) {
                double pct = Double.parseDouble(s.substring(0, s.length() - 1));
                if (!Double.isFinite(pct) || pct < 0.0 || pct > 100.0) return null;
                return (pct / 100.0) * durationSec;
            }
            if (s.startsWith("+") || s.startsWith("-")) {
                String num = s.endsWith("s") ? s.substring(0, s.length() - 1) : s;
                double delta = Double.parseDouble(num);
                if (!Double.isFinite(delta)) return null;
                return currentSec + delta;
            }
            if (s.contains(":")) {
                String[] parts = s.split(":");
                if (parts.length == 2) {
                    long m = Long.parseLong(parts[0]);
                    double sec = Double.parseDouble(parts[1]);
                    if (m < 0 || !Double.isFinite(sec) || sec < 0) return null;
                    return m * 60.0 + sec;
                } else if (parts.length == 3) {
                    long h = Long.parseLong(parts[0]);
                    long m = Long.parseLong(parts[1]);
                    double sec = Double.parseDouble(parts[2]);
                    if (h < 0 || m < 0 || !Double.isFinite(sec) || sec < 0) return null;
                    return h * 3600.0 + m * 60.0 + sec;
                }
                return null;
            }
            String num = s.endsWith("s") ? s.substring(0, s.length() - 1) : s;
            double sec = Double.parseDouble(num);
            return (Double.isFinite(sec) && sec >= 0.0) ? sec : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String formatTimestamp(long totalSeconds) {
        long s = Math.max(0L, totalSeconds);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long sec = s % 60;
        if (h > 0) {
            return h + ":" + (m < 10 ? "0" : "") + m + ":" + (sec < 10 ? "0" : "") + sec;
        }
        return m + ":" + (sec < 10 ? "0" : "") + sec;
    }

    private void sendLyricsModeMessage(Player player, MusicLyricsMode mode) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        String styled = mode.isEnabled()
                ? lang.pick("<green>päällä</green>", "<green>on</green>")
                : lang.pick("<red>pois päältä</red>", "<red>off</red>");
        player.sendMessage(toMM(lang.pick("Lyriikat: ", "Lyrics: ") + styled));
    }

    private void handleAlbumCommand(Player player, String rawArgs) {
        if (rawArgs == null || rawArgs.isBlank()) {
            dialogMenu.showAlbums(player, 0);
            return;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        String lower = rawArgs.toLowerCase(Locale.ROOT);
        if (lower.equals("shuffle") && musicManager.findAlbum(rawArgs) == null) {
            player.sendMessage(toMM(lang.pick("<red>Käyttö: /music album shuffle <albumi></red>", "<red>Usage: /music album shuffle <album></red>")));
            return;
        }
        if (lower.equals("queue") && musicManager.findAlbum(rawArgs) == null) {
            player.sendMessage(toMM(lang.pick("<red>Käyttö: /music album queue <albumi></red>", "<red>Usage: /music album queue <album></red>")));
            return;
        }
        if (lower.startsWith("shuffle ") && rawArgs.length() > 8) {
            executePlayAlbum(player, rawArgs.substring(8).trim(), true);
        } else if (lower.startsWith("queue ") && rawArgs.length() > 6) {
            executeQueueAlbum(player, rawArgs.substring(6).trim());
        } else {
            executePlayAlbum(player, rawArgs, false);
        }
    }

    private void executePlayAlbum(Player player, String query, boolean shuffle) {
        SongCatalog.AlbumInfo album = musicManager.findAlbum(query);
        if (album == null) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Albumia hakusanalla '" + VelocityMusicManager.escapeMm(query) + "' ei löytynyt.</red>",
                    "<red>No album found matching '" + VelocityMusicManager.escapeMm(query) + "'.</red>")));
            return;
        }
        if (musicManager.playAlbum(player, album, 0, shuffle)) {
            sendAlbumStartedMessage(player, album, shuffle);
        }
    }

    private void executeQueueAlbum(Player player, String query) {
        SongCatalog.AlbumInfo album = musicManager.findAlbum(query);
        if (album == null) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<red>Albumia hakusanalla '" + VelocityMusicManager.escapeMm(query) + "' ei löytynyt.</red>",
                    "<red>No album found matching '" + VelocityMusicManager.escapeMm(query) + "'.</red>")));
            return;
        }
        VelocityMusicManager.QueueAlbumResult res = musicManager.queueAlbum(player, album);
        if (res == VelocityMusicManager.QueueAlbumResult.STARTED) {
            sendAlbumStartedMessage(player, album, false);
        } else if (res == VelocityMusicManager.QueueAlbumResult.QUEUED) {
            player.sendMessage(toMM(GahvilaLang.pick(player.getUniqueId(),
                    "<green>Albumi <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + album.trackCount() + " kpl • " + album.formattedTotalDuration() + ")</gray> lisätty jonoon.</green>",
                    "<green>Album <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + album.trackCount() + " tracks • " + album.formattedTotalDuration() + ")</gray> added to queue.</green>")));
        }
    }

    private void sendSongStartedMessage(Player player, Song song) {
        if (song == null || musicManager.isExternallyMuted(player.getUniqueId())) {
            return;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        String artist = musicManager.getSongArtist(song);
        String artistSuffix = artist.isBlank() ? "" : " <gray>(" + VelocityMusicManager.escapeMm(artist) + ")</gray>";
        String albumSuffix = musicManager.formatAlbumChatSuffix(song);
        player.sendMessage(toMM(lang.pick(
                "<white>Laitoit kappaleen <yellow>" + VelocityMusicManager.escapeMm(song.getMetadata().getTitle()) + "</yellow>" + artistSuffix + albumSuffix + " soimaan.",
                "<white>Now playing <yellow>" + VelocityMusicManager.escapeMm(song.getMetadata().getTitle()) + "</yellow>" + artistSuffix + albumSuffix + ".")));
    }

    private void sendAlbumStartedMessage(Player player, SongCatalog.AlbumInfo album, boolean shuffled) {
        if (album == null || musicManager.isExternallyMuted(player.getUniqueId())) {
            return;
        }
        Language lang = GahvilaLang.get(player.getUniqueId());
        String modeTag = shuffled ? lang.pick("sekoitettu", "shuffled") : lang.pick("saumaton", "gapless");
        String artistPart = album.primaryArtist().isBlank()
                ? ""
                : VelocityMusicManager.escapeMm(album.primaryArtist()) + " • ";
        player.sendMessage(toMM(lang.pick(
                "<white>Laitoit albumin <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + artistPart + album.trackCount() + " kpl • " + album.formattedTotalDuration() + " • " + modeTag + ")</gray> soimaan.</white>",
                "<white>Now playing album <yellow>" + VelocityMusicManager.escapeMm(album.name()) + "</yellow> <gray>(" + artistPart + album.trackCount() + " tracks • " + album.formattedTotalDuration() + " • " + modeTag + ")</gray>.</white>")));
    }

    private CompletableFuture<Suggestions> suggestAlbums(SuggestionsBuilder builder) {
        String query = builder.getRemaining().trim();
        for (SongCatalog.AlbumInfo album : musicManager.searchAlbums(query)) {
            String artist = album.primaryArtist();
            String tip = (artist.isBlank() ? "" : artist + " • ")
                    + album.trackCount() + " kpl • " + album.formattedTotalDuration();
            builder.suggest(album.name(), new LiteralMessage(tip));
        }
        return builder.buildFuture();
    }

    private String buildSongSuggestionTooltip(Song song) {
        StringBuilder sb = new StringBuilder();
        String artist = musicManager.getSongArtist(song);
        if (!artist.isBlank()) {
            sb.append(artist).append(" • ");
        }
        String album = song.getMetadata() != null ? song.getMetadata().getAlbum().trim() : "";
        if (!album.isBlank()) {
            sb.append("💿 ").append(album);
            String frac = musicManager.formatAlbumTrackFraction(song);
            if (!frac.isEmpty()) {
                sb.append(" #").append(frac);
            }
            sb.append(" • ");
        }
        sb.append(VelocityMusicManager.songLength(song));
        return sb.toString();
    }
}
