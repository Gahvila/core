package net.gahvila.gahvilacore.music;

import net.gahvila.gahvilacore.music.engine.NBSAPI;
import net.gahvila.gahvilacore.music.engine.model.Song;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared loader for local and remote HTTP-indexed Note Block Studio (.nbs/.zip) songs.
 */
public final class SongLibraryLoader {

    public record LoadResult(
            List<Song> songs,
            Map<String, Song> namedSongs,
            int localCount,
            int remoteCount
    ) {}

    private record RemoteSongEntry(String fileName, long fileTime) {}

    private static final Pattern NGINX_DATE_PATTERN = Pattern.compile(
            "(\\d{2}-[A-Za-z]{3}-\\d{4}\\s+\\d{2}:\\d{2}(?::\\d{2})?|\\d{4}-\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}(?::\\d{2})?)"
    );
    private static final DateTimeFormatter NGINX_DATE_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter NGINX_DATE_FMT_SEC = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm:ss", Locale.ENGLISH);
    private static final DateTimeFormatter ISO_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ENGLISH);

    private static final Pattern REMOTE_HREF_PATTERN = Pattern.compile(
            "href=\"([^\"]+\\.(?:gmus(?:\\.json)?|nbs|zip))\"",
            Pattern.CASE_INSENSITIVE
    );

    private static boolean isSupportedSongFile(Path path) {
        String lower = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return lower.endsWith(".gmus")
                || lower.endsWith(".gmus.json")
                || lower.endsWith(".nbs")
                || lower.endsWith(".zip");
    }

    private SongLibraryLoader() {}

    public static LoadResult load(
            Path songsDir,
            String remoteUrl,
            String username,
            String password,
            boolean localFirst,
            Consumer<String> infoLogger,
            Consumer<String> warnLogger
    ) {
        List<Song> loadedSongs = new CopyOnWriteArrayList<>();
        Map<String, Song> loadedNamed = new ConcurrentHashMap<>();

        int localCount = 0;
        int remoteCount = 0;

        if (localFirst) {
            localCount = loadLocalSongs(songsDir, loadedSongs, loadedNamed, warnLogger);
            int beforeRemote = loadedSongs.size();
            loadRemoteSongs(remoteUrl, username, password, loadedSongs, loadedNamed, infoLogger, warnLogger);
            remoteCount = loadedSongs.size() - beforeRemote;
        } else {
            loadRemoteSongs(remoteUrl, username, password, loadedSongs, loadedNamed, infoLogger, warnLogger);
            remoteCount = loadedSongs.size();
            localCount = loadLocalSongs(songsDir, loadedSongs, loadedNamed, warnLogger);
        }

        return new LoadResult(loadedSongs, loadedNamed, localCount, remoteCount);
    }

    private static int loadLocalSongs(
            Path songsDir,
            List<Song> loadedSongs,
            Map<String, Song> loadedNamed,
            Consumer<String> warnLogger
    ) {
        if (songsDir == null || !Files.exists(songsDir)) {
            return 0;
        }

        int count = 0;
        try (var stream = Files.walk(songsDir)) {
            List<Path> songFiles = stream.filter(Files::isRegularFile)
                    .filter(SongLibraryLoader::isSupportedSongFile)
                    .sorted((a, b) -> {
                        // Prefer .gmus / .gmus.json over .nbs if two files share the same song title
                        int pa = formatPriority(a.getFileName().toString());
                        int pb = formatPriority(b.getFileName().toString());
                        if (pa != pb) return Integer.compare(pa, pb);
                        return a.toString().compareToIgnoreCase(b.toString());
                    })
                    .toList();
            for (Path p : songFiles) {
                try {
                    Song song = NBSAPI.INSTANCE.readSongFile(p.toFile());
                    if (song != null) {
                        String title = song.getMetadata().getTitle();
                        if (loadedNamed.putIfAbsent(title, song) == null) {
                            loadedSongs.add(song);
                            count++;
                        }
                    }
                } catch (Exception e) {
                    if (warnLogger != null) {
                        warnLogger.accept("Failed to parse local song " + p.getFileName() + ": " + e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            if (warnLogger != null) {
                warnLogger.accept("Failed to scan local songs directory: " + e.getMessage());
            }
        }
        return count;
    }

    @SuppressWarnings("deprecation")
    private static void loadRemoteSongs(
            String remoteUrl,
            String username,
            String password,
            List<Song> loadedSongs,
            Map<String, Song> loadedNamed,
            Consumer<String> infoLogger,
            Consumer<String> warnLogger
    ) {
        if (remoteUrl == null || remoteUrl.isBlank()) {
            return;
        }
        if (infoLogger != null) {
            infoLogger.accept("Connecting to song download server at: " + remoteUrl);
        }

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
                                boolean isChristmas = song.isChristmas();
                                if (currentMonth == Month.DECEMBER || !isChristmas) {
                                    String title = song.getMetadata().getTitle();
                                    if (loadedNamed.putIfAbsent(title, song) == null) {
                                        loadedSongs.add(song);
                                    }
                                }
                            }
                        } catch (Exception e) {
                            if (warnLogger != null) {
                                warnLogger.accept("Failed to load remote song " + entry.fileName() + ": " + e.getMessage());
                            }
                        }
                    });
                }
            }
        } catch (Exception e) {
            if (warnLogger != null) {
                warnLogger.accept("Could not query remote song download server: " + e.getMessage());
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static List<RemoteSongEntry> getRemoteFileList(String url, String username, String password) throws Exception {
        URL directoryUrl = new URL(url);
        HttpURLConnection connection = (HttpURLConnection) directoryUrl.openConnection();
        applyBasicAuth(connection, username, password);

        List<RemoteSongEntry> fileList = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
            String inputLine;
            while ((inputLine = in.readLine()) != null) {
                Matcher hrefMatcher = REMOTE_HREF_PATTERN.matcher(inputLine);
                if (hrefMatcher.find()) {
                    String fileName = hrefMatcher.group(1);
                    if (fileName.contains("..")) {
                        continue;
                    }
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
        fileList.sort((a, b) -> {
            int pa = formatPriority(a.fileName());
            int pb = formatPriority(b.fileName());
            return pa != pb ? Integer.compare(pa, pb) : a.fileName().compareToIgnoreCase(b.fileName());
        });
        return fileList;
    }

    private static int formatPriority(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".gmus")) return 0;
        if (lower.endsWith(".gmus.json")) return 1;
        if (lower.endsWith(".nbs")) return 2;
        return 3;
    }

    private static Song downloadAndParseSong(URL fileUrl, String username, String password, long listingTime) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) fileUrl.openConnection();
        applyBasicAuth(connection, username, password);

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

    private static void applyBasicAuth(HttpURLConnection connection, String username, String password) {
        if (username != null && !username.isBlank()) {
            String auth = username + ":" + (password != null ? password : "");
            String encodedAuth = Base64.getEncoder().encodeToString(auth.getBytes(StandardCharsets.UTF_8));
            connection.setRequestProperty("Authorization", "Basic " + encodedAuth);
        }
    }
}
