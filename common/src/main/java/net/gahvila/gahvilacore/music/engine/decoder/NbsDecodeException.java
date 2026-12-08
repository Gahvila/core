package net.gahvila.gahvilacore.music.engine.decoder;

/**
 * Exception thrown when an NBS binary stream is malformed or corrupted.
 * Leverages Java 25 Flexible Constructor Bodies for immediate stream boundary sanity checks.
 */
public class NbsDecodeException extends RuntimeException {

    public NbsDecodeException(String reason, long byteOffset) {
        // Java 25 Flexible Constructor Bodies: pre-super validation
        if (byteOffset < 0) {
            throw new IllegalArgumentException("Byte offset cannot be negative: " + byteOffset);
        }
        String detailedMessage = "[NBS Decoder Error] %s at byte position %d".formatted(reason, byteOffset);
        super(detailedMessage);
    }

    public NbsDecodeException(String message, Throwable cause) {
        if (cause == null) {
            throw new IllegalArgumentException("Cause cannot be null");
        }
        super(message, cause);
    }
}
