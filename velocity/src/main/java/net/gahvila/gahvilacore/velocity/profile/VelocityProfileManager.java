package net.gahvila.gahvilacore.velocity.profile;

import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.model.PunishmentRecord;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.gahvila.gahvilacore.velocity.GahvilaCoreVelocity;
import net.gahvila.gahvilacore.velocity.database.VelocityPlayerDataService;
import net.gahvila.gahvilacore.velocity.music.VelocityMusicManager;
import net.gahvila.gahvilacore.velocity.punish.VelocityPunishmentManager;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public class VelocityProfileManager {

    public static final MinecraftChannelIdentifier PROFILE_CHANNEL =
            MinecraftChannelIdentifier.from(ChannelConstants.PROFILE_CHANNEL);

    private final GahvilaCoreVelocity plugin;
    private final ProxyServer server;
    private final VelocityPlayerDataService dataService;
    private final Logger logger;
    private volatile VelocityPunishmentManager punishmentManager;

    public VelocityProfileManager(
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
    }

    public void shutdown() {
    }

    public void registerChannel() {
        server.getChannelRegistrar().register(PROFILE_CHANNEL);
    }

    // -------------------------------------------------------------------------
    // Discord setting (MariaDB backed via VelocityPlayerDataService)
    // -------------------------------------------------------------------------

    public boolean isDiscordEnabled(UUID uuid) {
        if (uuid == null) return true;
        Boolean val = dataService.getRecord(uuid).discordEnabled();
        return val != null ? val : true;
    }

    public boolean isDiscordEnabled(Player player) {
        return player == null || isDiscordEnabled(player.getUniqueId());
    }

    public void setDiscordEnabled(Player player, boolean enabled) {
        if (player == null) return;
        dataService.setDiscordEnabled(player.getUniqueId(), player.getUsername(), enabled);
    }

    public boolean toggleDiscordEnabled(Player player) {
        boolean next = !isDiscordEnabled(player);
        setDiscordEnabled(player, next);
        return next;
    }

    // -------------------------------------------------------------------------
    // TPA setting (MariaDB backed + synced to Paper)
    // -------------------------------------------------------------------------

    public boolean isTpaEnabled(UUID uuid) {
        if (uuid == null) return true;
        Boolean val = dataService.getRecord(uuid).tpaEnabled();
        return val != null ? val : true;
    }

    public boolean isTpaEnabled(Player player) {
        return player == null || isTpaEnabled(player.getUniqueId());
    }

    public void setTpaEnabled(Player player, boolean enabled) {
        if (player == null) return;
        dataService.setTpaEnabled(player.getUniqueId(), player.getUsername(), enabled);
        syncTpaToBackend(player, enabled);
    }

    public boolean toggleTpaEnabled(Player player) {
        boolean next = !isTpaEnabled(player);
        setTpaEnabled(player, next);
        return next;
    }

    public void syncTpaToBackend(Player player, boolean enabled) {
        if (player == null) return;
        player.getCurrentServer().ifPresent(conn -> sendTpaSync(conn, player.getUniqueId(), enabled));
    }

    /**
     * Asks the player's current backend server (Paper or Minestom) to open the cosmetic particle dialog.
     */
    public boolean openParticlesOnBackend(Player player) {
        return sendOpenActionToBackend(player, ChannelConstants.PROFILE_OPEN_PARTICLES_ACTION, "particle");
    }

    /**
     * Asks the player's current backend server (Paper or Minestom) to open the companion pet dialog.
     */
    public boolean openPetsOnBackend(Player player) {
        return sendOpenActionToBackend(player, ChannelConstants.PROFILE_OPEN_PETS_ACTION, "pet");
    }

    private boolean sendOpenActionToBackend(Player player, String action, String label) {
        if (player == null || !player.isActive()) return false;
        return player.getCurrentServer().map(conn -> {
            try {
                UUID uuid = player.getUniqueId();
                ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
                DataOutputStream out = new DataOutputStream(baos);
                out.writeUTF(action);
                out.writeLong(uuid.getMostSignificantBits());
                out.writeLong(uuid.getLeastSignificantBits());
                byte[] bytes = baos.toByteArray();
                if (!conn.sendPluginMessage(PROFILE_CHANNEL, bytes)) {
                    return conn.getServer().sendPluginMessage(PROFILE_CHANNEL, bytes);
                }
                return true;
            } catch (Exception e) {
                logger.warn("Failed to request {} dialog on backend for {}: {}", label, player.getUsername(), e.getMessage());
                return false;
            }
        }).orElse(false);
    }

    private void sendTpaSync(ServerConnection conn, UUID uuid, boolean enabled) {
        if (conn == null || uuid == null) return;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF(ChannelConstants.PROFILE_TPA_SYNC_ACTION);
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            out.writeBoolean(enabled);
            byte[] bytes = baos.toByteArray();
            if (!conn.sendPluginMessage(PROFILE_CHANNEL, bytes)) {
                conn.getServer().sendPluginMessage(PROFILE_CHANNEL, bytes);
            }
        } catch (Exception e) {
            logger.warn("Failed to sync TPA setting to backend for {}: {}", uuid, e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Speaker setting (MariaDB backed + VelocityMusicManager sync)
    // -------------------------------------------------------------------------

    public boolean isSpeakerEnabled(UUID uuid) {
        if (uuid == null) return true;
        Boolean val = dataService.getRecord(uuid).profileSpeakerEnabled();
        return val != null ? val : true;
    }

    public boolean isSpeakerEnabled(Player player) {
        return player == null || isSpeakerEnabled(player.getUniqueId());
    }

    public void setSpeakerEnabled(Player player, boolean enabled) {
        if (player == null) return;
        UUID uuid = player.getUniqueId();
        dataService.setProfileSpeakerEnabled(uuid, player.getUsername(), enabled);

        VelocityMusicManager mm = plugin.getMusicManager();
        if (mm != null) {
            if (!enabled) {
                if (mm.getSpeakerEnabled(player)) {
                    mm.setSpeakerEnabled(player, false);
                }
                mm.removeSpeakerListenerFromAll(uuid);
            } else {
                mm.addSpeakerListenerIfApplicable(player);
            }
        }
    }

    public boolean toggleSpeakerEnabled(Player player) {
        boolean next = !isSpeakerEnabled(player);
        setSpeakerEnabled(player, next);
        return next;
    }

    // -------------------------------------------------------------------------
    // Gahvila Pack setting (MariaDB backed + VelocityMusicManager sync)
    // -------------------------------------------------------------------------

    public boolean isGahvilaPackEnabled(UUID uuid) {
        return uuid != null && Boolean.TRUE.equals(dataService.getRecord(uuid).packEnabled());
    }

    public boolean hasGahvilaPackConfigured(UUID uuid) {
        return uuid != null && Boolean.TRUE.equals(dataService.getRecord(uuid).packConfigured());
    }

    public void setGahvilaPackEnabled(UUID uuid, boolean enabled) {
        if (uuid == null) return;
        String username = server.getPlayer(uuid).map(Player::getUsername).orElse("");
        dataService.setPackPreferences(uuid, username, hasGahvilaPackConfigured(uuid), enabled);
    }

    public void setGahvilaPackConfigured(UUID uuid, boolean configured) {
        if (uuid == null) return;
        String username = server.getPlayer(uuid).map(Player::getUsername).orElse("");
        dataService.setPackPreferences(uuid, username, configured, isGahvilaPackEnabled(uuid));
    }

    public void applyAndPersistPackPreference(Player player, boolean packEnabled) {
        if (player == null) return;
        UUID playerUuid = player.getUniqueId();

        boolean prevConfigured = hasGahvilaPackConfigured(playerUuid);
        boolean prevPackEnabled = isGahvilaPackEnabled(playerUuid);
        dataService.setPackPreferences(playerUuid, player.getUsername(), true, packEnabled);

        VelocityMusicManager mm = plugin.getMusicManager();
        if (mm != null) {
            if (packEnabled) {
                if (!prevPackEnabled || !prevConfigured) {
                    mm.clearPackFailure(playerUuid);
                    if (mm.hasAppliedGahvilaPack(player)) {
                        InstrumentsPack.setPackActive(playerUuid, true);
                        mm.sendPackStatus(playerUuid, true);
                        mm.refreshActiveLyricsForPlayer(player);
                    } else {
                        mm.sendGahvilaPack(player);
                    }
                }
            } else {
                mm.clearPackFailure(playerUuid);
                InstrumentsPack.setPackActive(playerUuid, false);
                mm.sendPackStatus(playerUuid, false);
                mm.clearPlayerLyrics(playerUuid, player);
                mm.clearSongPlayer(player);
                mm.removeRadioPlayer(player);
                mm.removeSpeakerListenerFromAll(playerUuid);
            }
        }
    }

    public boolean toggleGahvilaPackEnabled(Player player) {
        boolean next = !isGahvilaPackEnabled(player.getUniqueId());
        applyAndPersistPackPreference(player, next);
        return next;
    }

    // -------------------------------------------------------------------------
    // Language setting (MariaDB backed + synced to Paper/Minestom)
    // -------------------------------------------------------------------------

    public Language getLanguage(UUID uuid) {
        if (uuid == null) return Language.DEFAULT;
        String stored = dataService.getRecord(uuid).language();
        if (stored != null && !stored.isBlank()) {
            return Language.fromCode(stored);
        }
        return GahvilaLang.get(uuid);
    }

    public Language getLanguage(Player player) {
        return player == null ? Language.DEFAULT : getLanguage(player.getUniqueId());
    }

    public void setLanguage(Player player, Language language) {
        if (player == null) return;
        Language effective = language != null ? language : Language.DEFAULT;
        dataService.setLanguage(player.getUniqueId(), player.getUsername(), effective.code());
        syncLanguageToBackend(player, effective);
    }

    public Language toggleLanguage(Player player) {
        Language next = getLanguage(player).next();
        setLanguage(player, next);
        return next;
    }

    public void syncLanguageToBackend(Player player, Language language) {
        if (player == null) return;
        Language effective = language != null ? language : Language.DEFAULT;
        player.getCurrentServer().ifPresent(conn -> sendLanguageSync(conn, player.getUniqueId(), effective));
    }

    private void sendLanguageSync(ServerConnection conn, UUID uuid, Language language) {
        if (conn == null || uuid == null || language == null) return;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(32);
            DataOutputStream out = new DataOutputStream(baos);
            out.writeUTF(ChannelConstants.PROFILE_LANGUAGE_SYNC_ACTION);
            out.writeLong(uuid.getMostSignificantBits());
            out.writeLong(uuid.getLeastSignificantBits());
            out.writeUTF(language.code());
            byte[] bytes = baos.toByteArray();
            if (!conn.sendPluginMessage(PROFILE_CHANNEL, bytes)) {
                conn.getServer().sendPluginMessage(PROFILE_CHANNEL, bytes);
            }
        } catch (Exception e) {
            logger.warn("Failed to sync language setting to backend for {}: {}", uuid, e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Events & Plugin Messaging
    // -------------------------------------------------------------------------

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        syncTpaToBackend(player, isTpaEnabled(player));
        syncLanguageToBackend(player, getLanguage(player));
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (event.getIdentifier().equals(PROFILE_CHANNEL)) {
            event.setResult(PluginMessageEvent.ForwardResult.handled());
        }
    }

    // -------------------------------------------------------------------------
    // Punishment History Query
    // -------------------------------------------------------------------------

    public void setPunishmentManager(VelocityPunishmentManager punishmentManager) {
        this.punishmentManager = punishmentManager;
    }

    public CompletableFuture<List<PunishmentRecord>> queryPunishments(UUID uuid) {
        VelocityPunishmentManager pm = this.punishmentManager;
        return pm != null
                ? pm.queryPunishmentRecords(uuid)
                : CompletableFuture.completedFuture(Collections.emptyList());
    }
}
