package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.music.engine.model.Song;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Platform-neutral in-memory song catalog backed by {@link SongLibraryLoader}.
 * Shared between Paper, Minestom, and any other platform hosting MusicBlocks or song playback.
 */
public class SongCatalog {

    private final CopyOnWriteArrayList<Song> songs = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, Song> namedSongs = new ConcurrentHashMap<>();
    private final AtomicBoolean loading = new AtomicBoolean(false);
    private volatile boolean loaded = false;

    public boolean tryBeginLoad() {
        if (!loading.compareAndSet(false, true)) {
            return false;
        }
        loaded = false;
        return true;
    }

    public void finishLoad(SongLibraryLoader.LoadResult result) {
        songs.clear();
        namedSongs.clear();
        if (result != null) {
            songs.addAll(result.songs());
            namedSongs.putAll(result.namedSongs());
        }
        loaded = true;
        loading.set(false);
    }

    public void abortLoad() {
        loading.set(false);
    }

    public SongLibraryLoader.LoadResult loadBlocking(
            Path songsDir,
            String remoteUrl,
            String username,
            String password,
            boolean localFirst,
            @Nullable Consumer<String> infoLogger,
            @Nullable Consumer<String> warnLogger
    ) {
        return SongLibraryLoader.load(songsDir, remoteUrl, username, password, localFirst, infoLogger, warnLogger);
    }

    public boolean isLoading() {
        return loading.get();
    }

    public boolean isLoaded() {
        return loaded;
    }

    public List<Song> getAllRawSongs() {
        return songs;
    }

    public Map<String, Song> getNamedSongsMap() {
        return namedSongs;
    }

    public ArrayList<Song> getSongs() {
        ArrayList<Song> visible = new ArrayList<>(songs.size());
        for (Song song : songs) {
            if (isNotUnlisted(song)) {
                visible.add(song);
            }
        }
        return visible;
    }

    public @Nullable Song getSong(@Nullable String name) {
        if (name == null) {
            return null;
        }
        Song song = namedSongs.get(name);
        return isNotUnlisted(song) ? song : null;
    }

    public @Nullable Song getUnlistedSong(@Nullable String name) {
        if (name == null) {
            return null;
        }
        return namedSongs.get(name);
    }

    public @Nullable Song findSongCaseInsensitive(@Nullable String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        Song exact = getSong(title);
        if (exact != null) {
            return exact;
        }
        for (Song song : songs) {
            if (isNotUnlisted(song) && song.getMetadata().getTitle().equalsIgnoreCase(title)) {
                return song;
            }
        }
        return null;
    }

    public List<Song> getFilteredSortedSongs(@Nullable String filter, MusicSorting sorting) {
        String q = filter != null ? filter.trim().toLowerCase(Locale.ROOT) : "";
        MusicSorting effectiveSort = sorting != null ? sorting : MusicSorting.ALPHABETICAL;
        Comparator<Song> comparator = switch (effectiveSort) {
            case ALPHABETICAL -> Comparator.comparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            case ARTIST -> Comparator.comparing(SongCatalog::getSongArtist, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(s -> s.getMetadata().getAlbum(), String.CASE_INSENSITIVE_ORDER)
                    .thenComparingInt(SongCatalog::trackNumberSortKey)
                    .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            case LENGTH -> Comparator.comparingDouble(Song::getSongLengthInSeconds)
                    .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
            case DATE_ADDED -> Comparator.comparingLong((Song s) -> s.getMetadata().getFileTime()).reversed()
                    .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);
        };

        return getSongs().stream()
                .filter(song -> q.isEmpty()
                        || song.getMetadata().getTitle().toLowerCase(Locale.ROOT).contains(q)
                        || getSongArtist(song).toLowerCase(Locale.ROOT).contains(q)
                        || song.getMetadata().getAlbum().toLowerCase(Locale.ROOT).contains(q))
                .sorted(comparator)
                .toList();
    }

    /**
     * Sort key placing 1-based album track numbers in ascending order (1, 2, 3, ...) before unnumbered tracks (0).
     */
    public static int trackNumberSortKey(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) {
            return Integer.MAX_VALUE;
        }
        int num = song.getMetadata().getTrackNumber();
        return num > 0 ? num : Integer.MAX_VALUE;
    }

    public static String getSongArtist(@Nullable Song song) {
        if (song == null || song.getMetadata() == null) {
            return "";
        }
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

    public static String formatSongLength(@Nullable Song song) {
        if (song == null) {
            return "00:00";
        }
        return formatDuration(Math.max(0L, (long) song.getSongLengthInSeconds()));
    }

    public static String formatDuration(long totalSeconds) {
        long safe = Math.max(0L, totalSeconds);
        long hours = safe / 3600;
        long mins = (safe % 3600) / 60;
        long secs = safe % 60;
        if (hours > 0) {
            return String.format("%d:%02d:%02d", hours, mins, secs);
        }
        return String.format("%02d:%02d", mins, secs);
    }

    public static String truncateText(@Nullable String text, int maxChars) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (maxChars <= 1 || trimmed.length() <= maxChars) {
            return trimmed;
        }
        return trimmed.substring(0, maxChars - 1).trim() + "…";
    }

    /**
     * Auto-computed album metadata aggregated from catalog songs sharing the same album name
     * (case-insensitive), sorted in album track order.
     */
    public record AlbumInfo(
            String name,
            String primaryArtist,
            List<Song> tracks,
            long totalDurationSeconds,
            boolean hasLyrics
    ) {
        public String key() {
            return name.toLowerCase(Locale.ROOT);
        }

        public int trackCount() {
            return tracks.size();
        }

        public String formattedTotalDuration() {
            return formatDuration(totalDurationSeconds);
        }

        public int indexOf(@Nullable Song song) {
            if (song == null) {
                return -1;
            }
            for (int i = 0; i < tracks.size(); i++) {
                if (tracks.get(i) == song) {
                    return i;
                }
            }
            String title = song.getMetadata() != null ? song.getMetadata().getTitle() : null;
            if (title != null && !title.isBlank()) {
                for (int i = 0; i < tracks.size(); i++) {
                    Song candidate = tracks.get(i);
                    if (candidate.getMetadata() != null
                            && title.equalsIgnoreCase(candidate.getMetadata().getTitle())) {
                        return i;
                    }
                }
            }
            return -1;
        }

        public int displayTrackNumber(@Nullable Song song) {
            if (song != null && song.getMetadata() != null && song.getMetadata().getTrackNumber() > 0) {
                return song.getMetadata().getTrackNumber();
            }
            int idx = indexOf(song);
            return idx >= 0 ? idx + 1 : 0;
        }

        /**
         * Formats the track position badge cleanly for UI tooltips, chat, and BossBar:
         * e.g. {@code "3/10"} for full multi-track albums, {@code "5"} for partial albums where
         * {@code trackNumber > trackCount()}, or {@code ""} when unnumbered in a single-track album.
         */
        public String formatTrackFraction(@Nullable Song song) {
            if (song == null) {
                return "";
            }
            int explicit = song.getMetadata() != null ? song.getMetadata().getTrackNumber() : 0;
            int pos = displayTrackNumber(song);
            if (pos <= 0) {
                return "";
            }
            int total = tracks.size();
            if (total > 1 && pos <= total) {
                return pos + "/" + total;
            }
            if (explicit > 0) {
                return String.valueOf(explicit);
            }
            return "";
        }
    }

    public List<AlbumInfo> getAlbums() {
        return buildAlbums(getSongs());
    }

    /**
     * Groups the given songs into sorted {@link AlbumInfo} entries automatically without requiring
     * any separate album manifest file. Albums with fewer than 2 songs are omitted from the listing.
     */
    public static List<AlbumInfo> buildAlbums(@Nullable Collection<Song> songs) {
        if (songs == null || songs.isEmpty()) {
            return List.of();
        }
        Map<String, List<Song>> grouped = new LinkedHashMap<>();
        Map<String, String> displayNames = new LinkedHashMap<>();
        for (Song song : songs) {
            if (song == null || song.getMetadata() == null) {
                continue;
            }
            String album = song.getMetadata().getAlbum();
            if (album == null) {
                continue;
            }
            String trimmed = album.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String key = trimmed.toLowerCase(Locale.ROOT);
            displayNames.putIfAbsent(key, trimmed);
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(song);
        }

        if (grouped.isEmpty()) {
            return List.of();
        }

        Comparator<Song> trackComparator = Comparator.comparingInt(SongCatalog::trackNumberSortKey)
                .thenComparing(s -> s.getMetadata().getTitle(), String.CASE_INSENSITIVE_ORDER);

        List<AlbumInfo> result = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<Song>> entry : grouped.entrySet()) {
            if (entry.getValue().size() < 2) {
                continue;
            }
            String key = entry.getKey();
            String name = displayNames.get(key);
            List<Song> ordered = entry.getValue().stream().sorted(trackComparator).toList();

            double totalSecs = 0.0;
            boolean hasLyrics = false;
            Map<String, Integer> artistCounts = new LinkedHashMap<>();
            Map<String, String> artistDisplay = new LinkedHashMap<>();
            int attributedTracks = 0;

            for (Song s : ordered) {
                totalSecs += Math.max(0.0, s.getSongLengthInSeconds());
                if (!hasLyrics && s.isTimelineSong()
                        && s.getTimelineData() != null
                        && s.getTimelineData().hasLyrics()) {
                    hasLyrics = true;
                }
                String artist = getSongArtist(s);
                if (!artist.isBlank()) {
                    attributedTracks++;
                    String aKey = artist.toLowerCase(Locale.ROOT);
                    artistDisplay.putIfAbsent(aKey, artist);
                    artistCounts.merge(aKey, 1, Integer::sum);
                }
            }

            String primaryArtist = "";
            if (!artistCounts.isEmpty()) {
                String topKey = null;
                int topCount = 0;
                for (Map.Entry<String, Integer> ac : artistCounts.entrySet()) {
                    if (ac.getValue() > topCount) {
                        topCount = ac.getValue();
                        topKey = ac.getKey();
                    }
                }
                if (artistCounts.size() >= 3 && topCount * 2 < attributedTracks) {
                    primaryArtist = "Eri artisteja";
                } else if (topKey != null) {
                    primaryArtist = artistDisplay.getOrDefault(topKey, "");
                }
            }

            result.add(new AlbumInfo(
                    name,
                    primaryArtist,
                    ordered,
                    Math.max(0L, Math.round(totalSecs)),
                    hasLyrics
            ));
        }

        result.sort(Comparator.comparing(AlbumInfo::name, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(result);
    }

    private static boolean isNotUnlisted(@Nullable Song song) {
        return song != null && !song.isUnlisted();
    }
}
