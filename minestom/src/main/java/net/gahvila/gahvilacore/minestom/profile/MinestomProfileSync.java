package net.gahvila.gahvilacore.minestom.profile;

import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.i18n.GahvilaLang;
import net.gahvila.gahvilacore.i18n.Language;
import net.gahvila.gahvilacore.network.ChannelConstants;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import net.minestom.server.event.Event;
import net.minestom.server.event.EventNode;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerPluginMessageEvent;
import net.minestom.server.event.player.PlayerSpawnEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

/**
 * Minestom equivalent of {@code PaperProfileListener}: receives profile sync messages
 * from Velocity ({@code gahvila:profile}, e.g. TPA setting) with shared MariaDB fallback.
 */
public class MinestomProfileSync {

    private final Map<UUID, Boolean> tpaEnabledCache = new ConcurrentHashMap<>();
    private final PlayerDataRepository repository;
    private final MariaDbManager dbManager;
    private final Logger logger;
    private volatile @Nullable Consumer<Player> openParticlesHandler;
    private volatile @Nullable Consumer<Player> openPetsHandler;

    public MinestomProfileSync(PlayerDataRepository repository, MariaDbManager dbManager, Logger logger) {
        this.repository = repository;
        this.dbManager = dbManager;
        this.logger = logger;
    }

    public void setOpenParticlesHandler(@Nullable Consumer<Player> openParticlesHandler) {
        this.openParticlesHandler = openParticlesHandler;
    }

    public void setOpenPetsHandler(@Nullable Consumer<Player> openPetsHandler) {
        this.openPetsHandler = openPetsHandler;
    }

    public void init(EventNode<Event> eventNode) {
        eventNode.addListener(PlayerPluginMessageEvent.class, this::onPluginMessage);
        eventNode.addListener(PlayerSpawnEvent.class, event -> {
            if (event.isFirstSpawn()) {
                preloadAsync(event.getPlayer());
            }
        });
        eventNode.addListener(PlayerDisconnectEvent.class, event -> {
            UUID uuid = event.getPlayer().getUuid();
            tpaEnabledCache.remove(uuid);
            GahvilaLang.clear(uuid);
        });

        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            preloadAsync(player);
        }
    }

    public void shutdown() {
        tpaEnabledCache.clear();
    }

    private void onPluginMessage(PlayerPluginMessageEvent event) {
        if (!ChannelConstants.PROFILE_CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        byte[] message = event.getMessage();
        if (message == null || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String action = in.readUTF();
            if (ChannelConstants.PROFILE_TPA_SYNC_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                boolean enabled = in.readBoolean();
                tpaEnabledCache.put(uuid, enabled);
            } else if (ChannelConstants.PROFILE_LANGUAGE_SYNC_ACTION.equals(action)) {
                UUID uuid = new UUID(in.readLong(), in.readLong());
                String code = in.readUTF();
                GahvilaLang.setCached(uuid, Language.fromCode(code));
            } else if (ChannelConstants.PROFILE_OPEN_PARTICLES_ACTION.equals(action)) {
                dispatchOpenHandler(in, this.openParticlesHandler);
            } else if (ChannelConstants.PROFILE_OPEN_PETS_ACTION.equals(action)) {
                dispatchOpenHandler(in, this.openPetsHandler);
            }
        } catch (Exception e) {
            logger.warn("Failed to handle profile sync message from Velocity: {}", e.getMessage());
        }
    }

    private void dispatchOpenHandler(DataInputStream in, @Nullable Consumer<Player> handler) throws java.io.IOException {
        UUID uuid = new UUID(in.readLong(), in.readLong());
        if (handler != null) {
            Player target = MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid);
            if (target != null && target.isOnline()) {
                handler.accept(target);
            }
        }
    }

    public void preloadAsync(Player player) {
        if (player == null) return;
        UUID uuid = player.getUuid();
        if (tpaEnabledCache.containsKey(uuid) || repository == null || !repository.isAvailable() || dbManager == null) {
            return;
        }
        try {
            dbManager.getExecutor().execute(() -> {
                PlayerDataRepository.ProfilePrefs prefs = repository.loadProfilePrefsSync(uuid, true, Language.DEFAULT.code());
                if (player.isOnline()) {
                    tpaEnabledCache.putIfAbsent(uuid, prefs.tpaEnabled());
                    GahvilaLang.setCachedIfAbsent(uuid, Language.fromCode(prefs.language()));
                }
            });
        } catch (RejectedExecutionException ignored) {
        }
    }

    public boolean isTpaEnabled(Player player) {
        return player == null || isTpaEnabled(player.getUuid());
    }

    public boolean isTpaEnabled(UUID uuid) {
        if (uuid == null) return true;
        Boolean cached = tpaEnabledCache.get(uuid);
        if (cached != null) {
            return cached;
        }
        boolean resolved = (repository != null && repository.isAvailable())
                ? repository.loadTpaEnabledSync(uuid, true)
                : true;
        tpaEnabledCache.put(uuid, resolved);
        return resolved;
    }
}
