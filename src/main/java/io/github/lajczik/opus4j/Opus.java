package io.github.lajczik.opus4j;

import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.locks.StampedLock;

/**
 * Low-level core bindings for Xiph.Org {@code libopus} 1.6.1.
 * <p>
 * Automatically uses Java 22+ Foreign Function &amp; Memory (FFM) when running on Java 22+
 * with native access permitted, and seamlessly falls back to pure JNI on Java 21 or when
 * restricted native access throws {@link IllegalCallerException}.
 * <p>
 * All methods in this class have zero third-party runtime dependencies.
 */
public final class Opus {
    /** Standard Discord / VoIP sample rate (48 kHz). */
    public static final int SAMPLE_RATE_48K = 48_000;
    /** Mono channel count (1). */
    public static final int CHANNELS_MONO = 1;
    /** Stereo channel count (2). */
    public static final int CHANNELS_STEREO = 2;
    /** 10 ms frame size per channel at 48 kHz (480 samples). */
    public static final int FRAME_SIZE_10MS = 480;
    /** 20 ms frame size per channel at 48 kHz (960 samples). */
    public static final int FRAME_SIZE_20MS = 960;
    /** 40 ms frame size per channel at 48 kHz (1920 samples). */
    public static final int FRAME_SIZE_40MS = 1920;
    /** 60 ms frame size per channel at 48 kHz (2880 samples). */
    public static final int FRAME_SIZE_60MS = 2880;
    /** Recommended maximum encoded Opus packet buffer size in bytes. */
    public static final int MAX_PACKET_SIZE = 4000;

    // Error codes (opus_defines.h)
    public static final int OPUS_OK = 0;
    public static final int OPUS_BAD_ARG = -1;
    public static final int OPUS_BUFFER_TOO_SMALL = -2;
    public static final int OPUS_INTERNAL_ERROR = -3;
    public static final int OPUS_INVALID_PACKET = -4;
    public static final int OPUS_UNIMPLEMENTED = -5;
    public static final int OPUS_INVALID_STATE = -6;
    public static final int OPUS_ALLOC_FAIL = -7;

    // Applications
    public static final int APPLICATION_VOIP = 2048;
    public static final int APPLICATION_AUDIO = 2049;
    public static final int APPLICATION_RESTRICTED_LOWDELAY = 2051;

    // CTL values
    public static final int AUTO = -1000;
    public static final int BITRATE_MAX = -1;
    public static final int SIGNAL_AUTO = -1000;
    public static final int SIGNAL_VOICE = 3001;
    public static final int SIGNAL_MUSIC = 3002;

    // CTL request codes
    public static final int OPUS_SET_BITRATE_REQUEST = 4002;
    public static final int OPUS_GET_BITRATE_REQUEST = 4003;
    public static final int OPUS_SET_COMPLEXITY_REQUEST = 4010;
    public static final int OPUS_GET_COMPLEXITY_REQUEST = 4011;
    public static final int OPUS_SET_INBAND_FEC_REQUEST = 4012;
    public static final int OPUS_GET_INBAND_FEC_REQUEST = 4013;
    public static final int OPUS_SET_PACKET_LOSS_PERC_REQUEST = 4014;
    public static final int OPUS_GET_PACKET_LOSS_PERC_REQUEST = 4015;
    public static final int OPUS_SET_SIGNAL_REQUEST = 4024;
    public static final int OPUS_GET_SIGNAL_REQUEST = 4025;
    public static final int OPUS_RESET_STATE = 4028;

    private static final Object INIT_LOCK = new Object();
    private static volatile OpusBackend activeBackend;
    private static volatile OpusBackend jniBackend;
    private static final HandleRegistry HANDLES = new HandleRegistry();

    private Opus() {
    }

    /**
     * Ensures the native library and backend are loaded and initialized.
     */
    public static void ensureLoaded() {
        if (activeBackend != null) {
            return;
        }
        synchronized (INIT_LOCK) {
            if (activeBackend == null) {
                OpusNativeLoader.ensureLoaded();
                activeBackend = OpusBackendFactory.create();
            }
        }
    }

    /**
     * Loads the native library from an explicit path and initializes the backend.
     *
     * @param libraryPath path to {@code opus4j.dll}, {@code libopus4j.so}, or {@code libopus4j.dylib}
     */
    public static void loadFrom(Path libraryPath) {
        Objects.requireNonNull(libraryPath, "libraryPath");
        synchronized (INIT_LOCK) {
            OpusNativeLoader.loadFrom(libraryPath);
            if (activeBackend == null) {
                activeBackend = OpusBackendFactory.create();
            }
        }
    }

    /**
     * Returns whether the native library and backend have been initialized.
     *
     * @return {@code true} if loaded
     */
    public static boolean isLoaded() {
        return activeBackend != null && OpusNativeLoader.isLoaded();
    }

    /**
     * Returns the active backend name: {@code "FFM"} on Java 22+ (when native access is enabled)
     * or {@code "JNI"} on Java 21 / fallback.
     *
     * @return {@code "FFM"} or {@code "JNI"}
     */
    public static String getBackendName() {
        return backend().name();
    }

    /**
     * Returns the {@code libopus} version string (e.g. {@code "libopus 1.6.1"}).
     *
     * @return native version string
     */
    public static String getVersionString() {
        return backend().getVersionString();
    }

    /**
     * Converts a native {@code OPUS_*} error code into a human-readable message.
     *
     * @param errorCode negative error code
     * @return error description string
     */
    public static String strerror(int errorCode) {
        return backend().strerror(errorCode);
    }

    static OpusBackend backend() {
        OpusBackend b = activeBackend;
        if (b == null) {
            ensureLoaded();
            b = activeBackend;
        }
        return b;
    }

    static OpusBackend jniBackend() {
        ensureLoaded();
        OpusBackend j = jniBackend;
        if (j == null) {
            synchronized (INIT_LOCK) {
                j = jniBackend;
                if (j == null) {
                    OpusBackend active = activeBackend;
                    j = "JNI".equals(active.name()) ? active : JniOpusBackend.INSTANCE;
                    jniBackend = j;
                }
            }
        }
        return j;
    }

    /**
     * Allocates and initializes a native {@code OpusEncoder}.
     *
     * @param sampleRate  sampling rate in Hz (e.g. {@link #SAMPLE_RATE_48K})
     * @param channels    number of channels (1 or 2)
     * @param application coding mode ({@link #APPLICATION_VOIP}, {@link #APPLICATION_AUDIO},
     *                    or {@link #APPLICATION_RESTRICTED_LOWDELAY})
     * @return native encoder handle
     */
    public static long createEncoder(int sampleRate, int channels, int application) {
        OpusBackend b = backend();
        int[] err = new int[1];
        long handle = b.createEncoder(sampleRate, channels, application, err);
        if (err[0] != OPUS_OK || handle == 0L) {
            if (handle != 0L) {
                b.destroyEncoder(handle);
            }
            int code = err[0] != OPUS_OK ? err[0] : OPUS_ALLOC_FAIL;
            throw new OpusException(code, b.strerror(code));
        }
        HANDLES.put(handle, true);
        return handle;
    }

    /**
     * Destroys a native {@code OpusEncoder} handle. Passing {@code 0L} is a no-op.
     *
     * @param encoder native encoder handle
     */
    public static void destroyEncoder(long encoder) {
        if (encoder != 0L) {
            HANDLES.remove(encoder);
            backend().destroyEncoder(encoder);
        }
    }

    /**
     * Allocates and initializes a native {@code OpusDecoder}.
     *
     * @param sampleRate sampling rate in Hz (e.g. {@link #SAMPLE_RATE_48K})
     * @param channels   number of channels (1 or 2)
     * @return native decoder handle
     */
    public static long createDecoder(int sampleRate, int channels) {
        OpusBackend b = backend();
        int[] err = new int[1];
        long handle = b.createDecoder(sampleRate, channels, err);
        if (err[0] != OPUS_OK || handle == 0L) {
            if (handle != 0L) {
                b.destroyDecoder(handle);
            }
            int code = err[0] != OPUS_OK ? err[0] : OPUS_ALLOC_FAIL;
            throw new OpusException(code, b.strerror(code));
        }
        HANDLES.put(handle, false);
        return handle;
    }

    /**
     * Destroys a native {@code OpusDecoder} handle. Passing {@code 0L} is a no-op.
     *
     * @param decoder native decoder handle
     */
    public static void destroyDecoder(long decoder) {
        if (decoder != 0L) {
            HANDLES.remove(decoder);
            backend().destroyDecoder(decoder);
        }
    }

    /**
     * Configures encoder bitrate in bits per second ({@link #AUTO} or {@link #BITRATE_MAX} or 500..512000).
     */
    public static void setBitrate(long encoder, int bitrate) {
        encoderCtl(encoder, OPUS_SET_BITRATE_REQUEST, bitrate);
    }

    /**
     * Configures encoder computational complexity (0..10).
     */
    public static void setComplexity(long encoder, int complexity) {
        encoderCtl(encoder, OPUS_SET_COMPLEXITY_REQUEST, complexity);
    }

    /**
     * Enables or disables encoder in-band Forward Error Correction (FEC).
     */
    public static void setInbandFec(long encoder, boolean enabled) {
        encoderCtl(encoder, OPUS_SET_INBAND_FEC_REQUEST, enabled ? 1 : 0);
    }

    /**
     * Configures expected packet loss percentage (0..100) for FEC optimization.
     */
    public static void setPacketLossPerc(long encoder, int packetLossPerc) {
        encoderCtl(encoder, OPUS_SET_PACKET_LOSS_PERC_REQUEST, packetLossPerc);
    }

    /**
     * Hints the type of signal being encoded ({@link #SIGNAL_AUTO}, {@link #SIGNAL_VOICE}, {@link #SIGNAL_MUSIC}).
     */
    public static void setSignal(long encoder, int signal) {
        encoderCtl(encoder, OPUS_SET_SIGNAL_REQUEST, signal);
    }

    /**
     * Resets the codec state of either an encoder or decoder handle.
     *
     * @param handle encoder or decoder handle
     */
    public static void reset(long handle) {
        if (handle == 0L) {
            throw new OpusException(OPUS_BAD_ARG, strerror(OPUS_BAD_ARG));
        }
        if (HANDLES.isEncoder(handle)) {
            resetEncoder(handle);
        } else {
            resetDecoder(handle);
        }
    }

    /**
     * Resets the internal state of an encoder handle.
     */
    public static void resetEncoder(long encoder) {
        OpusBackend b = backend();
        checkRc(b, b.encoderCtlNoArg(encoder, OPUS_RESET_STATE));
    }

    /**
     * Resets the internal state of a decoder handle.
     */
    public static void resetDecoder(long decoder) {
        OpusBackend b = backend();
        checkRc(b, b.decoderCtlNoArg(decoder, OPUS_RESET_STATE));
    }

    /**
     * Issues a generic integer setter CTL to an encoder handle.
     */
    public static void encoderCtl(long encoder, int request, int value) {
        OpusBackend b = backend();
        checkRc(b, b.encoderCtl(encoder, request, value));
    }

    /**
     * Issues a generic integer getter CTL to an encoder handle.
     */
    public static int getEncoderCtl(long encoder, int request) {
        OpusBackend b = backend();
        int[] out = new int[1];
        checkRc(b, b.encoderCtlGet(encoder, request, out));
        return out[0];
    }

    /**
     * Issues a generic integer setter CTL to a decoder handle.
     */
    public static void decoderCtl(long decoder, int request, int value) {
        OpusBackend b = backend();
        checkRc(b, b.decoderCtl(decoder, request, value));
    }

    /**
     * Issues a generic integer getter CTL to a decoder handle.
     */
    public static int getDecoderCtl(long decoder, int request) {
        OpusBackend b = backend();
        int[] out = new int[1];
        checkRc(b, b.decoderCtlGet(decoder, request, out));
        return out[0];
    }

    /**
     * Encodes 16-bit PCM directly from raw native memory addresses with zero heap allocations.
     *
     * @param encoder     native encoder handle
     * @param pcmAddress  native address of interleaved 16-bit PCM samples
     * @param frameSize   samples per channel in this frame
     * @param outAddress  native address of destination packet buffer
     * @param maxOutBytes capacity of destination buffer in bytes
     * @return encoded packet size in bytes
     */
    public static int encodeAddress(
            long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
        OpusBackend b = backend();
        return checkPositive(b, b.encodeAddress(encoder, pcmAddress, frameSize, outAddress, maxOutBytes));
    }

    /**
     * Encodes 32-bit float PCM directly from raw native memory addresses with zero heap allocations.
     */
    public static int encodeFloatAddress(
            long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
        OpusBackend b = backend();
        return checkPositive(b, b.encodeFloatAddress(encoder, pcmAddress, frameSize, outAddress, maxOutBytes));
    }

    /**
     * Decodes an Opus packet (or runs PLC when {@code inAddress == 0L}) directly across raw native addresses.
     *
     * @param decoder      native decoder handle
     * @param inAddress    native address of Opus packet, or {@code 0L} for Packet Loss Concealment (PLC)
     * @param inLength     compressed packet length in bytes ({@code 0} for PLC)
     * @param pcmOutAddress native address of destination 16-bit PCM buffer
     * @param frameSize    maximum samples per channel to decode
     * @param decodeFec    {@code 1} to decode in-band FEC from next packet, {@code 0} otherwise
     * @return number of decoded samples per channel
     */
    public static int decodeAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
        OpusBackend b = backend();
        return checkPositive(b, b.decodeAddress(decoder, inAddress, inLength, pcmOutAddress, frameSize, decodeFec));
    }

    /**
     * Decodes an Opus packet into 32-bit float PCM directly across raw native addresses.
     */
    public static int decodeFloatAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
        OpusBackend b = backend();
        return checkPositive(b, b.decodeFloatAddress(decoder, inAddress, inLength, pcmOutAddress, frameSize, decodeFec));
    }

    /**
     * Zero-copy encode using direct {@link ShortBuffer} and direct {@link ByteBuffer}.
     * Reads from {@code pcm.position()} and writes to {@code out.position()} without mutating positions.
     *
     * @return encoded packet size in bytes
     */
    public static int encode(long encoder, ShortBuffer pcm, int frameSize, ByteBuffer out) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Buffers must not be null");
        }
        if (out.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (frameSize <= 0 || pcm.remaining() < frameSize) {
            throw new IllegalArgumentException("Insufficient PCM samples for frameSize=" + frameSize);
        }
        OpusBackend b = backend();
        return checkPositive(b, b.encodeBuffer(encoder, pcm, frameSize, out));
    }

    /**
     * Zero-copy encode using direct {@link ByteBuffer} holding 16-bit native-endian PCM samples
     * and direct {@link ByteBuffer} packet output, without mutating buffer positions.
     *
     * @return encoded packet size in bytes
     */
    public static int encode(long encoder, ByteBuffer pcm, int frameSize, ByteBuffer out) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Buffers must not be null");
        }
        if (out.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (frameSize <= 0 || pcm.remaining() < frameSize * Short.BYTES) {
            throw new IllegalArgumentException("Insufficient PCM bytes for frameSize=" + frameSize);
        }
        OpusBackend b = backend();
        return checkPositive(b, b.encodeBytesBuffer(encoder, pcm, frameSize, out));
    }

    /**
     * Zero-copy decode using direct {@link ByteBuffer} (or {@code null} for PLC) and direct {@link ShortBuffer}.
     * Reads from {@code in.position()} and writes to {@code pcmOut.position()} without mutating positions.
     *
     * @return decoded samples per channel
     */
    public static int decode(long decoder, ByteBuffer in, ShortBuffer pcmOut, int frameSize, int decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        if (pcmOut.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (frameSize <= 0 || pcmOut.remaining() < frameSize) {
            throw new IllegalArgumentException("Insufficient PCM output capacity for frameSize=" + frameSize);
        }
        OpusBackend b = backend();
        return checkPositive(b, b.decodeBuffer(decoder, in, pcmOut, frameSize, decodeFec));
    }

    /**
     * Zero-copy decode using direct {@link ByteBuffer} (or {@code null} for PLC) into a direct
     * {@link ByteBuffer} receiving 16-bit native-endian PCM, without mutating buffer positions.
     *
     * @return decoded samples per channel
     */
    public static int decode(long decoder, ByteBuffer in, ByteBuffer pcmOut, int frameSize, int decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        if (pcmOut.isReadOnly()) {
            throw new ReadOnlyBufferException();
        }
        if (frameSize <= 0 || pcmOut.remaining() < frameSize * Short.BYTES) {
            throw new IllegalArgumentException("Insufficient PCM output byte capacity for frameSize=" + frameSize);
        }
        OpusBackend b = backend();
        return checkPositive(b, b.decodeBytesBuffer(decoder, in, pcmOut, frameSize, decodeFec));
    }

    private static void checkRc(OpusBackend b, int rc) {
        if (rc < OPUS_OK) {
            throw new OpusException(rc, b.strerror(rc));
        }
    }

    private static int checkPositive(OpusBackend b, int rc) {
        if (rc < 0) {
            throw new OpusException(rc, b.strerror(rc));
        }
        return rc;
    }

    /**
     * Lock-free optimistic-read primitive {@code long -> byte} table tracking encoder vs decoder handles
     * for {@link #reset(long)} dispatch with 0 bytes allocated.
     */
    private static final class HandleRegistry {
        private static final int KIND_DECODER = 1;
        private static final int KIND_ENCODER = 2;

        private final StampedLock lock = new StampedLock();
        private long[] keys = new long[64];
        private byte[] kinds = new byte[64];
        private int size;

        void put(long handle, boolean isEncoder) {
            byte kind = (byte) (isEncoder ? KIND_ENCODER : KIND_DECODER);
            long stamp = lock.writeLock();
            try {
                if ((size + 1) * 10 >= keys.length * 7) {
                    rehash(keys.length * 2);
                }
                if (insert(keys, kinds, handle, kind)) {
                    size++;
                }
            } finally {
                lock.unlockWrite(stamp);
            }
        }

        void remove(long handle) {
            long stamp = lock.writeLock();
            try {
                int mask = keys.length - 1;
                int idx = mix(handle) & mask;
                while (keys[idx] != 0L) {
                    if (keys[idx] == handle) {
                        deleteSlot(idx, mask);
                        size--;
                        return;
                    }
                    idx = (idx + 1) & mask;
                }
            } finally {
                lock.unlockWrite(stamp);
            }
        }

        boolean isEncoder(long handle) {
            long stamp = lock.tryOptimisticRead();
            long[] ks = this.keys;
            byte[] vs = this.kinds;
            int val = probe(ks, vs, handle);
            if (lock.validate(stamp)) {
                return val == KIND_ENCODER;
            }
            stamp = lock.readLock();
            try {
                return probe(this.keys, this.kinds, handle) == KIND_ENCODER;
            } finally {
                lock.unlockRead(stamp);
            }
        }

        private static int probe(long[] ks, byte[] vs, long handle) {
            int mask = ks.length - 1;
            int idx = mix(handle) & mask;
            while (true) {
                long k = ks[idx];
                if (k == 0L) {
                    return 0;
                }
                if (k == handle) {
                    return vs[idx];
                }
                idx = (idx + 1) & mask;
            }
        }

        private static boolean insert(long[] ks, byte[] vs, long handle, byte kind) {
            int mask = ks.length - 1;
            int idx = mix(handle) & mask;
            while (ks[idx] != 0L && ks[idx] != handle) {
                idx = (idx + 1) & mask;
            }
            boolean isNew = ks[idx] == 0L;
            ks[idx] = handle;
            vs[idx] = kind;
            return isNew;
        }

        private void deleteSlot(int idx, int mask) {
            int next = (idx + 1) & mask;
            while (keys[next] != 0L) {
                int natural = mix(keys[next]) & mask;
                boolean wrap = (idx <= next)
                        ? (natural <= idx || natural > next)
                        : (natural <= idx && natural > next);
                if (wrap) {
                    keys[idx] = keys[next];
                    kinds[idx] = kinds[next];
                    idx = next;
                }
                next = (next + 1) & mask;
            }
            keys[idx] = 0L;
            kinds[idx] = 0;
        }

        private void rehash(int newCap) {
            long[] newKeys = new long[newCap];
            byte[] newKinds = new byte[newCap];
            for (int i = 0; i < keys.length; i++) {
                if (keys[i] != 0L) {
                    insert(newKeys, newKinds, keys[i], kinds[i]);
                }
            }
            this.keys = newKeys;
            this.kinds = newKinds;
        }

        private static int mix(long z) {
            z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
            z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
            return (int) (z ^ (z >>> 31));
        }
    }
}
