package io.github.lajczik.opus4j;

/**
 * Java 22+ Multi-Release overlay factory preferring {@link FfmOpusBackend},
 * with automatic fallback to {@link JniOpusBackend} if FFM native access is denied
 * ({@link IllegalCallerException}) or required C symbols are unavailable.
 */
final class OpusBackendFactory {
    private OpusBackendFactory() {
    }

    static OpusBackend create() {
        String forced = System.getProperty("opus4j.backend");
        if ("jni".equalsIgnoreCase(forced)) {
            return JniOpusBackend.INSTANCE;
        }
        try {
            return new FfmOpusBackend();
        } catch (IllegalCallerException | UnsupportedOperationException | LinkageError e) {
            return JniOpusBackend.INSTANCE;
        }
    }
}
