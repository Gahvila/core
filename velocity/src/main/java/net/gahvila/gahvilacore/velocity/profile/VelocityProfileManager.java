package net.gahvila.gahvilacore.velocity.profile;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicManager;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

public class VelocityProfileManager {

    public static final MinecraftChannelIdentifier PROFILE_CHANNEL = MinecraftChannelIdentifier.from("gahvila:profile");

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final Logger logger;

    private final Set<UUID> discordDisabled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> speakerDisabled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> gahvilaPackEnabled = ConcurrentHashMap.newKeySet();
    private final Set<UUID> gahvilaPackConfigured = ConcurrentHashMap.newKeySet();

    public VelocityProfileManager(GahvilaCoreVelocity plugin, ProxyServer server, Logger logger) {
        this.plugin = plugin;
        this.server = server;
        this.logger = logger;
    }

    public void registerChannel() {
        server.getChannelRegistrar().register(PROFILE_CHANNEL);
    }

    public boolean isDiscordEnabled(UUID uuid) {
        return !discordDisabled.contains(uuid);
    }

    public void setDiscordEnabled(UUID uuid, boolean enabled) {
        if (enabled) {
            discordDisabled.remove(uuid);
        } else {
            discordDisabled.add(uuid);
        }
    }

    public boolean isSpeakerEnabled(UUID uuid) {
        return !speakerDisabled.contains(uuid);
    }

    public void setSpeakerEnabled(UUID uuid, boolean enabled) {
        if (enabled) {
            speakerDisabled.remove(uuid);
        } else {
            speakerDisabled.add(uuid);
        }
    }

    public boolean isGahvilaPackEnabled(UUID uuid) {
        return gahvilaPackEnabled.contains(uuid);
    }

    public boolean hasGahvilaPackConfigured(UUID uuid) {
        return gahvilaPackConfigured.contains(uuid);
    }

    public void setGahvilaPackEnabled(UUID uuid, boolean enabled) {
        if (enabled) {
            gahvilaPackEnabled.add(uuid);
        } else {
            gahvilaPackEnabled.remove(uuid);
        }
    }

    public void setGahvilaPackConfigured(UUID uuid, boolean configured) {
        if (configured) {
            gahvilaPackConfigured.add(uuid);
        } else {
            gahvilaPackConfigured.remove(uuid);
        }
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(PROFILE_CHANNEL)) {
            return;
        }

        event.setResult(PluginMessageEvent.ForwardResult.handled());

        if (!(event.getSource() instanceof ServerConnection conn)) {
            return;
        }

        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.getData()));
            String action = in.readUTF();

            if ("settings_update".equals(action)) {
                UUID playerUuid = UUID.fromString(in.readUTF());
                boolean discordEnabled = in.readBoolean();
                boolean speakerEnabled = in.readBoolean();
                boolean packEnabled = in.available() > 0 && in.readBoolean();
                boolean packConfigured = in.available() > 0 && in.readBoolean();

                setDiscordEnabled(playerUuid, discordEnabled);
                setSpeakerEnabled(playerUuid, speakerEnabled);

                boolean prevPackEnabled = isGahvilaPackEnabled(playerUuid);
                setGahvilaPackEnabled(playerUuid, packEnabled);
                setGahvilaPackConfigured(playerUuid, packConfigured);

                Player p = server.getPlayer(playerUuid).orElse(null);
                VelocityMusicManager mm = plugin.getMusicManager();

                // If speaker was disabled, cancel speaker mode if currently active
                if (!speakerEnabled && p != null && mm != null) {
                    if (mm.getSpeakerEnabled(p)) {
                        mm.setSpeakerEnabled(p, false);
                    }
                }

                if (mm != null && p != null) {
                    if (packEnabled) {
                        net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack.setPackActive(playerUuid, true);
                        mm.sendPackStatus(playerUuid, true);
                        if (!prevPackEnabled) {
                            mm.sendGahvilaPack(p);
                        }
                    } else {
                        net.gahvila.gahvilacore.Music.engine.audio.InstrumentsPack.setPackActive(playerUuid, false);
                        mm.sendPackStatus(playerUuid, false);
                        mm.clearSongPlayer(p);
                        mm.removeRadioPlayer(p);
                    }
                }
            } else if ("request_punishments".equals(action)) {
                String requestId = in.readUTF();
                UUID targetUuid = UUID.fromString(in.readUTF());

                queryPunishments(targetUuid).thenAccept(records -> {
                    sendPunishmentsResponse(conn, requestId, records);
                }).exceptionally(t -> {
                    logger.warn("Failed to respond to punishment request: {}", t.getMessage(), t);
                    sendPunishmentsResponse(conn, requestId, Collections.emptyList());
                    return null;
                });
            }
        } catch (Exception e) {
            logger.error("Failed to handle profile plugin message: {}", e.getMessage(), e);
        }
    }

    public CompletableFuture<List<PunishmentRecord>> queryPunishments(UUID uuid) {
        try {
            var omnibus = space.arim.omnibus.OmnibusProvider.getOmnibus();
            var opt = omnibus.getRegistry().getProvider(space.arim.libertybans.api.LibertyBans.class);
            if (opt.isPresent()) {
                space.arim.libertybans.api.LibertyBans lb = opt.get();

                Set<space.arim.libertybans.api.Victim> victimSet = new HashSet<>();
                victimSet.add(space.arim.libertybans.api.PlayerVictim.of(uuid));
                victimSet.add(space.arim.libertybans.api.CompositeVictim.of(
                        uuid,
                        space.arim.libertybans.api.CompositeVictim.WILDCARD_ADDRESS
                ));

                Player onlinePlayer = server.getPlayer(uuid).orElse(null);
                if (onlinePlayer != null && onlinePlayer.getRemoteAddress() != null && onlinePlayer.getRemoteAddress().getAddress() != null) {
                    var netAddr = space.arim.libertybans.api.NetworkAddress.of(onlinePlayer.getRemoteAddress().getAddress());
                    victimSet.add(space.arim.libertybans.api.AddressVictim.of(netAddr));
                    victimSet.add(space.arim.libertybans.api.CompositeVictim.of(
                            space.arim.libertybans.api.CompositeVictim.WILDCARD_UUID,
                            netAddr
                    ));
                }

                return lb.getSelector()
                        .selectionBuilder()
                        .victims(space.arim.libertybans.api.select.SelectionPredicate.matchingAnyOf(victimSet))
                        .selectAll()
                        .build()
                        .getAllSpecificPunishments(space.arim.libertybans.api.select.SortPunishments.NEWEST_FIRST)
                        .toCompletableFuture()
                        .thenApply(punishments -> {
                            List<PunishmentRecord> records = new ArrayList<>();
                            if (punishments != null) {
                                for (space.arim.libertybans.api.punish.Punishment p : punishments) {
                                    String type = p.getType() != null ? p.getType().name() : "UNKNOWN";
                                    String reason = p.getReason() != null ? p.getReason() : "-";
                                    String operatorStr = "Konsoli";
                                    if (p.getOperator() instanceof space.arim.libertybans.api.PlayerOperator po) {
                                        Player opPlayer = server.getPlayer(po.getUUID()).orElse(null);
                                        if (opPlayer != null) {
                                            operatorStr = opPlayer.getUsername();
                                        } else {
                                            try {
                                                operatorStr = lb.getUserResolver()
                                                        .lookupName(po.getUUID())
                                                        .toCompletableFuture()
                                                        .getNow(Optional.empty())
                                                        .orElse(po.getUUID().toString());
                                            } catch (Throwable ignored) {
                                                operatorStr = po.getUUID().toString();
                                            }
                                        }
                                    } else if (p.getOperator() instanceof space.arim.libertybans.api.ConsoleOperator) {
                                        operatorStr = "Konsoli";
                                    } else if (p.getOperator() != null) {
                                        operatorStr = p.getOperator().toString();
                                    }
                                    boolean permanent = p.isPermanent();
                                    boolean expired = p.isExpired();

                                    long start = 0L;
                                    if (p.getStartDate() != null) {
                                        try {
                                            start = p.getStartDate().toEpochMilli();
                                        } catch (ArithmeticException e) {
                                            start = 0L;
                                        }
                                    }

                                    long end = -1L;
                                    if (!permanent && p.getEndDate() != null) {
                                        try {
                                            end = p.getEndDate().toEpochMilli();
                                        } catch (ArithmeticException e) {
                                            end = -1L;
                                        }
                                    }

                                    records.add(new PunishmentRecord(type, reason, operatorStr, start, end, expired, permanent));
                                }
                            }
                            logger.info("Found {} punishment(s) in LibertyBans for {}", records.size(), uuid);
                            return records;
                        });
            } else {
                logger.warn("LibertyBans provider not found in Omnibus registry.");
            }
        } catch (Throwable t) {
            logger.warn("Error while querying LibertyBans: {}", t.getMessage(), t);
        }
        return CompletableFuture.completedFuture(Collections.emptyList());
    }

    private void sendPunishmentsResponse(ServerConnection conn, String requestId, List<PunishmentRecord> records) {
        if (conn == null) {
            logger.warn("Cannot send punishment response: ServerConnection is null for request {}", requestId);
            return;
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF("response_punishments");
            out.writeUTF(requestId);
            out.writeInt(records.size());
            for (PunishmentRecord r : records) {
                out.writeUTF(r.type());
                out.writeUTF(r.reason());
                out.writeUTF(r.operator());
                out.writeLong(r.startDateMillis());
                out.writeLong(r.endDateMillis());
                out.writeBoolean(r.expired());
                out.writeBoolean(r.permanent());
            }
            byte[] bytes = baos.toByteArray();
            boolean sent = conn.sendPluginMessage(PROFILE_CHANNEL, bytes);
            if (!sent) {
                conn.getServer().sendPluginMessage(PROFILE_CHANNEL, bytes);
            }
            logger.info("Dispatched {} punishment record(s) to Paper for request {}", records.size(), requestId);
        } catch (Exception e) {
            logger.error("Failed to send punishments response: {}", e.getMessage(), e);
        }
    }

    @Subscribe
    public void onDisconnect(com.velocitypowered.api.event.connection.DisconnectEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        discordDisabled.remove(uuid);
        speakerDisabled.remove(uuid);
        gahvilaPackEnabled.remove(uuid);
        gahvilaPackConfigured.remove(uuid);
    }
}
