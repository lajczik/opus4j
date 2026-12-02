package io.github.lajczik.opus4j;

/**
 * Base (Java 21) factory selecting the pure JNI backend.
 * Overridden by {@code META-INF/versions/22} on Java 22+ to prefer FFM with JNI fallback.
 */
final class OpusBackendFactory {
    private OpusBackendFactory() {
    }

    static OpusBackend create() {
        return JniOpusBackend.INSTANCE;
    }
}
