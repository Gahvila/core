package net.gahvila.gahvilacore.particles;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/**
 * Shared platform-neutral particle state, persistence, permission filtering, and tick loop.
 */
public final class ParticleManagerCore {

    private final ParticlePlatform platform;
    private final @Nullable PlayerDataRepository repository;
    private final @Nullable MariaDbManager dbManager;
    private final @Nullable HolographicVisualizerManager visualizerManager;

    private final Map<UUID, ParticleEffectType> activeParticles = new ConcurrentHashMap<>();
    private final Set<UUID> loadingPlayers = ConcurrentHashMap.newKeySet();
    private int currentTick = 0;

    public ParticleManagerCore(
            ParticlePlatform platform,
            @Nullable PlayerDataRepository repository,
            @Nullable MariaDbManager dbManager
    ) {
        this.platform = platform;
        this.repository = repository;
        this.dbManager = dbManager;
        VisualizerDisplayBackend displayBackend = platform != null ? platform.getVisualizerDisplayBackend() : null;
        this.visualizerManager = displayBackend != null ? new HolographicVisualizerManager(displayBackend) : null;
    }

    public ParticlePlatform getPlatform() {
        return platform;
    }

    public void tick() {
        platform.onBeforeTick();
        try {
            if (activeParticles.isEmpty()) {
                return;
            }
            currentTick++;

            for (Map.Entry<UUID, ParticleEffectType> entry : activeParticles.entrySet()) {
                UUID uuid = entry.getKey();
                ParticleEffectType effect = entry.getValue();

                if (effect == null || effect == ParticleEffectType.NONE) {
                    continue;
                }

                if (!platform.isPlayerOnline(uuid)) {
                    activeParticles.remove(uuid);
                    ParticleStylesCore.cleanup(uuid);
                    if (visualizerManager != null) {
                        visualizerManager.cleanup(uuid);
                    }
                    continue;
                }

                if (!platform.isPlayerEligibleForRendering(uuid)) {
                    if (visualizerManager != null) {
                        visualizerManager.hideIfSpawned(uuid);
                    }
                    continue;
                }

                ParticlePlayerSnapshot snapshot = platform.getPlayerSnapshot(uuid);
                ParticleEmitter emitter = platform.createEmitter(uuid);
                if (snapshot == null || emitter == null) {
                    if (visualizerManager != null) {
                        visualizerManager.hideIfSpawned(uuid);
                    }
                    continue;
                }

                MusicSyncState sync = (effect == ParticleEffectType.VISUALISOIJA)
                        ? platform.getMusicSyncState(uuid)
                        : null;

                try {
                    if (effect == ParticleEffectType.VISUALISOIJA && visualizerManager != null) {
                        visualizerManager.tickPlayer(snapshot, emitter, sync, currentTick);
                    } else {
                        effect.spawn(snapshot, emitter, sync, currentTick);
                    }
                } catch (Throwable ignored) {
                    // Prevent individual particle errors from breaking the tick loop
                }
            }
        } finally {
            platform.onAfterTick();
        }
    }

    public ParticleEffectType getParticle(@Nullable UUID uuid) {
        if (uuid == null) {
            return ParticleEffectType.NONE;
        }
        ParticleEffectType cached = activeParticles.get(uuid);
        if (cached != null) {
            return cached;
        }
        loadPlayer(uuid);
        return ParticleEffectType.NONE;
    }

    public void setParticle(@Nullable UUID uuid, @Nullable String username, @Nullable ParticleEffectType effect) {
        if (uuid == null) {
            return;
        }
        ParticleEffectType normalized = effect != null ? effect : ParticleEffectType.NONE;
        loadingPlayers.remove(uuid);
        ParticleEffectType previous = activeParticles.put(uuid, normalized);
        if (previous != normalized) {
            ParticleStylesCore.cleanup(uuid);
            if (visualizerManager != null) {
                visualizerManager.cleanup(uuid);
            }
        }
        if (repository != null) {
            repository.updateParticle(
                    uuid,
                    username != null ? username : "",
                    normalized == ParticleEffectType.NONE ? null : normalized.getId()
            );
        }
    }

    public void removeParticle(@Nullable UUID uuid, @Nullable String username) {
        setParticle(uuid, username, ParticleEffectType.NONE);
    }

    public boolean hasPermission(@Nullable UUID uuid, @Nullable ParticleEffectType effect) {
        if (uuid == null) {
            return false;
        }
        if (effect == null || effect == ParticleEffectType.NONE) {
            return true;
        }
        return platform.hasPermission(uuid, effect.getPermissionNode());
    }

    public void loadPlayer(@Nullable UUID uuid) {
        if (uuid == null || !platform.isPlayerOnline(uuid)) {
            return;
        }
        if (activeParticles.containsKey(uuid) || repository == null || !repository.isAvailable() || dbManager == null) {
            return;
        }
        if (!loadingPlayers.add(uuid)) {
            return;
        }
        try {
            dbManager.getExecutor().execute(() -> {
                ParticleEffectType parsed = ParticleEffectType.NONE;
                try {
                    String raw = repository.loadParticleSync(uuid);
                    parsed = ParticleEffectType.fromString(raw);
                } catch (Exception ignored) {
                }
                final ParticleEffectType resolvedEffect = parsed;
                try {
                    platform.runOnMainThread(() -> {
                        try {
                            if (!platform.isPlayerOnline(uuid)) {
                                return;
                            }
                            ParticleEffectType effective = (resolvedEffect != ParticleEffectType.NONE
                                    && hasPermission(uuid, resolvedEffect))
                                    ? resolvedEffect
                                    : ParticleEffectType.NONE;
                            activeParticles.putIfAbsent(uuid, effective);
                        } finally {
                            loadingPlayers.remove(uuid);
                        }
                    });
                } catch (Exception e) {
                    loadingPlayers.remove(uuid);
                }
            });
        } catch (RejectedExecutionException e) {
            loadingPlayers.remove(uuid);
        }
    }

    public void invalidateCache(@Nullable UUID uuid) {
        if (uuid == null) {
            return;
        }
        loadingPlayers.remove(uuid);
        activeParticles.remove(uuid);
        ParticleStylesCore.cleanup(uuid);
        if (visualizerManager != null) {
            visualizerManager.cleanup(uuid);
        }
    }

    public void shutdown() {
        loadingPlayers.clear();
        activeParticles.clear();
        ParticleStylesCore.clearAll();
        if (visualizerManager != null) {
            visualizerManager.clearAll();
        }
    }
}
