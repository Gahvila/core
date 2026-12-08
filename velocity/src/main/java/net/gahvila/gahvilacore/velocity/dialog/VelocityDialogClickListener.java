package net.gahvila.gahvilacore.velocity.dialog;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCustomClickAction;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.currency.VelocityRankShopDialogMenu;
import net.gahvila.gahvilacore.velocity.prefix.VelocityPrefixDialogMenu;
import net.gahvila.gahvilacore.velocity.profile.VelocityProfileDialogMenu;

/**
 * Intercepts client custom dialog click actions in the "gahvila" namespace
 * and dispatches them safely off the Netty event-loop onto Velocity's scheduler.
 */
public class VelocityDialogClickListener extends PacketListenerAbstract {

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityProfileDialogMenu profileDialogMenu;
    private final VelocityPrefixDialogMenu prefixDialogMenu;
    private final VelocityRankShopDialogMenu rankShopDialogMenu;

    public VelocityDialogClickListener(
            GahvilaCoreVelocity plugin,
            ProxyServer server,
            VelocityProfileDialogMenu profileDialogMenu,
            VelocityPrefixDialogMenu prefixDialogMenu,
            VelocityRankShopDialogMenu rankShopDialogMenu
    ) {
        super(PacketListenerPriority.HIGH);
        this.plugin = plugin;
        this.server = server;
        this.profileDialogMenu = profileDialogMenu;
        this.prefixDialogMenu = prefixDialogMenu;
        this.rankShopDialogMenu = rankShopDialogMenu;
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.CUSTOM_CLICK_ACTION) {
            return;
        }

        try {
            WrapperPlayClientCustomClickAction wrapper = new WrapperPlayClientCustomClickAction(event);
            ResourceLocation id = wrapper.getId();
            if (id == null || !VelocityDialogHelper.NAMESPACE.equals(id.getNamespace())) {
                return;
            }

            String key = id.getKey();
            if (!isHandledKey(key)) {
                return;
            }

            event.setCancelled(true);

            if (!(event.getPlayer() instanceof Player player) || !player.isActive()) {
                return;
            }

            server.getScheduler().buildTask(plugin, () -> dispatch(player, key)).schedule();
        } catch (Exception ignored) {
        }
    }

    private static boolean isHandledKey(String key) {
        return key != null && (
                "dialog/close".equals(key)
                        || key.startsWith("pack/")
                        || key.startsWith("profile/")
                        || key.startsWith("lang/")
                        || key.startsWith("prefix/")
                        || key.startsWith("rankshop/")
        );
    }

    private void dispatch(Player player, String key) {
        if (!player.isActive()) {
            return;
        }
        if ("dialog/close".equals(key)) {
            VelocityDialogHelper.closeDialog(player);
        } else if (key.startsWith("pack/") && profileDialogMenu != null) {
            profileDialogMenu.handlePackClick(player, key);
        } else if (key.startsWith("profile/") && profileDialogMenu != null) {
            profileDialogMenu.handleProfileClick(player, key);
        } else if (key.startsWith("lang/") && profileDialogMenu != null) {
            profileDialogMenu.handleLangClick(player, key);
        } else if (key.startsWith("prefix/") && prefixDialogMenu != null) {
            prefixDialogMenu.handlePrefixClick(player, key);
        } else if (key.startsWith("rankshop/") && rankShopDialogMenu != null) {
            rankShopDialogMenu.handleShopClick(player, key);
        }
    }
}
