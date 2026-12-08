package net.gahvila.gahvilacore.velocity.placeholder;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import me.neznamy.tab.api.TabAPI;
import me.neznamy.tab.api.TabPlayer;
import me.neznamy.tab.api.event.plugin.TabLoadEvent;
import me.neznamy.tab.api.placeholder.PlaceholderManager;
import me.neznamy.tab.api.placeholder.PlayerPlaceholder;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.util.PlaytimeFormatter;
import net.gahvila.gahvilacore.velocity.afk.VelocityAfkManager;
import net.gahvila.gahvilacore.velocity.currency.VelocityCurrencyManager;
import net.gahvila.gahvilacore.velocity.playtime.VelocityPlaytimeManager;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixManager;
import org.slf4j.Logger;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Registers GahvilaCore placeholders directly into NEZNAMY's TAB proxy plugin API,
 * eliminating backend Paper->Velocity tab-bridge hops.
 */
public class VelocityTabPlaceholders {

    private final ProxyServer server;
    private final Logger logger;
    private final VelocityPrefixManager prefixManager;
    private final VelocityAfkManager afkManager;
    private final VelocityPlaytimeManager playtimeManager;
    private final VelocityCurrencyManager currencyManager;

    private volatile PlayerPlaceholder prefixPlaceholder;
    private volatile PlayerPlaceholder prefixPlainPlaceholder;
    private volatile PlayerPlaceholder prefixAndNamePlaceholder;
    private volatile PlayerPlaceholder prefixWithoutClosingPlaceholder;
    private volatile PlayerPlaceholder namecolorPlaceholder;
    private volatile PlayerPlaceholder namecolorPlainPlaceholder;
    private volatile PlayerPlaceholder afkPlaceholder;
    private volatile PlayerPlaceholder golikotPlaceholder;
    private volatile PlayerPlaceholder golikotFixedPlaceholder;
    private volatile PlayerPlaceholder golikotFormattedPlaceholder;
    private volatile PlayerPlaceholder golikotLegacyPlaceholder;

    public VelocityTabPlaceholders(
            ProxyServer server,
            Logger logger,
            VelocityPrefixManager prefixManager,
            VelocityAfkManager afkManager,
            VelocityPlaytimeManager playtimeManager,
            VelocityCurrencyManager currencyManager
    ) {
        this.server = server;
        this.logger = logger;
        this.prefixManager = prefixManager;
        this.afkManager = afkManager;
        this.playtimeManager = playtimeManager;
        this.currencyManager = currencyManager;
    }

    public void init() {
        try {
            TabAPI api = TabAPI.getInstance();
            if (api == null) {
                logger.warn("TAB plugin detected but TabAPI.getInstance() returned null.");
                return;
            }
            if (api.getEventBus() != null) {
                api.getEventBus().register(TabLoadEvent.class, event -> registerAll());
            }
            registerAll();
            logger.info("Registered GahvilaCore placeholders with NEZNAMY TAB on Velocity.");
        } catch (Throwable t) {
            logger.warn("Failed to hook NEZNAMY TAB API on Velocity: {}", t.getMessage());
        }
    }

    public void registerAll() {
        try {
            TabAPI api = TabAPI.getInstance();
            if (api == null || api.getPlaceholderManager() == null) {
                return;
            }
            PlaceholderManager pm = api.getPlaceholderManager();

            pm.registerPlayerPlaceholder("%gahvilacore_name%", 5000, TabPlayer::getName);

            prefixPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_prefix%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generatePrefix(p) : "";
            });
            prefixPlainPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_prefixplain%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generatePrefixPlain(p) : "";
            });
            prefixAndNamePlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_prefixandname%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generatePrefixAndName(p) : tp.getName();
            });
            prefixWithoutClosingPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_prefixwithoutclosing%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generatePrefixWithoutClosing(p) : "";
            });
            namecolorPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_namecolor%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generateNamecolor(p) : "";
            });
            namecolorPlainPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_namecolorplain%", 1000, tp -> {
                Player p = resolvePlayer(tp);
                return p != null ? prefixManager.generateNamecolorPlain(p) : "";
            });

            afkPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_afk%", 500, tp ->
                    String.valueOf(afkManager != null && afkManager.isPlayerAfk(tp.getUniqueId())));

            pm.registerPlayerPlaceholder("%gahvilacore_playtime%", 5000, tp -> {
                Player p = resolvePlayer(tp);
                long secs = (p != null && playtimeManager != null) ? playtimeManager.getCurrentServerPlaytimeSync(p) : 0L;
                return PlaytimeFormatter.formatDuration(secs);
            });
            pm.registerPlayerPlaceholder("%gahvilacore_playtimeshort%", 5000, tp -> {
                Player p = resolvePlayer(tp);
                long secs = (p != null && playtimeManager != null) ? playtimeManager.getCurrentServerPlaytimeSync(p) : 0L;
                return PlaytimeFormatter.formatDurationShort(secs);
            });
            pm.registerPlayerPlaceholder("%gahvilacore_playtime_total%", 5000, tp -> {
                long secs = playtimeManager != null ? playtimeManager.getTotalPlaytimeSync(tp.getUniqueId()) : 0L;
                return PlaytimeFormatter.formatDuration(secs);
            });
            pm.registerPlayerPlaceholder("%gahvilacore_playtime_total_short%", 5000, tp -> {
                long secs = playtimeManager != null ? playtimeManager.getTotalPlaytimeSync(tp.getUniqueId()) : 0L;
                return PlaytimeFormatter.formatDurationShort(secs);
            });

            golikotPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_golikot%", 2000, tp -> {
                BigDecimal bal = currencyManager != null ? currencyManager.getCachedBalance(tp.getUniqueId()) : BigDecimal.ZERO;
                return GolikotFormat.formatNumber(bal);
            });
            golikotFixedPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_golikot_fixed%", 2000, tp -> {
                BigDecimal bal = currencyManager != null ? currencyManager.getCachedBalance(tp.getUniqueId()) : BigDecimal.ZERO;
                return GolikotFormat.formatFixed(bal);
            });
            golikotFormattedPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_golikot_formatted%", 2000, tp -> {
                BigDecimal bal = currencyManager != null ? currencyManager.getCachedBalance(tp.getUniqueId()) : BigDecimal.ZERO;
                return GolikotFormat.formatMiniMessage(bal);
            });
            golikotLegacyPlaceholder = pm.registerPlayerPlaceholder("%gahvilacore_golikot_legacy%", 2000, tp -> {
                BigDecimal bal = currencyManager != null ? currencyManager.getCachedBalance(tp.getUniqueId()) : BigDecimal.ZERO;
                return GolikotFormat.formatLegacy(bal);
            });
            pm.registerPlayerPlaceholder("%gahvilacore_golikot_name%", 60000, tp -> GolikotFormat.STYLIZED_NAME_MM);
        } catch (Throwable t) {
            logger.warn("Error registering TAB placeholders: {}", t.getMessage());
        }
    }

    public void refreshPrefix(UUID uuid) {
        if (uuid == null) return;
        try {
            TabAPI api = TabAPI.getInstance();
            if (api == null) return;
            TabPlayer tp = api.getPlayer(uuid);
            Player p = server.getPlayer(uuid).orElse(null);
            if (tp == null || p == null) return;

            if (prefixPlaceholder != null) prefixPlaceholder.updateValue(tp, prefixManager.generatePrefix(p));
            if (prefixPlainPlaceholder != null) prefixPlainPlaceholder.updateValue(tp, prefixManager.generatePrefixPlain(p));
            if (prefixAndNamePlaceholder != null) prefixAndNamePlaceholder.updateValue(tp, prefixManager.generatePrefixAndName(p));
            if (prefixWithoutClosingPlaceholder != null) prefixWithoutClosingPlaceholder.updateValue(tp, prefixManager.generatePrefixWithoutClosing(p));
            if (namecolorPlaceholder != null) namecolorPlaceholder.updateValue(tp, prefixManager.generateNamecolor(p));
            if (namecolorPlainPlaceholder != null) namecolorPlainPlaceholder.updateValue(tp, prefixManager.generateNamecolorPlain(p));
        } catch (Throwable ignored) {
        }
    }

    public void refreshAfk(UUID uuid) {
        if (uuid == null) return;
        try {
            TabAPI api = TabAPI.getInstance();
            if (api == null) return;
            TabPlayer tp = api.getPlayer(uuid);
            if (tp != null && afkPlaceholder != null) {
                afkPlaceholder.updateValue(tp, String.valueOf(afkManager != null && afkManager.isPlayerAfk(uuid)));
            }
        } catch (Throwable ignored) {
        }
    }

    public void refreshGolikot(UUID uuid) {
        if (uuid == null) return;
        try {
            TabAPI api = TabAPI.getInstance();
            if (api == null) return;
            TabPlayer tp = api.getPlayer(uuid);
            if (tp == null) return;

            BigDecimal bal = currencyManager != null ? currencyManager.getCachedBalance(uuid) : BigDecimal.ZERO;
            if (golikotPlaceholder != null) golikotPlaceholder.updateValue(tp, GolikotFormat.formatNumber(bal));
            if (golikotFixedPlaceholder != null) golikotFixedPlaceholder.updateValue(tp, GolikotFormat.formatFixed(bal));
            if (golikotFormattedPlaceholder != null) golikotFormattedPlaceholder.updateValue(tp, GolikotFormat.formatMiniMessage(bal));
            if (golikotLegacyPlaceholder != null) golikotLegacyPlaceholder.updateValue(tp, GolikotFormat.formatLegacy(bal));
        } catch (Throwable ignored) {
        }
    }

    public void refreshAllOnline() {
        for (Player player : server.getAllPlayers()) {
            refreshPrefix(player.getUniqueId());
            refreshAfk(player.getUniqueId());
            refreshGolikot(player.getUniqueId());
        }
    }

    private Player resolvePlayer(TabPlayer tp) {
        return tp != null ? server.getPlayer(tp.getUniqueId()).orElse(null) : null;
    }
}
