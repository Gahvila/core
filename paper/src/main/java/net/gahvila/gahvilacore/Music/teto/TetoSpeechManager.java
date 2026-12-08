package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.GahvilaCore;
import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.kyori.adventure.audience.Audience;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Paper adapter around {@link TetoSpeechEngine}, adding Bukkit {@link Location} and {@link Entity}
 * spatial overloads while sharing the exact same 500 Hz engine as Minestom.
 */
public final class TetoSpeechManager implements TetoSpeechAPI {

    public static final int MAX_TEXT_LENGTH = TetoSpeechEngine.MAX_TEXT_LENGTH;

    private final TetoSpeechEngine engine;

    public TetoSpeechManager(GahvilaCore plugin) {
        this.engine = new TetoSpeechEngine(new PaperTetoPlatformAdapter(plugin));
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

    @Override
    public TetoSpeechHandle speakAt(Location location, String text) {
        return speakAt(location, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakAt(Location location, String text, TetoSpeechOptions options) {
        return speakAt(Bukkit.getServer(), location, text, options);
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, Location location, String text) {
        return speakAt(audience, location, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakAt(Audience audience, Location location, String text, TetoSpeechOptions options) {
        SoundLocation soundLoc = toSoundLocation(location);
        if (audience == null || soundLoc == null) {
            return TetoSpeechHandle.empty(text);
        }
        return engine.speakAt(audience, soundLoc, text, options);
    }

    @Override
    public TetoSpeechHandle speakFrom(Entity entity, String text) {
        return speakFrom(entity, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakFrom(Entity entity, String text, TetoSpeechOptions options) {
        return speakFrom(Bukkit.getServer(), entity, text, options);
    }

    @Override
    public TetoSpeechHandle speakFrom(Audience audience, Entity entity, String text) {
        return speakFrom(audience, entity, text, TetoSpeechOptions.defaults());
    }

    @Override
    public TetoSpeechHandle speakFrom(Audience audience, Entity entity, String text, TetoSpeechOptions options) {
        if (audience == null || entity == null || !entity.isValid()) {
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

    @Override
    public TetoSpeechHandle singAt(Audience audience, Location location, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        SoundLocation soundLoc = toSoundLocation(location);
        if (audience == null || soundLoc == null) {
            return TetoSpeechHandle.empty("");
        }
        return engine.singAt(audience, soundLoc, notes, options);
    }

    @Override
    public TetoSpeechHandle singFrom(Audience audience, Entity entity, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        if (audience == null || entity == null || !entity.isValid()) {
            return TetoSpeechHandle.empty("");
        }
        SoundLocation initial = resolveEntityMouthLocation(entity);
        return engine.singFromSupplier(audience, initial, () -> resolveEntityMouthLocation(entity), notes, options);
    }

    @Override
    public boolean stopAll() {
        return engine.stopAll();
    }

    public boolean stop() {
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
        engine.shutdown();
        if (TetoSpeech.find().orElse(null) == this) {
            TetoSpeech.setService(null);
        }
    }

    private static @Nullable SoundLocation toSoundLocation(@Nullable Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return null;
        }
        return new SoundLocation(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ());
    }

    private static @Nullable SoundLocation resolveEntityMouthLocation(@Nullable Entity entity) {
        try {
            if (entity != null && entity.isValid()) {
                Location loc = (entity instanceof LivingEntity living)
                        ? living.getEyeLocation()
                        : entity.getLocation();
                return toSoundLocation(loc);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private record PaperTetoPlatformAdapter(GahvilaCore plugin) implements TetoPlatformAdapter {

        @Override
        public boolean isActive() {
            return plugin.isEnabled();
        }

        @Override
        public Audience globalAudience() {
            return Bukkit.getServer();
        }

        @Override
        public @Nullable UUID extractPlayerUuid(Audience member) {
            return (member instanceof Player player) ? player.getUniqueId() : null;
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
            World world = player.getWorld();
            if (!world.getName().equals(sourceLocation.world())) {
                return false;
            }
            Location pLoc = player.getLocation();
            double dx = pLoc.getX() - sourceLocation.x();
            double dy = pLoc.getY() - sourceLocation.y();
            double dz = pLoc.getZ() - sourceLocation.z();
            return (dx * dx + dy * dy + dz * dz) <= rangeSq;
        }

        @Override
        public @Nullable Audience findPlayerAudience(UUID playerUuid) {
            return Bukkit.getPlayer(playerUuid);
        }
    }
}
