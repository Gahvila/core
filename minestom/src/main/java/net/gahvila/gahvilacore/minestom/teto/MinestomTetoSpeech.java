package net.gahvila.gahvilacore.minestom.teto;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.gahvila.gahvilacore.music.teto.FinnishPhonemizer;
import net.gahvila.gahvilacore.music.teto.TetoPlatformAdapter;
import net.gahvila.gahvilacore.music.teto.TetoSpeech;
import net.gahvila.gahvilacore.music.teto.TetoSpeechEngine;
import net.gahvila.gahvilacore.music.teto.TetoSpeechHandle;
import net.gahvila.gahvilacore.music.teto.TetoSpeechOptions;
import net.gahvila.gahvilacore.music.teto.TetoSpeechService;
import net.kyori.adventure.audience.Audience;
import net.minestom.server.MinecraftServer;
import net.minestom.server.adventure.audience.Audiences;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.Player;
import net.minestom.server.instance.Instance;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Minestom adapter around {@link TetoSpeechEngine}, registering itself into the static {@link TetoSpeech}
 * facade and adding Minestom-native {@link Instance}/{@link Point} and {@link Entity} spatial overloads.
 */
public final class MinestomTetoSpeech implements TetoSpeechService {

    private final AtomicBoolean active = new AtomicBoolean(true);
    private final TetoSpeechEngine engine;

    public MinestomTetoSpeech() {
        this.engine = new TetoSpeechEngine(new MinestomTetoPlatformAdapter(active));
        TetoSpeech.setService(this);
    }

    @Override
    public TetoSpeechHandle speak(String text) {
        return engine.speak(text);
    }

    @Override
    public TetoSpeechHandle speak(String text, TetoSpeechOptions options) {
        return engine.speak(text, options);
    }

    @Override
    public TetoSpeechHandle speak(Audience audience, String text) {
        return engine.speak(audience, text);
    }

    @Override
    public TetoSpeechHandle speak(Audience audience, String text, TetoSpeechOptions options) {
        return engine.speak(audience, text, options);
    }

    @Override
    public TetoSpeechHandle speakAt(SoundLocation location, String text) {
        return engine.speakAt(location, text);
    }

    @Override
    public TetoSpeechHandle speakAt(SoundLocation location, String text, TetoSpeechOptions options) {
        return engine.speakAt(location, text, options);
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text) {
        return engine.speakAt(audience, location, text);
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text, TetoSpeechOptions options) {
        return engine.speakAt(audience, location, text, options);
    }

    public TetoSpeechHandle speakAt(Instance instance, Point point, String text) {
        return speakAt(Audiences.players(), instance, point, text, TetoSpeechOptions.defaults());
    }

    public TetoSpeechHandle speakAt(Audience audience, Instance instance, Point point, String text, TetoSpeechOptions options) {
        SoundLocation soundLoc = toSoundLocation(instance, point);
        if (audience == null || soundLoc == null) {
            return TetoSpeechHandle.empty(text);
        }
        return engine.speakAt(audience, soundLoc, text, options);
    }

    public TetoSpeechHandle speakFrom(Entity entity, String text) {
        return speakFrom(Audiences.players(), entity, text, TetoSpeechOptions.defaults());
    }

    public TetoSpeechHandle speakFrom(Audience audience, Entity entity, String text, TetoSpeechOptions options) {
        if (audience == null || entity == null || entity.isRemoved()) {
            return TetoSpeechHandle.empty(text);
        }
        SoundLocation initial = resolveEntityMouthLocation(entity);
        return engine.speakFromSupplier(audience, initial, () -> resolveEntityMouthLocation(entity), text, options);
    }

    @Override
    public TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes) {
        return engine.sing(notes);
    }

    @Override
    public TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return engine.sing(notes, options);
    }

    @Override
    public TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes) {
        return engine.sing(audience, notes);
    }

    @Override
    public TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return engine.sing(audience, notes, options);
    }

    @Override
    public TetoSpeechHandle singAt(Audience audience, SoundLocation location, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return engine.singAt(audience, location, notes, options);
    }

    public TetoSpeechHandle singAt(Audience audience, Instance instance, Point point, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        SoundLocation soundLoc = toSoundLocation(instance, point);
        if (audience == null || soundLoc == null) {
            return TetoSpeechHandle.empty("");
        }
        return engine.singAt(audience, soundLoc, notes, options);
    }

    public TetoSpeechHandle singFrom(Audience audience, Entity entity, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        if (audience == null || entity == null || entity.isRemoved()) {
            return TetoSpeechHandle.empty("");
        }
        SoundLocation initial = resolveEntityMouthLocation(entity);
        return engine.singFromSupplier(audience, initial, () -> resolveEntityMouthLocation(entity), notes, options);
    }

    @Override
    public boolean stopAll() {
        return engine.stopAll();
    }

    @Override
    public boolean stop(Audience audience) {
        return engine.stop(audience);
    }

    @Override
    public boolean stop(UUID playerUuid) {
        return engine.stop(playerUuid);
    }

    @Override
    public boolean isSpeaking() {
        return engine.isSpeaking();
    }

    @Override
    public boolean isSpeakingTo(Audience audience) {
        return engine.isSpeakingTo(audience);
    }

    @Override
    public boolean isSpeakingTo(UUID playerUuid) {
        return engine.isSpeakingTo(playerUuid);
    }

    @Override
    public int getActiveSessionCount() {
        return engine.getActiveSessionCount();
    }

    @Override
    public List<FinnishPhonemizer.SpeechFrame> compile(String text) {
        return engine.compile(text);
    }

    @Override
    public List<FinnishPhonemizer.SpeechFrame> compileSong(List<FinnishPhonemizer.SingNote> notes) {
        return engine.compileSong(notes);
    }

    @Override
    public long estimateDurationMs(String text) {
        return engine.estimateDurationMs(text);
    }

    @Override
    public long estimateDurationMs(String text, float speed) {
        return engine.estimateDurationMs(text, speed);
    }

    @Override
    public boolean hasSpeakableUnits(String text) {
        return engine.hasSpeakableUnits(text);
    }

    public void shutdown() {
        active.set(false);
        engine.shutdown();
        if (TetoSpeech.find().orElse(null) == this) {
            TetoSpeech.setService(null);
        }
    }

    private static @Nullable SoundLocation toSoundLocation(@Nullable Instance instance, @Nullable Point point) {
        if (instance == null || point == null) {
            return null;
        }
        return new SoundLocation(instance.getUuid().toString(), point.x(), point.y(), point.z());
    }

    private static @Nullable SoundLocation resolveEntityMouthLocation(@Nullable Entity entity) {
        try {
            if (entity != null && !entity.isRemoved()) {
                Instance instance = entity.getInstance();
                if (instance == null) {
                    return null;
                }
                Pos pos = entity.getPosition();
                return new SoundLocation(
                        instance.getUuid().toString(),
                        pos.x(),
                        pos.y() + entity.getEyeHeight(),
                        pos.z()
                );
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private record MinestomTetoPlatformAdapter(AtomicBoolean active) implements TetoPlatformAdapter {

        @Override
        public boolean isActive() {
            return active.get() && MinecraftServer.isStarted();
        }

        @Override
        public Audience globalAudience() {
            return Audiences.players();
        }

        @Override
        public boolean isGlobalAudience(Audience audience) {
            return audience == Audiences.players() || audience == Audiences.all();
        }

        @Override
        public @Nullable UUID extractPlayerUuid(Audience member) {
            return (member instanceof Player player) ? player.getUuid() : null;
        }

        @Override
        public boolean isPlayerOnline(Audience member) {
            return !(member instanceof Player player) || player.isOnline();
        }

        @Override
        public boolean isWithinRange(Audience member, SoundLocation sourceLocation, double rangeSq) {
            if (!(member instanceof Player player) || sourceLocation == null) {
                return false;
            }
            Instance instance = player.getInstance();
            if (instance == null) {
                return false;
            }
            String worldKey = sourceLocation.world();
            if (worldKey != null && !worldKey.isBlank()
                    && !instance.getUuid().toString().equalsIgnoreCase(worldKey)
                    && !instance.getDimensionName().equalsIgnoreCase(worldKey)) {
                return false;
            }
            Pos pPos = player.getPosition();
            double dx = pPos.x() - sourceLocation.x();
            double dy = pPos.y() - sourceLocation.y();
            double dz = pPos.z() - sourceLocation.z();
            return (dx * dx + dy * dy + dz * dz) <= rangeSq;
        }

        @Override
        public @Nullable Audience findPlayerAudience(UUID playerUuid) {
            return MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(playerUuid);
        }
    }
}
