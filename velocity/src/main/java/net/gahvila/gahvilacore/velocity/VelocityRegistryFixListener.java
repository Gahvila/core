package net.gahvila.gahvilacore.velocity;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.damagetype.DamageTypes;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.mappings.IRegistry;
import com.github.retrooper.packetevents.util.mappings.SimpleRegistry;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Patches user-synced registries during the Configuration phase for 26.3 and guards
 * clientbound BossEvent packets so orphaned UPDATE/REMOVE operations can never crash
 * a Minecraft 26.3 client whose BossHealthOverlay has been reset.
 */
public class VelocityRegistryFixListener extends PacketListenerAbstract {

    private final Map<UUID, Set<UUID>> activeClientBossBars = new ConcurrentHashMap<>();

    public VelocityRegistryFixListener() {
        // Priority LOW runs immediately after InternalPacketListener (LOWEST),
        // guaranteeing that after minecraft:damage_type is parsed, it is patched before next packets arrive
        super(PacketListenerPriority.LOW);
    }

    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    public void unregister() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        activeClientBossBars.clear();
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        User user = event.getUser();
        if (user != null && user.getUUID() != null) {
            activeClientBossBars.remove(user.getUUID());
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        var type = event.getPacketType();
        if (type == PacketType.Play.Server.SHOW_DIALOG || type == PacketType.Play.Server.CLEAR_DIALOG) {
            event.setServerVersion(ServerVersion.V_26_3);
        } else if (type == PacketType.Configuration.Server.REGISTRY_DATA) {
            User user = event.getUser();
            if (user != null) {
                fixDamageTypes(user);
            }
        } else if (type == PacketType.Play.Server.JOIN_GAME
                || type == PacketType.Play.Server.CONFIGURATION_START
                || type == PacketType.Configuration.Server.CONFIGURATION_END) {
            User user = event.getUser();
            if (user != null && user.getUUID() != null) {
                activeClientBossBars.remove(user.getUUID());
            }
        } else if (type == PacketType.Play.Server.BOSS_BAR) {
            User user = event.getUser();
            if (user == null || user.getUUID() == null) {
                return;
            }
            Object buf = event.getByteBuf();
            if (buf == null || ByteBufHelper.readableBytes(buf) < 17) {
                return;
            }

            int savedIndex = ByteBufHelper.readerIndex(buf);
            try {
                long msb = ByteBufHelper.readLong(buf);
                long lsb = ByteBufHelper.readLong(buf);
                int action = ByteBufHelper.readVarInt(buf);
                UUID barId = new UUID(msb, lsb);

                Set<UUID> bars = activeClientBossBars.computeIfAbsent(user.getUUID(), k -> ConcurrentHashMap.newKeySet());
                if (action == 0) { // ADD
                    bars.add(barId);
                } else if (action == 1) { // REMOVE
                    if (!bars.remove(barId)) {
                        event.setCancelled(true);
                    }
                } else { // UPDATE_PCT (2), UPDATE_NAME (3), UPDATE_STYLE (4), UPDATE_PROPERTIES (5)
                    if (!bars.contains(barId)) {
                        event.setCancelled(true);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                ByteBufHelper.readerIndex(buf, savedIndex);
            }
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static void fixDamageTypes(User user) {
        try {
            ResourceLocation damageTypeKey = DamageTypes.getRegistry().getRegistryKey();
            IRegistry<?> reg = user.getRegistry(damageTypeKey, user.getClientVersion());
            if (reg instanceof SimpleRegistry simpleReg) {
                if (simpleReg.getByName("minecraft:sulfur_cube_hot") == null) {
                    var dt = DamageTypes.SULFUR_CUBE_HOT != null
                            ? DamageTypes.SULFUR_CUBE_HOT
                            : DamageTypes.getByName("sulfur_cube_hot");
                    if (dt == null) {
                        dt = DamageTypes.GENERIC;
                    }
                    simpleReg.define(
                            new ResourceLocation("minecraft:sulfur_cube_hot"),
                            simpleReg.size(),
                            dt
                    );
                }
            }
        } catch (Throwable ignored) {}
    }
}
