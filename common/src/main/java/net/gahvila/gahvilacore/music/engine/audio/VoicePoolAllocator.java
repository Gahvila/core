package net.gahvila.gahvilacore.music.engine.audio;

import net.gahvila.gahvilacore.music.engine.gmus.GmusInstrument;
import net.gahvila.gahvilacore.music.engine.gmus.GmusRole;
import net.gahvila.gahvilacore.music.engine.gmus.SpatialPosition3D;
import net.gahvila.gahvilacore.music.engine.player.AudioListener;
import net.gahvila.gahvilacore.music.engine.player.SoundCategory;
import net.gahvila.gahvilacore.music.engine.player.emitter.SoundEmitter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-listener voice pool allocator, choke-group handler, scheduled note-off manager,
 * and OpenAL voice-budget governor for GMUS v1 playback.
 * <p>
 * Keeps active simultaneous voices safely below OpenAL's ~247 static-voice ceiling
 * by shedding lowest-priority voices (pads/reverb/ghosts) while protecting vocals, leads,
 * and core percussion, and maps notes cleanly onto zero-byte {@code .v0..v(N-1)} sound aliases
 * so individual notes can be stopped at exact {@code durationUs} without collateral damage.
 */
public final class VoicePoolAllocator {

    public static final int DEFAULT_MAX_ACTIVE_VOICES = 210;
    private static final float RELEASE_TAIL_GAIN = 0.125f; // ~-18 dB transparent release smoothing
    /**
     * Coalescing window preventing simultaneous notes, stereo L/R pairs (0 ms), Haas pairs (4-15 ms),
     * and layered same-beat hits from self-choking inside a shared choke group.
     */
    private static final long CHOKE_COALESCING_WINDOW_NANOS = 20_000_000L; // 20 ms

    public static final class ActiveVoice {
        public int streamId;
        public final int trackId;
        public final int chokeGroup;
        public final int priority;
        public final String poolBaseKey;
        public final int poolSlot;
        public final String soundEvent;
        public final long startedAtNanos;
        public final long stopAtNanos;       // 0 = natural decay (no explicit StopSound)
        public final long naturalEndNanos;   // Pitch- & zone-aware natural .ogg completion time
        public final long estimatedEndNanos; // min(stopAtNanos, naturalEndNanos) for voice-budget pruning
        public final @Nullable String releaseSoundEvent;
        public final float releasePitch;
        public final float releaseVolume;
        public final float panning;
        public final @Nullable SpatialPosition3D position3D;
        public final float referenceYawDeg;
        public final boolean noAutoStop;

        ActiveVoice(
                int streamId,
                int trackId,
                int chokeGroup,
                int priority,
                String poolBaseKey,
                int poolSlot,
                String soundEvent,
                long startedAtNanos,
                long stopAtNanos,
                long naturalEndNanos,
                long estimatedEndNanos,
                @Nullable String releaseSoundEvent,
                float releasePitch,
                float releaseVolume,
                float panning,
                @Nullable SpatialPosition3D position3D,
                float referenceYawDeg,
                boolean noAutoStop
        ) {
            this.streamId = streamId;
            this.trackId = trackId;
            this.chokeGroup = chokeGroup;
            this.priority = priority;
            this.poolBaseKey = poolBaseKey;
            this.poolSlot = poolSlot;
            this.soundEvent = soundEvent;
            this.startedAtNanos = startedAtNanos;
            this.stopAtNanos = stopAtNanos;
            this.naturalEndNanos = naturalEndNanos;
            this.estimatedEndNanos = estimatedEndNanos;
            this.releaseSoundEvent = releaseSoundEvent;
            this.releasePitch = releasePitch;
            this.releaseVolume = releaseVolume;
            this.panning = panning;
            this.position3D = position3D;
            this.referenceYawDeg = referenceYawDeg;
            this.noAutoStop = noAutoStop;
        }
    }

    public record AllocationResult(
            boolean admitted,
            int poolSlot,
            @NotNull List<String> soundsToStopFirst
    ) {}

    private static final class ListenerState {
        final List<ActiveVoice> activeVoices = new ArrayList<>(64);
        final Map<String, Integer> roundRobinCursors = new HashMap<>();
        long earliestStopAtNanos = Long.MAX_VALUE;
        long earliestEndAtNanos = Long.MAX_VALUE;
        boolean deadlinesDirty = false;
    }

    private static void swapRemove(List<ActiveVoice> list, int index) {
        int last = list.size() - 1;
        if (index != last) {
            list.set(index, list.get(last));
        }
        list.remove(last);
    }

    private final int maxActiveVoices;
    private final Map<UUID, ListenerState> states = new ConcurrentHashMap<>();

    public VoicePoolAllocator() {
        this(DEFAULT_MAX_ACTIVE_VOICES);
    }

    public VoicePoolAllocator(int maxActiveVoices) {
        this.maxActiveVoices = Math.max(32, maxActiveVoices);
    }

    /**
     * Evaluates choke groups, OpenAL voice budget, and voice-pool slot selection BEFORE a note is played.
     * Caller should stop any returned {@code soundsToStopFirst}, dispatch the new sound, then call {@link #registerVoice}.
     */
    @NotNull
    public AllocationResult prepareNote(
            @NotNull UUID listenerUuid,
            int streamId,
            int chokeGroup,
            int priority,
            @NotNull String poolBaseKey,
            int poolSize,
            long nowNanos
    ) {
        ListenerState state = states.computeIfAbsent(listenerUuid, u -> new ListenerState());
        synchronized (state) {
            pruneExpired(state, nowNanos);

            List<String> toStop = null;

            // 1. Choke group: silence earlier active voices in the same (streamId, chokeGroup),
            //    skipping simultaneous/Haas-paired onsets within CHOKE_COALESCING_WINDOW_NANOS.
            if (chokeGroup > 0) {
                for (int i = state.activeVoices.size() - 1; i >= 0; i--) {
                    ActiveVoice v = state.activeVoices.get(i);
                    if (v.streamId == streamId
                            && v.chokeGroup == chokeGroup
                            && !v.noAutoStop
                            && (nowNanos - v.startedAtNanos) >= CHOKE_COALESCING_WINDOW_NANOS) {
                        swapRemove(state.activeVoices, i);
                        state.deadlinesDirty = true;
                        if (!isSoundStillActive(state, v.soundEvent)) {
                            if (toStop == null) toStop = new ArrayList<>(4);
                            toStop.add(v.soundEvent);
                        }
                    }
                }
            }

            // 2. OpenAL voice budget check
            if (state.activeVoices.size() >= maxActiveVoices) {
                int victimIdx = findLowestPriorityVoice(state);
                if (victimIdx >= 0) {
                    ActiveVoice victim = state.activeVoices.get(victimIdx);
                    if (priority <= victim.priority) {
                        // Incoming note is lower or equal priority than everything playing -> shed gracefully
                        return new AllocationResult(false, -1, toStop != null ? toStop : List.of());
                    }
                    swapRemove(state.activeVoices, victimIdx);
                    state.deadlinesDirty = true;
                    if (!victim.noAutoStop && !isSoundStillActive(state, victim.soundEvent)) {
                        if (toStop == null) toStop = new ArrayList<>(4);
                        toStop.add(victim.soundEvent);
                    }
                }
            }

            // 3. Voice-pool slot selection
            int chosenSlot = -1;
            if (poolSize > 0) {
                int cursor = state.roundRobinCursors.getOrDefault(poolBaseKey, 0);
                // First try to find a completely free slot starting from round-robin cursor
                for (int offset = 0; offset < poolSize; offset++) {
                    int candidate = (cursor + offset) % poolSize;
                    if (!isSlotInUse(state, poolBaseKey, candidate)) {
                        chosenSlot = candidate;
                        break;
                    }
                }
                if (chosenSlot == -1) {
                    // All slots in use -> prefer reusing a natural-decay one-shot slot (stopAtNanos == 0)
                    // over stealing an actively gated sustained slot; among ties pick lowest priority / oldest.
                    int stealVoiceIdx = -1;
                    ActiveVoice oldest = null;
                    for (int i = 0; i < state.activeVoices.size(); i++) {
                        ActiveVoice v = state.activeVoices.get(i);
                        if (v.poolSlot >= 0 && v.poolBaseKey.equals(poolBaseKey)) {
                            boolean vGated = v.stopAtNanos > 0;
                            boolean oldestGated = oldest != null && oldest.stopAtNanos > 0;
                            if (oldest == null
                                    || (!vGated && oldestGated)
                                    || (vGated == oldestGated && (v.priority < oldest.priority
                                        || (v.priority == oldest.priority && v.startedAtNanos < oldest.startedAtNanos)))) {
                                oldest = v;
                                stealVoiceIdx = i;
                            }
                        }
                    }
                    if (oldest != null && stealVoiceIdx >= 0) {
                        chosenSlot = oldest.poolSlot;
                        swapRemove(state.activeVoices, stealVoiceIdx);
                        state.deadlinesDirty = true;
                        // Only send StopSound when stealing an actively gated sustained voice (stopAtNanos > 0).
                        // Natural-decay one-shots (stopAtNanos == 0) layer cleanly in OpenAL with zero StopSound needed!
                        if (oldest.stopAtNanos > 0 && !oldest.noAutoStop && !isSoundStillActive(state, oldest.soundEvent)) {
                            if (toStop == null) toStop = new ArrayList<>(4);
                            toStop.add(oldest.soundEvent);
                        }
                    } else {
                        chosenSlot = cursor % poolSize;
                    }
                }
                state.roundRobinCursors.put(poolBaseKey, (chosenSlot + 1) % poolSize);
            }

            return new AllocationResult(true, chosenSlot, toStop != null ? toStop : List.of());
        }
    }

    public void registerVoice(
            @NotNull UUID listenerUuid,
            int streamId,
            int trackId,
            int chokeGroup,
            int priority,
            @NotNull InstrumentsPack.ResolvedGmusVoice resolved,
            int poolSlot,
            long startedAtNanos,
            long stopAtNanos,
            @NotNull GmusInstrument inst,
            float playedVolume,
            float panning,
            boolean noAutoStop
    ) {
        registerVoice(listenerUuid, streamId, trackId, chokeGroup, priority, resolved, poolSlot,
                startedAtNanos, stopAtNanos, inst, playedVolume, panning, null, 0.0f, noAutoStop);
    }

    public void registerVoice(
            @NotNull UUID listenerUuid,
            int streamId,
            int trackId,
            int chokeGroup,
            int priority,
            @NotNull InstrumentsPack.ResolvedGmusVoice resolved,
            int poolSlot,
            long startedAtNanos,
            long stopAtNanos,
            @NotNull GmusInstrument inst,
            float playedVolume,
            float panning,
            @Nullable SpatialPosition3D position3D,
            float referenceYawDeg,
            boolean noAutoStop
    ) {
        ListenerState state = states.computeIfAbsent(listenerUuid, u -> new ListenerState());
        long naturalDurNanos = estimateNaturalDecayNanos(resolved, inst);
        long naturalEndNanos = startedAtNanos + naturalDurNanos;
        boolean knownShortNoteblock = isKnownShortNoteblock(resolved.poolBaseKey());
        // Only suppress explicit StopSound when a known short noteblock sample naturally finishes
        // strictly before stopAtNanos. For arbitrary/long vanilla SFX (portal, beacon, conduit, breeze,
        // thunder, etc.), ALWAYS honor explicit durationUs gating and keep naturalEndNanos >= stopAtNanos.
        long effectiveStopAtNanos;
        if (noAutoStop || stopAtNanos <= 0L) {
            effectiveStopAtNanos = 0L;
        } else if (knownShortNoteblock && stopAtNanos >= naturalEndNanos) {
            effectiveStopAtNanos = 0L;
        } else {
            effectiveStopAtNanos = stopAtNanos;
            if (!knownShortNoteblock && stopAtNanos > naturalEndNanos) {
                naturalEndNanos = stopAtNanos;
            }
        }
        long estimatedEnd = effectiveStopAtNanos > 0
                ? Math.min(effectiveStopAtNanos, naturalEndNanos)
                : naturalEndNanos;
        float relVol = resolved.releaseSoundEvent() != null ? playedVolume * RELEASE_TAIL_GAIN : 0.0f;

        ActiveVoice voice = new ActiveVoice(
                streamId,
                trackId,
                chokeGroup,
                priority,
                resolved.poolBaseKey(),
                resolved.usedVoicePool() ? poolSlot : -1,
                resolved.soundEvent(),
                startedAtNanos,
                effectiveStopAtNanos,
                naturalEndNanos,
                estimatedEnd,
                resolved.releaseSoundEvent(),
                resolved.releasePitch(),
                relVol,
                panning,
                position3D,
                referenceYawDeg,
                noAutoStop
        );
        synchronized (state) {
            state.activeVoices.add(voice);
            if (effectiveStopAtNanos > 0 && effectiveStopAtNanos < state.earliestStopAtNanos) {
                state.earliestStopAtNanos = effectiveStopAtNanos;
            }
            if (estimatedEnd < state.earliestEndAtNanos) {
                state.earliestEndAtNanos = estimatedEnd;
            }
        }
    }

    /**
     * Processes all voices whose scheduled {@code stopAtNanos} deadline has arrived,
     * issuing collision-safe {@code stopSound} packets and optional soft release tail samples.
     */
    public void drainDueStops(
            long nowNanos,
            int streamId,
            @NotNull Map<UUID, AudioListener> listeners,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        for (Map.Entry<UUID, ListenerState> entry : states.entrySet()) {
            UUID uuid = entry.getKey();
            ListenerState state = entry.getValue();
            List<ActiveVoice> due = null;

            synchronized (state) {
                if (state.activeVoices.isEmpty()) {
                    state.earliestStopAtNanos = Long.MAX_VALUE;
                    state.earliestEndAtNanos = Long.MAX_VALUE;
                    state.deadlinesDirty = false;
                    continue;
                }
                if (!state.deadlinesDirty && nowNanos < state.earliestEndAtNanos) {
                    continue;
                }
                long nextMinStop = Long.MAX_VALUE;
                long nextMinEnd = Long.MAX_VALUE;
                for (int i = state.activeVoices.size() - 1; i >= 0; i--) {
                    ActiveVoice v = state.activeVoices.get(i);
                    if (v.stopAtNanos > 0 && v.streamId == streamId && v.stopAtNanos <= nowNanos) {
                        swapRemove(state.activeVoices, i);
                        // Only emit StopSound / release tail if the sample has not already finished naturally
                        if (nowNanos <= v.naturalEndNanos + 120_000_000L && !isSoundStillActive(state, v.soundEvent)) {
                            if (due == null) due = new ArrayList<>(4);
                            due.add(v);
                        }
                    } else if (v.estimatedEndNanos <= nowNanos && v.stopAtNanos == 0) {
                        swapRemove(state.activeVoices, i);
                    } else if (v.stopAtNanos > 0 && nowNanos > v.naturalEndNanos + 120_000_000L) {
                        // Sample finished naturally well before its scheduled stopAtNanos; prune to free OpenAL budget
                        swapRemove(state.activeVoices, i);
                    } else {
                        if (v.stopAtNanos > 0 && v.stopAtNanos < nextMinStop) {
                            nextMinStop = v.stopAtNanos;
                        }
                        if (v.estimatedEndNanos < nextMinEnd) {
                            nextMinEnd = v.estimatedEndNanos;
                        }
                    }
                }
                state.earliestStopAtNanos = nextMinStop;
                state.earliestEndAtNanos = nextMinEnd;
                state.deadlinesDirty = false;
            }

            if (due != null) {
                AudioListener listener = listeners.get(uuid);
                if (listener == null) continue;
                for (ActiveVoice v : due) {
                    try {
                        emitter.stopSound(listener, v.soundEvent, category);
                    } catch (Exception ignored) {}
                    if (v.releaseSoundEvent != null && v.releaseVolume > 0.002f) {
                        try {
                            if (v.position3D != null) {
                                emitter.playSound3D(listener, v.releaseSoundEvent, category, v.releaseVolume, v.releasePitch, v.position3D, v.referenceYawDeg, null);
                            } else {
                                emitter.playSound(listener, v.releaseSoundEvent, category, v.releaseVolume, v.releasePitch, v.panning, null);
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
        }
    }

    /**
     * Returns the earliest scheduled {@code stopAtNanos} across all listeners for {@code streamId},
     * or {@link Long#MAX_VALUE} if none are pending.
     */
    public long getNextStopDeadlineNanos(int streamId) {
        long earliest = Long.MAX_VALUE;
        for (ListenerState state : states.values()) {
            synchronized (state) {
                if (!state.deadlinesDirty && state.earliestStopAtNanos >= earliest) {
                    continue;
                }
                for (int i = 0; i < state.activeVoices.size(); i++) {
                    ActiveVoice v = state.activeVoices.get(i);
                    if (v.streamId == streamId && v.stopAtNanos > 0 && v.stopAtNanos < earliest) {
                        earliest = v.stopAtNanos;
                    }
                }
            }
        }
        return earliest;
    }

    public void stopTrack(
            int streamId,
            int trackId,
            @NotNull Map<UUID, AudioListener> listeners,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        stopMatching(streamId, v -> v.trackId == trackId, listeners, emitter, category);
    }

    public void stopChokeGroup(
            int streamId,
            int chokeGroup,
            @NotNull Map<UUID, AudioListener> listeners,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        stopMatching(streamId, v -> v.chokeGroup == chokeGroup, listeners, emitter, category);
    }

    public void stopStream(
            int streamId,
            @NotNull Map<UUID, AudioListener> listeners,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        stopMatching(streamId, v -> true, listeners, emitter, category);
    }

    public void stopListener(
            @NotNull AudioListener listener,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        ListenerState state = states.remove(listener.uuid());
        if (state == null) return;
        Set<String> sounds = new HashSet<>();
        synchronized (state) {
            for (ActiveVoice v : state.activeVoices) {
                sounds.add(v.soundEvent);
            }
            state.activeVoices.clear();
        }
        if (emitter.supportsBlanketStop()) {
            try {
                emitter.stopSound(listener, null, category);
            } catch (Exception ignored) {}
        } else {
            for (String s : sounds) {
                try {
                    emitter.stopSound(listener, s, category);
                } catch (Exception ignored) {}
            }
        }
    }

    public void stopAll(
            @NotNull Map<UUID, AudioListener> listeners,
            @NotNull SoundEmitter emitter,
            @NotNull SoundCategory category
    ) {
        for (AudioListener listener : listeners.values()) {
            stopListener(listener, emitter, category);
        }
        states.clear();
    }

    public void promoteStream(int fromStreamId, int toStreamId) {
        for (ListenerState state : states.values()) {
            synchronized (state) {
                for (ActiveVoice v : state.activeVoices) {
                    if (v.streamId == fromStreamId) {
                        v.streamId = toStreamId;
                        state.deadlinesDirty = true;
                    }
                }
            }
        }
    }

    public void clearAll() {
        states.clear();
    }

    public int getActiveVoiceCount(UUID listenerUuid) {
        ListenerState state = states.get(listenerUuid);
        if (state == null) return 0;
        synchronized (state) {
            return state.activeVoices.size();
        }
    }

    private void stopMatching(
            int streamId,
            java.util.function.Predicate<ActiveVoice> predicate,
            Map<UUID, AudioListener> listeners,
            SoundEmitter emitter,
            SoundCategory category
    ) {
        for (Map.Entry<UUID, ListenerState> entry : states.entrySet()) {
            UUID uuid = entry.getKey();
            ListenerState state = entry.getValue();
            Set<String> toStop = null;
            synchronized (state) {
                for (int i = state.activeVoices.size() - 1; i >= 0; i--) {
                    ActiveVoice v = state.activeVoices.get(i);
                    if (v.streamId == streamId && predicate.test(v)) {
                        swapRemove(state.activeVoices, i);
                        state.deadlinesDirty = true;
                        if (!isSoundStillActive(state, v.soundEvent)) {
                            if (toStop == null) toStop = new HashSet<>();
                            toStop.add(v.soundEvent);
                        }
                    }
                }
            }
            if (toStop != null) {
                AudioListener listener = listeners.get(uuid);
                if (listener == null) continue;
                for (String soundEvent : toStop) {
                    try {
                        emitter.stopSound(listener, soundEvent, category);
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private static void pruneExpired(ListenerState state, long nowNanos) {
        for (int i = state.activeVoices.size() - 1; i >= 0; i--) {
            ActiveVoice v = state.activeVoices.get(i);
            if (v.stopAtNanos == 0 && v.estimatedEndNanos <= nowNanos) {
                swapRemove(state.activeVoices, i);
                state.deadlinesDirty = true;
            } else if (v.stopAtNanos > 0 && nowNanos > v.naturalEndNanos + 120_000_000L) {
                swapRemove(state.activeVoices, i);
                state.deadlinesDirty = true;
            }
        }
    }

    private static boolean isSoundStillActive(ListenerState state, String soundEvent) {
        for (int i = 0; i < state.activeVoices.size(); i++) {
            if (state.activeVoices.get(i).soundEvent.equals(soundEvent)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSlotInUse(ListenerState state, String poolBaseKey, int slot) {
        for (int i = 0; i < state.activeVoices.size(); i++) {
            ActiveVoice v = state.activeVoices.get(i);
            if (v.poolSlot == slot && v.poolBaseKey.equals(poolBaseKey)) {
                return true;
            }
        }
        return false;
    }

    private static int findLowestPriorityVoice(ListenerState state) {
        int bestIdx = -1;
        ActiveVoice best = null;
        for (int i = 0; i < state.activeVoices.size(); i++) {
            ActiveVoice v = state.activeVoices.get(i);
            if (best == null
                    || v.priority < best.priority
                    || (v.priority == best.priority && v.startedAtNanos < best.startedAtNanos)) {
                best = v;
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    private static boolean isKnownShortNoteblock(String poolBaseKey) {
        String k = poolBaseKey.toLowerCase(Locale.ROOT);
        if (k.contains("_sus") || k.contains("_swell")) return false;
        return k.startsWith("minecraft:gmus.") || k.startsWith("minecraft:block.note_block.");
    }

    /**
     * Estimates the real OpenAL playback duration in nanoseconds for a resolved GMUS voice,
     * accounting for the exact Minecraft noteblock sample, sustained {@code _sus} variants,
     * half-octave / extended-octave zone stretching, long vanilla SFX, and OpenAL playback pitch.
     */
    public static long estimateNaturalDecayNanos(
            @NotNull InstrumentsPack.ResolvedGmusVoice resolved,
            @NotNull GmusInstrument inst
    ) {
        String key = resolved.poolBaseKey().toLowerCase(Locale.ROOT);
        float pitch = Math.max(0.5f, resolved.pitch());

        // Time-preserved sustained & swell variants (_sus / _swell) are built to 2.2-3.0s across all zones
        if (key.contains("_sus") || key.contains("_swell")) {
            double durSec = Math.min(3.4, 2.75 / pitch);
            return (long) (durSec * 1_000_000_000.0);
        }

        // Time-normalized baked staccato (.stac ~150ms) and medium wind holds (_med ~480ms) across all zones
        boolean isNoteblock = key.startsWith("minecraft:gmus.") || key.startsWith("minecraft:block.note_block.");
        if (isNoteblock && key.contains(".stac")) {
            double durSec = Math.max(0.05, 0.165 / pitch);
            return (long) (durSec * 1_000_000_000.0);
        }
        if (isNoteblock && key.contains("_med")) {
            double durSec = Math.max(0.15, 0.500 / pitch);
            return (long) (durSec * 1_000_000_000.0);
        }

        // Base native .ogg durations (measured from MC 26.3 vanilla + GahvilaPack assets at pitch=1.0)
        double baseSec;
        if (isNoteblock) {
            if (key.contains("cow_bell")) baseSec = 0.175;
            else if (key.contains("iron_xylophone")) baseSec = 0.590;
            else if (key.contains("xylophone")) baseSec = 0.145;
            else if (key.contains("bell")) baseSec = 0.450;
            else if (key.contains("chime")) baseSec = 0.520;
            else if (key.contains("hat") || key.contains("click")) baseSec = 0.110;
            else if (key.contains("snare")) baseSec = 0.190;
            else if (key.contains("basedrum") || key.contains(".bd")) baseSec = 0.210;
            else if (key.contains("trumpet")) baseSec = 0.330;
            else if (key.contains("bit")) baseSec = 0.385;
            else if (key.contains("didgeridoo")) baseSec = 0.435;
            else if (key.contains("banjo")) baseSec = 0.460;
            else if (key.contains("bass")) baseSec = 0.505;
            else if (key.contains("harp") || key.contains("pling")) baseSec = 0.570;
            else if (key.contains("guitar")) baseSec = 0.575;
            else if (key.contains("flute")) baseSec = 0.620;
            else baseSec = 0.650;
        } else if (key.contains("teto.")) {
            baseSec = 0.900;
        } else if (key.contains("sand.break") || key.contains("shield.block") || key.contains("wood.hit")) {
            baseSec = 0.340;
        } else if (key.contains("attack.sweep") || key.contains("button.click") || key.contains("comparator.click")) {
            baseSec = 0.300;
        } else if (key.contains("breeze.charge") || key.contains("piston.")) {
            baseSec = 0.600;
        } else if (key.contains("fire.extinguish") || key.contains("sculk_sensor.clicking")) {
            baseSec = 1.350;
        } else if (key.contains("breeze.inhale")) {
            baseSec = 1.450;
        } else if (key.contains("wind_burst") || key.contains("firework_rocket.launch") || key.contains("firework_rocket.blast")) {
            baseSec = 1.750;
        } else if (key.contains("amethyst_block.chime")) {
            baseSec = 1.850;
        } else if (key.contains("firework_rocket.twinkle") || key.contains("breeze.whirl")) {
            baseSec = 2.750;
        } else if (key.contains("beacon.activate") || key.contains("beacon.deactivate") || key.contains("conduit.")) {
            baseSec = 3.300;
        } else if (key.contains("portal.") || key.contains("beacon.ambient") || key.contains("thunder") || key.contains("ender_dragon")) {
            baseSec = 6.500;
        } else {
            // Conservative lifetime for arbitrary vanilla SFX so STOP_TRACK / STOP_ALL / durationUs
            // always finds and cleanly silences long Minecraft sounds.
            baseSec = switch (inst.role()) {
                case DRUM -> 1.500;
                case VOCAL -> 1.200;
                case PAD -> 4.000;
                case BASS -> 1.200;
                case SFX -> 6.000;
                case MELODY, HARMONY -> 1.200;
            };
        }

        // Apply exact zone/octave polyphase resampling stretch factor (matching GahvilaPack_GMUS.zip)
        double zoneScale = 1.0;
        double maxClippedSec = isNoteblock ? 3.65 : 16.0;
        if (key.endsWith(".m36")) zoneScale = 8.0;
        else if (key.endsWith(".m24")) zoneScale = 4.0;
        else if (key.endsWith(".m18")) zoneScale = 2.8284;
        else if (key.endsWith(".m12")) zoneScale = 2.0;
        else if (key.endsWith(".m6")) zoneScale = 1.4142;
        else if (key.endsWith(".p6")) zoneScale = 0.7071;
        else if (key.endsWith(".p12")) zoneScale = 0.5;
        else if (key.endsWith(".p18")) zoneScale = 0.3536;
        else if (key.endsWith(".p24")) zoneScale = 0.25;
        else if (key.endsWith(".p36")) zoneScale = 0.125;
        else if (key.endsWith("_-2")) { zoneScale = 16.0; maxClippedSec = 9.0; }
        else if (key.endsWith("_-1")) { zoneScale = 4.0; maxClippedSec = 3.5; }
        else if (key.endsWith("_1")) zoneScale = 0.25;
        else if (key.endsWith("_2")) zoneScale = 0.0625;

        double sampleSec = Math.min(maxClippedSec, baseSec * zoneScale);
        double playedSec = Math.max(0.035, sampleSec / pitch);
        return (long) (playedSec * 1_000_000_000.0);
    }
}
