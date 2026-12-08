package net.gahvila.gahvilacore.music.teto;

import net.gahvila.gahvilacore.music.engine.player.SoundLocation;
import net.kyori.adventure.audience.Audience;

import java.util.List;
import java.util.UUID;

/**
 * Platform-independent Adventure {@link Audience}-based API for Kasane Teto Finnish TTS playback.
 * Implemented by both Paper and Minestom runtimes and exposed statically via {@link TetoSpeech}.
 */
public interface TetoSpeechService {

    TetoSpeechHandle speak(String text);

    TetoSpeechHandle speak(String text, TetoSpeechOptions options);

    TetoSpeechHandle speak(Audience audience, String text);

    TetoSpeechHandle speak(Audience audience, String text, TetoSpeechOptions options);

    TetoSpeechHandle speakAt(SoundLocation location, String text);

    TetoSpeechHandle speakAt(SoundLocation location, String text, TetoSpeechOptions options);

    TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text);

    TetoSpeechHandle speakAt(Audience audience, SoundLocation location, String text, TetoSpeechOptions options);

    TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes);

    TetoSpeechHandle sing(List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options);

    TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes);

    TetoSpeechHandle sing(Audience audience, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options);

    TetoSpeechHandle singAt(Audience audience, SoundLocation location, List<FinnishPhonemizer.SingNote> notes, TetoSpeechOptions options);

    boolean stopAll();

    boolean stop(Audience audience);

    boolean stop(UUID playerUuid);

    boolean isSpeaking();

    boolean isSpeakingTo(Audience audience);

    boolean isSpeakingTo(UUID playerUuid);

    int getActiveSessionCount();

    List<FinnishPhonemizer.SpeechFrame> compile(String text);

    List<FinnishPhonemizer.SpeechFrame> compileSong(List<FinnishPhonemizer.SingNote> notes);

    long estimateDurationMs(String text);

    long estimateDurationMs(String text, float speed);

    boolean hasSpeakableUnits(String text);
}
