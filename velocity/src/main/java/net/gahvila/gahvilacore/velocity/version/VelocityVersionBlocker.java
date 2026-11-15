package net.gahvila.gahvilacore.velocity.version;

import com.velocitypowered.api.event.ResultedEvent;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.connection.PreLoginEvent;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import de.leonhard.storage.Yaml;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.util.*;

import static net.gahvila.gahvilacore.Utils.MiniMessageUtils.toMM;

public class VelocityVersionBlocker {

    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;

    private volatile Set<String> allowedVersions = Set.of();
    private volatile String allowedVersionsFormatted = "";

    public VelocityVersionBlocker(ProxyServer server, Logger logger, Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        loadAllowedVersions();
    }

    private Yaml getConfig() {
        return new Yaml("config.yml", dataDirectory.toString());
    }

    public synchronized void loadAllowedVersions() {
        Yaml config = getConfig();
        List<String> list = config.getStringList("allowed-versions");
        if (list == null || list.isEmpty()) {
            list = config.getStringList("version-blocker.allowed-versions");
        }

        Set<String> newAllowed = new HashSet<>();
        if (list != null) {
            for (String ver : list) {
                if (ver != null && !ver.isBlank()) {
                    newAllowed.add(ver.trim().toLowerCase(Locale.ROOT));
                }
            }
        }

        this.allowedVersions = Set.copyOf(newAllowed);
        this.allowedVersionsFormatted = String.join(", ", this.allowedVersions);

        if (!this.allowedVersions.isEmpty()) {
            logger.info("Loaded {} allowed protocol versions (cached in-memory): {}", this.allowedVersions.size(), this.allowedVersions);
        }
    }

    public boolean isAllowed(ProtocolVersion pv) {
        if (allowedVersions.isEmpty()) {
            return true;
        }

        String name = pv.getName().toLowerCase(Locale.ROOT);
        String enumName = pv.name().toLowerCase(Locale.ROOT);
        String protocolNumber = String.valueOf(pv.getProtocol());
        String toStringVal = String.valueOf(pv).toLowerCase(Locale.ROOT);

        if (allowedVersions.contains(name)
                || allowedVersions.contains(enumName)
                || allowedVersions.contains(protocolNumber)
                || allowedVersions.contains(toStringVal)) {
            return true;
        }

        for (String allowed : allowedVersions) {
            if (allowed.endsWith(".*") || allowed.endsWith(".x")) {
                String prefix = allowed.substring(0, allowed.length() - 2);
                if (name.startsWith(prefix)) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Earliest possible interception point: drops the connection immediately at the handshake
     * before Mojang authentication, encryption negotiation, and player profile lookup to minimize server load.
     */
    @Subscribe
    public void onPreLogin(PreLoginEvent event) {
        ProtocolVersion pv = event.getConnection().getProtocolVersion();

        if (isAllowed(pv)) {
            return;
        }

        String kickMsg = "<white>Palvelin ei tue versiota <yellow>" + pv.getName() + "</yellow>\n\n <white>Tuemme vain versioita <yellow>" + allowedVersionsFormatted + "</yellow>\n\n<white>Jos tarvitset ohjeita, liity discordiin;\n<yellow>dc.gahvila.net</yellow>";

        logger.warn("PreLogin rejected for {} (IP: {}): Minecraft version {} ({}) is not allowed.",
                event.getUsername(), event.getConnection().getRemoteAddress(), pv.getName(), pv.getProtocol());

        event.setResult(PreLoginEvent.PreLoginComponentResult.denied(toMM(kickMsg)));
    }

    @Subscribe
    public void onLogin(LoginEvent event) {
        Player player = event.getPlayer();
        ProtocolVersion pv = player.getProtocolVersion();

        if (isAllowed(pv)) {
            return;
        }

        String kickMsg = "<white>Palvelin ei tue versiota <yellow>" + pv.getName() + "</yellow>\n\n <white>Tuemme vain versioita <yellow>" + allowedVersionsFormatted + "</yellow>\n\n<white>Jos tarvitset ohjeita, liity discordiin;\n<yellow>dc.gahvila.net</yellow>";

        logger.warn("Login rejected for {}: Minecraft version {} is not allowed.",
                player.getUsername(), pv.getName());

        event.setResult(ResultedEvent.ComponentResult.denied(toMM(kickMsg)));
    }

    public Set<String> getAllowedVersions() {
        return Collections.unmodifiableSet(allowedVersions);
    }
}

