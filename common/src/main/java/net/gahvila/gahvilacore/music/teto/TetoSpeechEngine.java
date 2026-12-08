package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.music.engine.audio.InstrumentsPack;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.engine.scheduler.HighResolutionClock;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Platform-independent 500 Hz Adventure {@link Audience} speech scheduler for Kasane Teto Finnish TTS.
 * Used identically on both Paper and Minestom via {@link TetoPlatformAdapter}.
 */
public class TetoSpeechEngine implements TetoSpeechService {

    public static final int MAX_TEXT_LENGTH = TetoSpeechOptions.DEFAULT_MAX_TEXT_LENGTH;
    private static final float CLOCK_HZ = 500.0f;

    private final TetoPlatformAdapter adapter;
    private final AtomicLong sessionCounter = new AtomicLong(0);
    private final Map<Long, SpeechSession> sessions = new ConcurrentHashMap<>();
    private final Object clockLock = new Object();
    private HighResolutionClock clock;

    public TetoSpeechEngine(TetoPlatformAdapter adapter) {
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    public TetoPlatformAdapter getAdapter() {
        return adapter;
    }

    @Override
    public TetoSpeechHandle speak(String text) {
        return speak(text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speak(String text, TetoSpeechOptions options) {
        return speak(adapter.globalAudience(), text, options);
    }

    @Override
    public TetoSpeechHandle speak(Audience audience, String text) {
        return speak(audience, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speak(Audience audience, String text, TetoSpeechOptions options) {
        if (audience == null) {
            return TetoSpeechHandle.empty(text);
        }
        return startTextSession(audience, text, options, null, null);
    }

    @Override
    public TetoSpeechHandle speakAt(SoundLocation location, String text) {
        return speakAt(location, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakAt(SoundLocation location, String text, TetoSpeechOptions options) {
        return speakAt(adapter.globalAudience(), location, text, options);
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text) {
        return speakAt(audience, location, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text, TetoSpeechOptions options) {
        if (audience == null || location == null) {
            return TetoSpeechHandle.empty(text);
        }
        return startTextSession(audience, text, options, location, null);
    }

    /**
     * Starts a spatial speech session tracking a live position supplier (e.g. a Paper or Minestom entity mouth).
     */
    public TetoSpeechHandle speakFromSupplier(
            Audience audience,
            SoundLocation initialLocation,
            Supplier<SoundLocation> liveLocationSupplier,
            String text,
            TetoSpeechOptions options
    ) {
        if (audience == null || (initialLocation == null && liveLocationSupplier == null)) {
            return TetoSpeechHandle.empty(text);
        }
        return startTextSession(audience, text, options, initialLocation, liveLocationSupplier);
    }

    @Override
    public TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes) {
        return sing(adapter.globalAudience(), notes, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return sing(adapter.globalAudience(), notes, options);
    }

    @Override
    public TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes) {
        return sing(audience, notes, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        if (audience == null) {
            return TetoSpeechHandle.empty("");
        }
        return startSongSession(audience, notes, options, null, null);
    }

    @Override
    public TetoSpeechHandle singAt(
            Audience audience,
            SoundLocation location,
            List<FinnishPhonemizer.SingNote> notes,
            TetoSpeechOptions options
    ) {
        if (audience == null || location == null) {
            return TetoSpeechHandle.empty("");
        }
        return startSongSession(audience, notes, options, location, null);
    }

    /**
     * Starts a spatial singing session tracking a live position supplier.
     */
    public TetoSpeechHandle singFromSupplier(
            Audience audience,
            SoundLocation initialLocation,
            Supplier<SoundLocation> liveLocationSupplier,
            List<FinnishPhonemizer.SingNote> notes,
            TetoSpeechOptions options
    ) {
        if (audience == null || (initialLocation == null && liveLocationSupplier == null)) {
            return TetoSpeechHandle.empty("");
        }
        return startSongSession(audience, notes, options, initialLocation, liveLocationSupplier);
    }

    @Override
    public boolean stopAll() {
        if (sessions.isEmpty()) {
            synchronized (clockLock) {
                stopClockLocked();
            }
            return false;
        }
        boolean stoppedAny = false;
        for (SpeechSession session : new ArrayList<>(sessions.values())) {
            if (cancelSession(session)) {
                stoppedAny = true;
            }
        }
        synchronized (clockLock) {
            if (sessions.isEmpty()) {
                stopClockLocked();
            }
        }
        return stoppedAny;
    }

    public boolean stop() {
        return stopAll();
    }

    @Override
    public boolean stop(Audience audience) {
        if (audience == null) {
            return false;
        }
        AudienceSnapshot target = snapshotAudience(audience);
        boolean affected = false;

        for (SpeechSession session : new ArrayList<>(sessions.values())) {
            List<Audience> overlappingReceivers = new ArrayList<>();
            session.audience.forEachAudience(member -> {
                if (session.mutedAudiences.contains(member)) {
                    return;
                }
                UUID memberUuid = adapter.extractPlayerUuid(member);
                if (memberUuid != null) {
                    if (!adapter.isPlayerOnline(member) || session.mutedPlayerIds.contains(memberUuid)) {
                        return;
                    }
                    if (target.playerIds.contains(memberUuid) || target.leafAudiences.contains(member)) {
                        overlappingReceivers.add(member);
                    }
                } else if (target.leafAudiences.contains(member)) {
                    overlappingReceivers.add(member);
                }
            });

            if (session.audience != audience && overlappingReceivers.isEmpty()) {
                continue;
            }

            if (!session.activeSoundEvents.isEmpty() && !overlappingReceivers.isEmpty()) {
                Audience toStop = Audience.audience(overlappingReceivers);
                for (Key key : session.activeSoundEvents) {
                    toStop.stopSound(SoundStop.namedOnSource(key, session.options.soundSource()));
                }
                affected = true;
            }

            session.mutedPlayerIds.addAll(target.playerIds);
            session.mutedAudiences.addAll(target.leafAudiences);

            if (session.audience == audience || hasNoRemainingReceivers(session)) {
                if (cancelSession(session)) {
                    affected = true;
                }
            }
        }

        if (sessions.isEmpty()) {
            synchronized (clockLock) {
                if (sessions.isEmpty()) {
                    stopClockLocked();
                }
            }
        }
        return affected;
    }

    @Override
    public boolean stop(UUID playerUuid) {
        if (playerUuid == null) {
            return false;
        }
        Audience playerAudience = adapter.findPlayerAudience(playerUuid);
        if (playerAudience != null) {
            return stop(playerAudience);
        }

        boolean affected = false;
        for (SpeechSession session : new ArrayList<>(sessions.values())) {
            List<Audience> matchingMembers = new ArrayList<>();
            session.audience.forEachAudience(member -> {
                UUID memberUuid = adapter.extractPlayerUuid(member);
                if (playerUuid.equals(memberUuid) && !session.mutedPlayerIds.contains(playerUuid)) {
                    matchingMembers.add(member);
                }
            });
            if (!matchingMembers.isEmpty() && !session.activeSoundEvents.isEmpty()) {
                Audience toStop = Audience.audience(matchingMembers);
                for (Key key : session.activeSoundEvents) {
                    toStop.stopSound(SoundStop.namedOnSource(key, session.options.soundSource()));
                }
                affected = true;
            }
            if (session.mutedPlayerIds.add(playerUuid) && !matchingMembers.isEmpty()) {
                affected = true;
            }
            if (hasNoRemainingReceivers(session)) {
                if (cancelSession(session)) {
                    affected = true;
                }
            }
        }
        return affected;
    }

    @Override
    public boolean isSpeaking() {
        return !sessions.isEmpty();
    }

    @Override
    public boolean isSpeakingTo(Audience audience) {
        if (audience == null || sessions.isEmpty()) {
            return false;
        }
        AudienceSnapshot target = snapshotAudience(audience);
        for (SpeechSession session : sessions.values()) {
            if (!session.isPlaying()) {
                continue;
            }
            if (session.audience == audience && !hasNoRemainingReceivers(session)) {
                return true;
            }
            final AtomicBoolean matched = new AtomicBoolean(false);
            filteredAudience(session, session.currentSourceLocation()).forEachAudience(member -> {
                if (matched.get()) {
                    return;
                }
                if (target.leafAudiences.contains(member)) {
                    matched.set(true);
                } else {
                    UUID memberUuid = adapter.extractPlayerUuid(member);
                    if (memberUuid != null && target.playerIds.contains(memberUuid)) {
                        matched.set(true);
                    }
                }
            });
            if (matched.get()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean isSpeakingTo(UUID playerUuid) {
        if (playerUuid == null || sessions.isEmpty()) {
            return false;
        }
        for (SpeechSession session : sessions.values()) {
            if (!session.isPlaying() || session.mutedPlayerIds.contains(playerUuid)) {
                continue;
            }
            final AtomicBoolean matched = new AtomicBoolean(false);
            filteredAudience(session, session.currentSourceLocation()).forEachAudience(member -> {
                if (matched.get()) {
                    return;
                }
                UUID memberUuid = adapter.extractPlayerUuid(member);
                if (playerUuid.equals(memberUuid)) {
                    matched.set(true);
                }
            });
            if (matched.get()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public int getActiveSessionCount() {
        return sessions.size();
    }

    @Override
    public List<FinnishPhonemizer.SpeechFrame> compile(String text) {
        return FinnishPhonemizer.compile(text);
    }

    @Override
    public List<FinnishPhonemizer.SpeechFrame> compileSong(List<FinnishPhonemizer.SingNote> notes) {
        return FinnishPhonemizer.compileSong(notes);
    }

    @Override
    public long estimateDurationMs(String text) {
        return FinnishPhonemizer.estimateDurationMs(text);
    }

    @Override
    public long estimateDurationMs(String text, float speed) {
        return FinnishPhonemizer.estimateDurationMs(text, speed);
    }

    @Override
    public boolean hasSpeakableUnits(String text) {
        return !FinnishPhonemizer.compile(text).isEmpty();
    }

    public void shutdown() {
        stopAll();
    }

    // -------------------------------------------------------------------------
    // Internal scheduling & frame dispatch
    // -------------------------------------------------------------------------

    private TetoSpeechHandle startTextSession(
            Audience audience,
            String rawText,
            TetoSpeechOptions rawOptions,
            @Nullable SoundLocation fixedOrInitialLoc,
            @Nullable Supplier<SoundLocation> liveLocationSupplier
    ) {
        TetoSpeechOptions options = rawOptions != null ? rawOptions : TetoSpeechOptions.defaults();
        if (rawText == null || rawText.isBlank() || !adapter.isActive()) {
            if (options.interruptPrevious()) {
                interruptPrevious(audience, options, fixedOrInitialLoc, liveLocationSupplier);
            }
            return TetoSpeechHandle.empty(rawText);
        }

        String text = rawText.trim();
        if (text.length() > options.maxTextLength()) {
            text = text.substring(0, options.maxTextLength());
        }

        List<FinnishPhonemizer.SpeechFrame> frames = FinnishPhonemizer.compile(text);
        return startFramesSession(audience, text, frames, options, fixedOrInitialLoc, liveLocationSupplier);
    }

    private TetoSpeechHandle startSongSession(
            Audience audience,
            List<FinnishPhonemizer.SingNote> notes,
            TetoSpeechOptions rawOptions,
            @Nullable SoundLocation fixedOrInitialLoc,
            @Nullable Supplier<SoundLocation> liveLocationSupplier
    ) {
        TetoSpeechOptions options = rawOptions != null ? rawOptions : TetoSpeechOptions.defaults();
        if (notes == null || notes.isEmpty() || !adapter.isActive()) {
            if (options.interruptPrevious()) {
                interruptPrevious(audience, options, fixedOrInitialLoc, liveLocationSupplier);
            }
            return TetoSpeechHandle.empty("");
        }

        StringBuilder label = new StringBuilder();
        for (FinnishPhonemizer.SingNote n : notes) {
            if (n != null && n.syllable() != null && !n.syllable().isBlank()) {
                if (!label.isEmpty()) label.append(' ');
                label.append(n.syllable().trim());
            }
        }
        List<FinnishPhonemizer.SpeechFrame> frames = FinnishPhonemizer.compileSong(notes);
        return startFramesSession(audience, label.toString(), frames, options, fixedOrInitialLoc, liveLocationSupplier);
    }

    private TetoSpeechHandle startFramesSession(
            Audience audience,
            String labelText,
            List<FinnishPhonemizer.SpeechFrame> frames,
            TetoSpeechOptions options,
            @Nullable SoundLocation fixedOrInitialLoc,
            @Nullable Supplier<SoundLocation> liveLocationSupplier
    ) {
        if (options.interruptPrevious()) {
            interruptPrevious(audience, options, fixedOrInitialLoc, liveLocationSupplier);
        }
        if (frames == null || frames.isEmpty() || !adapter.isActive()) {
            return TetoSpeechHandle.empty(labelText);
        }

        long sessionId = sessionCounter.incrementAndGet();
        long estDurationMs = FinnishPhonemizer.estimateDurationMs(frames, options.speed());
        SpeechSession session = new SpeechSession(
                sessionId, labelText, frames, estDurationMs, options, audience, fixedOrInitialLoc, liveLocationSupplier
        );

        sessions.put(sessionId, session);
        ensureClockRunning();
        return session;
    }

    private void ensureClockRunning() {
        synchronized (clockLock) {
            if (clock != null && clock.isRunning()) {
                return;
            }
            clock = new HighResolutionClock("teto-speech", () -> CLOCK_HZ, this::tickSessions);
            clock.start();
        }
    }

    private void stopClockLocked() {
        if (clock != null) {
            clock.stop();
            clock = null;
        }
    }

    private boolean tickSessions() {
        if (!adapter.isActive()) {
            stopAll();
            return false;
        }

        long now = System.nanoTime();
        for (SpeechSession session : sessions.values()) {
            tickSession(session, now);
        }

        synchronized (clockLock) {
            if (sessions.isEmpty()) {
                clock = null;
                return false;
            }
        }
        return true;
    }

    private void tickSession(SpeechSession session, long now) {
        if (session.done.get()) {
            return;
        }

        while (true) {
            if (session.cancelled.get() || !adapter.isActive()) {
                finishSession(session, false);
                return;
            }

            if (session.frameIndex >= session.frames.size()) {
                finishSession(session, true);
                return;
            }

            if (now < session.nextFrameNano) {
                return;
            }

            FinnishPhonemizer.SpeechFrame frame = session.frames.get(session.frameIndex);
            if (frame.soundEvent() != null) {
                emitFrame(session, frame);
            }

            session.frameIndex++;
            double scaledDelayMs = Math.max(0L, frame.delayAfterMs()) / (double) session.options.speed();
            long delayNanos = Math.round(scaledDelayMs * 1_000_000.0);
            session.nextFrameNano += delayNanos;
        }
    }

    private void emitFrame(SpeechSession session, FinnishPhonemizer.SpeechFrame frame) {
        float volume = Math.max(0.0f, frame.volume() * session.options.volume());
        if (volume <= 0.0f) {
            return;
        }

        float pitch = FinnishPhonemizer.clampPitch(frame.pitch() * session.options.pitchMultiplier());
        Key soundKey = Key.key(frame.soundEvent());
        session.activeSoundEvents.add(soundKey);

        Sound sound = Sound.sound(soundKey, session.options.soundSource(), volume, pitch);
        SoundLocation sourceLoc = session.currentSourceLocation();
        Audience target = filteredAudience(session, sourceLoc);

        target.forEachAudience(member -> {
            UUID uuid = adapter.extractPlayerUuid(member);
            if (uuid != null) {
                session.heardPlayerIds.add(uuid);
            }
        });

        if (sourceLoc != null) {
            target.playSound(sound, sourceLoc.x(), sourceLoc.y(), sourceLoc.z());
        } else {
            target.playSound(sound, Sound.Emitter.self());
        }
    }

    private Audience filteredAudience(SpeechSession session, @Nullable SoundLocation sourceLoc) {
        return session.audience.filterAudience(member -> {
            if (session.mutedAudiences.contains(member)) {
                return false;
            }
            UUID uuid = adapter.extractPlayerUuid(member);
            if (uuid != null) {
                if (!adapter.isPlayerOnline(member) || session.mutedPlayerIds.contains(uuid)) {
                    return false;
                }
                if (session.options.requireGahvilaPack() && !InstrumentsPack.isPackActive(uuid)) {
                    return false;
                }
                if (sourceLoc != null && !adapter.isWithinRange(member, sourceLoc, session.effectiveRangeSq)) {
                    return false;
                }
            }
            return true;
        });
    }

    private boolean hasNoRemainingReceivers(SpeechSession session) {
        AtomicBoolean anyLeft = new AtomicBoolean(false);
        session.audience.forEachAudience(member -> {
            if (anyLeft.get()) {
                return;
            }
            if (session.mutedAudiences.contains(member)) {
                return;
            }
            UUID uuid = adapter.extractPlayerUuid(member);
            if (uuid != null && (!adapter.isPlayerOnline(member) || session.mutedPlayerIds.contains(uuid))) {
                return;
            }
            anyLeft.set(true);
        });
        return !anyLeft.get();
    }

    private boolean cancelSession(SpeechSession session) {
        if (session.cancelled.compareAndSet(false, true)) {
            stopSoundsForSession(session);
            finishSession(session, false);
            return true;
        }
        return false;
    }

    private void finishSession(SpeechSession session, boolean completedNaturally) {
        if (!session.done.compareAndSet(false, true)) {
            return;
        }
        sessions.remove(session.sessionId);
        session.completionFuture.complete(completedNaturally);
    }

    private void interruptPrevious(
            Audience audience,
            TetoSpeechOptions options,
            @Nullable SoundLocation fixedOrInitialLoc,
            @Nullable Supplier<SoundLocation> liveLocationSupplier
    ) {
        if (audience == null) {
            return;
        }
        SoundLocation sourceLoc = liveLocationSupplier != null ? liveLocationSupplier.get() : null;
        if (sourceLoc == null) {
            sourceLoc = fixedOrInitialLoc;
        }
        if (sourceLoc != null) {
            double r = options.range() > 0.0 ? options.range() : 16.0 * Math.max(1.0f, options.volume());
            double rangeSq = r * r;
            final SoundLocation finalSourceLoc = sourceLoc;
            Audience inRange = audience.filterAudience(member ->
                    adapter.extractPlayerUuid(member) == null || adapter.isWithinRange(member, finalSourceLoc, rangeSq));
            stop(inRange);
            return;
        }
        if (adapter.isGlobalAudience(audience)) {
            stopAll();
        } else {
            stop(audience);
        }
    }

    private void stopSoundsForSession(SpeechSession session) {
        if (session.activeSoundEvents.isEmpty()) {
            return;
        }
        Audience unmuted = session.audience.filterAudience(member -> {
            if (session.mutedAudiences.contains(member)) {
                return false;
            }
            UUID uuid = adapter.extractPlayerUuid(member);
            if (uuid != null) {
                return adapter.isPlayerOnline(member) && !session.mutedPlayerIds.contains(uuid);
            }
            return true;
        });
        Sound.Source source = session.options.soundSource();
        for (Key key : session.activeSoundEvents) {
            SoundStop stop = SoundStop.namedOnSource(key, source);
            unmuted.stopSound(stop);
        }
    }

    private AudienceSnapshot snapshotAudience(Audience audience) {
        Set<UUID> playerIds = new HashSet<>();
        Set<Audience> leafAudiences = new HashSet<>();
        audience.forEachAudience(member -> {
            leafAudiences.add(member);
            UUID uuid = adapter.extractPlayerUuid(member);
            if (uuid != null) {
                playerIds.add(uuid);
            }
        });
        return new AudienceSnapshot(playerIds, leafAudiences);
    }

    private record AudienceSnapshot(Set<UUID> playerIds, Set<Audience> leafAudiences) {}

    private final class SpeechSession implements TetoSpeechHandle {
        private final long sessionId;
        private final String text;
        private final List<FinnishPhonemizer.SpeechFrame> frames;
        private final long estimatedDurationMs;
        private final TetoSpeechOptions options;
        private final Audience audience;
        private final Set<UUID> mutedPlayerIds = ConcurrentHashMap.newKeySet();
        private final Set<Audience> mutedAudiences = ConcurrentHashMap.newKeySet();
        private final Set<UUID> heardPlayerIds = ConcurrentHashMap.newKeySet();
        private final Set<Key> activeSoundEvents = ConcurrentHashMap.newKeySet();
        private final @Nullable Supplier<SoundLocation> liveLocationSupplier;
        private volatile @Nullable SoundLocation lastLocation;
        private final double effectiveRangeSq;

        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicBoolean done = new AtomicBoolean(false);
        private final CompletableFuture<Boolean> completionFuture = new CompletableFuture<>();
        private int frameIndex = 0;
        private long nextFrameNano = System.nanoTime();

        private SpeechSession(
                long sessionId,
                String text,
                List<FinnishPhonemizer.SpeechFrame> frames,
                long estimatedDurationMs,
                TetoSpeechOptions options,
                Audience audience,
                @Nullable SoundLocation fixedOrInitialLoc,
                @Nullable Supplier<SoundLocation> liveLocationSupplier
        ) {
            this.sessionId = sessionId;
            this.text = text;
            this.frames = frames;
            this.estimatedDurationMs = estimatedDurationMs;
            this.options = options;
            this.audience = audience;
            this.lastLocation = fixedOrInitialLoc;
            this.liveLocationSupplier = liveLocationSupplier;
            double r = options.range() > 0.0 ? options.range() : 16.0 * Math.max(1.0f, options.volume());
            this.effectiveRangeSq = r * r;
        }

        private @Nullable SoundLocation currentSourceLocation() {
            if (liveLocationSupplier != null) {
                try {
                    SoundLocation updated = liveLocationSupplier.get();
                    if (updated != null) {
                        lastLocation = updated;
                    }
                } catch (Throwable ignored) {
                }
            }
            return lastLocation;
        }

        @Override
        public long getSessionId() {
            return sessionId;
        }

        @Override
        public String getText() {
            return text;
        }

        @Override
        public int getFrameCount() {
            return frames.size();
        }

        @Override
        public long getEstimatedDurationMs() {
            return estimatedDurationMs;
        }

        @Override
        public boolean isPlaying() {
            return !done.get() && !cancelled.get();
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public boolean isDone() {
            return done.get();
        }

        @Override
        public boolean stop() {
            return cancelSession(this);
        }

        @Override
        public CompletableFuture<Boolean> completionFuture() {
            return completionFuture;
        }
    }
}
