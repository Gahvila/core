package net.gahvila.gahvilacore.music.teto;

import net.kyori.adventure.audience.Audience;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.List;

/**
 * Paper-extended Adventure {@link Audience}-based API for Kasane Teto Finnish text-to-speech playback.
 * Extends the platform-neutral {@link TetoSpeechService} with Bukkit {@link Location} and {@link Entity} overloads.
 * Registered via Bukkit's {@link org.bukkit.plugin.ServicesManager} and accessible through {@link TetoSpeech}.
 */
public interface TetoSpeechAPI extends TetoSpeechService {

    /**
     * Plays 3D spatial speech originating from {@code location} to nearby online players within range.
     */
    TetoSpeechHandle speakAt(Location location, String text);

    TetoSpeechHandle speakAt(Location location, String text, TetoSpeechOptions options);

    /**
     * Plays 3D spatial speech originating from {@code location} to members of {@code audience} within range.
     */
    TetoSpeechHandle speakAt(Audience audience, Location location, String text);

    TetoSpeechHandle speakAt(Audience audience, Location location, String text, TetoSpeechOptions options);

    /**
     * Plays 3D spatial speech tracking {@code entity} to nearby online players within range.
     */
    TetoSpeechHandle speakFrom(Entity entity, String text);

    TetoSpeechHandle speakFrom(Entity entity, String text, TetoSpeechOptions options);

    /**
     * Plays 3D spatial speech tracking {@code entity} to members of {@code audience} within range.
     */
    TetoSpeechHandle speakFrom(Audience audience, Entity entity, String text);

    TetoSpeechHandle speakFrom(Audience audience, Entity entity, String text, TetoSpeechOptions options);

    TetoSpeechHandle singAt(Audience audience, Location location, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options);

    TetoSpeechHandle singFrom(Audience audience, Entity entity, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options);
}
