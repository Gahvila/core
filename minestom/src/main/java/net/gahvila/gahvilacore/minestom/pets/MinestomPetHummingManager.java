package net.gahvila.gahvilacore.minestom.pets;

import net.gahvila.gahvilacore.music.engine.model.Song;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.minestom.GahvilaCoreMinestom;
import net.gahvila.gahvilacore.minestom.music.MinestomMovingSoundEmitter;
import net.gahvila.gahvilacore.minestom.music.MinestomSongPlayer;
import net.minestom.server.MinecraftServer;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Manages spatial 3D humming/whistling {@code .gmus} (and {@code .nbs}/{@code .zip}) snippets
 * anchored to a moving actor or pet position using GahvilaCore's {@link MinestomSongPlayer}.
 */
public final class MinestomPetHummingManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(MinestomPetHummingManager.class);
    private static final int HUM_RANGE_BLOCKS = 18;
    private static final int LISTENER_ADD_RADIUS = 22;
    private static final int LISTENER_DROP_RADIUS = 26;
    private static final int HUM_VOLUME = 58;

    private static final List<String> DEFAULT_REM_SONGS = List.of();

    public record HumSong(String key, String displayName, File file, @Nullable Song decoded) {
    }

    private final @Nullable GahvilaCoreMinestom core;
    private final Path songsDir;
    private final String classpathSongsPrefix;
    private final List<String> bundledSongs;
    private final Map<String, HumSong> songsByKey = new LinkedHashMap<>();

    private volatile @Nullable MinestomSongPlayer activePlayer;
    private volatile @Nullable HumSong activeSong;
    private volatile @Nullable String lastPlayedKey;
    private volatile long activeSongEndDeadlineMs = 0L;

    public MinestomPetHummingManager(
            Path dataFolder,
            @Nullable GahvilaCoreMinestom core,
            String songsSubdir,
            String classpathSongsPrefix,
            List<String> bundledSongs
    ) {
        this.core = core;
        this.songsDir = dataFolder.resolve(songsSubdir != null && !songsSubdir.isBlank() ? songsSubdir : "rem_songs");
        String prefix = classpathSongsPrefix != null ? classpathSongsPrefix : "pets/rem/songs/";
        while (prefix.startsWith("/")) {
            prefix = prefix.substring(1);
        }
        if (!prefix.isEmpty() && !prefix.endsWith("/")) {
            prefix = prefix + "/";
        }
        this.classpathSongsPrefix = prefix;
        this.bundledSongs = bundledSongs != null ? List.copyOf(bundledSongs) : List.of();
        ensureSongsFolder();
        reloadSongs();
    }

    public static MinestomPetHummingManager forRem(Path dataFolder, @Nullable GahvilaCoreMinestom core) {
        return new MinestomPetHummingManager(
                dataFolder,
                core,
                "rem_songs",
                "pets/rem/songs/",
                DEFAULT_REM_SONGS
        );
    }

    public Path getSongsDir() {
        return songsDir;
    }

    private void ensureSongsFolder() {
        try {
            Files.createDirectories(songsDir);
            ClassLoader cl = MinestomPetHummingManager.class.getClassLoader();
            for (String bundled : bundledSongs) {
                Path target = songsDir.resolve(bundled);
                if (Files.notExists(target) && cl != null) {
                    try (InputStream in = cl.getResourceAsStream(classpathSongsPrefix + bundled)) {
                        if (in != null) {
                            Files.copy(in, target);
                        }
                    }
                }
            }
        } catch (IOException ex) {
            LOGGER.warn("Failed preparing pet humming songs folder {}: {}", songsDir, ex.getMessage());
        }
    }

    public void reloadSongs() {
        stop();
        songsByKey.clear();
        ensureSongsFolder();

        File[] files = songsDir.toFile().listFiles((dir, name) -> isSupportedSongFileName(name));
        if (files != null) {
            Arrays.sort(files, Comparator
                    .comparingInt((File f) -> formatPriority(f.getName()))
                    .thenComparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            for (File file : files) {
                String baseName = stripSongExtension(file.getName());
                String key = baseName.toLowerCase(Locale.ROOT);
                if (songsByKey.containsKey(key)) {
                    continue;
                }
                Song decoded = null;
                try {
                    decoded = Song.fromFile(file);
                } catch (Exception ex) {
                    LOGGER.warn("Failed to decode hum song {}: {}", file.getName(), ex.getMessage());
                }
                songsByKey.put(key, new HumSong(key, formatDisplayName(baseName), file, decoded));
            }
        }

        int playable = (int) songsByKey.values().stream().filter(s -> s.decoded() != null).count();
        LOGGER.info("Loaded {} humming song(s) ({} decoded) from {}", songsByKey.size(), playable, songsDir);
    }

    public List<String> getSongNames() {
        return Collections.unmodifiableList(new ArrayList<>(songsByKey.keySet()));
    }

    public int getSongCount() {
        return songsByKey.size();
    }

    public boolean isPlaying() {
        if (activePlayer == null) {
            return false;
        }
        try {
            if (!activePlayer.isPlaying()) {
                clearActiveRefs();
                return false;
            }
        } catch (Throwable ignored) {
            clearActiveRefs();
            return false;
        }
        if (activeSongEndDeadlineMs > 0L && System.currentTimeMillis() > activeSongEndDeadlineMs) {
            stop();
            return false;
        }
        return true;
    }

    public @Nullable String getActiveSongName() {
        return isPlaying() && activeSong != null ? activeSong.key() : null;
    }

    public @Nullable String getActiveSongDisplayName() {
        return isPlaying() && activeSong != null ? activeSong.displayName() : null;
    }

    public @Nullable HumSong findSong(@Nullable String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        String raw = query.trim().toLowerCase(Locale.ROOT);
        HumSong exact = songsByKey.get(raw);
        if (exact != null) {
            return exact;
        }
        String normQuery = normalizeQuery(raw);
        for (HumSong song : songsByKey.values()) {
            if (normalizeQuery(song.key()).equals(normQuery)) {
                return song;
            }
        }
        for (HumSong song : songsByKey.values()) {
            if (normalizeQuery(song.key()).startsWith(normQuery)) {
                return song;
            }
        }
        for (HumSong song : songsByKey.values()) {
            if (normalizeQuery(song.key()).contains(normQuery)
                    || normalizeQuery(song.displayName()).contains(normQuery)) {
                return song;
            }
        }
        return null;
    }

    public @Nullable HumSong playSong(
            @Nullable String query,
            InstanceContainer instance,
            Supplier<@Nullable Instance> instanceSupplier,
            Supplier<Pos> mouthPosSupplier,
            boolean preferCozyHum
    ) {
        if (songsByKey.isEmpty()) {
            return null;
        }
        HumSong chosen;
        if (query == null || query.isBlank() || query.equalsIgnoreCase("random") || query.equalsIgnoreCase("satunnainen")) {
            chosen = pickRandomSong(preferCozyHum);
        } else {
            chosen = findSong(query);
        }
        if (chosen == null || chosen.decoded() == null) {
            return null;
        }
        return startPlayback(chosen, instance, instanceSupplier, mouthPosSupplier);
    }

    private @Nullable HumSong pickRandomSong(boolean preferCozyHum) {
        List<HumSong> playable = new ArrayList<>();
        for (HumSong s : songsByKey.values()) {
            if (s.decoded() != null) {
                playable.add(s);
            }
        }
        if (playable.isEmpty()) {
            return null;
        }
        if (preferCozyHum && ThreadLocalRandom.current().nextDouble() < 0.65) {
            HumSong cozy = findSong("song_of_the_eared_robot");
            if (cozy != null && cozy.decoded() != null && (!cozy.key().equals(lastPlayedKey) || playable.size() == 1)) {
                return cozy;
            }
        }
        if (playable.size() > 1 && lastPlayedKey != null) {
            List<HumSong> fresh = new ArrayList<>();
            for (HumSong s : playable) {
                if (!s.key().equals(lastPlayedKey)) {
                    fresh.add(s);
                }
            }
            if (!fresh.isEmpty()) {
                return fresh.get(ThreadLocalRandom.current().nextInt(fresh.size()));
            }
        }
        return playable.get(ThreadLocalRandom.current().nextInt(playable.size()));
    }

    private synchronized @Nullable HumSong startPlayback(
            HumSong chosen,
            InstanceContainer instance,
            Supplier<@Nullable Instance> instanceSupplier,
            Supplier<Pos> mouthPosSupplier
    ) {
        stop();
        if (chosen.decoded() == null) {
            return null;
        }
        Pos origin = mouthPosSupplier.get();
        List<UUID> initialListeners = collectNearbyPlayerIds(instance, origin, LISTENER_ADD_RADIUS);
        if (initialListeners.isEmpty()) {
            for (Player p : instance.getPlayers()) {
                if (p.isOnline()) {
                    initialListeners.add(p.getUuid());
                }
            }
        }

        MinestomMovingSoundEmitter emitter = new MinestomMovingSoundEmitter(
                instanceSupplier, mouthPosSupplier, HUM_RANGE_BLOCKS);
        MinestomSongPlayer.Builder builder = core != null ? core.createSongPlayer() : MinestomSongPlayer.builder();
        MinestomSongPlayer sp = builder
                .soundEmitter(emitter)
                .soundCategory(SoundCategory.NEUTRAL)
                .volume(HUM_VOLUME)
                .build();
        sp.loopQueue(false);

        final MinestomSongPlayer[] ref = {sp};
        sp.setSongEndListener(event -> MinecraftServer.getSchedulerManager().scheduleNextTick(() -> clearIfMatching(ref[0])));
        for (UUID uuid : initialListeners) {
            Player p = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (p != null && p.isOnline()) {
                sp.addListener(p);
            }
        }
        sp.playSong(chosen.decoded());

        this.activePlayer = sp;
        this.activeSong = chosen;
        this.lastPlayedKey = chosen.key();
        long lenMs = Math.max(2000L, Math.round((chosen.decoded().getSongLengthInSeconds() + 2.5) * 1000.0));
        this.activeSongEndDeadlineMs = System.currentTimeMillis() + lenMs;
        return chosen;
    }

    public void syncListeners(InstanceContainer instance, Pos originPos) {
        if (!isPlaying() || activePlayer == null) {
            return;
        }
        double addSq = LISTENER_ADD_RADIUS * LISTENER_ADD_RADIUS;
        double dropSq = LISTENER_DROP_RADIUS * LISTENER_DROP_RADIUS;
        Set<UUID> current = Set.copyOf(activePlayer.getListeners().keySet());

        for (Player p : instance.getPlayers()) {
            if (!p.isOnline()) continue;
            UUID id = p.getUuid();
            double d2 = p.getPosition().distanceSquared(originPos);
            if (d2 <= addSq && !current.contains(id)) {
                activePlayer.addListener(p);
            } else if (d2 > dropSq && current.contains(id)) {
                activePlayer.removeListener(id);
            }
        }
    }

    public void removeListener(UUID uuid) {
        if (activePlayer != null) {
            try {
                activePlayer.removeListener(uuid);
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized void stop() {
        MinestomSongPlayer player = this.activePlayer;
        clearActiveRefs();
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignored) {
            }
        }
    }

    private synchronized void clearIfMatching(MinestomSongPlayer expected) {
        if (this.activePlayer == expected) {
            clearActiveRefs();
        }
    }

    private synchronized void clearActiveRefs() {
        this.activePlayer = null;
        this.activeSong = null;
        this.activeSongEndDeadlineMs = 0L;
    }

    private static List<UUID> collectNearbyPlayerIds(InstanceContainer instance, Pos origin, double radius) {
        double rSq = radius * radius;
        List<UUID> ids = new ArrayList<>();
        for (Player p : instance.getPlayers()) {
            if (p.isOnline() && p.getPosition().distanceSquared(origin) <= rSq) {
                ids.add(p.getUuid());
            }
        }
        return ids;
    }

    public static boolean isSupportedSongFileName(@Nullable String name) {
        if (name == null || name.isBlank()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".gmus") || lower.endsWith(".gmus.json")
                || lower.endsWith(".nbs") || lower.endsWith(".zip");
    }

    private static int formatPriority(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".gmus")) return 0;
        if (lower.endsWith(".gmus.json")) return 1;
        if (lower.endsWith(".nbs")) return 2;
        if (lower.endsWith(".zip")) return 3;
        return 4;
    }

    private static String stripSongExtension(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".gmus.json")) return name.substring(0, name.length() - 10);
        if (lower.endsWith(".gmus")) return name.substring(0, name.length() - 5);
        if (lower.endsWith(".nbs")) return name.substring(0, name.length() - 4);
        if (lower.endsWith(".zip")) return name.substring(0, name.length() - 4);
        return name;
    }

    private static String normalizeQuery(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = Character.toLowerCase(raw.charAt(i));
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String formatDisplayName(String baseName) {
        String[] parts = baseName.replace('-', '_').split("_+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) {
                sb.append(p.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.isEmpty() ? baseName : sb.toString();
    }
}
