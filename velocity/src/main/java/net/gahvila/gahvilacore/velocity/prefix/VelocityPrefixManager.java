package net.gahvila.gahvilacore.velocity.prefix;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.Prefix;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.PrefixTypes;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Gradient;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.prefixtype.Single;
import net.gahvila.gahvilacore.profiles.prefix.backend.enums.RankColorPack;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.event.EventSubscription;
import net.luckperms.api.event.user.UserDataRecalculateEvent;
import org.slf4j.Logger;

import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

public class VelocityPrefixManager {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityPlayerDataService dataService;
    private final Logger logger;

    private volatile Consumer<UUID> onPrefixChanged;
    private EventSubscription<UserDataRecalculateEvent> luckPermsSubscription;

    public VelocityPrefixManager(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityPlayerDataService dataService,
            Logger logger
    ) {
        this.plugin = plugin;
        this.server = server;
        this.dataService = dataService;
        this.logger = logger;
    }

    public void init() {
        LuckPerms api = getLuckPerms();
        if (api != null) {
            luckPermsSubscription = api.getEventBus().subscribe(plugin, UserDataRecalculateEvent.class, event -> {
                UUID uuid = event.getUser().getUniqueId();
                notifyChange(uuid);
            });
        }
    }

    public void shutdown() {
        if (luckPermsSubscription != null) {
            try {
                luckPermsSubscription.close();
            } catch (Exception ignored) {
            }
            luckPermsSubscription = null;
        }
    }

    public void setOnPrefixChangeListener(Consumer<UUID> listener) {
        this.onPrefixChanged = listener;
    }

    private void notifyChange(UUID uuid) {
        Consumer<UUID> listener = this.onPrefixChanged;
        if (listener != null && uuid != null) {
            listener.accept(uuid);
        }
    }

    public void invalidateCache(Player player) {
        if (player != null) {
            notifyChange(player.getUniqueId());
        }
    }

    public void invalidateCache(UUID uuid) {
        notifyChange(uuid);
    }

    public String generatePrefix(Player player) {
        if (player == null) return "";
        String prefix = getPrefix(player).getDisplayName();

        PrefixTypes type = getPrefixType(player);
        if (getPrefix(player) == Prefix.DEFAULT) {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + "></gradient>";
                case SINGLE -> "<" + getSingle(player) + "></" + getSingle(player) + ">";
            };
        } else {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + "><b>" + prefix + "</b></gradient>";
                case SINGLE -> "<" + getSingle(player) + "><b>" + prefix + "</b></" + getSingle(player) + ">";
            };
        }
    }

    public String generatePrefixWithoutClosing(Player player) {
        if (player == null) return "";
        String prefix = getPrefix(player).getDisplayName();

        PrefixTypes type = getPrefixType(player);
        if (getPrefix(player) == Prefix.DEFAULT) {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + ">";
                case SINGLE -> "<" + getSingle(player) + ">";
            };
        } else {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + "><b>" + prefix + "</b> ";
                case SINGLE -> "<" + getSingle(player) + "><b>" + prefix + "</b> ";
            };
        }
    }

    public String generatePrefixAndName(Player player) {
        if (player == null) return "";
        String prefix = getPrefix(player).getDisplayName();

        PrefixTypes type = getPrefixType(player);
        if (getPrefix(player) == Prefix.DEFAULT) {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + ">" + player.getUsername() + "</gradient>";
                case SINGLE -> "<" + getSingle(player) + ">" + player.getUsername() + "</" + getSingle(player) + ">";
            };
        } else {
            return switch (type) {
                case GRADIENT -> "<gradient:" + getGradient(player) + "><b>" + prefix + "</b> " + player.getUsername() + "</gradient>";
                case SINGLE -> "<" + getSingle(player) + "><b>" + prefix + "</b> " + player.getUsername() + "</" + getSingle(player) + ">";
            };
        }
    }

    public String generatePrefixPlain(Player player) {
        if (player == null) return "";
        return getPrefix(player).getDisplayName();
    }

    public String generateNamecolor(Player player) {
        if (player == null) return "";

        PrefixTypes type = getPrefixType(player);
        return switch (type) {
            case GRADIENT -> "<gradient:" + getGradient(player) + ">";
            case SINGLE -> "<" + getSingle(player) + ">";
        };
    }

    public String generateNamecolorPlain(Player player) {
        if (player == null) return "";

        PrefixTypes type = getPrefixType(player);
        return switch (type) {
            case GRADIENT -> getGradient(player);
            case SINGLE -> getSingle(player);
        };
    }

    public Prefix getPrefix(Player player) {
        if (player == null) return Prefix.DEFAULT;

        String prefixValue = dataService.getRecord(player.getUniqueId()).prefix();
        if (prefixValue == null) {
            return getPrefixBasedOnGroup(player);
        }
        try {
            return Prefix.valueOf(prefixValue.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return getPrefixBasedOnGroup(player);
        }
    }

    public void setPrefix(Player player, Prefix type) {
        if (player == null || type == null) return;
        dataService.setPrefix(player.getUniqueId(), player.getUsername(), type.name());
        notifyChange(player.getUniqueId());
    }

    public PrefixTypes getPrefixType(Player player) {
        if (player == null) return PrefixTypes.SINGLE;

        String typeVal = dataService.getRecord(player.getUniqueId()).prefixType();
        if (typeVal == null) {
            return PrefixTypes.SINGLE;
        }
        try {
            return PrefixTypes.valueOf(typeVal.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PrefixTypes.SINGLE;
        }
    }

    public void setPrefixType(Player player, PrefixTypes type) {
        if (player == null || type == null) return;
        dataService.setPrefixType(player.getUniqueId(), player.getUsername(), type.name());
        notifyChange(player.getUniqueId());
    }

    public String getGradient(Player player) {
        if (player == null) return Gradient.KAHVI.getGradient();

        String gradientValue = dataService.getRecord(player.getUniqueId()).prefixGradient();
        if (gradientValue == null) {
            return Gradient.KAHVI.getGradient();
        }
        try {
            return Gradient.valueOf(gradientValue.toUpperCase(Locale.ROOT)).getGradient();
        } catch (IllegalArgumentException e) {
            return Gradient.KAHVI.getGradient();
        }
    }

    public void setGradient(Player player, Gradient gradient) {
        if (player == null || gradient == null) return;
        dataService.setPrefixGradient(player.getUniqueId(), player.getUsername(), gradient.name());
        notifyChange(player.getUniqueId());
    }

    public String getSingle(Player player) {
        if (player == null) return Single.TURKOOSI.getColor();

        String singleValue = dataService.getRecord(player.getUniqueId()).prefixSingle();
        if (singleValue == null) {
            return Single.TURKOOSI.getColor();
        }
        try {
            return Single.valueOf(singleValue.toUpperCase(Locale.ROOT)).getColor();
        } catch (IllegalArgumentException e) {
            return Single.TURKOOSI.getColor();
        }
    }

    public void setSingle(Player player, Single type) {
        if (player == null || type == null) return;
        dataService.setPrefixSingle(player.getUniqueId(), player.getUsername(), type.name());
        notifyChange(player.getUniqueId());
    }

    /**
     * Returns true when {@code source} has unlocked the given {@link RankColorPack}
     * via default tier, explicit pack permission, owning that rank (or any higher rank), or staff/legacy group.
     */
    public boolean hasAccess(CommandSource source, RankColorPack pack) {
        if (source == null || pack == null) return false;
        if (pack == RankColorPack.DEFAULT) {
            return true;
        }
        if (source.hasPermission(pack.getPermissionNode())
                || source.hasPermission("group.admin")
                || source.hasPermission("group.legacy")) {
            return true;
        }
        int requiredTier = pack.getTierOrder();
        for (RankColorPack candidate : RankColorPack.values()) {
            if (candidate.getTierOrder() >= requiredTier
                    && source.hasPermission("group." + candidate.getLuckpermsGroup())) {
                return true;
            }
        }
        return false;
    }

    public boolean hasAccess(CommandSource source, Single single) {
        if (source == null || single == null) return false;
        return source.hasPermission(single.getPermissionNode())
                || hasAccess(source, RankColorPack.forSingle(single));
    }

    public boolean hasAccess(CommandSource source, Gradient gradient) {
        if (source == null || gradient == null) return false;
        return source.hasPermission(gradient.getPermissionNode())
                || hasAccess(source, RankColorPack.forGradient(gradient));
    }

    private Prefix getPrefixBasedOnGroup(Player player) {
        if (player.hasPermission("group.admin")) {
            return Prefix.ADMIN;
        } else if (player.hasPermission("group.legacy")) {
            return Prefix.OG;
        } else if (player.hasPermission("group.espresso")) {
            return Prefix.ESPRESSO;
        } else if (player.hasPermission("group.cortado")) {
            return Prefix.CORTADO;
        } else if (player.hasPermission("group.latte")) {
            return Prefix.LATTE;
        } else if (player.hasPermission("group.mocha")) {
            return Prefix.MOCHA;
        } else {
            return Prefix.DEFAULT;
        }
    }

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
}
