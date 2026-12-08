package net.gahvila.gahvilacore.pets.impostor;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Packet-only multi-LOD, 5-pitch-band, position-locked merged color-quad impostor rig.
 *
 * <p>Features:</p>
 * <ul>
 *   <li><b>Zero-flicker single shared entity pool</b> wrapped in atomic bundle delimiters for
 *       single-frame LOD 0/1/2 and animation swaps across both Minestom and Paper.</li>
 *   <li><b>True server-side world lighting</b> sampled from world block+sky light and world time-of-day:
 *       non-emissive body/coat quads dim to near-black in dark rooms and warm up near lanterns/fires,
 *       while emissive pixels (glowing eyes/crystal) stay fullbright.</li>
 *   <li><b>Smart per-part world-space anti-clipping</b>: lifts lower/tail quads above floor slopes
 *       &amp; snow, protects core against backing walls, and trims upper balloon/ears near ledges.</li>
 * </ul>
 */
public final class ImpostorDisplayRig {

    public static final int FULL_BRIGHTNESS = (15 << 4) | (15 << 20);
    public static final int ZERO_BRIGHTNESS = 0;
    public static final int WORLD_LIGHTING = -1;
    public static final Component SPACE_COMPONENT = Component.text(" ");
    public static final byte BILLBOARD_FIXED = 0;
    public static final byte BILLBOARD_CENTER = 3;
    public static final int SPEECH_BG_ARGB = 0x88101828;

    private static final double ELEV_TARGET_Y = 0.70;
    private static final double PITCH_HYSTERESIS_DEG = 3.0;
    private static final double OVERHEAD_HORIZ_LOCK_DIST = 0.35;
    private static final int SPRITE_CACHE_MAX_ENTRIES = 640;

    private static final double ANTI_CLIP_MAX_DIST = 16.0;
    private static final double EYE_CORRIDOR_MARGIN = 0.35;

    private static final int MASK_CORE = 1 << 0;
    private static final int MASK_LOWER = 1 << 1;
    private static final int MASK_OUTER_LEFT = 1 << 2;
    private static final int MASK_OUTER_RIGHT = 1 << 3;
    private static final int MASK_UPPER = 1 << 4;

    public record Telemetry(
            int totalViewers,
            int[] viewersByLod,
            int packetsPerSecTotal,
            int packetsPerSecPerViewer
    ) {
    }

    /**
     * Quantized world lighting state sampled at the rig's world position.
     * {@code lightKey} packs {@code (tintMode << 4) | bucket} into 6 bits (0..63) for packet caching.
     */
    public record WorldLight(int lightKey, int blockLight, int skyLight, float mulR, float mulG, float mulB) {
        public static final WorldLight FULL = new WorldLight((3 << 4) | 15, 15, 15, 1.0f, 1.0f, 1.0f);

        public int toPackedBrightness() {
            return (Math.max(0, Math.min(15, blockLight)) << 4)
                    | (Math.max(0, Math.min(15, skyLight)) << 20);
        }
    }

    /**
     * Per-tick neighborhood geometry snapshot around the rig's position (computed once per tick, shared across viewers).
     */
    public record ObstacleSnapshot(boolean hasWall, boolean hasFloorOrSnow, boolean hasLowCeiling) {
        public static final ObstacleSnapshot NONE = new ObstacleSnapshot(false, false, false);
    }

    private enum QuadPart {
        CORE,        // body, head, eyes, candle
        LOWER,       // feet & floor-grazing lower hem
        OUTER_LEFT,  // sweeping tail / outer limb on -X side of sprite plane
        OUTER_RIGHT, // sweeping tail / outer limb on +X side of sprite plane
        UPPER        // giant balloon & upper ear tips
    }

    private static final class ViewerState {
        final UUID viewerId;
        int lodIndex;
        int pitchBand;
        int spriteDir;
        int planeYawDegKey;
        int lastLightKey;
        int lastSeeThroughMask;
        double lastValidWorldAzimuthDeg;
        int lastQuadCount;
        @Nullable String lastClipName;
        int lastUniquePose;
        long lastFrameTick;
        int activeAnchorInterpTicks;
        boolean forceFullSync;
        final long[] lastSlotSigs;

        ViewerState(
                UUID viewerId,
                int lodIndex,
                int pitchBand,
                int spriteDir,
                int planeYawDegKey,
                int lightKey,
                int seeThroughMask,
                double worldAzimuthDeg,
                ImpostorModelData.BillboardSprite initialSprite,
                int maxQuads,
                String clipName,
                int lastUniquePose,
                long nowTick,
                int anchorInterpTicks
        ) {
            this.viewerId = viewerId;
            this.lodIndex = lodIndex;
            this.pitchBand = pitchBand;
            this.spriteDir = spriteDir;
            this.planeYawDegKey = planeYawDegKey;
            this.lastLightKey = lightKey;
            this.lastSeeThroughMask = seeThroughMask;
            this.lastValidWorldAzimuthDeg = worldAzimuthDeg;
            this.lastQuadCount = initialSprite.quadCount();
            this.lastClipName = clipName;
            this.lastUniquePose = lastUniquePose;
            this.lastFrameTick = nowTick;
            this.activeAnchorInterpTicks = anchorInterpTicks;
            this.forceFullSync = false;
            this.lastSlotSigs = new long[maxQuads];
            for (int q = 0; q < initialSprite.quadCount(); q++) {
                this.lastSlotSigs[q] = initialSprite.quadSignature(q);
            }
        }
    }

    private final ImpostorModelData model;
    private final ImpostorPacketBackend backend;
    private final int lodCount;
    private final int maxQuads;
    private final float pivotY;
    private final float yOriginMeters;
    private final float maxDepthMeters;

    private final int anchorEntityId;
    private final UUID anchorUuid;
    private final int speechEntityId;
    private final UUID speechUuid;
    private final int[] quadEntityIds;
    private final UUID[] quadUuids;
    private final Object[] hideSlotPackets;
    private final Object passengersPacket;
    private final Object destroyPacket;

    private final Map<UUID, ViewerState> viewers = new ConcurrentHashMap<>();

    // Bounded LRU cache keyed by (seeThroughMask, lightKey, lodIndex, clipId, uniquePose, pitchBand, spriteDir, planeYawDegKey)
    private final Map<Long, Object[]> spritePacketCache = new LinkedHashMap<>(96, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Object[]> eldest) {
            return size() > SPRITE_CACHE_MAX_ENTRIES;
        }
    };

    private double currentX;
    private double currentY;
    private double currentZ;
    private long serverTick = 0L;
    private WorldLight lastSampledLight = WorldLight.FULL;

    private float cachedScale = Float.NaN;
    private float cachedDepthRelief = Float.NaN;
    private boolean cachedDynamicLighting = true;
    private boolean cachedGroundShadow = true;
    private int cachedAntiClipMask = -1;

    // Floating speech bubble state
    private @Nullable Component activeSpeech = null;
    private float activeSpeechY = 2.02f;
    private int speechTicksLeft = 0;

    // Rolling 1-second (20-tick) packet telemetry
    private int windowTicks = 0;
    private int windowPacketsTotal = 0;
    private int windowViewerTickSum = 0;
    private int lastPacketsPerSecTotal = 0;
    private int lastPacketsPerSecPerViewer = 0;

    public ImpostorDisplayRig(ImpostorModelData model, ImpostorPacketBackend backend) {
        this.model = model;
        this.backend = backend;
        this.lodCount = model.lodCount();
        this.pivotY = model.pivotY();
        this.yOriginMeters = model.yOriginMeters();
        this.maxDepthMeters = model.maxDepthMeters();

        int maxQ = 0;
        for (int i = 0; i < lodCount; i++) {
            maxQ = Math.max(maxQ, model.lod(i).maxQuads());
        }
        this.maxQuads = maxQ;
        this.anchorEntityId = backend.allocateEntityId();
        this.anchorUuid = UUID.randomUUID();
        this.speechEntityId = backend.allocateEntityId();
        this.speechUuid = UUID.randomUUID();
        this.quadEntityIds = new int[maxQuads];
        this.quadUuids = new UUID[maxQuads];
        this.hideSlotPackets = new Object[maxQuads];

        int[] passengerIds = new int[maxQuads + 1];
        int[] allIds = new int[maxQuads + 2];
        allIds[0] = anchorEntityId;
        allIds[1] = speechEntityId;
        passengerIds[0] = speechEntityId;
        for (int q = 0; q < maxQuads; q++) {
            int id = backend.allocateEntityId();
            quadEntityIds[q] = id;
            quadUuids[q] = UUID.randomUUID();
            passengerIds[q + 1] = id;
            allIds[q + 2] = id;
            hideSlotPackets[q] = backend.createQuadHideMetaPacket(id);
        }
        this.passengersPacket = backend.createSetPassengersPacket(anchorEntityId, passengerIds);
        this.destroyPacket = backend.createDestroyEntitiesPacket(allIds);
    }

    public ImpostorModelData getModel() {
        return model;
    }

    public int lodCount() {
        return lodCount;
    }

    public int viewerCount() {
        return viewers.size();
    }

    public boolean hasViewers() {
        return !viewers.isEmpty();
    }

    public WorldLight getLastSampledLight() {
        return lastSampledLight;
    }

    public Telemetry getTelemetry() {
        int[] byLod = new int[lodCount];
        for (ViewerState vs : viewers.values()) {
            if (vs.lodIndex >= 0 && vs.lodIndex < lodCount) {
                byLod[vs.lodIndex]++;
            }
        }
        return new Telemetry(viewers.size(), byLod, lastPacketsPerSecTotal, lastPacketsPerSecPerViewer);
    }

    public void invalidateCache() {
        synchronized (spritePacketCache) {
            spritePacketCache.clear();
        }
        cachedScale = Float.NaN;
        cachedDepthRelief = Float.NaN;
        for (ViewerState vs : viewers.values()) {
            vs.lastUniquePose = -1;
            vs.forceFullSync = true;
            Arrays.fill(vs.lastSlotSigs, 0L);
        }
    }

    public void showSpeechBubble(
            @Nullable Component text,
            int durationTicks,
            ImpostorRenderConfig config,
            double heightBlocks
    ) {
        if (!config.isSpeechBubbles() || text == null || durationTicks <= 0) {
            clearSpeechBubble(config);
            return;
        }
        this.activeSpeech = text;
        this.activeSpeechY = (float) heightBlocks;
        this.speechTicksLeft = durationTicks;
        broadcastSpeech(text, config.getScale(), this.activeSpeechY);
    }

    public void clearSpeechBubble(ImpostorRenderConfig config) {
        if (this.activeSpeech == null && this.speechTicksLeft <= 0) {
            return;
        }
        this.activeSpeech = null;
        this.speechTicksLeft = 0;
        broadcastSpeech(null, config.getScale(), activeSpeechY);
    }

    public void tickSpeech(ImpostorRenderConfig config) {
        if (speechTicksLeft > 0) {
            if (--speechTicksLeft <= 0) {
                clearSpeechBubble(config);
            }
        }
    }

    private void broadcastSpeech(@Nullable Component text, float scale, float speechY) {
        if (viewers.isEmpty()) return;
        Object pkt = buildSpeechMetaPacket(text, scale, speechY);
        for (ViewerState vs : viewers.values()) {
            backend.sendSingle(vs.viewerId, pkt);
            windowPacketsTotal++;
        }
    }

    public void advanceTelemetryTick() {
        serverTick++;
        windowViewerTickSum += viewers.size();
        if (++windowTicks >= 20) {
            lastPacketsPerSecTotal = windowPacketsTotal;
            lastPacketsPerSecPerViewer = windowViewerTickSum > 0
                    ? Math.round((windowPacketsTotal * 20.0f) / windowViewerTickSum)
                    : 0;
            windowTicks = 0;
            windowPacketsTotal = 0;
            windowViewerTickSum = 0;
        }
    }

    public void syncViewers(
            @Nullable ImpostorWorldView world,
            double x,
            double y,
            double z,
            ImpostorRenderConfig config,
            String clipName,
            float animTimeSeconds,
            float yawRad,
            ImpostorAnimationCadence cadence
    ) {
        this.currentX = x;
        this.currentY = y;
        this.currentZ = z;
        if (!config.isRenderEnabled() || world == null) {
            despawnAll();
            return;
        }

        WorldLight worldLight = sampleWorldLighting(world, x, y, z, config);
        this.lastSampledLight = worldLight;

        Collection<ImpostorViewer> worldViewers = world.getViewers();
        Map<UUID, ImpostorViewer> byId = new HashMap<>(Math.max(4, worldViewers.size() * 2));
        for (ImpostorViewer v : worldViewers) {
            if (v != null && v.online()) {
                byId.put(v.uuid(), v);
            }
        }

        double maxDespawnDist = config.getViewDistance() + config.getLodHysteresis();
        double maxDespawnDistSq = maxDespawnDist * maxDespawnDist;

        for (Map.Entry<UUID, ViewerState> entry : viewers.entrySet()) {
            UUID id = entry.getKey();
            ImpostorViewer v = byId.get(id);
            if (v == null || distSq(v.x(), v.y(), v.z(), x, y, z) > maxDespawnDistSq) {
                viewers.remove(id);
                backend.sendSingle(id, destroyPacket);
            }
        }

        double spawnDistSq = config.getViewDistance() * config.getViewDistance();
        int forcedLod = config.resolveForcedLodIndex();
        Component speechNow = config.isSpeechBubbles() ? activeSpeech : null;

        for (ImpostorViewer v : byId.values()) {
            double dSq = distSq(v.x(), v.y(), v.z(), x, y, z);
            ViewerState existing = viewers.get(v.uuid());
            if (existing == null) {
                if (dSq > spawnDistSq) {
                    continue;
                }
                int targetLod = chooseLod(-1, Math.sqrt(dSq), forcedLod, config);
                addViewer(v, world, targetLod, x, y, z, clipName, animTimeSeconds, yawRad, cadence, config, worldLight, speechNow);
            } else {
                int targetLod = chooseLod(existing.lodIndex, Math.sqrt(dSq), forcedLod, config);
                if (targetLod != existing.lodIndex) {
                    existing.lodIndex = targetLod;
                    existing.forceFullSync = true;
                }
            }
        }
    }

    public void removeViewer(@Nullable UUID viewerId) {
        if (viewerId == null) {
            return;
        }
        ViewerState removed = viewers.remove(viewerId);
        if (removed != null) {
            backend.sendSingle(viewerId, destroyPacket);
        }
    }

    public void despawnAll() {
        if (viewers.isEmpty()) {
            return;
        }
        for (UUID viewerId : viewers.keySet()) {
            backend.sendSingle(viewerId, destroyPacket);
        }
        viewers.clear();
    }

    public void sendAnchorMove(
            double x,
            double y,
            double z,
            ImpostorAnimationCadence cadence,
            ImpostorRenderConfig config,
            boolean forceAll
    ) {
        this.currentX = x;
        this.currentY = y;
        this.currentZ = z;
        if (viewers.isEmpty()) {
            return;
        }
        Object movePkt = null;
        for (ViewerState vs : viewers.values()) {
            int interval = cadence.resolveIntervalTicks(vs.lodIndex, config);
            if (!forceAll && (serverTick % interval) != 0) {
                continue;
            }
            if (movePkt == null) {
                movePkt = backend.createTeleportPacket(anchorEntityId, x, y, z);
            }
            backend.sendSingle(vs.viewerId, movePkt);
            windowPacketsTotal++;
        }
    }

    public void updateActiveTiers(
            @Nullable ImpostorWorldView world,
            String clipName,
            float animTimeSeconds,
            float yawRad,
            ImpostorAnimationCadence cadence,
            ImpostorRenderConfig config,
            boolean forceImmediate
    ) {
        if (viewers.isEmpty() || world == null) {
            return;
        }

        WorldLight worldLight = sampleWorldLighting(world, this.currentX, this.currentY, this.currentZ, config);
        this.lastSampledLight = worldLight;
        ObstacleSnapshot env = config.isAntiClipEnabled()
                ? scanNearbyObstacles(world, this.currentX, this.currentY, this.currentZ, config.getScale())
                : ObstacleSnapshot.NONE;

        int antiClipMask = computeAntiClipMask(config);
        float scale = config.getScale();
        float depthRelief = config.getDepthRelief();
        boolean dynamicLighting = config.isDynamicLighting();
        boolean groundShadow = config.isGroundShadow();

        boolean anchorConfigChanged = (cachedScale != scale) || (cachedGroundShadow != groundShadow);
        boolean renderConfigChanged = anchorConfigChanged
                || (cachedDepthRelief != depthRelief)
                || (cachedDynamicLighting != dynamicLighting)
                || (cachedAntiClipMask != antiClipMask);
        if (renderConfigChanged) {
            synchronized (spritePacketCache) {
                spritePacketCache.clear();
            }
            cachedScale = scale;
            cachedDepthRelief = depthRelief;
            cachedDynamicLighting = dynamicLighting;
            cachedGroundShadow = groundShadow;
            cachedAntiClipMask = antiClipMask;
            for (ViewerState vs : viewers.values()) {
                vs.forceFullSync = true;
            }
        }

        Component speechNow = config.isSpeechBubbles() ? activeSpeech : null;
        Object speechRescalePkt = anchorConfigChanged && speechNow != null
                ? buildSpeechMetaPacket(speechNow, scale, activeSpeechY)
                : null;

        Collection<ImpostorViewer> worldViewers = world.getViewers();
        Map<UUID, ImpostorViewer> byId = new HashMap<>(Math.max(4, worldViewers.size() * 2));
        for (ImpostorViewer v : worldViewers) {
            if (v != null && v.online()) {
                byId.put(v.uuid(), v);
            }
        }

        double remYawDeg = Math.toDegrees(yawRad);
        double remElevTargetY = currentY + ELEV_TARGET_Y * scale;

        for (ViewerState vs : viewers.values()) {
            ImpostorViewer vp = byId.get(vs.viewerId);
            if (vp == null) continue;

            int lodIdx = vs.lodIndex;
            ImpostorModelData.LodAtlas atlas = model.lod(lodIdx);
            ImpostorModelData.Clip clip = resolveClip(atlas, clipName);
            if (clip == null) continue;

            int interval = cadence.resolveIntervalTicks(lodIdx, config);
            boolean frameDue = forceImmediate || vs.forceFullSync || (serverTick - vs.lastFrameTick) >= interval;

            double dx = vp.x() - currentX;
            double dz = vp.z() - currentZ;
            double horizDist = Math.hypot(dx, dz);
            double dy = (vp.y() + vp.eyeHeight()) - remElevTargetY;
            double elevDeg = Math.toDegrees(Math.atan2(dy, horizDist));

            int newPitchBand = choosePitchBand(vs.pitchBand, elevDeg);
            boolean pitchChanged = (newPitchBand != vs.pitchBand);
            int dc = atlas.dirCount(newPitchBand);

            double worldAzimuthDeg = vs.lastValidWorldAzimuthDeg;
            if (horizDist >= OVERHEAD_HORIZ_LOCK_DIST) {
                worldAzimuthDeg = Math.toDegrees(Math.atan2(dx, dz));
                vs.lastValidWorldAzimuthDeg = worldAzimuthDeg;
            }

            int prevSprite = (pitchChanged || vs.forceFullSync) ? -1 : vs.spriteDir;
            int newSpriteDir = quantizeSector(worldAzimuthDeg - remYawDeg, dc, prevSprite, config.getAngleHysteresisFraction());
            double planeYawDeg = remYawDeg + newSpriteDir * (360.0 / dc);
            int newPlaneYawKey = Math.floorMod((int) Math.round(planeYawDeg), 360);

            int newSeeThroughMask = computeViewerSeeThroughMask(
                    world, vp.x(), vp.y(), vp.z(), vp.eyeHeight(),
                    this.currentX, this.currentY, this.currentZ,
                    newPitchBand, newPlaneYawKey, env, config
            );

            boolean yawShifted = Math.abs(wrapDeg(newPlaneYawKey - vs.planeYawDegKey)) >= 3.0;
            boolean lightChanged = (worldLight.lightKey() != vs.lastLightKey);
            boolean antiClipChanged = (newSeeThroughMask != vs.lastSeeThroughMask);
            boolean viewChanged = vs.forceFullSync || pitchChanged || (newSpriteDir != vs.spriteDir)
                    || yawShifted || lightChanged || antiClipChanged;

            boolean anchorMetaDue = (vs.activeAnchorInterpTicks != interval) || anchorConfigChanged;
            if (!viewChanged && !frameDue && !anchorMetaDue && speechRescalePkt == null) {
                continue;
            }

            int frameIndex = sampleFrameIndex(clip, animTimeSeconds);
            int uniquePose = clip.uniquePoseIndex(frameIndex);

            boolean poseUnchanged = !vs.forceFullSync && !viewChanged
                    && clip.name().equals(vs.lastClipName)
                    && uniquePose == vs.lastUniquePose;

            List<Object> batch = new ArrayList<>(atlas.maxQuads() + 6);
            if (anchorMetaDue) {
                vs.activeAnchorInterpTicks = interval;
                batch.add(buildAnchorMetaPacket(config, interval));
            }
            if (speechRescalePkt != null) {
                batch.add(speechRescalePkt);
            }

            if (!poseUnchanged) {
                int effectivePlaneKey = viewChanged ? newPlaneYawKey : vs.planeYawDegKey;
                ImpostorModelData.BillboardSprite curSprite = clip.sprite(uniquePose, newPitchBand, newSpriteDir);

                Object[] activeQuadPkts = getOrBuildSpritePackets(
                        atlas, clip, uniquePose, newPitchBand, newSpriteDir, effectivePlaneKey,
                        curSprite, worldLight, newSeeThroughMask, config
                );
                boolean fullSlotSync = vs.forceFullSync || viewChanged;

                int newCount = curSprite.quadCount();
                int quadChangesStart = batch.size();
                for (int q = 0; q < newCount; q++) {
                    long sig = curSprite.quadSignature(q);
                    if (!fullSlotSync && q < vs.lastQuadCount && sig == vs.lastSlotSigs[q]) {
                        continue;
                    }
                    batch.add(activeQuadPkts[q]);
                    vs.lastSlotSigs[q] = sig;
                }
                for (int q = newCount; q < vs.lastQuadCount; q++) {
                    batch.add(hideSlotPackets[q]);
                    vs.lastSlotSigs[q] = 0L;
                }

                vs.pitchBand = newPitchBand;
                vs.spriteDir = newSpriteDir;
                vs.planeYawDegKey = effectivePlaneKey;
                vs.lastLightKey = worldLight.lightKey();
                vs.lastSeeThroughMask = newSeeThroughMask;
                vs.lastQuadCount = newCount;
                vs.lastClipName = clip.name();
                vs.lastUniquePose = uniquePose;
                vs.forceFullSync = false;
                if (frameDue) {
                    vs.lastFrameTick = serverTick;
                }

                if (batch.size() - quadChangesStart > 1) {
                    backend.sendBundle(vs.viewerId, batch);
                    windowPacketsTotal += batch.size();
                    continue;
                }
            } else if (frameDue) {
                vs.lastFrameTick = serverTick;
            }

            if (!batch.isEmpty()) {
                if (batch.size() == 1) {
                    backend.sendSingle(vs.viewerId, batch.get(0));
                } else {
                    backend.sendBundle(vs.viewerId, batch);
                }
                windowPacketsTotal += batch.size();
            }
        }
    }

    // ==================== Server-Side World Lightmap Sampling ====================

    public static WorldLight sampleWorldLighting(
            @Nullable ImpostorWorldView world,
            double x,
            double y,
            double z,
            ImpostorRenderConfig config
    ) {
        if (!config.isDynamicLighting() || world == null) {
            return WorldLight.FULL;
        }
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        int yFeet = (int) Math.floor(y + 0.20);
        int yTorso = (int) Math.floor(y + 1.00);

        if (!world.isChunkLoaded(bx, bz)) {
            return WorldLight.FULL;
        }

        double dayFactor = computeSkyDaylightFactor(world.getWorldTime());
        int blockLight = Math.max(world.getBlockLight(bx, yFeet, bz), world.getBlockLight(bx, yTorso, bz));
        int skyLight = Math.max(world.getSkyLight(bx, yFeet, bz), world.getSkyLight(bx, yTorso, bz));

        double bLin = Math.pow(blockLight / 15.0, 1.35);
        double sLin = Math.pow((skyLight / 15.0) * dayFactor, 1.20);
        double combined = Math.min(1.0, Math.max(bLin, sLin) + 0.12 * Math.min(bLin, sLin));

        float baseBright = (float) (0.024 + 0.976 * combined);

        int bucket = Math.max(0, Math.min(15, (int) Math.round(combined * 15.0)));
        int tintMode;
        float mulR, mulG, mulB;
        if (bucket == 0) {
            tintMode = 0;
            mulR = 0.024f;
            mulG = 0.026f;
            mulB = 0.036f;
        } else if (bLin >= sLin * 0.85 && blockLight >= 3) {
            tintMode = 2;
            mulR = Math.min(1.0f, baseBright * 1.04f);
            mulG = Math.min(1.0f, baseBright * 0.96f);
            mulB = Math.min(1.0f, baseBright * 0.84f);
        } else if (dayFactor < 0.45) {
            tintMode = 1;
            mulR = Math.min(1.0f, baseBright * 0.84f);
            mulG = Math.min(1.0f, baseBright * 0.94f);
            mulB = Math.min(1.0f, baseBright * 1.12f);
        } else {
            tintMode = 3;
            mulR = baseBright;
            mulG = baseBright;
            mulB = baseBright;
        }

        int lightKey = (tintMode << 4) | bucket;
        return new WorldLight(lightKey, blockLight, skyLight, mulR, mulG, mulB);
    }

    private static int computeAntiClipMask(ImpostorRenderConfig config) {
        return (config.isAntiClipEnabled() ? 1 : 0)
                | (config.isAntiClipWalls() ? 2 : 0)
                | (config.isAntiClipFloor() ? 4 : 0)
                | (config.isAntiClipCeiling() ? 8 : 0)
                | (config.isAntiClipKeepCoreVisible() ? 16 : 0);
    }

    private static int resolveQuadBrightness(boolean emissive, boolean dynamicLighting, WorldLight light) {
        if (!dynamicLighting || emissive) {
            return FULL_BRIGHTNESS;
        }
        return (light.lightKey() & 0xF) == 0 ? ZERO_BRIGHTNESS : FULL_BRIGHTNESS;
    }

    private static double computeSkyDaylightFactor(long worldTime) {
        long t = Math.floorMod(worldTime, 24_000L);
        if (t < 11_800L) return 1.0;
        if (t < 13_400L) {
            double f = (t - 11_800L) / 1600.0;
            return 1.0 - 0.66 * f;
        }
        if (t < 22_400L) return 0.34;
        double f = (t - 22_400L) / 1600.0;
        return 0.34 + 0.66 * f;
    }

    private static int modulateRgb(int r, int g, int b, boolean emissive, WorldLight light) {
        if (emissive) {
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        int mr = Math.max(0, Math.min(255, Math.round(r * light.mulR())));
        int mg = Math.max(0, Math.min(255, Math.round(g * light.mulG())));
        int mb = Math.max(0, Math.min(255, Math.round(b * light.mulB())));
        return 0xFF000000 | (mr << 16) | (mg << 8) | mb;
    }

    // ==================== Smart Zero-Glitch Per-Part Anti-Clipping ====================

    public static ObstacleSnapshot scanNearbyObstacles(
            ImpostorWorldView world,
            double anchorX,
            double anchorY,
            double anchorZ,
            float scale
    ) {
        int ax = (int) Math.floor(anchorX);
        int ay = (int) Math.floor(anchorY + 0.05);
        int az = (int) Math.floor(anchorZ);
        int r = Math.max(1, (int) Math.ceil(1.65 * scale));
        int wallMaxY = Math.max(1, (int) Math.ceil(1.9 * scale));
        int ceilMaxY = Math.max(2, (int) Math.ceil(3.6 * scale));

        boolean hasWall = false;
        boolean hasFloorOrSnow = false;
        boolean hasLowCeiling = false;

        if (world.isChunkLoaded(ax, az)) {
            for (int dy = 2; dy <= ceilMaxY; dy++) {
                if (world.isOpaqueOccluder(ax, ay + dy, az)) {
                    hasLowCeiling = true;
                    break;
                }
            }
        }

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int bx = ax + dx;
                int bz = az + dz;
                if (!world.isChunkLoaded(bx, bz)) continue;

                if (world.isOpaqueOccluder(bx, ay, bz)) {
                    if (world.isOpaqueOccluder(bx, ay + 1, bz)) {
                        hasWall = true;
                    } else {
                        hasFloorOrSnow = true;
                    }
                } else {
                    double topY = world.getSurfaceTopY(bx, ay, bz);
                    if (!Double.isNaN(topY) && topY > ay + 0.08 && topY > anchorY - 0.05) {
                        hasFloorOrSnow = true;
                    }
                }

                if (!hasWall) {
                    for (int dy = 1; dy <= wallMaxY; dy++) {
                        if (world.isOpaqueOccluder(bx, ay + dy, bz)) {
                            hasWall = true;
                            break;
                        }
                    }
                }
            }
        }
        return new ObstacleSnapshot(hasWall, hasFloorOrSnow, hasLowCeiling);
    }

    public static int computeViewerSeeThroughMask(
            @Nullable ImpostorWorldView world,
            double vxPos,
            double vyPos,
            double vzPos,
            double eyeHeight,
            double anchorX,
            double anchorY,
            double anchorZ,
            int pitchBand,
            int planeYawDegKey,
            ObstacleSnapshot env,
            ImpostorRenderConfig config
    ) {
        if (!config.isAntiClipEnabled() || world == null) {
            return 0;
        }
        int ax = (int) Math.floor(anchorX);
        int az = (int) Math.floor(anchorZ);
        if (world.isWater(ax, (int) Math.floor(anchorY + 0.05), az)
                || world.isWater(ax, (int) Math.floor(anchorY + 0.30), az)
                || world.isWater(ax, (int) Math.floor(anchorY + 0.65), az)) {
            return 0;
        }
        boolean floorClipRisk = (pitchBand >= 1) || env.hasFloorOrSnow();
        boolean wallClipRisk = env.hasWall();
        if (!floorClipRisk && !wallClipRisk) {
            return 0;
        }

        float scale = config.getScale();
        double eyeX = vxPos;
        double eyeY = vyPos + eyeHeight;
        double eyeZ = vzPos;

        double toEyeX = eyeX - anchorX;
        double toEyeZ = eyeZ - anchorZ;
        double horizDist = Math.hypot(toEyeX, toEyeZ);
        double totalDist = Math.hypot(horizDist, eyeY - (anchorY + 0.80 * scale));
        if (totalDist > ANTI_CLIP_MAX_DIST) {
            return 0;
        }

        double vx = horizDist > 1e-4 ? toEyeX / horizDist : 0.0;
        double vz = horizDist > 1e-4 ? toEyeZ / horizDist : 1.0;
        double latX = -vz;
        double latZ = vx;

        double planeYawRad = Math.toRadians(planeYawDegKey);
        double ct = Math.cos(planeYawRad);
        double st = Math.sin(planeYawRad);

        boolean upperCoreClear = isCorridorClear(
                world, eyeX, eyeY, eyeZ, latX, latZ, EYE_CORRIDOR_MARGIN,
                anchorX, anchorY + 1.08 * scale, anchorZ, 0.08
        );
        boolean lowerCoreClear = isCorridorClear(
                world, eyeX, eyeY, eyeZ, latX, latZ, EYE_CORRIDOR_MARGIN,
                anchorX, anchorY + 0.52 * scale, anchorZ, 0.08
        );
        if (!upperCoreClear || !lowerCoreClear) {
            return 0;
        }
        double shoulderOff = 0.24 * scale;
        double shoulderY = anchorY + 0.78 * scale;
        if (!isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX - ct * shoulderOff, shoulderY, anchorZ + st * shoulderOff, 0.08)
                || !isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX + ct * shoulderOff, shoulderY, anchorZ - st * shoulderOff, 0.08)) {
            return 0;
        }

        boolean backingWallBehindCore = wallClipRisk && hasSolidBlockBehind(
                world, anchorX, anchorY, anchorZ, vx, vz, 0.55 * scale, 1.05 * scale
        );

        int mask = 0;

        if (config.isAntiClipKeepCoreVisible() && backingWallBehindCore) {
            mask |= MASK_CORE;
        }

        boolean feetClear = isCorridorClear(
                world, eyeX, eyeY, eyeZ, latX, latZ, 0.28,
                anchorX, anchorY + 0.20 * scale, anchorZ, 0.08
        );
        if (config.isAntiClipFloor() && feetClear && (floorClipRisk || backingWallBehindCore)) {
            mask |= MASK_LOWER;
        }

        boolean checkOuterFloor = config.isAntiClipFloor() && floorClipRisk && feetClear;
        boolean checkOuterWall = config.isAntiClipWalls() && wallClipRisk;
        if (checkOuterFloor || checkOuterWall) {
            double sideLowY = anchorY + 0.15 * scale;
            double sideMidY = anchorY + 0.55 * scale;
            double innerOff = 0.30 * scale;
            double outerOff = 0.85 * scale;
            double frontBias = 0.25;

            boolean leftNeeds = (checkOuterFloor && (pitchBand >= 1 || hasFloorOrSnowAtSide(world, anchorX, anchorY, anchorZ, -ct, st, scale)))
                    || (checkOuterWall && hasWallAtSide(world, anchorX, anchorY, anchorZ, -ct, st, vx, vz, scale));
            if (leftNeeds
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX - ct * innerOff, sideLowY, anchorZ + st * innerOff, 0.08)
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX - ct * outerOff + vx * frontBias, sideLowY, anchorZ + st * outerOff + vz * frontBias, 0.02)
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX - ct * outerOff + vx * frontBias, sideMidY, anchorZ + st * outerOff + vz * frontBias, 0.02)) {
                mask |= MASK_OUTER_LEFT;
            }

            boolean rightNeeds = (checkOuterFloor && (pitchBand >= 1 || hasFloorOrSnowAtSide(world, anchorX, anchorY, anchorZ, ct, -st, scale)))
                    || (checkOuterWall && hasWallAtSide(world, anchorX, anchorY, anchorZ, ct, -st, vx, vz, scale));
            if (rightNeeds
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX + ct * innerOff, sideLowY, anchorZ - st * innerOff, 0.08)
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX + ct * outerOff + vx * frontBias, sideLowY, anchorZ - st * outerOff + vz * frontBias, 0.02)
                    && isLineOfSightClear(world, eyeX, eyeY, eyeZ, anchorX + ct * outerOff + vx * frontBias, sideMidY, anchorZ - st * outerOff + vz * frontBias, 0.02)) {
                mask |= MASK_OUTER_RIGHT;
            }
        }

        if (config.isAntiClipCeiling() && wallClipRisk && !env.hasLowCeiling()) {
            boolean backingWallUpper = hasSolidBlockBehind(world, anchorX, anchorY, anchorZ, vx, vz, 1.55 * scale, 1.95 * scale);
            if (backingWallUpper && isCorridorClear(
                    world, eyeX, eyeY, eyeZ, latX, latZ, 0.28,
                    anchorX, anchorY + 1.85 * scale, anchorZ, 0.08
            )) {
                mask |= MASK_UPPER;
            }
        }

        return mask;
    }

    private static boolean hasSolidBlockBehind(
            ImpostorWorldView world,
            double anchorX,
            double anchorY,
            double anchorZ,
            double vx,
            double vz,
            double yLow,
            double yHigh
    ) {
        for (double d : new double[]{0.25, 0.55, 0.80}) {
            double bx = anchorX - vx * d;
            double bz = anchorZ - vz * d;
            if (isSolidAtPoint(world, bx, anchorY + yLow, bz)
                    || isSolidAtPoint(world, bx, anchorY + yHigh, bz)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasFloorOrSnowAtSide(
            ImpostorWorldView world,
            double anchorX,
            double anchorY,
            double anchorZ,
            double dirX,
            double dirZ,
            float scale
    ) {
        int ay = (int) Math.floor(anchorY + 0.05);
        for (double d : new double[]{0.45 * scale, 0.90 * scale, 1.35 * scale}) {
            int bx = (int) Math.floor(anchorX + dirX * d);
            int bz = (int) Math.floor(anchorZ + dirZ * d);
            if (!world.isChunkLoaded(bx, bz)) continue;
            if (world.isOpaqueOccluder(bx, ay, bz) && !world.isOpaqueOccluder(bx, ay + 1, bz)) {
                return true;
            }
            double topY = world.getSurfaceTopY(bx, ay, bz);
            if (!Double.isNaN(topY) && topY > ay + 0.08 && topY > anchorY - 0.05) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWallAtSide(
            ImpostorWorldView world,
            double anchorX,
            double anchorY,
            double anchorZ,
            double dirX,
            double dirZ,
            double vx,
            double vz,
            float scale
    ) {
        for (double d : new double[]{0.45 * scale, 0.85 * scale, 1.25 * scale}) {
            double sx = anchorX + dirX * d;
            double sz = anchorZ + dirZ * d;
            if (isSolidAtPoint(world, sx, anchorY + 0.45 * scale, sz)
                    || isSolidAtPoint(world, sx - vx * 0.35, anchorY + 0.45 * scale, sz - vz * 0.35)
                    || isSolidAtPoint(world, sx - vx * 0.70, anchorY + 0.45 * scale, sz - vz * 0.70)
                    || isSolidAtPoint(world, sx - vx * 0.70, anchorY + 0.90 * scale, sz - vz * 0.70)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSolidAtPoint(ImpostorWorldView world, double wx, double wy, double wz) {
        int bx = (int) Math.floor(wx);
        int by = (int) Math.floor(wy);
        int bz = (int) Math.floor(wz);
        if (!world.isChunkLoaded(bx, bz)) return false;
        if (!world.isOpaqueOccluder(bx, by, bz)) return false;
        double top = world.getSurfaceTopY(bx, by, bz);
        return Double.isNaN(top) || wy < top;
    }

    private static boolean isCorridorClear(
            ImpostorWorldView world,
            double eyeX, double eyeY, double eyeZ,
            double latX, double latZ, double margin,
            double tx, double ty, double tz,
            double stopBeforeDist
    ) {
        if (!isLineOfSightClear(world, eyeX, eyeY, eyeZ, tx, ty, tz, stopBeforeDist)) {
            return false;
        }
        if (!isLineOfSightClear(world, eyeX - latX * margin, eyeY, eyeZ - latZ * margin, tx, ty, tz, stopBeforeDist)) {
            return false;
        }
        return isLineOfSightClear(world, eyeX + latX * margin, eyeY, eyeZ + latZ * margin, tx, ty, tz, stopBeforeDist);
    }

    private static boolean isLineOfSightClear(
            ImpostorWorldView world,
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            double stopBeforeDist
    ) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double maxT = dist - stopBeforeDist;
        if (maxT <= 0.08 || dist < 1e-4) {
            return true;
        }
        double inv = 1.0 / dist;
        double ux = dx * inv;
        double uy = dy * inv;
        double uz = dz * inv;

        for (double t = 0.05; t < maxT; t += 0.12) {
            double px = x0 + ux * t;
            double py = y0 + uy * t;
            double pz = z0 + uz * t;
            int bx = (int) Math.floor(px);
            int by = (int) Math.floor(py);
            int bz = (int) Math.floor(pz);
            if (!world.isChunkLoaded(bx, bz)) {
                return false;
            }
            if (!world.isPassableForVisibility(bx, by, bz) && world.isOpaqueOccluder(bx, by, bz)) {
                double top = world.getSurfaceTopY(bx, by, bz);
                if (Double.isNaN(top) || py < top) {
                    return false;
                }
            }
        }
        return true;
    }

    private static QuadPart classifyPart(float midLx, float midWorldRelY, boolean emissive, float scale) {
        if (emissive) {
            return QuadPart.CORE;
        }
        if (midWorldRelY > 1.75f * scale) {
            return QuadPart.UPPER;
        }
        if (Math.abs(midLx) > 0.45f * scale) {
            return midLx < 0f ? QuadPart.OUTER_LEFT : QuadPart.OUTER_RIGHT;
        }
        if (midWorldRelY < 0.35f * scale) {
            return QuadPart.LOWER;
        }
        return QuadPart.CORE;
    }

    private static boolean isPartSeeThrough(QuadPart part, int seeThroughMask) {
        return switch (part) {
            case CORE -> (seeThroughMask & MASK_CORE) != 0;
            case LOWER -> (seeThroughMask & MASK_LOWER) != 0;
            case OUTER_LEFT -> (seeThroughMask & MASK_OUTER_LEFT) != 0;
            case OUTER_RIGHT -> (seeThroughMask & MASK_OUTER_RIGHT) != 0;
            case UPPER -> (seeThroughMask & MASK_UPPER) != 0;
        };
    }

    private void addViewer(
            ImpostorViewer viewer,
            ImpostorWorldView world,
            int lodIdx,
            double anchorX,
            double anchorY,
            double anchorZ,
            String clipName,
            float animTimeSeconds,
            float yawRad,
            ImpostorAnimationCadence cadence,
            ImpostorRenderConfig config,
            WorldLight light,
            @Nullable Component speechNow
    ) {
        if (!viewer.online()) return;
        ImpostorModelData.LodAtlas atlas = model.lod(lodIdx);
        ImpostorModelData.Clip clip = resolveClip(atlas, clipName);
        if (clip == null) return;
        int frameIndex = sampleFrameIndex(clip, animTimeSeconds);
        int uniquePose = clip.uniquePoseIndex(frameIndex);

        float scale = config.getScale();
        double dx = viewer.x() - anchorX;
        double dz = viewer.z() - anchorZ;
        double horizDist = Math.hypot(dx, dz);
        double dy = (viewer.y() + viewer.eyeHeight()) - (anchorY + ELEV_TARGET_Y * scale);
        double elevDeg = Math.toDegrees(Math.atan2(dy, horizDist));
        int pitchBand = choosePitchBand(-1, elevDeg);
        int dc = atlas.dirCount(pitchBand);

        double remYawDeg = Math.toDegrees(yawRad);
        double worldAzimuthDeg = horizDist > 1e-4 ? Math.toDegrees(Math.atan2(dx, dz)) : remYawDeg;
        int spriteDir = quantizeSector(worldAzimuthDeg - remYawDeg, dc, -1, 0.0);
        double planeYawDeg = remYawDeg + spriteDir * (360.0 / dc);
        int planeYawDegKey = Math.floorMod((int) Math.round(planeYawDeg), 360);
        ImpostorModelData.BillboardSprite sprite = clip.sprite(uniquePose, pitchBand, spriteDir);

        if (Float.isNaN(cachedScale)) {
            cachedScale = scale;
            cachedDepthRelief = config.getDepthRelief();
            cachedDynamicLighting = config.isDynamicLighting();
            cachedGroundShadow = config.isGroundShadow();
            cachedAntiClipMask = computeAntiClipMask(config);
        }
        int anchorInterp = cadence.resolveIntervalTicks(lodIdx, config);
        float planeYawRad = (float) Math.toRadians(planeYawDegKey);
        float planePitchRad = (float) Math.toRadians(model.pitchAngleDeg(pitchBand));
        ObstacleSnapshot env = config.isAntiClipEnabled()
                ? scanNearbyObstacles(world, anchorX, anchorY, anchorZ, scale)
                : ObstacleSnapshot.NONE;
        int seeThroughMask = computeViewerSeeThroughMask(
                world, viewer.x(), viewer.y(), viewer.z(), viewer.eyeHeight(),
                anchorX, anchorY, anchorZ, pitchBand, planeYawDegKey, env, config
        );
        spawnFor(
                viewer.uuid(), atlas, anchorX, anchorY, anchorZ, sprite, planeYawRad, planePitchRad,
                light, seeThroughMask, config, anchorInterp, speechNow, activeSpeechY
        );
        ViewerState vs = new ViewerState(
                viewer.uuid(), lodIdx, pitchBand, spriteDir, planeYawDegKey, light.lightKey(), seeThroughMask,
                worldAzimuthDeg, sprite, maxQuads, clip.name(), uniquePose, serverTick, anchorInterp
        );
        viewers.put(viewer.uuid(), vs);
    }

    private Object[] getOrBuildSpritePackets(
            ImpostorModelData.LodAtlas atlas,
            ImpostorModelData.Clip clip,
            int uniquePose,
            int pitchBand,
            int spriteDir,
            int planeYawDegKey,
            ImpostorModelData.BillboardSprite sprite,
            WorldLight light,
            int seeThroughMask,
            ImpostorRenderConfig config
    ) {
        long key = (((long) (seeThroughMask & 0x1F)) << 46)
                | (((long) (light.lightKey() & 0x3F)) << 40)
                | (((long) (atlas.lodIndex() & 0x3)) << 38)
                | (((long) (clip.clipId() & 0x3F)) << 32)
                | (((long) (uniquePose & 0x3FF)) << 22)
                | (((long) (pitchBand & 0x7)) << 18)
                | (((long) (spriteDir & 0x1F)) << 10)
                | ((long) (planeYawDegKey & 0x1FF));
        synchronized (spritePacketCache) {
            Object[] cached = spritePacketCache.get(key);
            if (cached != null) {
                return cached;
            }
        }

        float scale = config.getScale();
        float depthRelief = config.getDepthRelief();
        boolean dynamicLighting = config.isDynamicLighting();
        int gridW = atlas.gridW();
        float pixelSize = atlas.pixelSize();

        float planeYawRad = (float) Math.toRadians(planeYawDegKey);
        float planePitchRad = (float) Math.toRadians(model.pitchAngleDeg(pitchBand));
        float[] qPlane = computePlaneQuat(planeYawRad, planePitchRad);

        double ct = Math.cos(planeYawRad), st = Math.sin(planeYawRad);
        double ca = Math.cos(planePitchRad), sa = Math.sin(planePitchRad);
        float pivotWorldY = pivotY * scale;

        int n = sprite.quadCount();
        byte[] packed = sprite.packedQuads();
        float xOrigin = -0.5f * gridW * pixelSize;
        float yOrigin = yOriginMeters;
        float pad = 0.0022f * scale;

        Object[] built = new Object[n];
        for (int q = 0; q < n; q++) {
            int off = q * ImpostorModelData.QUAD_STRIDE_BYTES;
            float lx0 = (xOrigin + (packed[off] & 0xFF) * pixelSize) * scale - pad;
            float ly0 = (yOrigin + (packed[off + 1] & 0xFF) * pixelSize) * scale - pad;
            float lx1 = (xOrigin + (packed[off + 2] & 0xFF) * pixelSize) * scale + pad;
            float ly1 = (yOrigin + (packed[off + 3] & 0xFF) * pixelSize) * scale + pad;
            float w = lx1 - lx0;
            float h = ly1 - ly0;

            int df = packed[off + 7] & 0xFF;
            boolean emissive = (df & ImpostorModelData.FLAG_EMISSIVE) != 0;
            double depthM = depthRelief > 1e-4f
                    ? decodeDepthMeters(df, maxDepthMeters, depthRelief) * scale
                    : 0.0;

            double tlx = lx0 + 0.4 * w;
            double tly = ly0;
            double tlz = depthM + 0.00004 * q;

            float tx = (float) (ct * tlx - st * sa * tly + st * ca * tlz);
            float ty = (float) (pivotWorldY + ca * tly + sa * tlz);
            float tz = (float) (-st * tlx - ct * sa * tly + ct * ca * tlz);

            float midLx = 0.5f * (lx0 + lx1);
            float midLy = 0.5f * (ly0 + ly1);
            QuadPart part = classifyPart(midLx, (float) (pivotWorldY + ca * midLy), emissive, scale);
            boolean seeThrough = isPartSeeThrough(part, seeThroughMask);

            int r = packed[off + 4] & 0xFF;
            int g = packed[off + 5] & 0xFF;
            int b = packed[off + 6] & 0xFF;
            int argb = modulateRgb(r, g, b, emissive, light);
            int brightness = resolveQuadBrightness(emissive, dynamicLighting, light);

            built[q] = backend.createQuadUpdateMetaPacket(
                    quadEntityIds[q],
                    tx, ty, tz,
                    8.0f * w, 4.0f * h, 1.0f,
                    qPlane[0], qPlane[1], qPlane[2], qPlane[3],
                    argb,
                    brightness,
                    seeThrough
            );
        }

        synchronized (spritePacketCache) {
            spritePacketCache.put(key, built);
        }
        return built;
    }

    private void spawnFor(
            UUID viewerId,
            ImpostorModelData.LodAtlas atlas,
            double spawnX,
            double spawnY,
            double spawnZ,
            ImpostorModelData.BillboardSprite sprite,
            float planeYawRad,
            float planePitchRad,
            WorldLight light,
            int seeThroughMask,
            ImpostorRenderConfig config,
            int anchorInterpTicks,
            @Nullable Component speechNow,
            float speechY
    ) {
        float scale = config.getScale();
        float depthRelief = config.getDepthRelief();
        boolean dynamicLighting = config.isDynamicLighting();
        int gridW = atlas.gridW();
        float pixelSize = atlas.pixelSize();

        List<Object> packets = new ArrayList<>(maxQuads * 2 + 6);
        packets.add(backend.createSpawnTextDisplayPacket(anchorEntityId, anchorUuid, spawnX, spawnY, spawnZ));
        packets.add(buildAnchorMetaPacket(config, anchorInterpTicks));

        packets.add(backend.createSpawnTextDisplayPacket(speechEntityId, speechUuid, spawnX, spawnY, spawnZ));
        packets.add(buildSpeechMetaPacket(speechNow, scale, speechY));

        float[] qPlane = computePlaneQuat(planeYawRad, planePitchRad);
        double ct = Math.cos(planeYawRad), st = Math.sin(planeYawRad);
        double ca = Math.cos(planePitchRad), sa = Math.sin(planePitchRad);
        float pivotWorldY = pivotY * scale;

        int activeCount = sprite.quadCount();
        byte[] packed = sprite.packedQuads();
        float xOrigin = -0.5f * gridW * pixelSize;
        float yOrigin = yOriginMeters;
        float pad = 0.0022f * scale;

        for (int q = 0; q < maxQuads; q++) {
            packets.add(backend.createSpawnTextDisplayPacket(quadEntityIds[q], quadUuids[q], spawnX, spawnY, spawnZ));

            if (q < activeCount) {
                int off = q * ImpostorModelData.QUAD_STRIDE_BYTES;
                float lx0 = (xOrigin + (packed[off] & 0xFF) * pixelSize) * scale - pad;
                float ly0 = (yOrigin + (packed[off + 1] & 0xFF) * pixelSize) * scale - pad;
                float lx1 = (xOrigin + (packed[off + 2] & 0xFF) * pixelSize) * scale + pad;
                float ly1 = (yOrigin + (packed[off + 3] & 0xFF) * pixelSize) * scale + pad;
                float w = lx1 - lx0;
                float h = ly1 - ly0;

                int df = packed[off + 7] & 0xFF;
                boolean emissive = (df & ImpostorModelData.FLAG_EMISSIVE) != 0;
                double depthM = depthRelief > 1e-4f
                        ? decodeDepthMeters(df, maxDepthMeters, depthRelief) * scale
                        : 0.0;

                double tlx = lx0 + 0.4 * w;
                double tly = ly0;
                double tlz = depthM + 0.00004 * q;

                float tx = (float) (ct * tlx - st * sa * tly + st * ca * tlz);
                float ty = (float) (pivotWorldY + ca * tly + sa * tlz);
                float tz = (float) (-st * tlx - ct * sa * tly + ct * ca * tlz);

                float midLx = 0.5f * (lx0 + lx1);
                float midLy = 0.5f * (ly0 + ly1);
                QuadPart part = classifyPart(midLx, (float) (pivotWorldY + ca * midLy), emissive, scale);
                boolean seeThrough = isPartSeeThrough(part, seeThroughMask);

                int r = packed[off + 4] & 0xFF;
                int g = packed[off + 5] & 0xFF;
                int b = packed[off + 6] & 0xFF;
                int argb = modulateRgb(r, g, b, emissive, light);
                int brightness = resolveQuadBrightness(emissive, dynamicLighting, light);

                packets.add(backend.createQuadSpawnMetaPacket(
                        quadEntityIds[q], 1.0f, SPACE_COMPONENT, true,
                        tx, ty, tz,
                        8.0f * w, 4.0f * h, 1.0f,
                        qPlane[0], qPlane[1], qPlane[2], qPlane[3],
                        argb, brightness, seeThrough
                ));
            } else {
                packets.add(backend.createQuadSpawnMetaPacket(
                        quadEntityIds[q], 1.0f, SPACE_COMPONENT, false,
                        0f, 0f, 0f,
                        0f, 0f, 0f,
                        0f, 0f, 0f, 1f,
                        0, WORLD_LIGHTING, false
                ));
            }
        }
        packets.add(passengersPacket);
        backend.sendBundle(viewerId, packets);
    }

    private Object buildAnchorMetaPacket(ImpostorRenderConfig config, int interpTicks) {
        float scale = config.getScale();
        boolean groundShadow = config.isGroundShadow();
        return backend.createAnchorMetaPacket(
                anchorEntityId,
                interpTicks,
                groundShadow ? 0.52f * scale : 0.0f,
                groundShadow ? 0.65f : 0.0f,
                0.0f,
                0.0f,
                1.0f
        );
    }

    private Object buildSpeechMetaPacket(@Nullable Component text, float scale, float speechY) {
        if (text == null) {
            return backend.createSpeechMetaPacket(
                    speechEntityId, null, speechY * scale, 0.0f, 0, 0.6f, false
            );
        }
        float s = Math.max(0.65f, Math.min(1.4f, 0.85f * scale));
        return backend.createSpeechMetaPacket(
                speechEntityId, text, speechY * scale, s, SPEECH_BG_ARGB, 0.6f, true
        );
    }

    private static @Nullable ImpostorModelData.Clip resolveClip(ImpostorModelData.LodAtlas atlas, String clipName) {
        ImpostorModelData.Clip c = atlas.clip(clipName);
        if (c != null) return c;
        c = atlas.clip("idle");
        if (c != null) return c;
        return atlas.clips().isEmpty() ? null : atlas.clips().values().iterator().next();
    }

    public static float[] computePlaneQuat(float planeYawRad, float planePitchRad) {
        double cy = Math.cos(planeYawRad * 0.5);
        double sy = Math.sin(planeYawRad * 0.5);
        double cx = Math.cos(-planePitchRad * 0.5);
        double sx = Math.sin(-planePitchRad * 0.5);
        return new float[]{
                (float) (cy * sx),
                (float) (sy * cx),
                (float) (-sy * sx),
                (float) (cy * cx)
        };
    }

    public static float decodeDepthMeters(int depthAndFlags, float maxDepthMeters, float depthRelief) {
        int raw = depthAndFlags & 0x7F;
        return ((raw - ImpostorModelData.DEPTH_OFFSET) / 63.0f) * maxDepthMeters * depthRelief;
    }

    private int chooseLod(int currentLod, double dist, int forcedLod, ImpostorRenderConfig config) {
        int maxLod = lodCount - 1;
        if (maxLod == 0) return 0;
        if (forcedLod >= 0) return Math.min(forcedLod, maxLod);
        double d1 = config.getLod1Distance();
        double d2 = config.getLod2Distance();
        double h = config.getLodHysteresis();

        if (currentLod < 0) {
            if (dist <= d1) return 0;
            if (dist <= d2 || maxLod < 2) return Math.min(1, maxLod);
            return 2;
        }
        if (currentLod == 0) {
            if (dist > d2 + h && maxLod >= 2) return 2;
            if (dist > d1 + h) return 1;
            return 0;
        }
        if (currentLod == 1) {
            if (dist < d1 - h) return 0;
            if (dist > d2 + h && maxLod >= 2) return 2;
            return 1;
        }
        if (dist < d1 - h) return 0;
        if (dist < d2 - h) return 1;
        return maxLod;
    }

    private int choosePitchBand(int currentBand, double elevDeg) {
        int count = model.pitchBandCount();
        if (count <= 1) return 0;
        if (currentBand < 0 || currentBand >= count) {
            int best = 0;
            double bestDiff = Math.abs(elevDeg - model.pitchAngleDeg(0));
            for (int i = 1; i < count; i++) {
                double diff = Math.abs(elevDeg - model.pitchAngleDeg(i));
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = i;
                }
            }
            return best;
        }
        int band = currentBand;
        while (band + 1 < count) {
            double mid = 0.5 * (model.pitchAngleDeg(band) + model.pitchAngleDeg(band + 1));
            if (elevDeg > mid + PITCH_HYSTERESIS_DEG) {
                band++;
            } else {
                break;
            }
        }
        while (band > 0) {
            double mid = 0.5 * (model.pitchAngleDeg(band - 1) + model.pitchAngleDeg(band));
            if (elevDeg < mid - PITCH_HYSTERESIS_DEG) {
                band--;
            } else {
                break;
            }
        }
        return band;
    }

    private static int sampleFrameIndex(ImpostorModelData.Clip clip, float animTimeSeconds) {
        int raw = (int) Math.floor(animTimeSeconds * clip.fps());
        if (clip.looping()) {
            return Math.floorMod(raw, clip.frameCount());
        }
        return Math.max(0, Math.min(clip.frameCount() - 1, raw));
    }

    private static int quantizeSector(double angleDeg, int dirCount, int currentSector, double hysteresisFraction) {
        double norm = ((angleDeg % 360.0) + 360.0) % 360.0;
        double sectorSpan = 360.0 / dirCount;
        if (currentSector >= 0 && currentSector < dirCount && hysteresisFraction > 0.0) {
            double centerDeg = currentSector * sectorSpan;
            double diff = Math.abs(wrapDeg(norm - centerDeg));
            if (diff <= sectorSpan * (0.5 + hysteresisFraction)) {
                return currentSector;
            }
        }
        int sector = (int) Math.round(norm / sectorSpan);
        return Math.floorMod(sector, dirCount);
    }

    private static double wrapDeg(double deg) {
        double r = deg % 360.0;
        if (r > 180.0) r -= 360.0;
        if (r < -180.0) r += 360.0;
        return r;
    }

    private static double distSq(double x0, double y0, double z0, double x1, double y1, double z1) {
        double dx = x0 - x1;
        double dy = y0 - y1;
        double dz = z0 - z1;
        return dx * dx + dy * dy + dz * dz;
    }
}
