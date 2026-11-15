package net.gahvila.gahvilacore.Music;

import net.gahvila.gahvilacore.Music.MusicBlocks.MusicBlockManager;
import net.gahvila.gahvilacore.Music.PlayerMusicBlocks.PlayerMusicBlockManager;
import net.gahvila.gahvilacore.Music.engine.NBSAPI;
import net.gahvila.gahvilacore.Music.engine.model.Song;
import org.bukkit.Bukkit;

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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static net.gahvila.gahvilacore.Config.ConfigManager.*;
import static net.gahvila.gahvilacore.GahvilaCore.instance;

public class MusicManager {
    private MusicBlockManager musicBlockManager;
    private PlayerMusicBlockManager playerMusicBlockManager;

    public static ArrayList<Song> songs = new ArrayList<>();
    public static HashMap<String, Song> namedSong = new HashMap<>();

    public static volatile Boolean isLoading = false;
    public static volatile Boolean isLoaded = false;

    public MusicManager() {
    }

    public void setMusicBlockManager(MusicBlockManager musicBlockManager) {
        this.musicBlockManager = musicBlockManager;
    }

    public MusicBlockManager getMusicBlockManager() {
        return musicBlockManager;
    }

    public void setPlayerMusicBlockManager(PlayerMusicBlockManager playerMusicBlockManager) {
        this.playerMusicBlockManager = playerMusicBlockManager;
    }

    public PlayerMusicBlockManager getPlayerMusicBlockManager() {
        return playerMusicBlockManager;
    }

    public Boolean getLoadState() {
        return isLoaded;
    }

    public void loadSongs(Consumer<Long> onComplete) {
        if (isLoading) return;
        isLoading = true;
        isLoaded = false;
        long startTime = System.currentTimeMillis();

        String username = getDownloadUsername();
        String password = getDownloadPassword();
        String url = getDownloadUrl();

        Bukkit.getScheduler().runTaskAsynchronously(instance, () -> {
            List<Song> concurrentSongs = new CopyOnWriteArrayList<>();
            Map<String, Song> concurrentNamedSong = new ConcurrentHashMap<>();

            // 1. Try remote download if URL configured
            if (url != null && !url.isBlank()) {
                try {
                    List<RemoteSongEntry> remoteFiles = getRemoteFileList(url, username, password);
                    Month currentMonth = ZonedDateTime.now().getMonth();

                    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                        for (RemoteSongEntry entry : remoteFiles) {
                            executor.submit(() -> {
                                try {
                                    String fileName = entry.fileName();
                                    URL fileUrl = new URL(url.endsWith("/") ? url + fileName : url + "/" + fileName);
                                    Song song = downloadAndParseSong(fileUrl, username, password, entry.fileTime());
                                    if (song != null) {
                                        boolean isChristmas = song.getMetadata().getDescription() != null
                                                && song.getMetadata().getDescription().toLowerCase().contains("christmas");
                                        if (currentMonth == Month.DECEMBER || !isChristmas) {
                                            concurrentSongs.add(song);
                                            concurrentNamedSong.put(song.getMetadata().getTitle(), song);
                                        }
                                    }
                                } catch (Exception e) {
                                    instance.getLogger().warning("Failed to load remote song: " + entry.fileName() + " (" + e.getMessage() + ")");
                                }
                            });
                        }
                    }
                } catch (Exception e) {
                    instance.getLogger().info("Could not load remote song list: " + e.getMessage());
                }
            }

            // 2. Scan local songs folder (plugins/GahvilaCore/songs/)
            try {
                Path songsDir = instance.getDataFolder().toPath().resolve("songs");
                if (Files.exists(songsDir)) {
                    try (var stream = Files.walk(songsDir)) {
                        stream.filter(Files::isRegularFile)
                                .filter(p -> p.toString().endsWith(".nbs") || p.toString().endsWith(".zip"))
                                .forEach(p -> {
                                    try {
                                        Song song = NBSAPI.INSTANCE.readSongFile(p.toFile());
                                        if (song != null && !concurrentNamedSong.containsKey(song.getMetadata().getTitle())) {
                                            concurrentSongs.add(song);
                                            concurrentNamedSong.put(song.getMetadata().getTitle(), song);
                                        }
                                    } catch (Exception e) {
                                        instance.getLogger().warning("Failed to parse local song " + p.getFileName() + ": " + e.getMessage());
                                    }
                                });
                    }
                }
            } catch (Exception e) {
                instance.getLogger().warning("Failed to scan local songs directory: " + e.getMessage());
            }

            Bukkit.getScheduler().runTask(instance, () -> {
                songs.clear();
                songs.addAll(concurrentSongs);
                namedSong.clear();
                namedSong.putAll(concurrentNamedSong);

                if (musicBlockManager != null) {
                    musicBlockManager.stopAll();
                    musicBlockManager.loadMusicBlocks();
                }

                isLoaded = true;
                isLoading = false;

                if (playerMusicBlockManager != null) {
                    playerMusicBlockManager.onSongsReloaded();
                }
                long executionTime = System.currentTimeMillis() - startTime;
                if (onComplete != null) {
                    onComplete.accept(executionTime);
                }
            });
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

    public ArrayList<Song> getSongs() {
        return songs.stream()
                .filter(this::isNotUnlisted)
                .collect(Collectors.toCollection(ArrayList::new));
    }

    public Song getSong(String name) {
        if (name == null) return null;
        Song song = namedSong.get(name);
        if (song != null && isNotUnlisted(song)) {
            return song;
        }
        return null;
    }

    public Song getUnlistedSong(String name) {
        if (name == null) return null;
        return namedSong.get(name);
    }

    private boolean isNotUnlisted(Song song) {
        return song != null && !song.isUnlisted();
    }
}
