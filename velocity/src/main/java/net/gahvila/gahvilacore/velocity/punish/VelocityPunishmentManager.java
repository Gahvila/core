package net.gahvila.gahvilacore.velocity.punish;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PostLoginEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.gahvila.gahvilacore.punish.PlayerIpRecord;
import net.gahvila.gahvilacore.punish.PunishmentEntry;
import net.gahvila.gahvilacore.punish.PunishmentRepository;
import net.gahvila.gahvilacore.punish.PunishmentType;
import net.kyori.adventure.text.Component;
import org.slf4j.Logger;

import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Proxy-wide punishment manager backed by local MariaDB with an in-memory active cache
 * so {@link LoginEvent} ban checks and {@link PlayerChatEvent} mute checks execute in ~0.01ms
 * with zero blocking database queries on the login path.
 */
public class VelocityPunishmentManager {

    public record AltEntry(
            UUID uuid,
            String username,
            String ip,
            long recordedAt,
            boolean strongMatch,
            boolean banned,
            boolean muted
    ) {}

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final PunishmentRepository repository;

    private final ConcurrentHashMap<UUID, PunishmentEntry> activeBansByUuid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PunishmentEntry> activeBansByIp = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, PunishmentEntry> activeMutesByUuid = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PunishmentEntry> activeMutesByIp = new ConcurrentHashMap<>();

    private volatile boolean configEnabled = true;
    private volatile boolean activeEnforcement = false;
    private volatile boolean broadcastBans = true;
    private volatile boolean broadcastMutes = true;
    private volatile boolean broadcastKicks = true;

    public VelocityPunishmentManager(
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            PunishmentRepository repository
    ) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.repository = repository;
    }

    public void init() {
        loadConfig();
        reloadActiveCache();

        if (activeEnforcement) {
            logger.info("GahvilaCore punishment manager initialized ({} active bans, {} active mutes cached in memory).",
                    activeBansByUuid.size() + activeBansByIp.size(),
                    activeMutesByUuid.size() + activeMutesByIp.size());
        }
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.configEnabled = config.getOrDefault("punishments.enabled", true);
            this.broadcastBans = config.getOrDefault("punishments.broadcast-bans", true);
            this.broadcastMutes = config.getOrDefault("punishments.broadcast-mutes", true);
            this.broadcastKicks = config.getOrDefault("punishments.broadcast-kicks", true);
            this.activeEnforcement = configEnabled;
        } catch (Exception e) {
            logger.warn("Failed to load punishments config, using defaults: {}", e.getMessage());
        }
    }

    public void reload() {
        loadConfig();
        reloadActiveCache();
    }

    public void reloadActiveCache() {
        activeBansByUuid.clear();
        activeBansByIp.clear();
        activeMutesByUuid.clear();
        activeMutesByIp.clear();

        List<PunishmentEntry> active = repository.loadActivePunishmentsSync();
        for (PunishmentEntry entry : active) {
            cacheActive(entry);
        }
    }

    public boolean isActiveEnforcement() {
        return activeEnforcement;
    }

    public PunishmentRepository getRepository() {
        return repository;
    }

    // =========================================================================
    // Zero-latency Event Enforcement (~0.01ms in-memory lookups)
    // =========================================================================

    @Subscribe(priority = Short.MAX_VALUE - 10, async = false)
    public void onLogin(LoginEvent event) {
        if (!activeEnforcement || !event.getResult().isAllowed()) {
            return;
        }
        Player player = event.getPlayer();
        PunishmentEntry ban = getActiveBan(player.getUniqueId(), extractIp(player));
        if (ban != null) {
            event.setResult(ResultedEvent.ComponentResult.denied(PunishmentMessages.banLayout(ban)));
        }
    }

    @Subscribe(priority = Short.MIN_VALUE + 10, async = false)
    public void onPostLogin(PostLoginEvent event) {
        if (!activeEnforcement) {
            return;
        }
        Player player = event.getPlayer();
        String ip = extractIp(player);
        if (ip != null && !ip.isBlank()) {
            // Fire-and-forget async IP association logging (never blocks login)
            repository.recordPlayerIp(player.getUniqueId(), ip, player.getUsername(), System.currentTimeMillis());
        }
    }

    @Subscribe(order = PostOrder.FIRST, async = false)
    public void onPlayerChat(PlayerChatEvent event) {
        if (!activeEnforcement || !event.getResult().isAllowed()) {
            return;
        }
        Player player = event.getPlayer();
        PunishmentEntry mute = getActiveMute(player);
        if (mute != null) {
            event.setResult(PlayerChatEvent.ChatResult.denied());
            player.sendMessage(PunishmentMessages.muteLayout(mute));
        }
    }

    // =========================================================================
    // Active Cache Queries
    // =========================================================================

    public PunishmentEntry getActiveBan(UUID uuid, String ip) {
        long now = System.currentTimeMillis();
        if (uuid != null) {
            PunishmentEntry byUuid = activeBansByUuid.get(uuid);
            if (byUuid != null) {
                if (byUuid.isExpiredAt(now)) {
                    evictAndExpire(byUuid);
                } else {
                    return byUuid;
                }
            }
        }
        if (ip != null && !ip.isBlank()) {
            PunishmentEntry byIp = activeBansByIp.get(ip);
            if (byIp != null) {
                if (byIp.isExpiredAt(now)) {
                    evictAndExpire(byIp);
                } else {
                    return byIp;
                }
            }
        }
        return null;
    }

    public PunishmentEntry getActiveMute(Player player) {
        if (player == null) return null;
        return getActiveMute(player.getUniqueId(), extractIp(player));
    }

    public PunishmentEntry getActiveMute(UUID uuid, String ip) {
        long now = System.currentTimeMillis();
        if (uuid != null) {
            PunishmentEntry byUuid = activeMutesByUuid.get(uuid);
            if (byUuid != null) {
                if (byUuid.isExpiredAt(now)) {
                    evictAndExpire(byUuid);
                } else {
                    return byUuid;
                }
            }
        }
        if (ip != null && !ip.isBlank()) {
            PunishmentEntry byIp = activeMutesByIp.get(ip);
            if (byIp != null) {
                if (byIp.isExpiredAt(now)) {
                    evictAndExpire(byIp);
                } else {
                    return byIp;
                }
            }
        }
        return null;
    }

    public boolean isBanned(UUID uuid) {
        return uuid != null && getActiveBan(uuid, null) != null;
    }

    public boolean isMuted(UUID uuid) {
        return uuid != null && getActiveMute(uuid, null) != null;
    }

    public List<PunishmentEntry> getActiveBansSnapshot() {
        return collectActiveSnapshot(activeBansByUuid, activeBansByIp);
    }

    public List<PunishmentEntry> getActiveMutesSnapshot() {
        return collectActiveSnapshot(activeMutesByUuid, activeMutesByIp);
    }

    public List<String> getActiveBannedNames() {
        return getActiveBansSnapshot().stream()
                .map(PunishmentEntry::victimName)
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .toList();
    }

    public List<String> getActiveMutedNames() {
        return getActiveMutesSnapshot().stream()
                .map(PunishmentEntry::victimName)
                .filter(n -> n != null && !n.isBlank())
                .distinct()
                .toList();
    }

    // =========================================================================
    // Punishment Actions
    // =========================================================================

    public void ban(CommandSource operator, UUID victimUuid, String victimName, long durationMs, String reason, boolean silent) {
        if (getActiveBan(victimUuid, null) != null) {
            operator.sendMessage(PunishmentMessages.alreadyBanned(victimName));
            return;
        }

        Player onlineVictim = server.getPlayer(victimUuid).orElse(null);
        if (onlineVictim != null && isExempt(operator, onlineVictim, "ban")) {
            operator.sendMessage(PunishmentMessages.cannotBan(onlineVictim.getUsername()));
            return;
        }

        String effectiveName = onlineVictim != null ? onlineVictim.getUsername() : victimName;
        UUID opUuid = operator instanceof Player p ? p.getUniqueId() : null;
        String opName = operator instanceof Player p ? p.getUsername() : PunishmentMessages.CONSOLE_DISPLAY;
        long now = System.currentTimeMillis();
        long expiresAt = durationMs < 0L ? -1L : now + durationMs;

        repository.insertPunishment(
                PunishmentType.BAN, victimUuid, effectiveName, null,
                opUuid, opName, reason, now, expiresAt, true
        ).whenComplete((saved, err) -> {
            if (err != null || saved == null) {
                operator.sendMessage(PunishmentMessages.unknownError());
                return;
            }
            cacheActive(saved);

            Player targetNow = server.getPlayer(victimUuid).orElse(null);
            if (targetNow != null && targetNow.isActive()) {
                targetNow.disconnect(PunishmentMessages.banLayout(saved));
            }

            operator.sendMessage(PunishmentMessages.banSenderMessage(saved));
            dispatchNotification(PunishmentMessages.banNotification(saved, silent), broadcastBans && !silent, "ban");
        });
    }

    public void unban(CommandSource operator, UUID victimUuid, String targetName, boolean silent) {
        PunishmentEntry active = findActiveForUnpunish(activeBansByUuid, activeBansByIp, victimUuid);
        if (active == null) {
            operator.sendMessage(PunishmentMessages.notBanned(targetName));
            return;
        }

        evictFromCache(active);
        UUID opUuid = operator instanceof Player p ? p.getUniqueId() : null;
        String opName = operator instanceof Player p ? p.getUsername() : PunishmentMessages.CONSOLE_DISPLAY;

        repository.revokePunishment(active.id(), opUuid, opName, System.currentTimeMillis());

        operator.sendMessage(PunishmentMessages.unbanSenderMessage(active, opName));
        dispatchNotification(PunishmentMessages.unbanNotification(active, opName, silent), false, "unban");
    }

    public void mute(CommandSource operator, UUID victimUuid, String victimName, long durationMs, String reason, boolean silent) {
        if (getActiveMute(victimUuid, null) != null) {
            operator.sendMessage(PunishmentMessages.alreadyMuted(victimName));
            return;
        }

        Player onlineVictim = server.getPlayer(victimUuid).orElse(null);
        if (onlineVictim != null && isExempt(operator, onlineVictim, "mute")) {
            operator.sendMessage(PunishmentMessages.cannotMute(onlineVictim.getUsername()));
            return;
        }

        String effectiveName = onlineVictim != null ? onlineVictim.getUsername() : victimName;
        UUID opUuid = operator instanceof Player p ? p.getUniqueId() : null;
        String opName = operator instanceof Player p ? p.getUsername() : PunishmentMessages.CONSOLE_DISPLAY;
        long now = System.currentTimeMillis();
        long expiresAt = durationMs < 0L ? -1L : now + durationMs;

        repository.insertPunishment(
                PunishmentType.MUTE, victimUuid, effectiveName, null,
                opUuid, opName, reason, now, expiresAt, true
        ).whenComplete((saved, err) -> {
            if (err != null || saved == null) {
                operator.sendMessage(PunishmentMessages.unknownError());
                return;
            }
            cacheActive(saved);

            Player targetNow = server.getPlayer(victimUuid).orElse(null);
            if (targetNow != null && targetNow.isActive()) {
                targetNow.sendMessage(PunishmentMessages.muteLayout(saved));
            }

            operator.sendMessage(PunishmentMessages.muteSenderMessage(saved));
            dispatchNotification(PunishmentMessages.muteNotification(saved, silent), broadcastMutes && !silent, "mute");
        });
    }

    public void unmute(CommandSource operator, UUID victimUuid, String targetName, boolean silent) {
        PunishmentEntry active = findActiveForUnpunish(activeMutesByUuid, activeMutesByIp, victimUuid);
        if (active == null) {
            operator.sendMessage(PunishmentMessages.notMuted(targetName));
            return;
        }

        evictFromCache(active);
        UUID opUuid = operator instanceof Player p ? p.getUniqueId() : null;
        String opName = operator instanceof Player p ? p.getUsername() : PunishmentMessages.CONSOLE_DISPLAY;

        repository.revokePunishment(active.id(), opUuid, opName, System.currentTimeMillis());

        operator.sendMessage(PunishmentMessages.unmuteSenderMessage(active, opName));
        dispatchNotification(PunishmentMessages.unmuteNotification(active, opName, silent), false, "unmute");
    }

    public void kick(CommandSource operator, Player target, String reason, boolean silent) {
        if (isExempt(operator, target, "kick")) {
            operator.sendMessage(PunishmentMessages.cannotKick(target.getUsername()));
            return;
        }

        UUID opUuid = operator instanceof Player p ? p.getUniqueId() : null;
        String opName = operator instanceof Player p ? p.getUsername() : PunishmentMessages.CONSOLE_DISPLAY;
        long now = System.currentTimeMillis();

        repository.insertPunishment(
                PunishmentType.KICK, target.getUniqueId(), target.getUsername(), null,
                opUuid, opName, reason, now, -1L, false
        ).whenComplete((saved, err) -> {
            if (err != null || saved == null) {
                operator.sendMessage(PunishmentMessages.unknownError());
                return;
            }
            if (target.isActive()) {
                target.disconnect(PunishmentMessages.kickLayout(saved));
            }
            operator.sendMessage(PunishmentMessages.kickSenderMessage(saved));
            dispatchNotification(PunishmentMessages.kickNotification(saved, silent), broadcastKicks && !silent, "kick");
        });
    }

    // =========================================================================
    // Queries (History, Profile, Alts, Target Resolution)
    // =========================================================================

    public CompletableFuture<List<PunishmentEntry>> getHistory(UUID victimUuid) {
        return repository.getHistory(victimUuid);
    }

    public CompletableFuture<List<PunishmentRecord>> queryPunishmentRecords(UUID victimUuid) {
        return repository.getHistory(victimUuid).thenApply(entries -> {
            List<PunishmentRecord> records = new ArrayList<>(entries.size());
            for (PunishmentEntry entry : entries) {
                records.add(entry.toPunishmentRecord());
            }
            return records;
        });
    }

    public CompletableFuture<List<AltEntry>> findAlts(UUID targetUuid) {
        return repository.getIpsForPlayer(targetUuid).thenCompose(targetIps -> {
            if (targetIps.isEmpty()) {
                return CompletableFuture.completedFuture(List.of());
            }
            String latestIp = targetIps.get(0).ip();
            Set<String> allIps = new LinkedHashSet<>();
            for (PlayerIpRecord rec : targetIps) {
                allIps.add(rec.ip());
            }

            return repository.getPlayersByIps(allIps).thenApply(matches -> {
                Map<UUID, AltEntry> bestByUuid = new LinkedHashMap<>();
                for (PlayerIpRecord rec : matches) {
                    if (rec.uuid().equals(targetUuid)) {
                        continue;
                    }
                    boolean strong = latestIp.equals(rec.ip());
                    String name = rec.username();
                    if (name == null || name.isBlank()) {
                        name = server.getPlayer(rec.uuid()).map(Player::getUsername).orElse(PunishmentMessages.UNKNOWN_PLAYER);
                    }
                    boolean banned = isBanned(rec.uuid());
                    boolean muted = isMuted(rec.uuid());

                    AltEntry candidate = new AltEntry(
                            rec.uuid(), name, rec.ip(), rec.firstSeen(), strong, banned, muted
                    );
                    AltEntry existing = bestByUuid.get(rec.uuid());
                    if (existing == null || (candidate.strongMatch() && !existing.strongMatch())) {
                        bestByUuid.put(rec.uuid(), candidate);
                    }
                }

                List<AltEntry> result = new ArrayList<>(bestByUuid.values());
                // Match LibertyBans oldest-first ordering within detection priority
                result.sort(Comparator.comparingLong(AltEntry::recordedAt));
                return result;
            });
        });
    }

    public CompletableFuture<Optional<PunishmentRepository.ResolvedPlayer>> resolvePlayer(String input) {
        if (input == null || input.isBlank()) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        String trimmed = input.trim();

        // 1. Online player exact/case-insensitive match
        Optional<Player> online = server.getPlayer(trimmed);
        if (online.isPresent()) {
            Player p = online.get();
            return CompletableFuture.completedFuture(
                    Optional.of(new PunishmentRepository.ResolvedPlayer(p.getUniqueId(), p.getUsername())));
        }

        // 2. Direct UUID input
        try {
            UUID uuid = UUID.fromString(trimmed);
            return repository.findUsernameByUuid(uuid).thenApply(nameOpt ->
                    Optional.of(new PunishmentRepository.ResolvedPlayer(uuid, nameOpt.orElse(trimmed))));
        } catch (IllegalArgumentException ignored) {
        }

        // 3. Active in-memory bans/mutes (instant lookup for /unban & /unmute)
        for (PunishmentEntry entry : activeBansByUuid.values()) {
            if (entry.victimUuid() != null && entry.victimName() != null
                    && entry.victimName().equalsIgnoreCase(trimmed)) {
                return CompletableFuture.completedFuture(
                        Optional.of(new PunishmentRepository.ResolvedPlayer(entry.victimUuid(), entry.victimName())));
            }
        }
        for (PunishmentEntry entry : activeMutesByUuid.values()) {
            if (entry.victimUuid() != null && entry.victimName() != null
                    && entry.victimName().equalsIgnoreCase(trimmed)) {
                return CompletableFuture.completedFuture(
                        Optional.of(new PunishmentRepository.ResolvedPlayer(entry.victimUuid(), entry.victimName())));
            }
        }

        // 4. MariaDB lookup across gc_players, gc_player_ips, gc_punishments
        return repository.findPlayerByUsername(trimmed);
    }

    // =========================================================================
    // Internal Cache & Broadcast Helpers
    // =========================================================================

    private void cacheActive(PunishmentEntry entry) {
        if (entry == null || !entry.isCurrentlyActive()) {
            return;
        }
        if (entry.type() == PunishmentType.BAN) {
            if (entry.victimUuid() != null) {
                activeBansByUuid.put(entry.victimUuid(), entry);
            }
            if (entry.victimIp() != null && !entry.victimIp().isBlank()) {
                activeBansByIp.put(entry.victimIp(), entry);
            }
        } else if (entry.type() == PunishmentType.MUTE) {
            if (entry.victimUuid() != null) {
                activeMutesByUuid.put(entry.victimUuid(), entry);
            }
            if (entry.victimIp() != null && !entry.victimIp().isBlank()) {
                activeMutesByIp.put(entry.victimIp(), entry);
            }
        }
    }

    private void evictFromCache(PunishmentEntry entry) {
        if (entry == null) return;
        if (entry.type() == PunishmentType.BAN) {
            if (entry.victimUuid() != null) {
                activeBansByUuid.remove(entry.victimUuid(), entry);
            }
            if (entry.victimIp() != null && !entry.victimIp().isBlank()) {
                activeBansByIp.remove(entry.victimIp(), entry);
            }
        } else if (entry.type() == PunishmentType.MUTE) {
            if (entry.victimUuid() != null) {
                activeMutesByUuid.remove(entry.victimUuid(), entry);
            }
            if (entry.victimIp() != null && !entry.victimIp().isBlank()) {
                activeMutesByIp.remove(entry.victimIp(), entry);
            }
        }
    }

    private void evictAndExpire(PunishmentEntry entry) {
        evictFromCache(entry);
        repository.markExpired(entry.id());
    }

    private PunishmentEntry findActiveForUnpunish(
            ConcurrentHashMap<UUID, PunishmentEntry> byUuid,
            ConcurrentHashMap<String, PunishmentEntry> byIp,
            UUID victimUuid
    ) {
        long now = System.currentTimeMillis();
        if (victimUuid != null) {
            PunishmentEntry direct = byUuid.get(victimUuid);
            if (direct != null) {
                if (direct.isExpiredAt(now)) {
                    evictAndExpire(direct);
                } else {
                    return direct;
                }
            }
            for (PunishmentEntry ipEntry : byIp.values()) {
                if (victimUuid.equals(ipEntry.victimUuid())) {
                    if (ipEntry.isExpiredAt(now)) {
                        evictAndExpire(ipEntry);
                    } else {
                        return ipEntry;
                    }
                }
            }
        }
        return null;
    }

    private List<PunishmentEntry> collectActiveSnapshot(
            ConcurrentHashMap<UUID, PunishmentEntry> byUuid,
            ConcurrentHashMap<String, PunishmentEntry> byIp
    ) {
        long now = System.currentTimeMillis();
        Map<Long, PunishmentEntry> dedup = new HashMap<>();
        for (PunishmentEntry entry : byUuid.values()) {
            if (entry.isExpiredAt(now)) {
                evictAndExpire(entry);
            } else {
                dedup.put(entry.id(), entry);
            }
        }
        for (PunishmentEntry entry : byIp.values()) {
            if (entry.isExpiredAt(now)) {
                evictAndExpire(entry);
            } else {
                dedup.put(entry.id(), entry);
            }
        }
        List<PunishmentEntry> list = new ArrayList<>(dedup.values());
        list.sort(Comparator.comparingLong(PunishmentEntry::createdAt).reversed());
        return list;
    }

    private void dispatchNotification(Component message, boolean globalBroadcast, String actionKey) {
        server.getConsoleCommandSource().sendMessage(message);
        for (Player player : server.getAllPlayers()) {
            if (globalBroadcast || hasNotifyPermission(player, actionKey)) {
                player.sendMessage(message);
            }
        }
    }

    private static boolean hasNotifyPermission(Player player, String actionKey) {
        return player.hasPermission("gahvilacore.punish.notify")
                || player.hasPermission("gahvilacore.punish.notify." + actionKey)
                || player.hasPermission("libertybans.notify." + actionKey)
                || player.hasPermission("libertybans.notify.all");
    }

    private static boolean isExempt(CommandSource operator, Player target, String action) {
        if (!(operator instanceof Player opPlayer)) {
            return false; // Console is never blocked by exemptions
        }
        if (opPlayer.hasPermission("gahvilacore.punish.bypass.exempt")) {
            return false;
        }
        String key = action.toLowerCase(Locale.ROOT);
        return target.hasPermission("gahvilacore.punish.exempt." + key)
                || target.hasPermission("gahvilacore.punish.exempt.all")
                || target.hasPermission("libertybans.exempt." + key)
                || target.hasPermission("libertybans.exempt.all");
    }

    public static String extractIp(Player player) {
        if (player == null) return null;
        InetSocketAddress addr = player.getRemoteAddress();
        if (addr == null || addr.getAddress() == null) return null;
        return addr.getAddress().getHostAddress();
    }
}
