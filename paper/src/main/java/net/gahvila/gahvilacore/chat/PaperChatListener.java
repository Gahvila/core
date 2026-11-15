package net.gahvila.gahvilacore.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.Utils.ChatLinkUtils;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

public class PaperChatListener implements Listener {

    public static final String CHAT_CHANNEL = "gahvila:chat";

    private final GahvilaCore plugin;

    public PaperChatListener(GahvilaCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        if (!plugin.getConfig().getBoolean("chat.enabled", true)) {
            return;
        }

        Player player = event.getPlayer();
        // Cancel the event so Paper does not do duplicate local vanilla broadcast
        event.setCancelled(true);

        String rawMessage = PlainTextComponentSerializer.plainText().serialize(event.message());

        // Escape tags if player doesn't have formatting permission
        String safeMessage = player.hasPermission("gahvilacore.chat.color")
                ? rawMessage
                : MiniMessage.miniMessage().escapeTags(rawMessage);

        if (plugin.getConfig().getBoolean("chat.format-links", true)) {
            safeMessage = ChatLinkUtils.formatLinks(safeMessage);
        }

        // Resolve prefix and name
        String prefixAndName;
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            prefixAndName = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, "%gahvilacore_prefixandname%");
        } else if (plugin.getPrefixManager() != null) {
            prefixAndName = plugin.getPrefixManager().generatePrefixAndName(player);
        } else {
            prefixAndName = player.getName();
        }

        // Format according to config (default: "%gahvilacore_prefixandname% <yellow>»</yellow><reset> <message>")
        String format = plugin.getConfig().getString("chat.format", "%gahvilacore_prefixandname% <yellow>»</yellow><reset> <message>");
        String formattedMiniMessage = format
                .replace("%gahvilacore_prefixandname%", prefixAndName)
                .replace("<message>", safeMessage);

        // Also evaluate any remaining PAPI placeholders if present
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            formattedMiniMessage = me.clip.placeholderapi.PlaceholderAPI.setPlaceholders(player, formattedMiniMessage);
        }

        // Log to Paper console
        Component fullComponent = MiniMessage.miniMessage().deserialize(formattedMiniMessage);
        Bukkit.getConsoleSender().sendMessage(fullComponent);

        // Send to Velocity proxy via plugin messaging channel "gahvila:chat"
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeUTF("chat");
            dos.writeUTF(player.getUniqueId().toString());
            dos.writeUTF(player.getName());
            dos.writeUTF(formattedMiniMessage);
            dos.writeUTF(rawMessage);

            byte[] bytes = baos.toByteArray();
            player.sendPluginMessage(plugin, CHAT_CHANNEL, bytes);
        } catch (Exception e) {
            plugin.getLogger().warning("Failed to send chat plugin message: " + e.getMessage());
        }
    }
}

