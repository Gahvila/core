package net.gahvila.gahvilacore.database;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Shared MariaDB repository for player and server-wide music listening statistics
 * ({@code gc_music_stats} and {@code gc_music_song_stats}).
 */
public class MusicStatsRepository {

    public record PlayerMusicStats(
            UUID uuid,
            String username,
            long totalSeconds,
            long personalSeconds,
            long radioSeconds,
            long speakerHostSeconds,
            long speakerListenerSeconds,
            long totalPlays,
            int uniqueSongs,
            int currentStreak,
            int bestStreak,
            int lastListenDay,
            boolean visualizerUnlocked
    ) {
        public static PlayerMusicStats empty(UUID uuid, String username) {
            return new PlayerMusicStats(uuid, username != null ? username : "", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false);
        }
    }

    public record LoadedPlayerBaseline(
            PlayerMusicStats summary,
            Set<String> heardSongKeys,
            List<String> likedSongKeys,
            List<String> recentSongKeys,
            Map<String, Long> songPlayCounts
    ) {}

    public record SongStatEntry(
            String songKey,
            String title,
            String author,
            String album,
            long playCount,
            long listenSeconds
    ) {}

    public record NamedStatEntry(
            String name,
            long playCount,
            long listenSeconds
    ) {}

    public record PlayerMusicStatsView(
            PlayerMusicStats summary,
            List<SongStatEntry> topSongs,
            @Nullable NamedStatEntry topArtist,
            @Nullable NamedStatEntry topAlbum
    ) {}

    public record SongDelta(
            String songKey,
            String title,
            String author,
            String album,
            long deltaPlays,
            long deltaSeconds,
            long lastPlayedMs
    ) {}

    public record FlushBatch(
            UUID uuid,
            String username,
            long deltaPersonalSeconds,
            long deltaRadioSeconds,
            long deltaSpeakerHostSeconds,
            long deltaSpeakerListenerSeconds,
            long deltaPlays,
            int currentStreak,
            int bestStreak,
            int lastListenDay,
            boolean visualizerUnlocked,
            Map<String, SongDelta> songDeltas
    ) {}

    private final MariaDbManager dbManager;
    private final Logger logger;

    public MusicStatsRepository(MariaDbManager dbManager, Logger logger) {
        this.dbManager = dbManager;
        this.logger = logger;
    }

    public boolean isAvailable() {
        return dbManager != null && dbManager.isAvailable();
    }

    /**
     * Loads a player's baseline stats and set of heard song keys synchronously (call from DB executor).
     */
    public LoadedPlayerBaseline loadBaselineSync(UUID uuid, String fallbackUsername) {
        if (!isAvailable() || uuid == null) {
            return new LoadedPlayerBaseline(
                    PlayerMusicStats.empty(uuid, fallbackUsername), Set.of(), List.of(), List.of(), Map.of());
        }
        String uid = uuid.toString();
        try (Connection conn = dbManager.getConnection()) {
            Set<String> heardKeys = loadHeardSongKeys(conn, uid);
            PlayerMusicStats summary = loadSummary(conn, uuid, fallbackUsername, heardKeys.size());
            List<String> likedKeys = loadLikedSongKeys(conn, uid);
            List<String> recentKeys = loadRecentSongKeys(conn, uid, 32);
            Map<String, Long> playCounts = loadSongPlayCounts(conn, uid);
            return new LoadedPlayerBaseline(summary, heardKeys, likedKeys, recentKeys, playCounts);
        } catch (SQLException e) {
            logger.warn("Failed to load music stats baseline for {}: {}", uuid, e.getMessage());
            return new LoadedPlayerBaseline(
                    PlayerMusicStats.empty(uuid, fallbackUsername), Set.of(), List.of(), List.of(), Map.of());
        }
    }

    /**
     * Persists or removes a liked song entry asynchronously.
     */
    public void setLikedAsync(UUID uuid, String songKey, boolean liked) {
        if (!isAvailable() || uuid == null || songKey == null || songKey.isBlank()) {
            return;
        }
        String uid = uuid.toString();
        String key = safeTruncate(songKey.toLowerCase(Locale.ROOT), 191);
        long now = System.currentTimeMillis();
        dbManager.getExecutor().execute(() -> {
            try (Connection conn = dbManager.getConnection()) {
                if (liked) {
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO gc_music_likes (uuid, song_key, liked_at)
                            VALUES (?, ?, ?)
                            ON DUPLICATE KEY UPDATE liked_at = VALUES(liked_at)
                            """)) {
                        ps.setString(1, uid);
                        ps.setString(2, key);
                        ps.setLong(3, now);
                        ps.executeUpdate();
                    }
                } else {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM gc_music_likes WHERE uuid = ? AND song_key = ?")) {
                        ps.setString(1, uid);
                        ps.setString(2, key);
                        ps.executeUpdate();
                    }
                }
            } catch (SQLException e) {
                logger.warn("Failed to update music like for {} ({}): {}", uuid, key, e.getMessage());
            }
        });
    }

    /**
     * Persists an incremental batch of listening time, play counts, streak, unlock state, and song stats.
     */
    public void flushBatchSync(FlushBatch batch) {
        if (!isAvailable() || batch == null || batch.uuid() == null) {
            return;
        }
        long deltaTotal = Math.max(0L, batch.deltaPersonalSeconds()) + Math.max(0L, batch.deltaRadioSeconds());
        boolean hasAggregateDelta = deltaTotal > 0
                || batch.deltaSpeakerHostSeconds() > 0
                || batch.deltaSpeakerListenerSeconds() > 0
                || batch.deltaPlays() > 0
                || batch.visualizerUnlocked();
        if (!hasAggregateDelta && (batch.songDeltas() == null || batch.songDeltas().isEmpty())) {
            return;
        }

        long now = System.currentTimeMillis();
        String uid = batch.uuid().toString();
        String user = safeTruncate(batch.username(), 16);

        try (Connection conn = dbManager.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO gc_music_stats (
                        uuid, username, total_seconds, personal_seconds, radio_seconds,
                        speaker_host_seconds, speaker_listener_seconds, total_plays,
                        current_streak, best_streak, last_listen_day, visualizer_unlocked, updated_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON DUPLICATE KEY UPDATE
                        username = IF(VALUES(username) <> '', VALUES(username), username),
                        total_seconds = total_seconds + VALUES(total_seconds),
                        personal_seconds = personal_seconds + VALUES(personal_seconds),
                        radio_seconds = radio_seconds + VALUES(radio_seconds),
                        speaker_host_seconds = speaker_host_seconds + VALUES(speaker_host_seconds),
                        speaker_listener_seconds = speaker_listener_seconds + VALUES(speaker_listener_seconds),
                        total_plays = total_plays + VALUES(total_plays),
                        current_streak = IF(VALUES(last_listen_day) >= last_listen_day, VALUES(current_streak), current_streak),
                        best_streak = GREATEST(best_streak, VALUES(best_streak)),
                        last_listen_day = GREATEST(last_listen_day, VALUES(last_listen_day)),
                        visualizer_unlocked = GREATEST(visualizer_unlocked, VALUES(visualizer_unlocked)),
                        updated_at = VALUES(updated_at)
                    """)) {
                ps.setString(1, uid);
                ps.setString(2, user);
                ps.setLong(3, deltaTotal);
                ps.setLong(4, Math.max(0L, batch.deltaPersonalSeconds()));
                ps.setLong(5, Math.max(0L, batch.deltaRadioSeconds()));
                ps.setLong(6, Math.max(0L, batch.deltaSpeakerHostSeconds()));
                ps.setLong(7, Math.max(0L, batch.deltaSpeakerListenerSeconds()));
                ps.setLong(8, Math.max(0L, batch.deltaPlays()));
                ps.setInt(9, Math.max(0, batch.currentStreak()));
                ps.setInt(10, Math.max(0, batch.bestStreak()));
                ps.setInt(11, Math.max(0, batch.lastListenDay()));
                ps.setBoolean(12, batch.visualizerUnlocked());
                ps.setLong(13, now);
                ps.executeUpdate();
            }

            if (batch.songDeltas() != null && !batch.songDeltas().isEmpty()) {
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO gc_music_song_stats (
                            uuid, song_key, song_title, song_author, song_album,
                            play_count, listen_seconds, last_played
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        ON DUPLICATE KEY UPDATE
                            song_title = IF(VALUES(song_title) <> '', VALUES(song_title), song_title),
                            song_author = IF(VALUES(song_author) <> '', VALUES(song_author), song_author),
                            song_album = IF(VALUES(song_album) <> '', VALUES(song_album), song_album),
                            play_count = play_count + VALUES(play_count),
                            listen_seconds = listen_seconds + VALUES(listen_seconds),
                            last_played = GREATEST(last_played, VALUES(last_played))
                        """)) {
                    for (SongDelta sd : batch.songDeltas().values()) {
                        if (sd.deltaPlays() <= 0 && sd.deltaSeconds() <= 0) continue;
                        ps.setString(1, uid);
                        ps.setString(2, safeTruncate(sd.songKey(), 191));
                        ps.setString(3, safeTruncate(sd.title(), 191));
                        ps.setString(4, safeTruncate(sd.author(), 191));
                        ps.setString(5, safeTruncate(sd.album(), 191));
                        ps.setLong(6, Math.max(0L, sd.deltaPlays()));
                        ps.setLong(7, Math.max(0L, sd.deltaSeconds()));
                        ps.setLong(8, sd.lastPlayedMs() > 0 ? sd.lastPlayedMs() : now);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
        } catch (SQLException e) {
            logger.warn("Failed to flush music stats batch for {}: {}", batch.uuid(), e.getMessage());
        }
    }

    public CompletableFuture<PlayerMusicStatsView> loadPlayerStatsViewAsync(UUID uuid, String fallbackUsername) {
        if (!isAvailable() || uuid == null) {
            return CompletableFuture.completedFuture(new PlayerMusicStatsView(
                    PlayerMusicStats.empty(uuid, fallbackUsername), List.of(), null, null
            ));
        }
        return CompletableFuture.supplyAsync(() -> loadPlayerStatsViewSync(uuid, fallbackUsername), dbManager.getExecutor());
    }

    public CompletableFuture<Optional<PlayerMusicStatsView>> loadPlayerStatsViewByUsernameAsync(String username) {
        if (!isAvailable() || username == null || username.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String trimmed = username.trim();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection conn = dbManager.getConnection()) {
                UUID resolved = findUuidByUsername(conn, trimmed);
                if (resolved == null) {
                    return Optional.empty();
                }
                return Optional.of(loadPlayerStatsViewWithConnection(conn, resolved, trimmed));
            } catch (SQLException e) {
                logger.warn("Failed to look up music stats for username '{}': {}", trimmed, e.getMessage());
                return Optional.empty();
            }
        }, dbManager.getExecutor());
    }

    private PlayerMusicStatsView loadPlayerStatsViewSync(UUID uuid, String fallbackUsername) {
        try (Connection conn = dbManager.getConnection()) {
            return loadPlayerStatsViewWithConnection(conn, uuid, fallbackUsername);
        } catch (SQLException e) {
            logger.warn("Failed to load music stats view for {}: {}", uuid, e.getMessage());
            return new PlayerMusicStatsView(PlayerMusicStats.empty(uuid, fallbackUsername), List.of(), null, null);
        }
    }

    private PlayerMusicStatsView loadPlayerStatsViewWithConnection(Connection conn, UUID uuid, String fallbackUsername) throws SQLException {
        String uid = uuid.toString();
        int uniqueCount = countUniqueSongs(conn, uid);
        PlayerMusicStats summary = loadSummary(conn, uuid, fallbackUsername, uniqueCount);
        List<SongStatEntry> topSongs = loadTopSongsForPlayer(conn, uid, 5);
        NamedStatEntry topArtist = loadTopArtistForPlayer(conn, uid);
        NamedStatEntry topAlbum = loadTopAlbumForPlayer(conn, uid);
        return new PlayerMusicStatsView(summary, topSongs, topArtist, topAlbum);
    }

    private PlayerMusicStats loadSummary(Connection conn, UUID uuid, String fallbackUsername, int uniqueSongs) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT username, total_seconds, personal_seconds, radio_seconds,
                       speaker_host_seconds, speaker_listener_seconds, total_plays,
                       current_streak, best_streak, last_listen_day, visualizer_unlocked
                FROM gc_music_stats
                WHERE uuid = ?
                LIMIT 1
                """)) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String dbName = nonNull(rs.getString("username"));
                    String effectiveName = !dbName.isBlank() ? dbName : nonNull(fallbackUsername);
                    return new PlayerMusicStats(
                            uuid,
                            effectiveName,
                            rs.getLong("total_seconds"),
                            rs.getLong("personal_seconds"),
                            rs.getLong("radio_seconds"),
                            rs.getLong("speaker_host_seconds"),
                            rs.getLong("speaker_listener_seconds"),
                            rs.getLong("total_plays"),
                            uniqueSongs,
                            rs.getInt("current_streak"),
                            rs.getInt("best_streak"),
                            rs.getInt("last_listen_day"),
                            rs.getBoolean("visualizer_unlocked")
                    );
                }
            }
        }
        return new PlayerMusicStats(uuid, nonNull(fallbackUsername), 0, 0, 0, 0, 0, 0, uniqueSongs, 0, 0, 0, false);
    }

    private Set<String> loadHeardSongKeys(Connection conn, String uid) throws SQLException {
        Set<String> keys = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT song_key FROM gc_music_song_stats WHERE uuid = ?")) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1);
                    if (key != null && !key.isBlank()) {
                        keys.add(key);
                    }
                }
            }
        }
        return keys;
    }

    private List<String> loadLikedSongKeys(Connection conn, String uid) throws SQLException {
        Set<String> keys = new LinkedHashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT song_key FROM gc_music_likes WHERE uuid = ? ORDER BY liked_at DESC")) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1);
                    if (key != null && !key.isBlank()) {
                        keys.add(key);
                    }
                }
            }
        } catch (SQLException e) {
            // Ignore gracefully if table migration is still initializing
            logger.debug("Could not load gc_music_likes for {}: {}", uid, e.getMessage());
        }
        return List.copyOf(keys);
    }

    private List<String> loadRecentSongKeys(Connection conn, String uid, int limit) throws SQLException {
        List<String> keys = new ArrayList<>(limit);
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT song_key FROM gc_music_song_stats
                WHERE uuid = ?
                ORDER BY last_played DESC, listen_seconds DESC
                LIMIT ?
                """)) {
            ps.setString(1, uid);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1);
                    if (key != null && !key.isBlank()) {
                        keys.add(key);
                    }
                }
            }
        }
        return List.copyOf(keys);
    }

    private Map<String, Long> loadSongPlayCounts(Connection conn, String uid) throws SQLException {
        Map<String, Long> counts = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT song_key, play_count FROM gc_music_song_stats WHERE uuid = ? AND play_count > 0")) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String key = rs.getString(1);
                    long plays = rs.getLong(2);
                    if (key != null && !key.isBlank() && plays > 0) {
                        counts.put(key, plays);
                    }
                }
            }
        }
        return counts;
    }

    private int countUniqueSongs(Connection conn, String uid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM gc_music_song_stats WHERE uuid = ?")) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private List<SongStatEntry> loadTopSongsForPlayer(Connection conn, String uid, int limit) throws SQLException {
        List<SongStatEntry> out = new ArrayList<>(limit);
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT song_key, song_title, song_author, song_album, play_count, listen_seconds
                FROM gc_music_song_stats
                WHERE uuid = ?
                ORDER BY play_count DESC, listen_seconds DESC
                LIMIT ?
                """)) {
            ps.setString(1, uid);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SongStatEntry(
                            rs.getString("song_key"),
                            nonNull(rs.getString("song_title")),
                            nonNull(rs.getString("song_author")),
                            nonNull(rs.getString("song_album")),
                            rs.getLong("play_count"),
                            rs.getLong("listen_seconds")
                    ));
                }
            }
        }
        return List.copyOf(out);
    }

    private @Nullable NamedStatEntry loadTopArtistForPlayer(Connection conn, String uid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT song_author, SUM(play_count) AS plays, SUM(listen_seconds) AS secs
                FROM gc_music_song_stats
                WHERE uuid = ? AND song_author <> ''
                GROUP BY song_author
                ORDER BY secs DESC, plays DESC
                LIMIT 1
                """)) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new NamedStatEntry(nonNull(rs.getString("song_author")), rs.getLong("plays"), rs.getLong("secs"));
                }
            }
        }
        return null;
    }

    private @Nullable NamedStatEntry loadTopAlbumForPlayer(Connection conn, String uid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT song_album, SUM(play_count) AS plays, SUM(listen_seconds) AS secs
                FROM gc_music_song_stats
                WHERE uuid = ? AND song_album <> ''
                GROUP BY song_album
                ORDER BY secs DESC, plays DESC
                LIMIT 1
                """)) {
            ps.setString(1, uid);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new NamedStatEntry(nonNull(rs.getString("song_album")), rs.getLong("plays"), rs.getLong("secs"));
                }
            }
        }
        return null;
    }

    private @Nullable UUID findUuidByUsername(Connection conn, String username) throws SQLException {
        String lower = username.toLowerCase(Locale.ROOT);
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT uuid FROM gc_music_stats WHERE LOWER(username) = ? LIMIT 1")) {
            ps.setString(1, lower);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return UUID.fromString(rs.getString(1));
                }
            }
        } catch (IllegalArgumentException ignored) {}

        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT uuid FROM gc_players WHERE LOWER(username) = ? LIMIT 1")) {
            ps.setString(1, lower);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return UUID.fromString(rs.getString(1));
                }
            }
        } catch (IllegalArgumentException ignored) {}
        return null;
    }

    private static String nonNull(@Nullable String s) {
        return s != null ? s : "";
    }

    private static String safeTruncate(@Nullable String s, int maxLen) {
        if (s == null) return "";
        String trimmed = s.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen);
    }
}
