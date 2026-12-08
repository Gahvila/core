package net.gahvila.gahvilacore.currency;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.network.ChannelConstants;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
 * Paper-side {@link GolikotAPI} implementation backed by the shared MariaDB {@link CurrencyRepository},
 * with real-time cache synchronization over the {@code gahvila:currency} plugin messaging channel.
 */
public class PaperCurrencyManager implements GolikotAPI, Listener, PluginMessageListener {

    private static final BigDecimal ZERO = GolikotFormat.normalize(BigDecimal.ZERO);

    private final GahvilaCore plugin;
    private final CurrencyRepository repository;
    private final ConcurrentHashMap<UUID, BigDecimal> balanceCache = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<CurrencyTransactionEvent>> transactionListeners = new CopyOnWriteArrayList<>();

    public PaperCurrencyManager(GahvilaCore plugin, CurrencyRepository repository) {
        this.plugin = plugin;
        this.repository = repository;
    }

    public void init() {
        GolikotAPI.setInstance(this);
        for (Player player : Bukkit.getOnlinePlayers()) {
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
        UUID uuid = player.getUniqueId();
        repository.getBalance(uuid).thenAccept(bal -> {
            if (Bukkit.getPlayer(uuid) != null) {
                balanceCache.put(uuid, GolikotFormat.normalize(bal));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        preloadAsync(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        balanceCache.remove(event.getPlayer().getUniqueId());
    }

    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, byte @NotNull [] message) {
        if (!ChannelConstants.CURRENCY_CHANNEL.equals(channel)) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String action = in.readUTF();
            if (ChannelConstants.CURRENCY_SYNC_BALANCE_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                BigDecimal updated = GolikotFormat.parse(in.readUTF());
                if (Bukkit.getPlayer(uuid) != null) {
                    balanceCache.put(uuid, updated);
                }
            }
        } catch (Exception e) {
            plugin.getSLF4JLogger().debug("Failed to process incoming currency sync message: {}", e.getMessage());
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
            if (Bukkit.getPlayer(uuid) != null) {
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
        if (Bukkit.getPlayer(uuid) != null) {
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

        Runnable sendTask = () -> {
            Player carrier = Bukkit.getPlayer(uuid);
            if (carrier == null || !carrier.isOnline()) {
                carrier = Bukkit.getOnlinePlayers().stream().findFirst().orElse(null);
            }
            if (carrier != null && carrier.isOnline()) {
                carrier.sendPluginMessage(plugin, ChannelConstants.CURRENCY_CHANNEL, payload);
            }
        };

        if (Bukkit.isPrimaryThread()) {
            sendTask.run();
        } else if (plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(plugin, sendTask);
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
                plugin.getSLF4JLogger().warn("Error in currency transaction listener: {}", e.getMessage());
            }
        }
    }

    private String resolveUsername(UUID uuid) {
        if (uuid == null) return "";
        Player online = Bukkit.getPlayer(uuid);
        return online != null ? online.getName() : "";
    }
}
