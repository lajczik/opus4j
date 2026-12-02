package io.github.lajczik.opus4j;

/**
 * Unchecked exception thrown when a native {@code libopus} operation fails.
 */
public class OpusException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int errorCode;

    /**
     * Creates an {@code OpusException} with the given Opus error code and detail message.
     *
     * @param errorCode native {@code OPUS_*} error code (negative integer)
     * @param message   human-readable description
     */
    public OpusException(int errorCode, String message) {
        super(message + " (code=" + errorCode + ")");
        this.errorCode = errorCode;
    }

    /**
     * Creates an {@code OpusException} resolving the message via {@link Opus#strerror(int)} if loaded.
     *
     * @param errorCode native {@code OPUS_*} error code
     */
    public OpusException(int errorCode) {
        this(errorCode, resolveMessage(errorCode));
    }

    private static String resolveMessage(int errorCode) {
        if (OpusNativeLoader.isLoaded()) {
            try {
                return Opus.strerror(errorCode);
            } catch (Throwable ignored) {
                // Fall back to numeric error description
            }
        }
        return "Opus error";
    }

    /**
     * Returns the native {@code libopus} error code associated with this exception.
     *
     * @return the {@code OPUS_*} error code
     */
    public int getErrorCode() {
        return errorCode;
    }
}
