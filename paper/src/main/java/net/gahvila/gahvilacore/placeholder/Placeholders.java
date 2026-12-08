package net.gahvila.gahvilacore.placeholder;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.gahvila.gahvilacore.core.DebugMode;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.profiles.particles.backend.ParticleManager;
import net.gahvila.gahvilacore.currency.GolikotFormat;
import net.gahvila.gahvilacore.currency.PaperCurrencyManager;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.util.Locale;

public class Placeholders extends PlaceholderExpansion {

    private final GahvilaCore plugin;
    private final ParticleManager particleManager;
    private final PaperCurrencyManager currencyManager;

    public Placeholders(GahvilaCore plugin, ParticleManager particleManager, PaperCurrencyManager currencyManager) {
        this.plugin = plugin;
        this.particleManager = particleManager;
        this.currencyManager = currencyManager;
    }

    @Override
    public String getAuthor() {
        return "Gahvila";
    }

    @Override
    public String getIdentifier() {
        return "gahvilacore";
    }

    @Override
    public String getVersion() {
        return "3.0-SNAPSHOT";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        if (params.equalsIgnoreCase("name")) {
            if (DebugMode.isDebugging()) {
                DebugMode.logDebugMessage("placeholder result for player has invalid name");
            }
            return player == null ? null : player.getName();
        }

        if (player == null) {
            if (DebugMode.isDebugging()) {
                DebugMode.logDebugMessage("placeholder result is for a null player");
            }
            return "";
        }
        Player op = player.getPlayer();
        String key = params.toLowerCase(Locale.ROOT);
        String result = switch (key) {
            case "particle" ->
                (particleManager != null && op != null) ? particleManager.getParticle(op).getDisplayName() : "";
            case "particleplain" ->
                (particleManager != null && op != null) ? particleManager.getParticle(op).getId() : "";
            case "golikot" -> GolikotFormat.formatNumber(resolveBalance(player));
            case "golikot_fixed" -> GolikotFormat.formatFixed(resolveBalance(player));
            case "golikot_formatted" -> GolikotFormat.formatMiniMessage(resolveBalance(player));
            case "golikot_legacy" -> GolikotFormat.formatLegacy(resolveBalance(player));
            case "golikot_name" -> GolikotFormat.STYLIZED_NAME_MM;
            default -> null;
        };

        if (DebugMode.isDebugging()) {
            DebugMode.logDebugMessage("placeholder result for player '" + player.getName() + "' with parameters '"
                    + params + "' is '" + result + "'.");
        }
        return result;
    }

    private BigDecimal resolveBalance(OfflinePlayer player) {
        if (currencyManager == null || player == null) {
            return BigDecimal.ZERO;
        }
        return currencyManager.getCachedBalance(player.getUniqueId());
    }
}
