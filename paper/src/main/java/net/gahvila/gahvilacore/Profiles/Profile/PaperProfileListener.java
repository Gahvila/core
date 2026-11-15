package net.gahvila.gahvilacore.Profiles.Profile;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Profiles.Profile.DialogMenu.GahvilaPackDialog;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.List;

public class PaperProfileListener implements Listener, PluginMessageListener {

    private final GahvilaCore plugin;
    private final ProfileSettingsManager settingsManager;

    public PaperProfileListener(GahvilaCore plugin, ProfileSettingsManager settingsManager) {
        this.plugin = plugin;
        this.settingsManager = settingsManager;
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!ProfileSettingsManager.PROFILE_CHANNEL.equals(channel)) {
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(message));
            String action = in.readUTF();

            if ("response_punishments".equals(action)) {
                String requestId = in.readUTF();
                int count = in.readInt();
                List<PunishmentRecord> records = new ArrayList<>(count);

                for (int i = 0; i < count; i++) {
                    String type = in.readUTF();
                    String reason = in.readUTF();
                    String operator = in.readUTF();
                    long start = in.readLong();
                    long end = in.readLong();
                    boolean expired = in.readBoolean();
                    boolean permanent = in.readBoolean();

                    records.add(new PunishmentRecord(type, reason, operator, start, end, expired, permanent));
                }

                plugin.getLogger().info("Received " + count + " punishment(s) from Velocity for request " + requestId);
                settingsManager.handlePunishmentsResponse(requestId, records);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to handle profile plugin message from Velocity: " + e.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // Send settings to Velocity 1 second after join to ensure network connection is ready
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                settingsManager.syncSettingsToVelocity(player);

                // Prompt user with questionnaire if they haven't configured the server pack yet
                if (!settingsManager.hasGahvilaPackSetting(player)) {
                    new GahvilaPackDialog(settingsManager).show(player);
                }
            }
        }, 25L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        settingsManager.invalidateCache(event.getPlayer().getUniqueId());
    }
}

