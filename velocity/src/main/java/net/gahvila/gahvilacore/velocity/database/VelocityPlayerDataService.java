package net.gahvila.gahvilacore.velocity.database;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.database.PlayerDataRecord;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;

/**
 * Velocity-side session cache and write-through persistence coordinator backed by {@link PlayerDataRepository}.
 * Preloads player rows asynchronously on {@link LoginEvent} before backend connection and evicts them on {@link DisconnectEvent}.
 */
public class VelocityPlayerDataService {

    private final ProxyServer server;
    private final PlayerDataRepository repository;
    private final Logger logger;

    private final ConcurrentHashMap<UUID, PlayerDataRecord> cache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CompletableFuture<PlayerDataRepository.LoadedFullPlayerData>> inFlight = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> activeLoginTokens = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<BiConsumer<UUID, PlayerDataRepository.LoadedFullPlayerData>> loadListeners = new CopyOnWriteArrayList<>();

    public VelocityPlayerDataService(ProxyServer server, PlayerDataRepository repository, Logger logger) {
        this.server = server;
        this.repository = repository;
        this.logger = logger;
    }

    public PlayerDataRepository getRepository() {
        return repository;
    }

    public void addLoadListener(BiConsumer<UUID, PlayerDataRepository.LoadedFullPlayerData> listener) {
        if (listener != null) {
            loadListeners.add(listener);
        }
    }

    /**
     * Kicks off a non-blocking read-only MariaDB preload on {@link LoginEvent} so the DB read overlaps
     * with other login listeners and the client {@code LoginAcknowledged} RTT (~50–80 ms).
     * {@link #onServerPreConnect(ServerPreConnectEvent)} guarantees completion before backend/config handoff.
     */
    @Subscribe(order = PostOrder.NORMAL, async = false)
    public void onLogin(LoginEvent event) {
        if (!event.getResult().isAllowed()) {
            return;
        }
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        Object token = new Object();
        activeLoginTokens.put(uuid, token);
        startLoginLoad(uuid, player.getUsername(), token);
    }

    @Subscribe(order = PostOrder.LAST, async = false)
    public void onLoginFinal(LoginEvent event) {
        if (!event.getResult().isAllowed()) {
            UUID uuid = event.getPlayer().getUniqueId();
            activeLoginTokens.remove(uuid);
            inFlight.remove(uuid);
            cache.remove(uuid);
            GahvilaLang.clear(uuid);
        }
    }

    @Subscribe(order = PostOrder.NORMAL, async = false)
    public void onPostLogin(PostLoginEvent event) {
        Player player = event.getPlayer();
        // Fire-and-forget username / first_seen / last_seen upsert off the login critical path
        repository.touchPlayerIdentityAsync(player.getUniqueId(), player.getUsername(), System.currentTimeMillis());
    }

    @Subscribe(order = PostOrder.FIRST)
    public EventTask onServerPreConnect(ServerPreConnectEvent event) {
        CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> pending = inFlight.get(event.getPlayer().getUniqueId());
        if (pending != null && !pending.isDone()) {
            return EventTask.resumeWhenComplete(pending);
        }
        return null;
    }

    @Subscribe(order = PostOrder.LAST)
    public void onDisconnect(DisconnectEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        activeLoginTokens.remove(uuid);
        inFlight.remove(uuid);
        cache.remove(uuid);
        GahvilaLang.clear(uuid);
    }

    public CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> loadPlayer(UUID uuid, String username) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(new PlayerDataRepository.LoadedFullPlayerData(
                    PlayerDataRecord.empty(null, ""), java.util.Map.of()));
        }
        return inFlight.computeIfAbsent(uuid, k -> createReadOnlyLoadFuture(uuid, username, null));
    }

    private void startLoginLoad(UUID uuid, String username, Object loginToken) {
        if (uuid == null) {
            return;
        }
        CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> future = createReadOnlyLoadFuture(uuid, username, loginToken);
        inFlight.put(uuid, future);
    }

    private CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> createReadOnlyLoadFuture(
            UUID uuid,
            String username,
            Object loginToken
    ) {
        AtomicReference<CompletableFuture<PlayerDataRepository.LoadedFullPlayerData>> selfRef = new AtomicReference<>();
        CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> future = repository.loadPlayerReadOnly(uuid, username)
                .thenApply(loaded -> {
                    boolean stillActive = loginToken != null
                            ? activeLoginTokens.get(uuid) == loginToken
                            : server.getPlayer(uuid).isPresent();
                    if (!stillActive) {
                        return loaded;
                    }
                    cache.put(uuid, loaded.record());
                    GahvilaLang.setCached(uuid, Language.fromCode(loaded.record().language()));
                    for (var listener : loadListeners) {
                        try {
                            listener.accept(uuid, loaded);
                        } catch (Exception e) {
                            logger.warn("Error notifying load listener for {}: {}", uuid, e.getMessage());
                        }
                    }
                    return loaded;
                })
                .exceptionally(ex -> {
                    logger.error("Unexpected failure preloading player data for {}: {}", uuid, ex.getMessage(), ex);
                    PlayerDataRepository.LoadedFullPlayerData fallback = new PlayerDataRepository.LoadedFullPlayerData(
                            PlayerDataRecord.empty(uuid, username), java.util.Map.of());
                    boolean stillActive = loginToken != null
                            ? activeLoginTokens.get(uuid) == loginToken
                            : server.getPlayer(uuid).isPresent();
                    if (stillActive) {
                        cache.putIfAbsent(uuid, fallback.record());
                    }
                    return fallback;
                })
                .whenComplete((res, err) -> {
                    CompletableFuture<PlayerDataRepository.LoadedFullPlayerData> self = selfRef.get();
                    if (self != null) {
                        inFlight.remove(uuid, self);
                    } else {
                        inFlight.remove(uuid);
                    }
                });
        selfRef.set(future);
        return future;
    }

    public CompletableFuture<Void> reloadOnlinePlayers() {
        List<CompletableFuture<?>> futures = new ArrayList<>();
        for (Player player : server.getAllPlayers()) {
            futures.add(loadPlayer(player.getUniqueId(), player.getUsername()));
        }
        return futures.isEmpty()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    public PlayerDataRecord getRecord(UUID uuid) {
        if (uuid == null) {
            return PlayerDataRecord.empty(null, "");
        }
        return cache.computeIfAbsent(uuid, k -> PlayerDataRecord.empty(uuid, resolveUsername(uuid)));
    }

    public PlayerDataRecord peekCachedRecord(UUID uuid) {
        return uuid != null ? cache.get(uuid) : null;
    }

    public CompletableFuture<Void> setPrefix(UUID uuid, String username, String prefix) {
        updateCacheIfOnline(uuid, username, r -> r.withPrefix(prefix));
        return repository.updatePrefix(uuid, resolveEffectiveUsername(uuid, username), prefix);
    }

    public CompletableFuture<Void> setPrefixType(UUID uuid, String username, String prefixType) {
        updateCacheIfOnline(uuid, username, r -> r.withPrefixType(prefixType));
        return repository.updatePrefixType(uuid, resolveEffectiveUsername(uuid, username), prefixType);
    }

    public CompletableFuture<Void> setPrefixGradient(UUID uuid, String username, String gradient) {
        updateCacheIfOnline(uuid, username, r -> r.withPrefixGradient(gradient));
        return repository.updatePrefixGradient(uuid, resolveEffectiveUsername(uuid, username), gradient);
    }

    public CompletableFuture<Void> setPrefixSingle(UUID uuid, String username, String single) {
        updateCacheIfOnline(uuid, username, r -> r.withPrefixSingle(single));
        return repository.updatePrefixSingle(uuid, resolveEffectiveUsername(uuid, username), single);
    }

    public CompletableFuture<Void> setDiscordEnabled(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withDiscordEnabled(enabled));
        return repository.updateDiscordEnabled(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setTpaEnabled(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withTpaEnabled(enabled));
        return repository.updateTpaEnabled(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setProfileSpeakerEnabled(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withProfileSpeakerEnabled(enabled));
        return repository.updateProfileSpeakerEnabled(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setPackPreferences(UUID uuid, String username, boolean configured, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withPackPreferences(configured, enabled));
        return repository.updatePackPreferences(uuid, resolveEffectiveUsername(uuid, username), configured, enabled);
    }

    public CompletableFuture<Void> setMusicVolume(UUID uuid, String username, int volume) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicVolume(volume));
        return repository.updateMusicVolume(uuid, resolveEffectiveUsername(uuid, username), volume);
    }

    public CompletableFuture<Void> setMusicRadio(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicRadio(enabled));
        return repository.updateMusicRadio(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setMusicSpeaker(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicSpeaker(enabled));
        return repository.updateMusicSpeaker(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setMusicAuto(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicAuto(enabled));
        return repository.updateMusicAuto(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setMusicCrossfade(UUID uuid, String username, boolean enabled) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicCrossfade(enabled));
        return repository.updateMusicCrossfade(uuid, resolveEffectiveUsername(uuid, username), enabled);
    }

    public CompletableFuture<Void> setMusicSorting(UUID uuid, String username, String sorting) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicSorting(sorting));
        return repository.updateMusicSorting(uuid, resolveEffectiveUsername(uuid, username), sorting);
    }

    public CompletableFuture<Void> setMusicLyrics(UUID uuid, String username, String lyricsMode) {
        updateCacheIfOnline(uuid, username, r -> r.withMusicLyrics(lyricsMode));
        return repository.updateMusicLyrics(uuid, resolveEffectiveUsername(uuid, username), lyricsMode);
    }

    public CompletableFuture<Void> setLanguage(UUID uuid, String username, String languageCode) {
        Language lang = Language.fromCode(languageCode);
        updateCacheIfOnline(uuid, username, r -> r.withLanguage(lang.code()));
        GahvilaLang.setCached(uuid, lang);
        return repository.updateLanguage(uuid, resolveEffectiveUsername(uuid, username), lang.code());
    }

    private void updateCacheIfOnline(UUID uuid, String username, UnaryOperator<PlayerDataRecord> updater) {
        if (uuid == null) return;
        if (cache.containsKey(uuid) || server.getPlayer(uuid).isPresent()) {
            String effectiveName = resolveEffectiveUsername(uuid, username);
            cache.compute(uuid, (k, existing) -> updater.apply(
                    existing != null ? existing : PlayerDataRecord.empty(uuid, effectiveName)));
        }
    }

    private String resolveEffectiveUsername(UUID uuid, String provided) {
        if (provided != null && !provided.isBlank()) {
            return provided;
        }
        return resolveUsername(uuid);
    }

    private String resolveUsername(UUID uuid) {
        if (uuid == null) return "";
        return server.getPlayer(uuid).map(Player::getUsername).orElse("");
    }
}
