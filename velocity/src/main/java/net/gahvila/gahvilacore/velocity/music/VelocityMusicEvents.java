package net.gahvila.gahvilacore.velocity.music;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerClientLoadedWorldEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.ServerPreConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.tracker.PlayerPositionTracker;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class VelocityMusicEvents {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityMusicManager musicManager;
    private final PlayerPositionTracker positionTracker;

    public VelocityMusicEvents(GahvilaCoreVelocity plugin, ProxyServer server, VelocityMusicManager musicManager, PlayerPositionTracker positionTracker) {
        this.plugin = plugin;
        this.server = server;
        this.musicManager = musicManager;
        this.positionTracker = positionTracker;

        // Callback when player spawns and sends their first movement packet or confirms teleport
        this.positionTracker.setOnPlayerFirstSpawn(this::scheduleWorldReady);
    }

    private void scheduleWorldReady(Player player) {
        UUID uuid = player.getUniqueId();
        server.getScheduler().buildTask(plugin, () -> {
            if (player.isActive() && positionTracker.isReady(uuid)) {
                musicManager.onPlayerWorldReady(player);
                musicManager.syncPackStatus(player);
            }
        }).delay(600, TimeUnit.MILLISECONDS).schedule();
    }

    @Subscribe
    public void onServerPreConnect(ServerPreConnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        // Mark player as not ready and hide active boss bars during server connection/switching
        positionTracker.markSwitching(uuid);
        musicManager.onPlayerPreSwitch(player);
        musicManager.removeSpeakerListenerFromAll(uuid);
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        String serverName = player.getCurrentServer().map(s -> s.getServerInfo().getName()).orElse("");
        positionTracker.updateServer(player.getUniqueId(), serverName);
        musicManager.syncPackStatus(player);
    }

    @Subscribe
    public void onClientLoadedWorld(PlayerClientLoadedWorldEvent event) {
        Player player = event.getPlayer();
        positionTracker.markReady(player.getUniqueId());
        scheduleWorldReady(player);
    }

    @Subscribe
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFUL) {
            InstrumentsPack.setPackActive(uuid, true);
            musicManager.sendPackStatus(uuid, true);
        } else if (event.getStatus() == PlayerResourcePackStatusEvent.Status.DECLINED
                || event.getStatus() == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || event.getStatus() == PlayerResourcePackStatusEvent.Status.DISCARDED) {
            InstrumentsPack.setPackActive(uuid, false);
            musicManager.sendPackStatus(uuid, false);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        musicManager.onPlayerDisconnect(player);
        positionTracker.remove(uuid);
        musicManager.removeSpeakerListenerFromAll(uuid);
        InstrumentsPack.setPackActive(uuid, false);
        musicManager.sendPackStatus(uuid, false);
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(VelocityMusicManager.MUSIC_SYNC_CHANNEL)) {
            return;
        }

        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection)) {
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()));
            String action = in.readUTF();
            if ("query_pack_status".equals(action)) {
                long mostSig = in.readLong();
                long leastSig = in.readLong();
                UUID uuid = new UUID(mostSig, leastSig);

                boolean active = InstrumentsPack.isPackActive(uuid);
                musicManager.sendPackStatus(uuid, active);
            }
        } catch (Exception ignored) {}
    }
}
