package net.gahvila.gahvilacore.velocity.music;

import de.leonhard.storage.Json;
import de.leonhard.storage.Yaml;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.Music.MusicSorting;
import net.gahvila.gahvilacore.Music.engine.NBSAPI;
import net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import net.gahvila.gahvilacore.Music.engine.player.AudioListener;
import net.gahvila.gahvilacore.Music.engine.player.SongPlayer;
import net.gahvila.gahvilacore.Music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocityPacketSoundEmitter;
import net.gahvila.gahvilacore.velocity.music.emitter.VelocitySpeakerSoundEmitter;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;
import net.gahvila.gahvilacore.Music.engine.events.MusicBeatEvent;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityMusicManager {

    public static final MinecraftChannelIdentifier MUSIC_SYNC_CHANNEL = MinecraftChannelIdentifier.from("gahvila:music_sync");

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final PlayerPositionTracker positionTracker;

    private final Json musicData;
    private volatile Yaml cachedConfig;
    private final VelocityPacketSoundEmitter sharedPacketEmitter;
    private final List<Song> songs = new CopyOnWriteArrayList<>();
    private volatile List<Song> listedSongs = List.of();
    private final Map<MusicSorting, List<Song>> sortedSongsCache = new ConcurrentHashMap<>();
    private final Map<String, Song> namedSong = new ConcurrentHashMap<>();

    private final Map<UUID, SongPlayer> playerSongPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> progressBars = new ConcurrentHashMap<>();
    private final Map<UUID, BossBar> radioBars = new ConcurrentHashMap<>();
    private final Set<UUID> worldReadyPlayers = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Integer> playerVolume = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> radioEnabled = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> speakerEnabled = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> autoEnabled = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> crossfadeEnabled = new ConcurrentHashMap<>();
    private final Map<UUID, MusicSorting> playerSorting = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastMenuPage = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBeatSentTime = new ConcurrentHashMap<>();

    private SongPlayer radioPlayer;
    private volatile boolean isLoading = false;
    private volatile boolean isLoaded = false;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public VelocityMusicManager(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger, Path dataDirectory, PlayerPositionTracker positionTracker) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.positionTracker = positionTracker;
        this.sharedPacketEmitter = new VelocityPacketSoundEmitter(server, positionTracker);

        try {
            Files.createDirectories(dataDirectory);
        } catch (IOException ignored) {}

        this.musicData = new Json("music_data.json", dataDirectory.toString());
        this.cachedConfig = new Yaml("config.yml", dataDirectory.toString());

        startProgressLoop();
    }

    public GahvilaCoreVelocity getPlugin() {
        return plugin;
    }

    public void registerChannel() {
        server.getChannelRegistrar().register(MUSIC_SYNC_CHANNEL);
    }

    public void onMusicBeat(MusicBeatEvent event) {
        if (event == null || event.player() == null) return;
        Collection<AudioListener> listeners = event.player().getListeners().values();
        if (listeners.isEmpty()) return;

        long now = System.currentTimeMillis();
        for (AudioListener listener : listeners) {
            UUID uuid = listener.uuid();
            Long last = lastBeatSentTime.get(uuid);
            if (last != null && (now - last) < 45) {
                continue; // rate-limit to ~20/sec per player (aligned with 20 TPS Paper loop)
            }
            lastBeatSentTime.put(uuid, now);

            Player player = server.getPlayer(uuid).orElse(null);
            if (player == null) continue;

            player.getCurrentServer().ifPresent(serverConn -> {
                try {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream(36);
                    DataOutputStream out = new DataOutputStream(baos);
                    out.writeUTF("beat");
                    out.writeLong(uuid.getMostSignificantBits());
                    out.writeLong(uuid.getLeastSignificantBits());
                    out.writeFloat(event.tempo());
                    out.writeFloat(event.energy());
                    out.writeBoolean(event.bassKick());
                    out.writeBoolean(event.highAccent());
                    out.writeFloat(event.averagePitch());

                    byte[] data = baos.toByteArray();
                    boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                    if (!sent) {
                        serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                    }
                } catch (IOException ignored) {}
            });
        }
    }

    public void sendMusicState(UUID uuid, boolean isPlaying, float tempo, String title) {
        if (uuid == null) return;
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null) return;

        final float clampedTempo = isPlaying ? Math.max(10.0f, Math.min(28.0f, tempo)) : 0.0f;

        player.getCurrentServer().ifPresent(serverConn -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF("state");
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                out.writeBoolean(isPlaying);
                out.writeFloat(clampedTempo);
                out.writeUTF(title != null ? title : "");

                byte[] data = baos.toByteArray();
                boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                if (!sent) {
                    serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                }
            } catch (IOException ignored) {}
        });
    }

    public void syncPackStatus(Player player) {
        if (player == null) return;
        boolean active = InstrumentsPack.isPackActive(player.getUniqueId());
        sendPackStatus(player.getUniqueId(), active);
    }

    public void sendPackStatus(UUID uuid, boolean active) {
        if (uuid == null) return;
        Player player = server.getPlayer(uuid).orElse(null);
        if (player == null) return;

        player.getCurrentServer().ifPresent(serverConn -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF("pack_status");
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                out.writeBoolean(active);

                byte[] data = baos.toByteArray();
                boolean sent = serverConn.sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                if (!sent) {
                    serverConn.getServer().sendPluginMessage(MUSIC_SYNC_CHANNEL, data);
                }
            } catch (IOException ignored) {}
        });
    }

    public void stopAll() {
        if (radioPlayer != null) {
            radioPlayer.stop();
        }
        playerSongPlayers.values().forEach(SongPlayer::stop);
        playerSongPlayers.clear();
        scheduler.shutdownNow();
    }

    public Yaml getConfig() {
        Yaml cfg = this.cachedConfig;
        if (cfg == null) {
            cfg = new Yaml("config.yml", dataDirectory.toString());
            this.cachedConfig = cfg;
        }
        return cfg;
    }

    public void reloadConfig() {
        this.cachedConfig = new Yaml("config.yml", dataDirectory.toString());
    }

    public String getDownloadUrl() {
        return getConfig().getOrDefault("download-server-url", "");
    }

    public String getDownloadUsername() {
        return getConfig().getOrDefault("download-server-username", "admin");
    }

    public String getDownloadPassword() {
        return getConfig().getOrDefault("download-server-password", "1234");
    }

    public String getEffectiveGahvilaPackUrl() {
        String packUrl = getConfig().getOrDefault("gahvila-pack-url",
                getConfig().getOrDefault("music-resource-pack-url", ""));
        if (packUrl != null && !packUrl.isBlank()) {
            return packUrl.trim();
        }
        String dlUrl = getDownloadUrl();
        if (dlUrl != null && !dlUrl.isBlank()) {
            return dlUrl.endsWith("/") ? dlUrl + "Instruments.zip" : dlUrl + "/Instruments.zip";
        }
        return "";
    }

    public String getEffectiveMusicResourcePackUrl() {
        return getEffectiveGahvilaPackUrl();
    }

    public void sendGahvilaPack(Player player) {
        String url = getEffectiveGahvilaPackUrl();
        if (url == null || url.isBlank()) return;

        try {
            Yaml config = getConfig();
            var builder = server.createResourcePackBuilder(url);
            String hashHex = config.getOrDefault("gahvila-pack-hash",
                    config.getOrDefault("music-resource-pack-hash", ""));
            byte[] hash = parseHexHash(hashHex);
            if (hash != null) {
                builder.setHash(hash);
            }
            String prompt = config.getOrDefault("gahvila-pack-prompt",
                    config.getOrDefault("music-resource-pack-prompt", "<yellow>Gahvila:</yellow> Lataa Gahvila-paketti parasta pelikokemusta varten."));
            if (prompt != null && !prompt.isBlank()) {
                builder.setPrompt(toMM(prompt));
            }
            boolean required = config.getOrDefault("gahvila-pack-required",
                    config.getOrDefault("music-resource-pack-required", false));
            builder.setShouldForce(required);

            player.sendResourcePackOffer(builder.build());
        } catch (Exception e) {
            logger.warn("Failed to send Gahvila pack to {}: {}", player.getUsername(), e.getMessage());
        }
    }

    public void sendMusicResourcePack(Player player) {
        sendGahvilaPack(player);
    }

    private static byte[] parseHexHash(String hex) {
        if (hex == null || hex.isBlank()) return null;
        String clean = hex.trim().toLowerCase(Locale.ROOT);
        if (clean.length() != 40) return null;
        try {
            byte[] bytes = new byte[20];
            for (int i = 0; i < 20; i++) {
                int index = i * 2;
                bytes[i] = (byte) Integer.parseInt(clean.substring(index, index + 2), 16);
            }
            return bytes;
        } catch (Exception e) {
            return null;
        }
    }

    public List<Song> getSongs() {
        return listedSongs;
    }

    public List<Song> getSongsSorted(Player player) {
        MusicSorting sorting = getSorting(player);
        return sortedSongsCache.getOrDefault(sorting, listedSongs);
    }

    private void rebuildSongCaches() {
        List<Song> listed = songs.stream().filter(this::isNotUnlisted).toList();
        this.listedSongs = listed;
        for (MusicSorting sorting : MusicSorting.values()) {
            Comparator<Song> comparator = switch (sorting) {
                case ALPHABETICAL -> Comparator.comparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
                case ARTIST -> Comparator.comparing(this::getSongArtist, String.CASE_INSENSITIVE_ORDER);
                case LENGTH -> Comparator.comparingLong(Song::getSongLength);
                case DATE_ADDED -> Comparator.comparingLong((Song s) -> s.getMetadata().getFileTime()).reversed()
                        .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            };
            sortedSongsCache.put(sorting, listed.stream().sorted(comparator).toList());
        }
    }

    public String getSongArtist(Song song) {
        if (song == null) return "";
        String orig = song.getMetadata().getOriginalAuthor();
        if (orig != null && !orig.isBlank()) {
            return orig.trim();
        }
        String author = song.getMetadata().getAuthor();
        if (author != null && !author.isBlank()) {
            return author.trim();
        }
        return "";
    }

    public Song getSong(String title) {
        if (title == null) return null;
        Song song = namedSong.get(title);
        if (song != null && isNotUnlisted(song)) {
            return song;
        }
        return null;
    }

    public Song getUnlistedSong(String title) {
        if (title == null) return null;
        return namedSong.get(title);
    }

    public Song findSong(String query) {
        if (query == null || query.isBlank()) return null;
        String cleanQuery = query.trim();

        // 1. Direct exact title lookup (fast path, handles unlisted if exact title)
        Song exact = namedSong.get(cleanQuery);
        if (exact != null) {
            return exact;
        }

        // 2. Case-insensitive exact title match among listed songs
        for (Song song : getSongs()) {
            if (song.getMetadata().getTitle().equalsIgnoreCase(cleanQuery)) {
                return song;
            }
        }

        // 3. Ranked search taking artist and multi-word queries into account
        List<Song> ranked = searchSongs(cleanQuery);
        return ranked.isEmpty() ? null : ranked.get(0);
    }

    public List<Song> searchSongs(String query) {
        if (query == null || query.isBlank()) {
            return getSongs();
        }

        String q = query.trim().toLowerCase(Locale.ROOT);
        String[] tokens = q.split("[\\s\\-_]+");

        record ScoredSong(Song song, int score, int lengthDiff) implements Comparable<ScoredSong> {
            @Override
            public int compareTo(ScoredSong o) {
                int cmp = Integer.compare(o.score, this.score);
                if (cmp != 0) return cmp;
                int diffCmp = Integer.compare(this.lengthDiff, o.lengthDiff);
                if (diffCmp != 0) return diffCmp;
                return this.song.getMetadata().getTitle().compareToIgnoreCase(o.song.getMetadata().getTitle());
            }
        }

        List<ScoredSong> matches = new ArrayList<>();

        for (Song song : getSongs()) {
            String title = song.getMetadata().getTitle().toLowerCase(Locale.ROOT);
            String origAuthor = song.getMetadata().getOriginalAuthor().toLowerCase(Locale.ROOT);
            String author = song.getMetadata().getAuthor().toLowerCase(Locale.ROOT);
            String artist = getSongArtist(song).toLowerCase(Locale.ROOT);

            String combinedArtistTitle = (artist + " - " + title).trim();
            String combinedTitleArtist = (title + " - " + artist).trim();
            String combinedSpace = (artist + " " + title).trim();

            int score = 0;

            // Exact matches
            if (title.equals(q)) {
                score = 1000;
            } else if (combinedArtistTitle.equals(q) || combinedTitleArtist.equals(q) || combinedSpace.equals(q)) {
                score = 950;
            } else if (origAuthor.equals(q)) {
                score = 900;
            } else if (author.equals(q)) {
                score = 880;
            }
            // Prefix matches
            else if (title.startsWith(q)) {
                score = 800;
            } else if (combinedArtistTitle.startsWith(q) || combinedSpace.startsWith(q)) {
                score = 780;
            } else if (origAuthor.startsWith(q)) {
                score = 750;
            } else if (author.startsWith(q)) {
                score = 720;
            }
            // Word boundary matches
            else if (containsWordStartingWith(title, q)) {
                score = 700;
            } else if (containsWordStartingWith(origAuthor, q) || containsWordStartingWith(author, q)) {
                score = 650;
            }
            // Substring matches
            else if (title.contains(q)) {
                score = 600;
            } else if (origAuthor.contains(q)) {
                score = 550;
            } else if (author.contains(q)) {
                score = 520;
            } else if (combinedArtistTitle.contains(q)) {
                score = 500;
            }

            // Multi-token matching
            if (tokens.length > 1) {
                int tokenScore = calculateTokenScore(tokens, title, origAuthor, author);
                if (tokenScore > 0) {
                    score = Math.max(score, tokenScore);
                }
            } else if (score == 0 && q.length() >= 4) {
                // Fuzzy matching for slight typos
                int distTitle = minLevenshteinAgainstWords(title, q);
                int distArtist = minLevenshteinAgainstWords(origAuthor, q);
                int bestDist = Math.min(distTitle, distArtist);
                if (bestDist <= 2) {
                    score = 300 - (bestDist * 50);
                }
            }

            if (score > 0) {
                int lengthDiff = Math.abs(title.length() - q.length());
                matches.add(new ScoredSong(song, score, lengthDiff));
            }
        }

        Collections.sort(matches);
        return matches.stream().map(ScoredSong::song).collect(Collectors.toList());
    }

    private static boolean containsWordStartingWith(String text, String prefix) {
        if (text == null || text.isBlank() || prefix == null || prefix.isBlank()) return false;
        String[] words = text.split("[\\s\\-_,.]+");
        for (String w : words) {
            if (w.startsWith(prefix)) return true;
        }
        return false;
    }

    private static int calculateTokenScore(String[] tokens, String titleLower, String origLower, String authorLower) {
        if (tokens.length == 0) return 0;
        int matchedTokens = 0;
        int titleMatches = 0;
        int artistMatches = 0;

        for (String token : tokens) {
            if (token.isBlank()) continue;
            boolean inTitle = titleLower.contains(token);
            boolean inArtist = origLower.contains(token) || authorLower.contains(token);
            if (inTitle || inArtist) {
                matchedTokens++;
                if (inTitle) titleMatches++;
                if (inArtist) artistMatches++;
            }
        }

        if (matchedTokens == tokens.length) {
            int bonus = (titleMatches > 0 && artistMatches > 0) ? 100 : 0;
            return 500 + bonus + (titleMatches * 50) + (artistMatches * 30);
        }
        return 0;
    }

    private static int minLevenshteinAgainstWords(String target, String query) {
        if (target == null || target.isBlank()) return 999;
        int min = levenshteinDistance(target, query);
        String[] words = target.split("[\\s\\-_,.]+");
        for (String word : words) {
            if (!word.isBlank()) {
                min = Math.min(min, levenshteinDistance(word, query));
            }
        }
        return min;
    }

    private static int levenshteinDistance(String s1, String s2) {
        int[] costs = new int[s2.length() + 1];
        for (int j = 0; j <= s2.length(); j++) {
            costs[j] = j;
        }
        for (int i = 1; i <= s1.length(); i++) {
            costs[0] = i;
            int nw = i - 1;
            for (int j = 1; j <= s2.length(); j++) {
                int cj = Math.min(1 + Math.min(costs[j], costs[j - 1]),
                        s1.charAt(i - 1) == s2.charAt(j - 1) ? nw : nw + 1);
                nw = costs[j];
                costs[j] = cj;
            }
        }
        return costs[s2.length()];
    }

    public boolean isNotUnlisted(Song song) {
        return song != null && !song.isUnlisted();
    }

    public SongPlayer getSongPlayer(Player player) {
        return playerSongPlayers.get(player.getUniqueId());
    }

    public SongPlayer getRadioPlayer() {
        return radioPlayer;
    }

    public boolean getRadioEnabled(Player player) {
        return radioEnabled.getOrDefault(player.getUniqueId(), false);
    }

    public boolean isPackEnabled(UUID uuid) {
        if (uuid == null) return false;
        if (InstrumentsPack.isPackActive(uuid)) {
            return true;
        }
        if (plugin.getProfileManager() == null) {
            return true;
        }
        return plugin.getProfileManager().isGahvilaPackEnabled(uuid);
    }

    public boolean getSavedRadio(Player player) {
        String key = player.getUniqueId() + ".radio";
        return musicData.contains(key) && musicData.getBoolean(key);
    }

    public void setRadioEnabled(Player player, boolean enabled) {
        setRadioEnabled(player, enabled, true);
    }

    public void setRadioEnabled(Player player, boolean enabled, boolean notify) {
        UUID uuid = player.getUniqueId();
        boolean wasEnabled = getRadioEnabled(player);
        if (wasEnabled == enabled) {
            return;
        }

        if (enabled && !isPackEnabled(uuid)) {
            if (notify) {
                player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi radiota.</red>"));
            }
            return;
        }

        radioEnabled.put(uuid, enabled);
        musicData.set(uuid + ".radio", enabled);

        if (enabled) {
            clearSongPlayer(player);
            if (radioPlayer != null) {
                radioPlayer.addListener(new AudioListener(0, uuid));
                if (radioPlayer.getCurrentSong() != null) {
                    Song rs = radioPlayer.getCurrentSong();
                    sendMusicState(uuid, true, rs.getTempo(radioPlayer.getTick()), rs.getMetadata().getTitle());
                }
            }
            showRadioBar(player);
            if (notify) {
                player.sendMessage(toMM("<green>Radio kytketty päälle."));
            }
        } else {
            if (radioPlayer != null) {
                radioPlayer.removeListener(uuid);
            }
            hideRadioBar(player);
            sendMusicState(uuid, false, 0.0f, "");
            if (notify) {
                player.sendMessage(toMM("<red>Radio sammutettu."));
            }
        }
    }

    public void removeRadioPlayer(Player player) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        radioEnabled.put(uuid, false);
        if (radioPlayer != null) {
            radioPlayer.removeListener(uuid);
        }
        hideRadioBar(player);
    }

    private synchronized void showRadioBar(Player player) {
        UUID uuid = player.getUniqueId();
        hideRadioBar(player);
        boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
        if ((!worldReadyPlayers.contains(uuid) && !isHeld) || !getRadioEnabled(player) || radioPlayer == null) {
            return;
        }
        Song current = radioPlayer.getCurrentSong();
        Component title = current != null
                ? formatSongBarTitle("Radio: ", NamedTextColor.YELLOW, current, radioPlayer.getSongPlaytime(), radioPlayer.getSongDuration())
                : Component.text("Ladataan radiota...", NamedTextColor.GRAY);
        float progress = (current != null && current.getSongLength() > 0)
                ? Math.min(1.0f, Math.max(0.0f, (float) radioPlayer.getTick() / current.getSongLength()))
                : 0.0f;

        BossBar bar = BossBar.bossBar(title, progress, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        player.showBossBar(bar);
        radioBars.put(uuid, bar);
    }

    private synchronized void hideRadioBar(Player player) {
        BossBar old = radioBars.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.hideBossBar(old);
            } catch (Exception ignored) {}
        }
    }

    private synchronized void showSongBar(Player player, Song song) {
        UUID uuid = player.getUniqueId();
        hideSongBar(player);
        boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
        if ((!worldReadyPlayers.contains(uuid) && !isHeld) || song == null) {
            return;
        }
        SongPlayer sp = playerSongPlayers.get(uuid);
        if (sp == null) {
            return;
        }
        float progress = song.getSongLength() > 0
                ? Math.min(1.0f, Math.max(0.0f, (float) sp.getTick() / song.getSongLength()))
                : 0.0f;
        String songTitle = (song.getMetadata() != null && song.getMetadata().getTitle() != null)
                ? song.getMetadata().getTitle()
                : "Tuntematon";
        BossBar bar = BossBar.bossBar(
                Component.text()
                        .append(Component.text("♪ ", NamedTextColor.YELLOW))
                        .append(Component.text(songTitle, NamedTextColor.WHITE))
                        .build(),
                progress,
                BossBar.Color.BLUE,
                BossBar.Overlay.PROGRESS
        );
        player.showBossBar(bar);
        progressBars.put(uuid, bar);
    }

    private synchronized void hideSongBar(Player player) {
        BossBar old = progressBars.remove(player.getUniqueId());
        if (old != null) {
            try {
                player.hideBossBar(old);
            } catch (Exception ignored) {}
        }
    }

    public void onPlayerPreSwitch(Player player) {
        worldReadyPlayers.remove(player.getUniqueId());
        hideRadioBar(player);
        hideSongBar(player);
    }

    public void onPlayerWorldReady(Player player) {
        if (player == null || !player.isActive() || player.getCurrentServer().isEmpty()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        boolean newlyReady = worldReadyPlayers.add(uuid);

        if (getSavedRadio(player) && !getRadioEnabled(player) && !playerSongPlayers.containsKey(uuid)) {
            setRadioEnabled(player, true, true);
        } else if (getRadioEnabled(player)) {
            if (radioPlayer != null && !radioPlayer.getListeners().containsKey(uuid)) {
                radioPlayer.addListener(new AudioListener(0, uuid));
            }
            if (newlyReady || !radioBars.containsKey(uuid)) {
                showRadioBar(player);
            }
            if (radioPlayer != null && radioPlayer.getCurrentSong() != null) {
                Song rs = radioPlayer.getCurrentSong();
                sendMusicState(uuid, radioPlayer.isPlaying(), rs.getTempo(radioPlayer.getTick()), rs.getMetadata().getTitle());
            }
        } else {
            SongPlayer sp = playerSongPlayers.get(uuid);
            if (sp != null && sp.getCurrentSong() != null) {
                if (newlyReady || !progressBars.containsKey(uuid)) {
                    showSongBar(player, sp.getCurrentSong());
                }
                sendMusicState(uuid, sp.isPlaying(), sp.getCurrentSong().getTempo(sp.getTick()), sp.getCurrentSong().getMetadata().getTitle());
            }
        }

        syncSpeakerListeners(player);
        addSpeakerListenerIfApplicable(player);
    }

    public void onPlayerDisconnect(Player player) {
        UUID uuid = player.getUniqueId();
        worldReadyPlayers.remove(uuid);
        lastBeatSentTime.remove(uuid);
        clearSongPlayer(player);
        if (getRadioEnabled(player)) {
            radioEnabled.remove(uuid);
            if (radioPlayer != null) {
                radioPlayer.removeListener(uuid);
            }
        }
        radioBars.remove(uuid);
    }

    public boolean getSpeakerEnabled(Player player) {
        return speakerEnabled.computeIfAbsent(player.getUniqueId(), k -> {
            String key = k + ".speaker";
            return musicData.contains(key) && musicData.getBoolean(key);
        });
    }

    public void setSpeakerEnabled(Player player, boolean enabled) {
        if (enabled) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            if (pm != null && !pm.isSpeakerEnabled(player.getUniqueId())) {
                speakerEnabled.put(player.getUniqueId(), false);
                musicData.set(player.getUniqueId() + ".speaker", false);
                player.sendMessage(toMM("<red>Kaiutintila on poistettu käytöstä profiiliasetuksissasi (/profile -> Asetukset).</red>"));
                return;
            }
        }

        speakerEnabled.put(player.getUniqueId(), enabled);
        musicData.set(player.getUniqueId() + ".speaker", enabled);

        SongPlayer sp = getSongPlayer(player);
        if (sp != null && sp.isPlaying() && sp.getCurrentSong() != null) {
            createSongPlayer(player, sp.getCurrentSong(), sp.getTick(), true);
        }
    }

    public boolean toggleSpeakerEnabled(Player player) {
        boolean current = getSpeakerEnabled(player);
        boolean newVal = !current;
        if (newVal) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            if (pm != null && !pm.isSpeakerEnabled(player.getUniqueId())) {
                player.sendMessage(toMM("<red>Kaiutintila on poistettu käytöstä profiiliasetuksissasi (/profile -> Asetukset).</red>"));
                return false;
            }
        }
        setSpeakerEnabled(player, newVal);
        return getSpeakerEnabled(player);
    }

    public void addSpeakerListenerIfApplicable(Player listenerPlayer) {
        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        if (pm != null && !pm.isSpeakerEnabled(listenerPlayer.getUniqueId())) return;

        String listenerServer = listenerPlayer.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (listenerServer.isBlank()) return;

        for (Map.Entry<UUID, SongPlayer> entry : playerSongPlayers.entrySet()) {
            UUID ownerUuid = entry.getKey();
            if (ownerUuid.equals(listenerPlayer.getUniqueId())) continue;

            Player owner = server.getPlayer(ownerUuid).orElse(null);
            if (owner == null || !owner.isActive()) continue;

            String ownerServer = owner.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (listenerServer.equalsIgnoreCase(ownerServer) && getSpeakerEnabled(owner)) {
                if (!entry.getValue().getListeners().containsKey(listenerPlayer.getUniqueId())) {
                    entry.getValue().addListener(new AudioListener(0, listenerPlayer.getUniqueId()));
                }
            }
        }
    }

    public void removeSpeakerListenerFromAll(UUID listenerUuid) {
        for (Map.Entry<UUID, SongPlayer> entry : playerSongPlayers.entrySet()) {
            UUID ownerUuid = entry.getKey();
            // NEVER remove the song owner from their own player!
            if (ownerUuid.equals(listenerUuid)) {
                continue;
            }
            SongPlayer sp = entry.getValue();
            if (sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter) {
                sp.removeListener(listenerUuid);
            }
        }
    }

    public void syncSpeakerListeners(Player speakerPlayer) {
        UUID ownerUuid = speakerPlayer.getUniqueId();
        SongPlayer sp = getSongPlayer(speakerPlayer);
        if (sp == null || !(sp.getSoundEmitter() instanceof VelocitySpeakerSoundEmitter)) {
            return;
        }

        // Ensure owner is always a listener in their own player
        if (!sp.getListeners().containsKey(ownerUuid)) {
            sp.addListener(new AudioListener(0, ownerUuid));
        }

        String currentServer = speakerPlayer.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        if (currentServer.isBlank()) {
            return;
        }

        // Remove listeners that are not on the speaker's current server (never remove the owner)
        for (UUID listenerUuid : new ArrayList<>(sp.getListeners().keySet())) {
            if (listenerUuid.equals(ownerUuid)) continue;

            Player listener = server.getPlayer(listenerUuid).orElse(null);
            if (listener == null || !listener.isActive()) {
                sp.removeListener(listenerUuid);
                continue;
            }
            String listenerServer = listener.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (!currentServer.equalsIgnoreCase(listenerServer)) {
                sp.removeListener(listenerUuid);
            }
        }

        // Add all active players currently on the speaker's server as listeners
        var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                : null;
        for (Player other : server.getAllPlayers()) {
            if (other.getUniqueId().equals(ownerUuid)) continue;
            if (pm != null && !pm.isSpeakerEnabled(other.getUniqueId())) continue;
            String otherServer = other.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (currentServer.equalsIgnoreCase(otherServer)) {
                if (!sp.getListeners().containsKey(other.getUniqueId())) {
                    sp.addListener(new AudioListener(0, other.getUniqueId()));
                }
            }
        }
    }

    public boolean getAutoEnabled(Player player) {
        return autoEnabled.computeIfAbsent(player.getUniqueId(), k -> {
            String key = k + ".auto";
            return musicData.contains(key) && musicData.getBoolean(key);
        });
    }

    public void setAutoEnabled(Player player, boolean enabled) {
        autoEnabled.put(player.getUniqueId(), enabled);
        musicData.set(player.getUniqueId() + ".auto", enabled);

        SongPlayer sp = getSongPlayer(player);
        if (sp != null && !getSpeakerEnabled(player)) {
            if (enabled) {
                getSongs().forEach(sp::queueSong);
                sp.loopQueue(true);
                sp.shuffleQueue();
            } else {
                sp.loopQueue(false);
            }
        }
    }

    public boolean toggleAutoEnabled(Player player) {
        boolean newVal = !getAutoEnabled(player);
        setAutoEnabled(player, newVal);
        return newVal;
    }

    public boolean getCrossfadeEnabled(Player player) {
        return crossfadeEnabled.computeIfAbsent(player.getUniqueId(), k -> {
            String key = k + ".crossfade";
            if (musicData.contains(key)) {
                return musicData.getBoolean(key);
            }
            Yaml cfg = getConfig();
            return !cfg.contains("default-crossfade") || cfg.getBoolean("default-crossfade");
        });
    }

    public void setCrossfadeEnabled(Player player, boolean enabled) {
        crossfadeEnabled.put(player.getUniqueId(), enabled);
        musicData.set(player.getUniqueId() + ".crossfade", enabled);
        SongPlayer sp = getSongPlayer(player);
        if (sp != null) {
            sp.setCrossfade(enabled);
        }
    }

    public boolean toggleCrossfade(Player player) {
        boolean newVal = !getCrossfadeEnabled(player);
        setCrossfadeEnabled(player, newVal);
        return newVal;
    }

    public MusicSorting getSorting(Player player) {
        return playerSorting.computeIfAbsent(player.getUniqueId(), k -> {
            String key = k + ".sorting";
            if (!musicData.contains(key)) {
                return MusicSorting.ALPHABETICAL;
            }
            String saved = musicData.getString(key);
            try {
                return MusicSorting.valueOf(saved);
            } catch (Exception e) {
                return MusicSorting.ALPHABETICAL;
            }
        });
    }

    public void setSorting(Player player, MusicSorting sorting) {
        playerSorting.put(player.getUniqueId(), sorting);
        musicData.set(player.getUniqueId() + ".sorting", sorting.name());
        lastMenuPage.put(player.getUniqueId(), 0);
    }

    public MusicSorting cycleSorting(Player player) {
        MusicSorting current = getSorting(player);
        MusicSorting next = switch (current) {
            case ALPHABETICAL -> MusicSorting.ARTIST;
            case ARTIST -> MusicSorting.LENGTH;
            case LENGTH -> MusicSorting.DATE_ADDED;
            case DATE_ADDED -> MusicSorting.ALPHABETICAL;
        };
        setSorting(player, next);
        return next;
    }

    public int getVolume(Player player) {
        return playerVolume.computeIfAbsent(player.getUniqueId(), k -> {
            String key = k + ".volume";
            if (musicData.contains(key)) {
                return musicData.getInt(key);
            }
            Yaml cfg = getConfig();
            return cfg.contains("default-volume") ? cfg.getInt("default-volume") : 5;
        });
    }

    public int getPage(Player player) {
        return lastMenuPage.getOrDefault(player.getUniqueId(), 0);
    }

    public void setPage(Player player, int page) {
        lastMenuPage.put(player.getUniqueId(), page);
    }

    public void setVolume(Player player, int vol) {
        vol = Math.max(1, Math.min(10, vol));
        playerVolume.put(player.getUniqueId(), vol);
        musicData.set(player.getUniqueId() + ".volume", vol);

        SongPlayer sp = getSongPlayer(player);
        if (sp != null) {
            sp.setVolume(volumeConverter(vol));
        }
    }

    public int volumeConverter(int volume) {
        return (int) Math.round(10.0 * Math.exp(0.2302585 * volume));
    }

    public void createSongPlayer(Player player, Song song, long tick, boolean playing) {
        if (!isPackEnabled(player.getUniqueId())) {
            player.sendMessage(toMM("<red>Sinulla ei ole Gahvila-pakettia käytössä. Ota se käyttöön profiilivalikon asetuksista (<yellow>/profiili</yellow>) kuunnellaksesi musiikkia.</red>"));
            return;
        }

        clearSongPlayer(player);
        if (getRadioEnabled(player)) {
            setRadioEnabled(player, false, false);
        }

        boolean speaker = getSpeakerEnabled(player);
        var emitter = speaker
                ? new VelocitySpeakerSoundEmitter(server, positionTracker, player.getUniqueId())
                : sharedPacketEmitter;

        SongPlayer songPlayer = new SongPlayer.Builder()
                .soundEmitter(emitter)
                .soundCategory(SoundCategory.RECORDS)
                .volume(volumeConverter(getVolume(player)))
                .transposeNotes(false)
                .build();

        songPlayer.addListener(new AudioListener(0, player.getUniqueId()));

        if (speaker) {
            var pm = net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance() != null
                    ? net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity.getInstance().getProfileManager()
                    : null;
            String serverName = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (!serverName.isBlank()) {
                for (Player other : server.getAllPlayers()) {
                    if (!other.getUniqueId().equals(player.getUniqueId())) {
                        if (pm != null && !pm.isSpeakerEnabled(other.getUniqueId())) continue;
                        String otherServer = other.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
                        if (serverName.equalsIgnoreCase(otherServer)) {
                            songPlayer.addListener(new AudioListener(0, other.getUniqueId()));
                        }
                    }
                }
            }
        }

        songPlayer.playSong(song, tick);
        songPlayer.setCrossfade(getCrossfadeEnabled(player));
        songPlayer.setMusicBeatListener(this::onMusicBeat);

        // Automatic playback: queue all songs, loop and shuffle
        if (!speaker && getAutoEnabled(player)) {
            getSongs().forEach(songPlayer::queueSong);
            songPlayer.loopQueue(true);
            songPlayer.shuffleQueue();
        }

        // Clean up immediately when song stops/completes
        songPlayer.setSongEndListener(event -> {
            clearSongPlayer(player);
        });

        // Update BossBar when next song in queue starts
        songPlayer.setSongNextListener(event -> {
            Song next = event.getSongPlayer().getCurrentSong();
            if (next != null) {
                UUID uuid = player.getUniqueId();
                if (worldReadyPlayers.contains(uuid)) {
                    BossBar bar = progressBars.get(uuid);
                    if (bar != null) {
                        String nextTitle = (next.getMetadata() != null && next.getMetadata().getTitle() != null)
                                ? next.getMetadata().getTitle()
                                : "Tuntematon";
                        bar.name(Component.text()
                                .append(Component.text("♪ ", NamedTextColor.YELLOW))
                                .append(Component.text(nextTitle, NamedTextColor.WHITE))
                                .build());
                        bar.progress(0.0f);
                    }
                }
                player.sendMessage(toMM("<white>Nyt soi: <yellow>" + next.getMetadata().getTitle()));
                sendMusicState(player.getUniqueId(), true, next.getTempo(0), next.getMetadata().getTitle());
            }
        });

        if (playing) {
            songPlayer.play();
        } else {
            songPlayer.pause();
        }

        playerSongPlayers.put(player.getUniqueId(), songPlayer);
        showSongBar(player, song);
        sendMusicState(player.getUniqueId(), playing, song.getTempo(tick), song.getMetadata().getTitle());
    }

    public void clearSongPlayer(Player player) {
        UUID uuid = player.getUniqueId();
        hideSongBar(player);
        SongPlayer sp = playerSongPlayers.remove(uuid);
        if (sp != null) {
            sp.stop();
        }
        sendMusicState(uuid, false, 0.0f, "");
    }

    public void playSong(Player player, SongPlayer songPlayer) {
        if (songPlayer != null) {
            songPlayer.play();
            BossBar bar = progressBars.get(player.getUniqueId());
            if (bar != null) {
                bar.color(BossBar.Color.BLUE);
            }
            Song s = songPlayer.getCurrentSong();
            sendMusicState(player.getUniqueId(), true, s != null ? s.getTempo(songPlayer.getTick()) : 20.0f, s != null ? s.getMetadata().getTitle() : "");
        }
    }

    public void pauseSong(Player player, SongPlayer songPlayer) {
        if (songPlayer != null) {
            songPlayer.pause();
            BossBar bar = progressBars.get(player.getUniqueId());
            if (bar != null) {
                bar.color(BossBar.Color.RED);
            }
            Song s = songPlayer.getCurrentSong();
            sendMusicState(player.getUniqueId(), false, s != null ? s.getTempo(songPlayer.getTick()) : 20.0f, s != null ? s.getMetadata().getTitle() : "");
        }
    }

    public void createRadioPlayer() {
        if (radioPlayer != null) {
            radioPlayer.stop();
        }

        radioPlayer = new SongPlayer.Builder()
                .soundEmitter(sharedPacketEmitter)
                .soundCategory(SoundCategory.RECORDS)
                .volume(volumeConverter(5))
                .transposeNotes(false)
                .build();

        List<Song> playableSongs = getSongs();
        if (!playableSongs.isEmpty()) {
            Song randomSong = playableSongs.get(ThreadLocalRandom.current().nextInt(playableSongs.size()));
            radioPlayer.playSong(randomSong);
        }

        playableSongs.forEach(radioPlayer::queueSong);
        radioPlayer.loopQueue(true);
        radioPlayer.shuffleQueue();
        radioPlayer.setCrossfade(true);
        radioPlayer.setMusicBeatListener(this::onMusicBeat);
        radioPlayer.play();

        // Re-attach any online players who already have radio enabled
        for (Player p : server.getAllPlayers()) {
            if (getRadioEnabled(p)) {
                radioPlayer.addListener(new AudioListener(0, p.getUniqueId()));
                if (worldReadyPlayers.contains(p.getUniqueId())) {
                    showRadioBar(p);
                }
            }
        }
    }

    public void loadSongs(Consumer<Long> onComplete) {
        if (isLoading) return;
        isLoading = true;
        isLoaded = false;
        long startTime = System.currentTimeMillis();

        CompletableFuture.runAsync(() -> {
            try {
                Path songsDir = dataDirectory.resolve("songs");
                Files.createDirectories(songsDir);

                List<Song> loadedSongs = new CopyOnWriteArrayList<>();
                Map<String, Song> loadedNamed = new ConcurrentHashMap<>();

                reloadConfig();
                Yaml config = getConfig();
                String remoteUrl = config.getOrDefault("download-server-url", "");
                String username = config.getOrDefault("download-server-username", "admin");
                String password = config.getOrDefault("download-server-password", "1234");

                int localCount = 0;

                // 1. Scan local files in plugins/GahvilaCore/songs/ (*.nbs and *.zip)
                try (var stream = Files.walk(songsDir)) {
                    var nbsFiles = stream.filter(Files::isRegularFile)
                            .filter(p -> p.toString().endsWith(".nbs") || p.toString().endsWith(".zip"))
                            .toList();
                    for (Path p : nbsFiles) {
                        try {
                            Song song = NBSAPI.INSTANCE.readSongFile(p.toFile());
                            if (song != null && !loadedNamed.containsKey(song.getMetadata().getTitle())) {
                                loadedSongs.add(song);
                                loadedNamed.put(song.getMetadata().getTitle(), song);
                                localCount++;
                            }
                        } catch (Exception e) {
                            logger.warn("Failed to parse local song {}: {}", p.getFileName(), e.getMessage());
                        }
                    }
                }

                int remoteCount = 0;

                // 2. Query remote download server if configured
                if (remoteUrl != null && !remoteUrl.isBlank()) {
                    logger.info("Connecting to song download server at: {}", remoteUrl);
                    try {
                        List<RemoteSongEntry> remoteFiles = getRemoteFileList(remoteUrl, username, password);
                        Month currentMonth = ZonedDateTime.now().getMonth();

                        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                            for (RemoteSongEntry entry : remoteFiles) {
                                executor.submit(() -> {
                                    try {
                                        String fileName = entry.fileName();
                                        String safeFileName = fileName.contains(" ") ? fileName.replace(" ", "%20") : fileName;
                                        URL fileUrl = new URL(remoteUrl.endsWith("/") ? remoteUrl + safeFileName : remoteUrl + "/" + safeFileName);
                                        Song song = downloadAndParseSong(fileUrl, username, password, entry.fileTime());
                                        if (song != null) {
                                            boolean isChristmas = song.getMetadata().getDescription() != null
                                                    && song.getMetadata().getDescription().toLowerCase().contains("christmas");
                                            if (currentMonth == Month.DECEMBER || !isChristmas) {
                                                if (!loadedNamed.containsKey(song.getMetadata().getTitle())) {
                                                    loadedSongs.add(song);
                                                    loadedNamed.put(song.getMetadata().getTitle(), song);
                                                }
                                            }
                                        }
                                    } catch (Exception e) {
                                        logger.warn("Failed to load remote song {}: {}", entry.fileName(), e.getMessage());
                                    }
                                });
                            }
                        }
                        remoteCount = loadedSongs.size() - localCount;
                    } catch (Exception e) {
                        logger.warn("Could not query remote song download server: {}", e.getMessage());
                    }
                }

                songs.clear();
                songs.addAll(loadedSongs);
                namedSong.clear();
                namedSong.putAll(loadedNamed);
                rebuildSongCaches();

                isLoaded = true;
                isLoading = false;

                createRadioPlayer();

                long elapsed = System.currentTimeMillis() - startTime;
                logger.info("Loaded {} total song(s) into library ({} local, {} remote) in {} ms.",
                        songs.size(), localCount, remoteCount, elapsed);

                if (songs.isEmpty()) {
                    logger.warn("No songs loaded! Place .nbs files into '{}' or configure 'download-server-url' in 'plugins/GahvilaCore/config.yml'.", songsDir);
                }

                if (onComplete != null) {
                    onComplete.accept(elapsed);
                }
            } catch (Exception e) {
                logger.error("Failed to load songs: {}", e.getMessage(), e);
                isLoading = false;
            }
        });
    }

    private record RemoteSongEntry(String fileName, long fileTime) {}

    private static final Pattern NGINX_DATE_PATTERN = Pattern.compile(
            "(\\d{2}-[A-Za-z]{3}-\\d{4}\\s+\\d{2}:\\d{2}(?::\\d{2})?|\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}(?::\\d{2})?)"
    );
    private static final DateTimeFormatter NGINX_DATE_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter NGINX_DATE_FMT_SEC = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss", Locale.ENGLISH);
    private static final DateTimeFormatter ISO_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH);

    private List<RemoteSongEntry> getRemoteFileList(String url, String username, String password) throws Exception {
        URL directoryUrl = new URL(url);
        HttpURLConnection connection = (HttpURLConnection) directoryUrl.openConnection();

        if (username != null && !username.isBlank()) {
            String auth = username + ":" + password;
            String encodedAuth = Base64.getEncoder().encodeToString(auth.getBytes());
            connection.setRequestProperty("Authorization", "Basic " + encodedAuth);
        }

        List<RemoteSongEntry> fileList = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(connection.getInputStream()))) {
            String inputLine;
            while ((inputLine = in.readLine()) != null) {
                if (inputLine.contains(".nbs")) {
                    int hrefIndex = inputLine.indexOf("href=\"");
                    int nbsIndex = inputLine.indexOf(".nbs");
                    if (hrefIndex != -1 && nbsIndex != -1 && nbsIndex > hrefIndex) {
                        String fileName = inputLine.substring(hrefIndex + 6, nbsIndex + 4);
                        long fileTime = 0L;
                        Matcher matcher = NGINX_DATE_PATTERN.matcher(inputLine);
                        if (matcher.find()) {
                            try {
                                String dateStr = matcher.group(1).trim();
                                LocalDateTime ldt;
                                if (Character.isDigit(dateStr.charAt(0)) && Character.isLetter(dateStr.charAt(3))) {
                                    ldt = dateStr.length() > 17
                                            ? LocalDateTime.parse(dateStr, NGINX_DATE_FMT_SEC)
                                            : LocalDateTime.parse(dateStr, NGINX_DATE_FMT);
                                } else {
                                    ldt = LocalDateTime.parse(dateStr.substring(0, Math.min(16, dateStr.length())), ISO_DATE_FMT);
                                }
                                fileTime = ldt.toInstant(ZoneOffset.UTC).toEpochMilli();
                            } catch (Exception ignored) {}
                        }
                        fileList.add(new RemoteSongEntry(fileName, fileTime));
                    }
                }
            }
        }
        return fileList;
    }

    private Song downloadAndParseSong(URL fileUrl, String username, String password, long listingTime) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) fileUrl.openConnection();

        if (username != null && !username.isBlank()) {
            String auth = username + ":" + password;
            String encodedAuth = Base64.getEncoder().encodeToString(auth.getBytes());
            connection.setRequestProperty("Authorization", "Basic " + encodedAuth);
        }

        int responseCode = connection.getResponseCode();
        if (responseCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
            throw new IOException("Failed to authenticate: " + responseCode);
        }

        long lastModified = connection.getLastModified();
        long effectiveTime = lastModified > 0 ? lastModified : listingTime;

        try (InputStream in = connection.getInputStream()) {
            Song song = NBSAPI.INSTANCE.readSongInputStream(in);
            if (song != null && effectiveTime > 0) {
                song.getMetadata().setFileTime(effectiveTime);
            }
            return song;
        }
    }

    private void startProgressLoop() {
        scheduler.scheduleAtFixedRate(() -> {
            try {
                // Radio progress (only format and send bossbar updates when at least one listener bar is active)
                if (radioPlayer != null && !radioBars.isEmpty()) {
                    Song current = radioPlayer.getCurrentSong();
                    if (current != null && current.getSongLength() > 0) {
                        float progress = Math.min(1.0f, Math.max(0.0f, (float) radioPlayer.getTick() / current.getSongLength()));
                        Component name = formatSongBarTitle("Radio: ", NamedTextColor.YELLOW, current, radioPlayer.getSongPlaytime(), radioPlayer.getSongDuration());
                        radioBars.forEach((uuid, bar) -> {
                            boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
                            if ((!worldReadyPlayers.contains(uuid) && !isHeld) || (!positionTracker.isReady(uuid) && !isHeld)) {
                                return;
                            }
                            if (Math.abs(bar.progress() - progress) >= 0.001f) {
                                bar.progress(progress);
                            }
                            bar.name(name);
                        });
                    }
                }

                // Player progress
                progressBars.forEach((uuid, bar) -> {
                    boolean isHeld = plugin.getReconnectManager() != null && plugin.getReconnectManager().isHolding(uuid);
                    if ((!worldReadyPlayers.contains(uuid) && !isHeld) || (!positionTracker.isReady(uuid) && !isHeld)) {
                        return;
                    }
                    SongPlayer sp = playerSongPlayers.get(uuid);
                    if (sp != null && sp.getCurrentSong() != null) {
                        Song current = sp.getCurrentSong();
                        if (!sp.isPlaying() && sp.getTick() >= current.getSongLength()) {
                            Player p = server.getPlayer(uuid).orElse(null);
                            if (p != null) {
                                clearSongPlayer(p);
                            }
                            return;
                        }
                        if (current.getSongLength() > 0) {
                            float progress = Math.min(1.0f, Math.max(0.0f, (float) sp.getTick() / current.getSongLength()));
                            if (Math.abs(bar.progress() - progress) >= 0.001f) {
                                bar.progress(progress);
                            }
                        }
                        BossBar.Color desiredColor = sp.isPlaying() ? BossBar.Color.BLUE : BossBar.Color.RED;
                        if (bar.color() != desiredColor) {
                            bar.color(desiredColor);
                        }
                        bar.name(formatSongBarTitle("♪ ", NamedTextColor.AQUA, current, sp.getSongPlaytime(), sp.getSongDuration()));
                    }
                });
            } catch (Exception ignored) {}
        }, 1, 1, TimeUnit.SECONDS);
    }

    public static Component formatSongBarTitle(String prefix, NamedTextColor prefixColor, Song song, long playtimeSeconds, long durationSeconds) {
        String title = (song != null && song.getMetadata() != null && song.getMetadata().getTitle() != null)
                ? song.getMetadata().getTitle()
                : "Tuntematon";
        return Component.text()
                .append(Component.text(prefix, prefixColor))
                .append(Component.text(title, NamedTextColor.WHITE))
                .append(Component.text(" (" + formatTime(playtimeSeconds) + " / " + formatTime(durationSeconds) + ")", NamedTextColor.GRAY))
                .build();
    }

    public static String formatTime(long seconds) {
        long mins = seconds / 60;
        long secs = seconds % 60;
        StringBuilder sb = new StringBuilder(5);
        if (mins < 10) sb.append('0');
        sb.append(mins).append(':');
        if (secs < 10) sb.append('0');
        sb.append(secs);
        return sb.toString();
    }

    public static String songLength(Song song) {
        if (song == null) return "00:00";
        return formatTime((long) song.getSongLengthInSeconds());
    }
}
