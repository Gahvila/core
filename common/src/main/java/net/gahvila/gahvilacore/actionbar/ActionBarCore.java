package net.gahvila.gahvilacore.actionbar;

import net.kyori.adventure.text.Component;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Shared per-player ActionBar scheduler and compositor supporting priority layers,
 * GahvilaPack dual-line stacking, minimum-read-time gating for equal-priority transient bars,
 * and automatic keep-alive / expiration recovery.
 */
public final class ActionBarCore {

    public static final long KEEP_ALIVE_MS = 1000L;
    public static final long MIN_READ_TIME_MS = 1200L;
    private static final long EXPLICIT_CLEAR_WINDOW_MS = 2600L;

    public record SlotSnapshot(
            String channelId,
            ActionBarScope scope,
            ActionBarPriority priority,
            long remainingMs,
            boolean exclusive,
            Component content,
            @Nullable Component subtitle
    ) {
    }

    private static final class SlotEntry {
        final String channelId;
        ActionBarScope scope;
        ActionBarPriority priority;
        Component content;
        @Nullable Component subtitle;
        long updatedAtMs;
        long expiresAtMs;
        boolean exclusive;

        SlotEntry(
                String channelId,
                ActionBarScope scope,
                ActionBarPriority priority,
                Component content,
                @Nullable Component subtitle,
                long updatedAtMs,
                long expiresAtMs,
                boolean exclusive
        ) {
            this.channelId = channelId;
            this.scope = scope;
            this.priority = priority;
            this.content = content;
            this.subtitle = subtitle;
            this.updatedAtMs = updatedAtMs;
            this.expiresAtMs = expiresAtMs;
            this.exclusive = exclusive;
        }
    }

    private static final class PlayerState {
        final Map<String, SlotEntry> slots = new HashMap<>();
        @Nullable Component lastRendered;
        long lastSentAtMs;
        @Nullable String activeHoldChannel;
        long activeHoldUntilMs;
    }

    private static final Comparator<SlotEntry> SLOT_ORDER = (a, b) -> {
        int cmp = Integer.compare(b.priority.weight(), a.priority.weight());
        if (cmp != 0) {
            return cmp;
        }
        cmp = Long.compare(b.updatedAtMs, a.updatedAtMs);
        if (cmp != 0) {
            return cmp;
        }
        return a.channelId.compareTo(b.channelId);
    };

    private final Predicate<UUID> dualLineSupportChecker;
    private final BiConsumer<UUID, Component> sender;
    private final ConcurrentHashMap<UUID, PlayerState> states = new ConcurrentHashMap<>();

    public ActionBarCore(
            Predicate<UUID> dualLineSupportChecker,
            BiConsumer<UUID, Component> sender
    ) {
        this.dualLineSupportChecker = dualLineSupportChecker != null ? dualLineSupportChecker : uuid -> false;
        this.sender = sender != null ? sender : (uuid, comp) -> {};
    }

    public boolean isEmpty() {
        return states.isEmpty();
    }

    public void set(
            UUID playerId,
            String channelId,
            ActionBarScope scope,
            ActionBarPriority priority,
            Component content,
            @Nullable Component subtitle,
            long durationMs,
            boolean exclusive
    ) {
        if (playerId == null || channelId == null || channelId.isEmpty()) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        long expiresAtMs = durationMs > 0L ? (nowMs + durationMs) : 0L;
        ActionBarScope effScope = scope != null ? scope : ActionBarScope.BACKEND;
        ActionBarPriority effPrio = priority != null ? priority : ActionBarPriority.NORMAL;
        Component effContent = content != null ? content : Component.empty();

        PlayerState state = states.computeIfAbsent(playerId, ignored -> new PlayerState());
        Component toSend;
        synchronized (state) {
            SlotEntry existing = state.slots.get(channelId);
            if (existing != null) {
                existing.scope = effScope;
                existing.priority = effPrio;
                existing.content = effContent;
                existing.subtitle = subtitle;
                existing.updatedAtMs = nowMs;
                existing.expiresAtMs = expiresAtMs;
                existing.exclusive = exclusive;
            } else {
                state.slots.put(channelId, new SlotEntry(
                        channelId, effScope, effPrio, effContent, subtitle, nowMs, expiresAtMs, exclusive
                ));
            }
            toSend = evaluateLocked(playerId, state, nowMs, false);
        }
        if (toSend != null) {
            sender.accept(playerId, toSend);
        }
    }

    public void clear(UUID playerId, String channelId) {
        if (playerId == null || channelId == null || channelId.isEmpty()) {
            return;
        }
        PlayerState state = states.get(playerId);
        if (state == null) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        Component toSend;
        boolean removeState;
        synchronized (state) {
            if (state.slots.remove(channelId) == null) {
                return;
            }
            if (channelId.equals(state.activeHoldChannel)) {
                state.activeHoldChannel = null;
                state.activeHoldUntilMs = 0L;
            }
            toSend = evaluateLocked(playerId, state, nowMs, true);
            removeState = state.slots.isEmpty() && state.lastRendered == null;
        }
        if (toSend != null) {
            sender.accept(playerId, toSend);
        }
        if (removeState) {
            states.remove(playerId, state);
        }
    }

    public void clearScope(UUID playerId, ActionBarScope scope) {
        if (playerId == null || scope == null) {
            return;
        }
        PlayerState state = states.get(playerId);
        if (state == null) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        Component toSend = null;
        boolean removeState;
        synchronized (state) {
            boolean removedAny = false;
            Iterator<Map.Entry<String, SlotEntry>> it = state.slots.entrySet().iterator();
            while (it.hasNext()) {
                SlotEntry entry = it.next().getValue();
                if (entry.scope == scope) {
                    if (entry.channelId.equals(state.activeHoldChannel)) {
                        state.activeHoldChannel = null;
                        state.activeHoldUntilMs = 0L;
                    }
                    it.remove();
                    removedAny = true;
                }
            }
            if (!removedAny) {
                return;
            }
            toSend = evaluateLocked(playerId, state, nowMs, true);
            removeState = state.slots.isEmpty() && state.lastRendered == null;
        }
        if (toSend != null) {
            sender.accept(playerId, toSend);
        }
        if (removeState) {
            states.remove(playerId, state);
        }
    }

    public void clearAll(UUID playerId) {
        if (playerId == null) {
            return;
        }
        PlayerState state = states.get(playerId);
        if (state == null) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        Component toSend;
        synchronized (state) {
            state.slots.clear();
            state.activeHoldChannel = null;
            state.activeHoldUntilMs = 0L;
            toSend = evaluateLocked(playerId, state, nowMs, true);
        }
        states.remove(playerId, state);
        if (toSend != null) {
            sender.accept(playerId, toSend);
        }
    }

    public void removePlayer(UUID playerId) {
        if (playerId != null) {
            states.remove(playerId);
        }
    }

    /**
     * Drains all active non-expired slots for {@code playerId} (used when handing off
     * pre-connect standalone backend slots to the Velocity proxy compositor).
     */
    public List<SlotSnapshot> drainLocalSlots(UUID playerId) {
        if (playerId == null) {
            return List.of();
        }
        PlayerState state = states.remove(playerId);
        if (state == null) {
            return List.of();
        }
        long nowMs = System.currentTimeMillis();
        List<SlotSnapshot> list = new ArrayList<>();
        synchronized (state) {
            for (SlotEntry entry : state.slots.values()) {
                if (entry.expiresAtMs > 0L && nowMs >= entry.expiresAtMs) {
                    continue;
                }
                long remaining = entry.expiresAtMs > 0L ? Math.max(1L, entry.expiresAtMs - nowMs) : 0L;
                list.add(new SlotSnapshot(
                        entry.channelId,
                        entry.scope,
                        entry.priority,
                        remaining,
                        entry.exclusive,
                        entry.content,
                        entry.subtitle
                ));
            }
            state.slots.clear();
            state.lastRendered = null;
        }
        return list;
    }

    /**
     * Prunes expired slots, rotates queued equal-priority transient bars past their minimum read window,
     * and dispatches keep-alive refreshes.
     */
    public void tick(long nowMs) {
        if (states.isEmpty()) {
            return;
        }
        for (Map.Entry<UUID, PlayerState> entry : states.entrySet()) {
            UUID playerId = entry.getKey();
            PlayerState state = entry.getValue();
            Component toSend;
            boolean removeState;
            synchronized (state) {
                toSend = evaluateLocked(playerId, state, nowMs, false);
                removeState = state.slots.isEmpty() && state.lastRendered == null;
            }
            if (toSend != null) {
                sender.accept(playerId, toSend);
            }
            if (removeState) {
                states.remove(playerId, state);
            }
        }
    }

    private @Nullable Component evaluateLocked(
            UUID playerId,
            PlayerState state,
            long nowMs,
            boolean forceClearWhenEmpty
    ) {
        Iterator<Map.Entry<String, SlotEntry>> it = state.slots.entrySet().iterator();
        while (it.hasNext()) {
            SlotEntry e = it.next().getValue();
            if (e.expiresAtMs > 0L && nowMs >= e.expiresAtMs) {
                if (e.channelId.equals(state.activeHoldChannel)) {
                    state.activeHoldChannel = null;
                    state.activeHoldUntilMs = 0L;
                }
                it.remove();
            }
        }

        if (state.slots.isEmpty()) {
            state.activeHoldChannel = null;
            state.activeHoldUntilMs = 0L;
            if (state.lastRendered != null) {
                boolean withinVisibleWindow = forceClearWhenEmpty
                        || (nowMs - state.lastSentAtMs) < EXPLICIT_CLEAR_WINDOW_MS;
                state.lastRendered = null;
                if (withinVisibleWindow) {
                    state.lastSentAtMs = nowMs;
                    return Component.empty();
                }
            }
            return null;
        }

        List<SlotEntry> ordered = new ArrayList<>(state.slots.values());
        ordered.sort(SLOT_ORDER);

        SlotEntry top = ordered.get(0);
        if (state.activeHoldChannel != null && nowMs < state.activeHoldUntilMs) {
            SlotEntry held = state.slots.get(state.activeHoldChannel);
            if (held != null
                    && held != top
                    && held.expiresAtMs > 0L
                    && held.priority == top.priority) {
                ordered.remove(held);
                ordered.add(0, held);
                top = held;
            }
        }

        if (!top.channelId.equals(state.activeHoldChannel)) {
            state.activeHoldChannel = top.channelId;
            state.activeHoldUntilMs = top.expiresAtMs > 0L ? (nowMs + MIN_READ_TIME_MS) : 0L;
        }

        boolean dualLineSupported = dualLineSupportChecker.test(playerId);
        Component rendered;
        if (!dualLineSupported || top.exclusive || ordered.size() == 1) {
            if (dualLineSupported && top.subtitle != null) {
                rendered = DualLineActionBarComposer.composeDualLine(top.content, top.subtitle);
            } else {
                rendered = top.content;
            }
        } else {
            SlotEntry second = ordered.get(1);
            rendered = DualLineActionBarComposer.composeDualLine(top.content, second.content);
        }

        boolean changed = state.lastRendered == null || !rendered.equals(state.lastRendered);
        boolean keepAlive = (nowMs - state.lastSentAtMs) >= KEEP_ALIVE_MS;
        if (changed || keepAlive) {
            state.lastRendered = rendered;
            state.lastSentAtMs = nowMs;
            return rendered;
        }
        return null;
    }
}
