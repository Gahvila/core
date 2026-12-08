package net.gahvila.gahvilacore.pets;

import net.gahvila.gahvilacore.music.sync.MusicSyncState;
import net.gahvila.gahvilacore.database.MariaDbManager;
import net.gahvila.gahvilacore.database.PlayerDataRepository;
import net.gahvila.gahvilacore.pets.impostor.ImpostorModelData;
import net.gahvila.gahvilacore.pets.impostor.ImpostorViewer;
import net.gahvila.gahvilacore.pets.impostor.ImpostorWorldView;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

/**
 * Shared platform-neutral pet state, MariaDB persistence, permission filtering, model cache, and tick loop.
 */
public final class PetManagerCore {

    private final PetPlatform platform;
    private final PetRegistry registry;
    private final @Nullable PlayerDataRepository repository;
    private final @Nullable MariaDbManager dbManager;

    private final Map<UUID, String> activePetIds = new ConcurrentHashMap<>();
    private final Map<UUID, PetInstance> activeInstances = new ConcurrentHashMap<>();
    private final Set<UUID> loadingPlayers = ConcurrentHashMap.newKeySet();
    private final Map<String, ImpostorModelData> modelCache = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastKickMs = new ConcurrentHashMap<>();

    public PetManagerCore(
            PetPlatform platform,
            PetRegistry registry,
            @Nullable PlayerDataRepository repository,
            @Nullable MariaDbManager dbManager
    ) {
        this.platform = platform;
        this.registry = registry != null ? registry : PetRegistry.getDefault();
        this.repository = repository;
        this.dbManager = dbManager;
    }

    public PetManagerCore(
            PetPlatform platform,
            @Nullable PlayerDataRepository repository,
            @Nullable MariaDbManager dbManager
    ) {
        this(platform, PetRegistry.getDefault(), repository, dbManager);
    }

    public PetPlatform getPlatform() {
        return platform;
    }

    public PetRegistry getRegistry() {
        return registry;
    }

    public void tick() {
        if (activePetIds.isEmpty()) {
            if (!activeInstances.isEmpty()) {
                for (PetInstance inst : activeInstances.values()) {
                    inst.despawn();
                }
                activeInstances.clear();
            }
            return;
        }

        for (Map.Entry<UUID, String> entry : activePetIds.entrySet()) {
            UUID uuid = entry.getKey();
            String petId = entry.getValue();

            if (!platform.isPlayerOnline(uuid)) {
                activePetIds.remove(uuid);
                despawnInstance(uuid);
                continue;
            }

            PetDefinition def = (petId == null || petId.isEmpty()) ? null : registry.getById(petId);
            if (def == null) {
                despawnInstance(uuid);
                continue;
            }

            if (!platform.isPlayerEligibleForPet(uuid)) {
                despawnInstance(uuid);
                continue;
            }

            PetOwnerSnapshot owner = platform.getOwnerSnapshot(uuid);
            if (owner == null || owner.worldKey() == null) {
                despawnInstance(uuid);
                continue;
            }

            ImpostorWorldView world = platform.getWorldView(owner.worldKey());
            if (world == null) {
                despawnInstance(uuid);
                continue;
            }

            PetInstance instance = activeInstances.get(uuid);
            if (instance == null || !instance.getDefinition().id().equals(def.id())) {
                if (instance != null) {
                    instance.despawn();
                }
                instance = createInstance(uuid, def);
                if (instance == null) {
                    continue;
                }
                activeInstances.put(uuid, instance);
            }

            try {
                PetSpeakerCue speakerCue = resolveNearestSpeakerCue(instance, owner, world);
                instance.tick(owner, world, speakerCue);
            } catch (Throwable ignored) {
                // Keep pet tick resilient across individual errors
            }
        }

        if (activeInstances.size() >= 2) {
            List<PetInstance> rolling = new ArrayList<>();
            for (PetInstance inst : activeInstances.values()) {
                if (inst.isRollingBallReady()) {
                    rolling.add(inst);
                }
            }
            for (int i = 0; i < rolling.size(); i++) {
                PetInstance a = rolling.get(i);
                for (int j = i + 1; j < rolling.size(); j++) {
                    PetInstance b = rolling.get(j);
                    if (Objects.equals(a.getWorldKey(), b.getWorldKey())) {
                        ImpostorWorldView w = platform.getWorldView(a.getWorldKey());
                        if (w != null) {
                            PetInstance.resolveBallToBallCollision(a, b, w);
                        }
                    }
                }
            }
        }
    }

    public @Nullable PetDefinition getPet(@Nullable UUID uuid) {
        if (uuid == null) {
            return null;
        }
        String cached = activePetIds.get(uuid);
        if (cached != null) {
            return cached.isEmpty() ? null : registry.getById(cached);
        }
        loadPlayer(uuid);
        return null;
    }

    public void setPet(@Nullable UUID uuid, @Nullable String username, @Nullable PetDefinition pet) {
        if (uuid == null) {
            return;
        }
        String normalizedId = (pet != null) ? pet.id() : "";
        loadingPlayers.remove(uuid);
        String previous = activePetIds.put(uuid, normalizedId);
        if (previous == null || !previous.equals(normalizedId)) {
            despawnInstance(uuid);
        }
        if (repository != null) {
            repository.updatePet(
                    uuid,
                    username != null ? username : "",
                    normalizedId.isEmpty() ? null : normalizedId
            );
        }
    }

    public void removePet(@Nullable UUID uuid, @Nullable String username) {
        setPet(uuid, username, null);
    }

    public boolean hasPermission(@Nullable UUID uuid, @Nullable PetDefinition pet) {
        if (uuid == null) {
            return false;
        }
        if (pet == null) {
            return true;
        }
        return platform.hasPermission(uuid, pet.permissionNode());
    }

    public void loadPlayer(@Nullable UUID uuid) {
        if (uuid == null || !platform.isPlayerOnline(uuid)) {
            return;
        }
        if (activePetIds.containsKey(uuid) || repository == null || !repository.isAvailable() || dbManager == null) {
            return;
        }
        if (!loadingPlayers.add(uuid)) {
            return;
        }
        try {
            dbManager.getExecutor().execute(() -> {
                PetDefinition parsed = null;
                try {
                    String raw = repository.loadPetSync(uuid);
                    parsed = registry.find(raw);
                } catch (Exception ignored) {
                }
                final PetDefinition resolved = parsed;
                try {
                    platform.runOnMainThread(() -> {
                        try {
                            if (!platform.isPlayerOnline(uuid)) {
                                return;
                            }
                            String effectiveId = (resolved != null && hasPermission(uuid, resolved))
                                    ? resolved.id()
                                    : "";
                            activePetIds.putIfAbsent(uuid, effectiveId);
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
        activePetIds.remove(uuid);
        despawnInstance(uuid);
    }

    public boolean handlePlayerKick(
            @Nullable String worldKey,
            @Nullable UUID kickerId,
            double eyeX,
            double eyeY,
            double eyeZ,
            double dirX,
            double dirY,
            double dirZ,
            boolean sprinting
    ) {
        if (worldKey == null || kickerId == null || activeInstances.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long last = lastKickMs.get(kickerId);
        if (last != null && (now - last) < 120L) {
            return false;
        }
        ImpostorWorldView world = platform.getWorldView(worldKey);
        if (world == null) {
            return false;
        }
        List<PetInstance> candidates = new ArrayList<>();
        for (PetInstance inst : activeInstances.values()) {
            if (inst.isRollingBallReady() && worldKey.equals(inst.getWorldKey())) {
                candidates.add(inst);
            }
        }
        if (candidates.isEmpty()) {
            return false;
        }
        candidates.sort(Comparator.comparingDouble(inst -> {
            double dx = inst.getX() - eyeX;
            double dy = (inst.getY() + 0.42) - eyeY;
            double dz = inst.getZ() - eyeZ;
            return dx * dx + dy * dy + dz * dz;
        }));
        for (PetInstance inst : candidates) {
            if (inst.tryKick(world, kickerId, eyeX, eyeY, eyeZ, dirX, dirY, dirZ, sprinting)) {
                lastKickMs.put(kickerId, now);
                return true;
            }
        }
        return false;
    }

    public void onViewerQuit(@Nullable UUID viewerId) {
        if (viewerId == null) {
            return;
        }
        lastKickMs.remove(viewerId);
        for (PetInstance inst : activeInstances.values()) {
            inst.removeViewer(viewerId);
        }
    }

    public void onViewerTeleported(@Nullable UUID viewerId) {
        if (viewerId == null) {
            return;
        }
        for (PetInstance inst : activeInstances.values()) {
            inst.removeViewer(viewerId);
        }
    }

    public void shutdown() {
        loadingPlayers.clear();
        activePetIds.clear();
        lastKickMs.clear();
        for (PetInstance inst : activeInstances.values()) {
            try {
                inst.despawn();
            } catch (Throwable ignored) {
            }
        }
        activeInstances.clear();
        modelCache.clear();
    }

    private @Nullable PetSpeakerCue resolveNearestSpeakerCue(
            PetInstance instance,
            PetOwnerSnapshot owner,
            ImpostorWorldView world
    ) {
        if (!instance.reactsToSpeaker()) {
            return null;
        }
        double refX = instance.getWorldKey() != null ? instance.getX() : owner.x();
        double refY = instance.getWorldKey() != null ? instance.getY() : owner.y();
        double refZ = instance.getWorldKey() != null ? instance.getZ() : owner.z();

        final double maxDistSq = 18.0 * 18.0;
        ImpostorViewer bestViewer = null;
        MusicSyncState bestSync = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (ImpostorViewer v : world.getViewers()) {
            if (v == null || !v.online()) {
                continue;
            }
            double dx = v.x() - refX;
            double dy = v.y() - refY;
            double dz = v.z() - refZ;
            double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > maxDistSq) {
                continue;
            }
            MusicSyncState sync = platform.getMusicSyncState(v.uuid());
            if (sync == null || !sync.isPlaying() || !sync.isSpeakerActive()) {
                continue;
            }
            double score = v.uuid().equals(owner.uuid()) ? distSq * 0.75 : distSq;
            if (score < bestScore) {
                bestScore = score;
                bestViewer = v;
                bestSync = sync;
            }
        }

        if (bestViewer == null || bestSync == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        boolean bassKick = bestSync.isBassKick() || (now - bestSync.getLastBassKickMillis()) <= 115L;
        boolean highAccent = bestSync.isHighAccent() || (now - bestSync.getLastHighAccentMillis()) <= 115L;
        return new PetSpeakerCue(
                bestViewer.uuid(),
                bestViewer.x(),
                bestViewer.y(),
                bestViewer.z(),
                bestSync.getTempo(),
                bestSync.getEnergy(),
                bassKick,
                highAccent,
                bestSync.getAvgPitch()
        );
    }

    private void despawnInstance(UUID uuid) {
        PetInstance removed = activeInstances.remove(uuid);
        if (removed != null) {
            removed.despawn();
        }
    }

    private @Nullable PetInstance createInstance(UUID ownerId, PetDefinition def) {
        if (def.visualSpec() instanceof PetVisualSpec.ImpostorVisualSpec spec) {
            ImpostorModelData model = getOrLoadModel(def.id(), spec);
            if (model == null) {
                return null;
            }
            PetRenderer renderer = new ImpostorPetRenderer(model, spec, platform.getPacketBackend());
            return new PetInstance(ownerId, def, renderer);
        }
        if (def.visualSpec() instanceof PetVisualSpec.DisplayModelVisualSpec spec) {
            PetRenderer renderer = new DisplayModelPetRenderer(spec, platform.getPacketBackend());
            return new PetInstance(ownerId, def, renderer);
        }
        if (def.visualSpec() instanceof PetVisualSpec.PlayerNpcVisualSpec spec) {
            PetRenderer renderer = new PlayerNpcPetRenderer(spec, platform.getPacketBackend());
            return new PetInstance(ownerId, def, renderer);
        }
        return null;
    }

    private @Nullable ImpostorModelData getOrLoadModel(String petId, PetVisualSpec.ImpostorVisualSpec spec) {
        ImpostorModelData cached = modelCache.get(petId);
        if (cached != null) {
            return cached;
        }
        Path dataDir = platform.getDataDirectory();
        Path ext = (dataDir != null && spec.externalOverrideRelPath() != null && !spec.externalOverrideRelPath().isBlank())
                ? dataDir.resolve(spec.externalOverrideRelPath())
                : null;
        ImpostorModelData loaded = ImpostorModelData.loadWithFallback(
                ext,
                spec.modelResourcePath(),
                ImpostorModelData.class.getClassLoader()
        );
        if (loaded != null) {
            ImpostorModelData prev = modelCache.putIfAbsent(petId, loaded);
            return prev != null ? prev : loaded;
        }
        return null;
    }
}
