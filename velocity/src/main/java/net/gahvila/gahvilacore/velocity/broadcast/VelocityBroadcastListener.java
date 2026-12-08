package net.gahvila.gahvilacore.velocity.broadcast;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.PlayerClientLoadedWorldEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.kyori.adventure.text.Component;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static net.gahvila.gahvilacore.utils.MiniMessageUtils.toMM;

public class VelocityBroadcastListener {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Map<UUID, Component> pendingSelfJoin = new ConcurrentHashMap<>();

    public VelocityBroadcastListener(GahvilaCoreVelocity plugin, ProxyServer server) {
        this.plugin = plugin;
        this.server = server;
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        Player player = event.getPlayer();
        String currServerName = event.getServer().getServerInfo().getName();
        Optional<RegisteredServer> previousServer = event.getPreviousServer();
        String lastServerName = previousServer.map(s -> s.getServerInfo().getName()).orElse(null);

        Component joinMsg = toMM("<gray>[<green><bold>+</bold></green>]</gray> <white>" + player.getUsername() + "</white> <green><bold>→</bold></green> <white>" + currServerName + "</white>");
        Component leaveMsg = toMM("<gray>[<red><bold>-</bold></red>]</gray> <white>" + player.getUsername() + "</white> <red><bold>→</bold></red> <white>" + currServerName + "</white>");
        Component otherMsg = toMM("<gray>[<gold><bold>»</bold></gold>]</gray> <white>" + player.getUsername() + "</white> <gold><bold>→</bold></gold> <white>" + currServerName + "</white>");

        for (Player other : server.getAllPlayers()) {
            if (other.equals(player)) {
                continue;
            }

            String otherServer = other.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
            if (currServerName.equals(otherServer)) {
                other.sendMessage(joinMsg);
            } else if (lastServerName != null && lastServerName.equals(otherServer)) {
                other.sendMessage(leaveMsg);
            } else {
                other.sendMessage(otherMsg);
            }
        }

        // Deliver join message to the player once the world has loaded (prevents being wiped by terrain load screen)
        pendingSelfJoin.put(player.getUniqueId(), joinMsg);
        server.getScheduler()
                .buildTask(plugin, () -> {
                    Component msg = pendingSelfJoin.remove(player.getUniqueId());
                    if (msg != null && player.isActive()) {
                        player.sendMessage(msg);
                    }
                })
                .delay(1, TimeUnit.SECONDS)
                .schedule();

        // Notify Discord integration on initial proxy connect
        if (previousServer.isEmpty() && plugin.getDiscordManager() != null) {
            plugin.getDiscordManager().onPlayerJoin(player.getUsername());
        }
    }

    @Subscribe
    public void onClientLoadedWorld(PlayerClientLoadedWorldEvent event) {
        Player player = event.getPlayer();
        Component msg = pendingSelfJoin.remove(player.getUniqueId());
        if (msg != null && player.isActive()) {
            player.sendMessage(msg);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        pendingSelfJoin.remove(event.getPlayer().getUniqueId());

        if (event.getLoginStatus() != DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN) {
            return;
        }

        String username = event.getPlayer().getUsername();
        Component leaveMsg = toMM("<gray>[<red><bold>-</bold></red>]</gray> <white>" + username + "</white>");

        for (Player other : server.getAllPlayers()) {
            if (!other.getUniqueId().equals(event.getPlayer().getUniqueId())) {
                other.sendMessage(leaveMsg);
            }
        }

        // Notify Discord integration on disconnect from proxy
        if (plugin.getDiscordManager() != null) {
            plugin.getDiscordManager().onPlayerLeave(username);
        }
    }
}
