package net.gahvila.gahvilacore.velocity.currency;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.scheduler.ScheduledTask;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.currency.CurrencyAccount;
import net.gahvila.gahvilacore.currency.CurrencyRepository;
import net.gahvila.gahvilacore.currency.CurrencyResult;
import net.gahvila.gahvilacore.currency.CurrencyTransactionEvent;
import net.gahvila.gahvilacore.currency.GolikotAPI;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeManager;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

/**
 * Velocity-side manager and {@link GolikotAPI} implementation for the global {@code Ⓖolikot} currency.
 *
 * <p>Handles:
 * <ul>
 *   <li>First-time account initialization with retroactive playtime-to-currency conversion</li>
 *   <li>Ongoing passive hourly playtime payouts (excluding AFK time via {@link VelocityPlaytimeManager})</li>
 *   <li>Atomic MariaDB mutations via {@link CurrencyRepository}</li>
 *   <li>Real-time plugin message synchronization with Paper backends ({@code gahvila:currency})</li>
 * </ul>
 */
public class VelocityCurrencyManager implements GolikotAPI {

    public static final MinecraftChannelIdentifier CURRENCY_CHANNEL =
            MinecraftChannelIdentifier.from(ChannelConstants.CURRENCY_CHANNEL);

    private static final BigDecimal ZERO = GolikotFormat.normalize(BigDecimal.ZERO);

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final CurrencyRepository repository;
    private final VelocityPlayerDataService dataService;
    private final VelocityPlaytimeManager playtimeManager;

    private final ConcurrentHashMap<UUID, BigDecimal> balanceCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Long> hoursPaidCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, CurrencyRepository.InitLoadResult> pendingInitNotices = new ConcurrentHashMap<>();
    private final Set<UUID> inFlightPayouts = ConcurrentHashMap.newKeySet();
    private final CopyOnWriteArrayList<Consumer<CurrencyTransactionEvent>> transactionListeners = new CopyOnWriteArrayList<>();

    private volatile boolean enabled = true;
    private volatile BigDecimal coinsPerHour = GolikotFormat.of(0.5);
    private volatile boolean notifyInitConversion = true;
    private volatile boolean notifyPlaytimeReward = true;
    private volatile Consumer<UUID> onBalanceChangeListener;
    private ScheduledTask playtimePayoutTask;

    public VelocityCurrencyManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            CurrencyRepository repository,
            VelocityPlayerDataService dataService,
            VelocityPlaytimeManager playtimeManager
    ) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.repository = repository;
        this.dataService = dataService;
        this.playtimeManager = playtimeManager;
    }

    public void init() {
        loadConfig();
        server.getChannelRegistrar().register(CURRENCY_CHANNEL);
        GolikotAPI.setInstance(this);
        dataService.addLoadListener(this::onPlayerDataLoaded);

        this.playtimePayoutTask = server.getScheduler()
                .buildTask(plugin, this::checkOnlinePlaytimePayouts)
                .delay(30, TimeUnit.SECONDS)
                .repeat(60, TimeUnit.SECONDS)
                .schedule();

        // Preload any players already online (e.g. hot reload)
        for (Player player : server.getAllPlayers()) {
            UUID uuid = player.getUniqueId();
            long secs = playtimeManager != null ? playtimeManager.getTotalPlaytimeSync(uuid) : 0L;
            syncPlayerPlaytime(uuid, player.getUsername(), secs, false);
        }
    }

    public void shutdown() {
        if (playtimePayoutTask != null) {
            playtimePayoutTask.cancel();
            playtimePayoutTask = null;
        }
        if (GolikotAPI.get() == this) {
            GolikotAPI.setInstance(null);
        }
        balanceCache.clear();
        hoursPaidCache.clear();
        pendingInitNotices.clear();
        inFlightPayouts.clear();
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("currency.enabled", true);
            double rate = config.getOrDefault("currency.coins-per-hour", 0.5);
            if (!Double.isFinite(rate) || rate < 0.0) {
                rate = 0.0;
            }
            this.coinsPerHour = GolikotFormat.of(rate);
            this.notifyInitConversion = config.getOrDefault("currency.notify-init-conversion", true);
            this.notifyPlaytimeReward = config.getOrDefault("currency.notify-playtime-reward", true);
        } catch (Exception e) {
            logger.warn("Failed to load currency config, using defaults: {}", e.getMessage());
            this.enabled = true;
            this.coinsPerHour = GolikotFormat.of(0.5);
            this.notifyInitConversion = true;
            this.notifyPlaytimeReward = true;
        }
    }

    public void reload() {
        loadConfig();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public BigDecimal getCoinsPerHour() {
        return coinsPerHour;
    }

    public CurrencyRepository getRepository() {
        return repository;
    }

    public void setOnBalanceChangeListener(@Nullable Consumer<UUID> listener) {
        this.onBalanceChangeListener = listener;
    }

    // -------------------------------------------------------------------------
    // Lifecycle & Playtime Conversion
    // -------------------------------------------------------------------------

    private void onPlayerDataLoaded(UUID uuid, PlayerDataRepository.LoadedFullPlayerData loaded) {
        if (!enabled || uuid == null || loaded == null) {
            return;
        }
        long totalSeconds = 0L;
        Map<String, Long> perServer = loaded.perServerPlaytime();
        if (perServer != null) {
            for (Long v : perServer.values()) {
                if (v != null && v > 0L) {
                    totalSeconds += v;
                }
            }
        }
        String username = loaded.record() != null ? loaded.record().username() : "";
        syncPlayerPlaytime(uuid, username, totalSeconds, true);
    }

    private void syncPlayerPlaytime(UUID uuid, String username, long totalSeconds, boolean isLoginLoad) {
        if (!enabled || uuid == null || !inFlightPayouts.add(uuid)) {
            return;
        }
        BigDecimal rate = this.coinsPerHour;
        repository.initializeOrSyncPlaytime(uuid, username, totalSeconds, rate)
                .whenComplete((result, err) -> {
                    inFlightPayouts.remove(uuid);
                    if (err != null || result == null) {
                        return;
                    }
                    CurrencyAccount account = result.account();
                    BigDecimal newBal = account.balance();
                    BigDecimal prevBal = balanceCache.put(uuid, newBal);
                    hoursPaidCache.put(uuid, account.playtimeHoursPaid());

                    notifyBalanceChanged(uuid, newBal);

                    if (result.awardedCoins().signum() > 0) {
                        BigDecimal before = prevBal != null
                                ? prevBal
                                : GolikotFormat.normalize(newBal.subtract(result.awardedCoins()));
                        String reason = result.initializedNow()
                                ? "playtime_init (" + result.awardedHours() + "h)"
                                : "playtime_hourly (+" + result.awardedHours() + "h)";
                        fireTransactionEvent(uuid, account.username(), before, newBal, result.awardedCoins(), reason);

                        if (result.initializedNow() && notifyInitConversion) {
                            Player online = server.getPlayer(uuid).orElse(null);
                            if (isLoginLoad || online == null || online.getCurrentServer().isEmpty()) {
                                pendingInitNotices.put(uuid, result);
                            } else {
                                sendInitNotice(online, result);
                            }
                        } else if (!result.initializedNow() && !isLoginLoad && notifyPlaytimeReward) {
                            server.getPlayer(uuid).ifPresent(player -> sendHourlyNotice(player, result));
                        }
                    }
                });
    }

    private void checkOnlinePlaytimePayouts() {
        if (!enabled || playtimeManager == null || coinsPerHour.signum() <= 0) {
            return;
        }
        for (Player player : server.getAllPlayers()) {
            UUID uuid = player.getUniqueId();
            long totalSeconds = playtimeManager.getTotalPlaytimeSync(uuid);
            long totalHours = totalSeconds / 3600L;
            Long paid = hoursPaidCache.get(uuid);
            if (paid == null || totalHours > paid) {
                syncPlayerPlaytime(uuid, player.getUsername(), totalSeconds, false);
            }
        }
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();

        BigDecimal cached = balanceCache.get(uuid);
        if (cached != null) {
            pushBalanceToServer(event.getServer() != null ? player : null, uuid, cached);
        }

        CurrencyRepository.InitLoadResult pendingInit = pendingInitNotices.remove(uuid);
        if (pendingInit != null && notifyInitConversion && pendingInit.awardedCoins().signum() > 0) {
            server.getScheduler().buildTask(plugin, () -> {
                if (player.isActive()) {
                    sendInitNotice(player, pendingInit);
                }
            }).delay(1500, TimeUnit.MILLISECONDS).schedule();
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        balanceCache.remove(uuid);
        hoursPaidCache.remove(uuid);
        pendingInitNotices.remove(uuid);
        inFlightPayouts.remove(uuid);
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(CURRENCY_CHANNEL)) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(event.getSource() instanceof ServerConnection)) {
            return;
        }

        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()))) {
            String action = in.readUTF();
            if (ChannelConstants.CURRENCY_SYNC_BALANCE_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                BigDecimal updatedBalance = GolikotFormat.parse(in.readUTF());
                if (server.getPlayer(uuid).isPresent()) {
                    balanceCache.put(uuid, updatedBalance);
                    Consumer<UUID> listener = this.onBalanceChangeListener;
                    if (listener != null) {
                        listener.accept(uuid);
                    }
                }
            }
        } catch (Exception e) {
            logger.debug("Failed to process currency sync plugin message: {}", e.getMessage());
        }
    }

    private void sendInitNotice(Player player, CurrencyRepository.InitLoadResult result) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                "Sait " + GolikotFormat.formatSignedDeltaMiniMessage(result.awardedCoins())
                        + " <white>peliaikahyvityksenä (</white><yellow>" + result.awardedHours() + "</yellow> <white>tuntia)!</white>",
                "You received " + GolikotFormat.formatSignedDeltaMiniMessage(result.awardedCoins())
                        + " <white>as a playtime credit (</white><yellow>" + result.awardedHours() + "</yellow> <white>hours)!</white>"
        ))));
    }

    private void sendHourlyNotice(Player player, CurrencyRepository.InitLoadResult result) {
        Language lang = GahvilaLang.get(player.getUniqueId());
        player.sendMessage(toMM(GolikotFormat.message(lang.pick(
                "Sait " + GolikotFormat.formatSignedDeltaMiniMessage(result.awardedCoins())
                        + " <white>peliajasta! Golikkosaldosi on nyt </white>" + GolikotFormat.formatMiniMessage(result.account().balance()) + "<white>.</white>",
                "You earned " + GolikotFormat.formatSignedDeltaMiniMessage(result.awardedCoins())
                        + " <white>from playtime! Your balance is now </white>" + GolikotFormat.formatMiniMessage(result.account().balance()) + "<white>.</white>"
        ))));
    }

    // -------------------------------------------------------------------------
    // GolikotAPI Implementation
    // -------------------------------------------------------------------------

    @Override
    public BigDecimal getCachedBalance(UUID uuid) {
        if (uuid == null) return ZERO;
        return balanceCache.getOrDefault(uuid, ZERO);
    }

    @Override
    public CompletableFuture<BigDecimal> getBalance(UUID uuid) {
        if (uuid == null) {
            return CompletableFuture.completedFuture(ZERO);
        }
        return repository.getBalance(uuid).thenApply(bal -> {
            BigDecimal normalized = GolikotFormat.normalize(bal);
            if (server.getPlayer(uuid).isPresent()) {
                balanceCache.put(uuid, normalized);
            }
            return normalized;
        });
    }

    @Override
    public CompletableFuture<CurrencyResult> add(UUID uuid, BigDecimal amount, @Nullable String reason) {
        String username = resolveUsername(uuid);
        return repository.add(uuid, username, amount, reason).thenApply(result -> {
            if (result.success()) {
                handleMutationSuccess(uuid, username, result);
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<CurrencyResult> withdraw(UUID uuid, BigDecimal amount, @Nullable String reason) {
        String username = resolveUsername(uuid);
        return repository.withdraw(uuid, username, amount, reason).thenApply(result -> {
            if (result.success()) {
                handleMutationSuccess(uuid, username, result);
            }
            return result;
        });
    }

    @Override
    public CompletableFuture<CurrencyResult> set(UUID uuid, BigDecimal amount, @Nullable String reason) {
        String username = resolveUsername(uuid);
        return repository.set(uuid, username, amount, reason).thenApply(result -> {
            if (result.success()) {
                handleMutationSuccess(uuid, username, result);
            }
            return result;
        });
    }

    @Override
    public void registerTransactionListener(Consumer<CurrencyTransactionEvent> listener) {
        if (listener != null) {
            transactionListeners.addIfAbsent(listener);
        }
    }

    @Override
    public void unregisterTransactionListener(Consumer<CurrencyTransactionEvent> listener) {
        if (listener != null) {
            transactionListeners.remove(listener);
        }
    }

    private void handleMutationSuccess(UUID uuid, String username, CurrencyResult result) {
        if (server.getPlayer(uuid).isPresent()) {
            balanceCache.put(uuid, result.newBalance());
        }
        notifyBalanceChanged(uuid, result.newBalance());
        fireTransactionEvent(uuid, username, result.previousBalance(), result.newBalance(), result.delta(), result.reason());
    }

    private void notifyBalanceChanged(UUID uuid, BigDecimal newBalance) {
        server.getPlayer(uuid).ifPresent(player -> pushBalanceToServer(player, uuid, newBalance));
        Consumer<UUID> listener = this.onBalanceChangeListener;
        if (listener != null) {
            try {
                listener.accept(uuid);
            } catch (Exception ignored) {}
        }
    }

    private void pushBalanceToServer(@Nullable Player player, UUID uuid, BigDecimal balance) {
        if (player == null || !player.isActive()) {
            return;
        }
        player.getCurrentServer().ifPresent(conn -> {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream(48);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF(ChannelConstants.CURRENCY_SYNC_BALANCE_ACTION);
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                out.writeUTF(GolikotFormat.formatFixed(balance));
                conn.sendPluginMessage(CURRENCY_CHANNEL, baos.toByteArray());
            } catch (IOException ignored) {}
        });
    }

    private void fireTransactionEvent(
            UUID uuid,
            String username,
            BigDecimal prev,
            BigDecimal next,
            BigDecimal delta,
            String reason
    ) {
        if (transactionListeners.isEmpty()) {
            return;
        }
        CurrencyTransactionEvent event = new CurrencyTransactionEvent(
                uuid, username, prev, next, delta, reason, System.currentTimeMillis());
        for (Consumer<CurrencyTransactionEvent> listener : transactionListeners) {
            try {
                listener.accept(event);
            } catch (Exception e) {
                logger.warn("Error in currency transaction listener: {}", e.getMessage());
            }
        }
    }

    private String resolveUsername(UUID uuid) {
        if (uuid == null) return "";
        return server.getPlayer(uuid).map(Player::getUsername).orElse("");
    }
}
