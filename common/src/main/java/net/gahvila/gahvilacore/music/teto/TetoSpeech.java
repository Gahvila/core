package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.kyori.adventure.audience.Audience;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Static Kyori Adventure {@link Audience}-native facade for GahvilaCore's Teto Finnish TTS,
 * available on both Paper and Minestom servers.
 */
public final class TetoSpeech {

    private static volatile @Nullable TetoSpeechService activeService;

    private TetoSpeech() {}

    /**
     * Registers or clears the active platform {@link TetoSpeechService} implementation.
     */
    public static void setService(@Nullable TetoSpeechService service) {
        activeService = service;
    }

    public static Optional<TetoSpeechService> find() {
        return Optional.ofNullable(activeService);
    }

    public static TetoSpeechService get() {
        return find().orElseThrow(() -> new IllegalStateException("TetoSpeechService is not available (is GahvilaCore initialized?)"));
    }

    public static boolean isAvailable() {
        return activeService != null;
    }

    public static TetoSpeechHandle speak(String text) {
        return find().map(api -> api.speak(text)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speak(String text, TetoSpeechOptions options) {
        return find().map(api -> api.speak(text, options)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speak(Audience audience, String text) {
        return find().map(api -> api.speak(audience, text)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speak(Audience audience, String text, TetoSpeechOptions options) {
        return find().map(api -> api.speak(audience, text, options)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speakAt(SoundLocation location, String text) {
        return find().map(api -> api.speakAt(location, text)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speakAt(SoundLocation location, String text, TetoSpeechOptions options) {
        return find().map(api -> api.speakAt(location, text, options)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text) {
        return find().map(api -> api.speakAt(audience, location, text)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text, TetoSpeechOptions options) {
        return find().map(api -> api.speakAt(audience, location, text, options)).orElseGet(() -> TetoSpeechHandle.empty(text));
    }

    public static TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes) {
        return find().map(api -> api.sing(notes)).orElseGet(() -> TetoSpeechHandle.empty(""));
    }

    public static TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return find().map(api -> api.sing(notes, options)).orElseGet(() -> TetoSpeechHandle.empty(""));
    }

    public static TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes) {
        return find().map(api -> api.sing(audience, notes)).orElseGet(() -> TetoSpeechHandle.empty(""));
    }

    public static TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return find().map(api -> api.sing(audience, notes, options)).orElseGet(() -> TetoSpeechHandle.empty(""));
    }

    public static TetoSpeechHandle singAt(Audience audience, SoundLocation location, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options) {
        return find().map(api -> api.singAt(audience, location, notes, options)).orElseGet(() -> TetoSpeechHandle.empty(""));
    }

    public static boolean stopAll() {
        return find().map(TetoSpeechService::stopAll).orElse(false);
    }

    public static boolean stop(Audience audience) {
        return find().map(api -> api.stop(audience)).orElse(false);
    }

    public static boolean stop(UUID playerUuid) {
        return find().map(api -> api.stop(playerUuid)).orElse(false);
    }

    public static boolean isSpeaking() {
        return find().map(TetoSpeechService::isSpeaking).orElse(false);
    }

    public static boolean isSpeakingTo(Audience audience) {
        return find().map(api -> api.isSpeakingTo(audience)).orElse(false);
    }

    public static boolean isSpeakingTo(UUID playerUuid) {
        return find().map(api -> api.isSpeakingTo(playerUuid)).orElse(false);
    }

    public static List<FinnishPhonemizer.SpeechFrame> compile(String text) {
        return find().map(api -> api.compile(text)).orElseGet(() -> FinnishPhonemizer.compile(text));
    }

    public static List<FinnishPhonemizer.SpeechFrame> compileSong(List<FinnishPhonemizer.SingNote> notes) {
        return find().map(api -> api.compileSong(notes)).orElseGet(() -> FinnishPhonemizer.compileSong(notes));
    }

    public static long estimateDurationMs(String text) {
        return FinnishPhonemizer.estimateDurationMs(text);
    }

    public static long estimateDurationMs(String text, float speed) {
        return FinnishPhonemizer.estimateDurationMs(text, speed);
    }

    public static boolean hasSpeakableUnits(String text) {
        return !FinnishPhonemizer.compile(text).isEmpty();
    }
}
