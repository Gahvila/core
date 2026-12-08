package net.gahvila.gahvilacore.velocity.currency;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.Prefix;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixManager;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.node.NodeType;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.query.QueryOptions;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages purchasable rank tiers for {@code Ⓖolikot} with automatic upgrade pricing
 * (charging only the price difference from a player's highest owned shop rank) and
 * atomic LuckPerms group grants with rollback refund protection.
 */
public class VelocityRankShopManager {

    public record RankTier(
            String id,
            String displayName,
            String luckpermsGroup,
            BigDecimal price,
            String description
    ) {}

    public record RankQuote(
            RankTier target,
            @Nullable RankTier currentHighestOwned,
            boolean alreadyOwned,
            BigDecimal fullPrice,
            BigDecimal effectivePrice,
            boolean isUpgrade
    ) {}

    public record RankPurchaseResult(
            boolean success,
            RankTier target,
            BigDecimal chargedAmount,
            BigDecimal newBalance,
            @Nullable String error
    ) {}

    private static final BigDecimal ZERO = GolikotFormat.normalize(BigDecimal.ZERO);

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private final VelocityCurrencyManager currencyManager;
    private final VelocityPrefixManager prefixManager;

    private final Set<UUID> purchasesInFlight = ConcurrentHashMap.newKeySet();

    private volatile boolean enabled = true;
    private volatile boolean upgradePricing = true;
    private volatile boolean replaceLowerRanks = true;
    private volatile List<RankTier> tiers = List.of();

    public VelocityRankShopManager(
            ProxyServer server,
            Logger logger,
            Path dataDirectory,
            VelocityCurrencyManager currencyManager,
            VelocityPrefixManager prefixManager
    ) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        this.currencyManager = currencyManager;
        this.prefixManager = prefixManager;
    }

    public void init() {
        loadConfig();
    }

    public void reload() {
        loadConfig();
    }

    public synchronized void loadConfig() {
        try {
            Yaml config = new Yaml("config.yml", dataDirectory.toString());
            this.enabled = config.getOrDefault("currency.ranks.enabled", true);
            this.upgradePricing = config.getOrDefault("currency.ranks.upgrade-pricing", true);
            this.replaceLowerRanks = config.getOrDefault("currency.ranks.replace-lower-ranks", true);

            List<RankTier> loaded = new ArrayList<>();
            Set<String> keys = config.singleLayerKeySet("currency.ranks.tiers");
            if (keys != null && !keys.isEmpty()) {
                for (String key : keys) {
                    if (key == null || key.isBlank()) continue;
                    String id = key.trim().toLowerCase(Locale.ROOT);
                    String base = "currency.ranks.tiers." + key;
                    String displayName = config.getOrDefault(base + ".display-name", capitalize(id));
                    String lpGroup = config.getOrDefault(base + ".luckperms-group", id).trim().toLowerCase(Locale.ROOT);
                    double rawPrice = config.getOrDefault(base + ".price", 0.0);
                    String desc = config.getOrDefault(base + ".description", "");
                    if (!Double.isFinite(rawPrice) || rawPrice < 0.0 || lpGroup.isEmpty()) {
                        continue;
                    }
                    loaded.add(new RankTier(id, displayName, lpGroup, GolikotFormat.of(rawPrice), desc));
                }
            }

            if (loaded.isEmpty()) {
                loaded = defaultTiers();
            } else {
                loaded.sort(Comparator.comparing(RankTier::price));
            }
            this.tiers = Collections.unmodifiableList(loaded);
        } catch (Exception e) {
            logger.warn("Failed to load rank shop config, using defaults: {}", e.getMessage());
            this.enabled = true;
            this.upgradePricing = true;
            this.replaceLowerRanks = true;
            this.tiers = defaultTiers();
        }
    }

    private static List<RankTier> defaultTiers() {
        return List.of(
                new RankTier("mocha", "Mocha", "mocha", GolikotFormat.of(50.0), "Aloitusarvo kahvilassa"),
                new RankTier("latte", "Latte", "latte", GolikotFormat.of(125.0), "Keskitason arvo kahvilassa"),
                new RankTier("cortado", "Cortado", "cortado", GolikotFormat.of(250.0), "Korkean tason arvo kahvilassa"),
                new RankTier("espresso", "Espresso", "espresso", GolikotFormat.of(450.0), "Kahvilan arvostetuin arvo")
        );
    }

    public boolean isEnabled() {
        return enabled && currencyManager != null && currencyManager.isEnabled() && !tiers.isEmpty();
    }

    public boolean isUpgradePricingEnabled() {
        return upgradePricing;
    }

    public List<RankTier> getTiers() {
        return tiers;
    }

    @Nullable
    public RankTier getTierById(String id) {
        if (id == null || id.isBlank()) return null;
        String norm = id.trim().toLowerCase(Locale.ROOT);
        for (RankTier tier : tiers) {
            if (tier.id().equals(norm)) {
                return tier;
            }
        }
        return null;
    }

    /**
     * Returns the highest configured shop rank currently owned by the player (via LuckPerms group permission),
     * or {@code null} if the player owns none of the configured shop ranks.
     */
    @Nullable
    public RankTier getHighestOwnedTier(Player player) {
        if (player == null) return null;
        List<RankTier> currentTiers = this.tiers;
        for (int i = currentTiers.size() - 1; i >= 0; i--) {
            RankTier tier = currentTiers.get(i);
            if (player.hasPermission("group." + tier.luckpermsGroup())) {
                return tier;
            }
        }
        return null;
    }

    /**
     * Computes whether a player already owns {@code target} (or a higher tier) and what effective
     * upgrade price applies.
     */
    public RankQuote quote(Player player, RankTier target) {
        List<RankTier> currentTiers = this.tiers;
        RankTier highestOwned = getHighestOwnedTier(player);

        int targetIdx = indexOf(currentTiers, target);
        int ownedIdx = highestOwned != null ? indexOf(currentTiers, highestOwned) : -1;
        boolean alreadyOwned = ownedIdx >= 0 && targetIdx >= 0 && ownedIdx >= targetIdx;

        BigDecimal fullPrice = target.price();
        BigDecimal effectivePrice = fullPrice;
        boolean isUpgrade = false;

        if (!alreadyOwned && upgradePricing && highestOwned != null) {
            BigDecimal diff = GolikotFormat.normalize(fullPrice.subtract(highestOwned.price()));
            effectivePrice = diff.signum() > 0 ? diff : ZERO;
            isUpgrade = effectivePrice.compareTo(fullPrice) < 0;
        }

        return new RankQuote(target, highestOwned, alreadyOwned, fullPrice, effectivePrice, isUpgrade);
    }

    /**
     * Atomically withdraws the effective rank price and grants the LuckPerms group to the player.
     * Automatically refunds if LuckPerms fails to apply the group change.
     */
    public CompletableFuture<RankPurchaseResult> purchase(Player player, RankTier target) {
        if (player == null || target == null) {
            return CompletableFuture.completedFuture(new RankPurchaseResult(false, target, ZERO, ZERO, "INVALID_REQUEST"));
        }
        if (!isEnabled()) {
            return CompletableFuture.completedFuture(new RankPurchaseResult(false, target, ZERO,
                    currencyManager.getCachedBalance(player.getUniqueId()), "SHOP_DISABLED"));
        }

        LuckPerms lp = getLuckPerms();
        if (lp == null) {
            return CompletableFuture.completedFuture(new RankPurchaseResult(false, target, ZERO,
                    currencyManager.getCachedBalance(player.getUniqueId()), "LUCKPERMS_UNAVAILABLE"));
        }

        UUID uuid = player.getUniqueId();
        if (!purchasesInFlight.add(uuid)) {
            return CompletableFuture.completedFuture(new RankPurchaseResult(false, target, ZERO,
                    currencyManager.getCachedBalance(uuid), "PURCHASE_IN_PROGRESS"));
        }

        RankQuote quote = quote(player, target);
        if (quote.alreadyOwned()) {
            purchasesInFlight.remove(uuid);
            return CompletableFuture.completedFuture(new RankPurchaseResult(false, target, ZERO,
                    currencyManager.getCachedBalance(uuid), "ALREADY_OWNED"));
        }

        BigDecimal charge = quote.effectivePrice();
        String reason = quote.isUpgrade() && quote.currentHighestOwned() != null
                ? "rank_upgrade:" + quote.currentHighestOwned().id() + "->" + target.id()
                : "rank_purchase:" + target.id();

        CompletableFuture<RankPurchaseResult> flow;
        if (charge.signum() > 0) {
            flow = currencyManager.withdraw(uuid, charge, reason).thenCompose(withdrawResult -> {
                if (!withdrawResult.success()) {
                    return CompletableFuture.completedFuture(new RankPurchaseResult(
                            false, target, ZERO, withdrawResult.previousBalance(), withdrawResult.error()));
                }
                return grantRankInLuckPerms(lp, uuid, target)
                        .thenApply(v -> {
                            applyPurchasedPrefix(player, target);
                            return new RankPurchaseResult(true, target, charge, withdrawResult.newBalance(), null);
                        })
                        .exceptionallyCompose(ex -> {
                            logger.error("Failed to grant LuckPerms rank '{}' to {} after charging {}; refunding...",
                                    target.luckpermsGroup(), player.getUsername(), charge, ex);
                            return currencyManager.add(uuid, charge, "rank_purchase_refund:" + target.id())
                                    .thenApply(refund -> new RankPurchaseResult(
                                            false, target, ZERO, refund.newBalance(), "LUCKPERMS_ERROR"));
                        });
            });
        } else {
            flow = grantRankInLuckPerms(lp, uuid, target)
                    .thenApply(v -> {
                        applyPurchasedPrefix(player, target);
                        return new RankPurchaseResult(true, target, ZERO, currencyManager.getCachedBalance(uuid), null);
                    })
                    .exceptionally(ex -> {
                        logger.error("Failed to grant LuckPerms rank '{}' to {}: {}",
                                target.luckpermsGroup(), player.getUsername(), ex.getMessage(), ex);
                        return new RankPurchaseResult(false, target, ZERO, currencyManager.getCachedBalance(uuid), "LUCKPERMS_ERROR");
                    });
        }

        return flow.whenComplete((res, err) -> purchasesInFlight.remove(uuid));
    }

    private CompletableFuture<Void> grantRankInLuckPerms(LuckPerms lp, UUID uuid, RankTier target) {
        List<RankTier> snapshotTiers = this.tiers;
        int targetIdx = indexOf(snapshotTiers, target);
        boolean shouldReplaceLower = this.replaceLowerRanks;
        String targetGroupName = target.luckpermsGroup().toLowerCase(Locale.ROOT);

        Set<String> lowerGroups = ConcurrentHashMap.newKeySet();
        if (targetIdx > 0) {
            for (int i = 0; i < targetIdx; i++) {
                String g = snapshotTiers.get(i).luckpermsGroup().toLowerCase(Locale.ROOT);
                if (!g.equals(targetGroupName)) {
                    lowerGroups.add(g);
                }
            }
        }

        boolean targetInheritsDefault = false;
        Group loadedGroup = lp.getGroupManager().getGroup(targetGroupName);
        if (loadedGroup != null) {
            for (Group inherited : loadedGroup.getInheritedGroups(QueryOptions.nonContextual())) {
                if ("default".equalsIgnoreCase(inherited.getName())) {
                    targetInheritsDefault = true;
                    break;
                }
            }
        }
        final boolean removeDefaultParent = shouldReplaceLower && targetInheritsDefault && !"default".equals(targetGroupName);

        return lp.getUserManager().modifyUser(uuid, user -> {
            // Add target group first so LuckPerms permits switching primaryGroup to it
            user.data().add(InheritanceNode.builder(targetGroupName).value(true).build());

            String currentPrimary = user.getPrimaryGroup();
            boolean primaryIsDefaultOrLower = currentPrimary == null
                    || currentPrimary.isBlank()
                    || "default".equalsIgnoreCase(currentPrimary)
                    || lowerGroups.contains(currentPrimary.toLowerCase(Locale.ROOT));
            if (primaryIsDefaultOrLower) {
                user.setPrimaryGroup(targetGroupName);
            }

            if (shouldReplaceLower) {
                if (!lowerGroups.isEmpty()) {
                    user.data().clear(node -> node.getType() == NodeType.INHERITANCE
                            && lowerGroups.contains(((InheritanceNode) node).getGroupName().toLowerCase(Locale.ROOT)));
                }
                if (removeDefaultParent) {
                    user.data().clear(node -> node.getType() == NodeType.INHERITANCE
                            && "default".equalsIgnoreCase(((InheritanceNode) node).getGroupName()));
                }
            }
        });
    }

    private void applyPurchasedPrefix(Player player, RankTier target) {
        if (prefixManager == null || player == null || target == null) {
            return;
        }
        Prefix boughtPrefix = resolvePrefixForTier(target);
        if (boughtPrefix != null) {
            Prefix current = prefixManager.getPrefix(player);
            if (current == Prefix.DEFAULT || isLowerShopPrefix(current, target)) {
                prefixManager.setPrefix(player, boughtPrefix);
                return;
            }
        }
        prefixManager.invalidateCache(player.getUniqueId());
    }

    private boolean isLowerShopPrefix(Prefix current, RankTier target) {
        if (current == null || target == null) return false;
        List<RankTier> snapshotTiers = this.tiers;
        int targetIdx = indexOf(snapshotTiers, target);
        if (targetIdx <= 0) return false;
        for (int i = 0; i < targetIdx; i++) {
            Prefix tierPrefix = resolvePrefixForTier(snapshotTiers.get(i));
            if (tierPrefix == current) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static Prefix resolvePrefixForTier(RankTier tier) {
        if (tier == null) return null;
        for (String candidate : new String[]{tier.luckpermsGroup(), tier.id()}) {
            if (candidate == null || candidate.isBlank()) continue;
            try {
                return Prefix.valueOf(candidate.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {}
        }
        return null;
    }

    private static int indexOf(List<RankTier> list, RankTier tier) {
        if (tier == null) return -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(tier.id())) {
                return i;
            }
        }
        return -1;
    }

    @Nullable
    private LuckPerms getLuckPerms() {
        if (!server.getPluginManager().isLoaded("luckperms")) {
            return null;
        }
        try {
            return LuckPermsProvider.get();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
