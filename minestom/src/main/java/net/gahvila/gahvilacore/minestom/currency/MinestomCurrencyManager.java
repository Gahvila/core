package net.gahvila.gahvilacore.minestom.currency;

import net.gahvila.gahvilacore.currency.CurrencyRepository;
import net.gahvila.gahvilacore.currency.CurrencyResult;
import net.gahvila.gahvilacore.currency.CurrencyTransactionEvent;
import net.gahvila.gahvilacore.currency.GolikotAPI;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Minestom-side {@link GolikotAPI} implementation backed by the shared MariaDB {@link CurrencyRepository},
 * with real-time cache synchronization over the {@code gahvila:currency} plugin messaging channel.
 */
public class MinestomCurrencyManager implements GolikotAPI {

    private static final BigDecimal ZERO = GolikotFormat.normalize(BigDecimal.ZERO);

    private final CurrencyRepository repository;
    private final Logger logger;
    private final ConcurrentHashMap<UUID, BigDecimal> balanceCache = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<CurrencyTransactionEvent>> transactionListeners = new CopyOnWriteArrayList<>();

    public MinestomCurrencyManager(CurrencyRepository repository, Logger logger) {
        this.repository = repository;
        this.logger = logger;
    }

    public void init(EventNode<Event> eventNode) {
        GolikotAPI.setInstance(this);

        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                preloadAsync(event.getPlayer());
            }
        });

        eventNode.addListener(PlayerDisconnectEvent.class, event ->
                balanceCache.remove(event.getPlayer().getUuid()));

        eventNode.addListener(PlayerPluginMessageEvent.class, this::onPluginMessage);

        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            preloadAsync(player);
        }
    }

    public void shutdown() {
        if (GolikotAPI.get() == this) {
            GolikotAPI.setInstance(null);
        }
        balanceCache.clear();
        transactionListeners.clear();
    }

    public void preloadAsync(Player player) {
        if (player == null) return;
        UUID uuid = player.getUuid();
        repository.getBalance(uuid).thenAccept(bal -> {
            if (MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid) != null) {
                balanceCache.put(uuid, GolikotFormat.normalize(bal));
            }
        });
    }

    private void onPluginMessage(PlayerPluginMessageEvent event) {
        if (!ChannelConstants.CURRENCY_CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        byte[] message = event.getMessage();
        if (message == null || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String action = in.readUTF();
            if (ChannelConstants.CURRENCY_SYNC_BALANCE_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                BigDecimal updated = GolikotFormat.parse(in.readUTF());
                if (MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid) != null) {
                    balanceCache.put(uuid, updated);
                }
            }
        } catch (Exception e) {
            logger.debug("Failed to process incoming currency sync message: {}", e.getMessage());
        }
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
            if (MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid) != null) {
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
        if (MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid) != null) {
            balanceCache.put(uuid, result.newBalance());
        }
        pushBalanceToProxy(uuid, result.newBalance());
        fireTransactionEvent(uuid, username, result.previousBalance(), result.newBalance(), result.delta(), result.reason());
    }

    private void pushBalanceToProxy(UUID uuid, BigDecimal balance) {
        byte[] payload;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(48);
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF(ChannelConstants.CURRENCY_SYNC_BALANCE_ACTION);
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            out.writeUTF(GolikotFormat.formatFixed(balance));
            payload = baos.toByteArray();
        } catch (IOException e) {
            return;
        }

        Player carrier = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
        if (carrier == null || !carrier.isOnline()) {
            carrier = MinecraftServer.getConnectionManager().getOnlinePlayers().stream()
                    .filter(Player::isOnline)
                    .findFirst()
                    .orElse(null);
        }
        if (carrier != null && carrier.isOnline()) {
            try {
                carrier.sendPluginMessage(ChannelConstants.CURRENCY_CHANNEL, payload);
            } catch (Exception ignored) {
            }
        }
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
        Player online = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
        return online != null ? online.getUsername() : "";
    }
}
