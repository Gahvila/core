package net.gahvila.gahvilacore.music.teto;

import java.util.concurrent.CompletableFuture;

/**
 * Control and observation handle for a scheduled Teto speech utterance.
 */
public interface TetoSpeechHandle {

    /**
     * Returns an already-finished no-op handle for empty or un-speakable input.
     */
    static TetoSpeechHandle empty(String text) {
        String safeText = text == null ? "" : text;
        CompletableFuture<Boolean> done = CompletableFuture.completedFuture(Boolean.FALSE);
        return new TetoSpeechHandle() {
            @Override
            public long getSessionId() {
                return -1L;
            }

            @Override
            public String getText() {
                return safeText;
            }

            @Override
            public int getFrameCount() {
                return 0;
            }

            @Override
            public long getEstimatedDurationMs() {
                return 0L;
            }

            @Override
            public boolean isPlaying() {
                return false;
            }

            @Override
            public boolean isCancelled() {
                return false;
            }

            @Override
            public boolean isDone() {
                return true;
            }

            @Override
            public boolean stop() {
                return false;
            }

            @Override
            public CompletableFuture<Boolean> completionFuture() {
                return done;
            }
        };
    }

    long getSessionId();

    String getText();

    int getFrameCount();

    long getEstimatedDurationMs();

    boolean isPlaying();

    boolean isCancelled();

    boolean isDone();

    /**
     * Cancels this speech utterance immediately and stops its active sound events.
     *
     * @return {@code true} if the utterance was still active and was cancelled by this call
     */
    boolean stop();

    /**
     * Completes with {@code true} when playback finishes naturally, or {@code false} if stopped early or empty.
     */
    CompletableFuture<Boolean> completionFuture();
}
