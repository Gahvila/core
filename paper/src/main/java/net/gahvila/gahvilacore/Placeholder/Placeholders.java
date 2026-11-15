package net.gahvila.gahvilacore.Placeholder;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.gahvila.gahvilacore.AFK.AfkManager;
import net.gahvila.gahvilacore.Core.DebugMode;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Particles.Backend.ParticleManager;
import net.gahvila.gahvilacore.Profiles.Playtime.PlaytimeManager;
import net.gahvila.gahvilacore.Profiles.Prefix.Backend.PrefixManager;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

public class Placeholders extends PlaceholderExpansion {

    private final GahvilaCore plugin;
    private final PrefixManager prefixManager;
    private final AfkManager afkManager;
    private final PlaytimeManager playtimeManager;
    private final ParticleManager particleManager;

    public Placeholders(GahvilaCore plugin, PrefixManager prefixManager, AfkManager afkManager,
            PlaytimeManager playtimeManager, ParticleManager particleManager) {
        this.plugin = plugin;
        this.prefixManager = prefixManager;
        this.afkManager = afkManager;
        this.playtimeManager = playtimeManager;
        this.particleManager = particleManager;
    }

    public Placeholders(GahvilaCore plugin, PrefixManager prefixManager, AfkManager afkManager,
            PlaytimeManager playtimeManager) {
        this(plugin, prefixManager, afkManager, playtimeManager, null);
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
            if (DebugMode.isDebugging())
                DebugMode.logDebugMessage("placeholder result for player has invalid name");
            return player == null ? null : player.getName();
        }

        if (player == null) {
            if (DebugMode.isDebugging())
                DebugMode.logDebugMessage("placeholder result is for a null player");
            return "";
        }
        Player op = player.getPlayer();
        String result = switch (params) {
            case "namecolor" -> prefixManager.generateNamecolor(op);
            case "namecolorplain" -> prefixManager.generateNamecolorPlain(op);
            case "prefix" -> prefixManager.generatePrefix(op);
            case "prefixplain" -> prefixManager.generatePrefixPlain(op);
            case "prefixandname" -> prefixManager.generatePrefixAndName(op);
            case "prefixwithoutclosing" -> prefixManager.generatePrefixWithoutClosing(op);
            case "afk" -> String.valueOf(afkManager.isPlayerAfk(player.getUniqueId()));
            case "playtime" -> PlaytimeManager.formatDuration(playtimeManager.getPlaytime(player).join());
            case "playtimeshort" -> PlaytimeManager.formatDurationShort(playtimeManager.getPlaytime(player).join());
            case "particle" ->
                (particleManager != null && op != null) ? particleManager.getParticle(op).getDisplayName() : "";
            case "particleplain" ->
                (particleManager != null && op != null) ? particleManager.getParticle(op).getId() : "";
            default -> null;
        };

        if (DebugMode.isDebugging()) {
            DebugMode.logDebugMessage("placeholder result for player '" + player.getName() + "' with parameters '"
                    + params + "' is '" + result + "'.");
        }
        return result;
    }
}