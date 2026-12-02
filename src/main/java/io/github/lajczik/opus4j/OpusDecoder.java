package io.github.lajczik.opus4j;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe {@link AutoCloseable} wrapper around a native {@code OpusDecoder}.
 * <p>
 * Supports zero-copy direct {@link ByteBuffer}/{@link ShortBuffer} decoding, Packet Loss Concealment (PLC)
 * when input is {@code null}, and zero-allocation {@code byte[]}/{@code short[]} array overloads
 * via {@link DirectScratch}. Calling {@link #close()} is idempotent.
 */
public final class OpusDecoder implements AutoCloseable {
    private static final ThreadLocal<DirectScratch> SCRATCH = DirectScratch.threadLocal();

    private final AtomicLong handle;
    private final int sampleRate;
    private final int channels;

    /**
     * Creates a new decoder with standard Discord VoIP defaults (48 kHz, stereo).
     */
    public OpusDecoder() {
        this(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO);
    }

    /**
     * Creates a new native Opus decoder.
     *
     * @param sampleRate sample rate in Hz (e.g. 48000)
     * @param channels   number of channels (1 or 2)
     */
    public OpusDecoder(int sampleRate, int channels) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.handle = new AtomicLong(Opus.createDecoder(sampleRate, channels));
    }

    /** Returns the configured sample rate in Hz. */
    public int getSampleRate() {
        return sampleRate;
    }

    /** Returns the configured channel count. */
    public int getChannels() {
        return channels;
    }

    /**
     * Returns the raw native {@code OpusDecoder*} handle.
     *
     * @throws IllegalStateException if this decoder has been closed
     */
    public long getHandle() {
        return requireHandle();
    }

    /** Returns {@code true} if this decoder has been closed. */
    public boolean isClosed() {
        return handle.get() == 0L;
    }

    public void reset() {
        Opus.resetDecoder(requireHandle());
    }

    /**
     * Zero-copy decode from direct {@link ByteBuffer} (or {@code null} for PLC) into direct {@link ShortBuffer}.
     *
     * @return decoded samples per channel
     */
    public int decode(ByteBuffer in, ShortBuffer pcmOut, int frameSize, boolean decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        int requiredShorts = frameSize * channels;
        if (frameSize <= 0 || pcmOut.remaining() < requiredShorts) {
            throw new IllegalArgumentException(
                    "Insufficient PCM output capacity: required=" + requiredShorts + ", remaining=" + pcmOut.remaining());
        }
        return Opus.decode(requireHandle(), in, pcmOut, frameSize, decodeFec ? 1 : 0);
    }

    /**
     * Zero-copy decode without FEC into direct {@link ShortBuffer}.
     */
    public int decode(ByteBuffer in, ShortBuffer pcmOut, int frameSize) {
        return decode(in, pcmOut, frameSize, false);
    }

    /**
     * Zero-copy decode from direct {@link ByteBuffer} (or {@code null} for PLC) into direct {@link ByteBuffer}
     * receiving 16-bit native-endian PCM.
     *
     * @return decoded samples per channel
     */
    public int decode(ByteBuffer in, ByteBuffer pcmOut, int frameSize, boolean decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        int requiredBytes = frameSize * channels * Short.BYTES;
        if (frameSize <= 0 || pcmOut.remaining() < requiredBytes) {
            throw new IllegalArgumentException(
                    "Insufficient PCM byte output capacity: required=" + requiredBytes + ", remaining=" + pcmOut.remaining());
        }
        return Opus.decode(requireHandle(), in, pcmOut, frameSize, decodeFec ? 1 : 0);
    }

    /**
     * Zero-copy decode without FEC into direct {@link ByteBuffer}.
     */
    public int decode(ByteBuffer in, ByteBuffer pcmOut, int frameSize) {
        return decode(in, pcmOut, frameSize, false);
    }

    /**
     * Convenience array-backed decode ({@code in} may be {@code null} for PLC, 0 B/op allocation).
     *
     * @return decoded samples per channel
     */
    public int decode(byte[] in, short[] pcmOut, int frameSize, boolean decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        int len = in != null ? in.length : 0;
        return decode(in, 0, len, pcmOut, 0, frameSize, decodeFec);
    }

    /**
     * Convenience array-backed decode with explicit offsets ({@code in} may be {@code null} for PLC, 0 B/op allocation).
     *
     * @return decoded samples per channel
     */
    public int decode(
            byte[] in, int inOffset, int inLength,
            short[] pcmOut, int pcmOutOffset, int frameSize, boolean decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        int requiredShorts = frameSize * channels;
        if (frameSize <= 0 || pcmOutOffset < 0 || pcmOutOffset + requiredShorts > pcmOut.length) {
            throw new IllegalArgumentException("Invalid PCM output array range");
        }
        if (in != null && (inOffset < 0 || inLength < 0 || inOffset + inLength > in.length)) {
            throw new IllegalArgumentException("Invalid input array range");
        }
        long dec = requireHandle();
        DirectScratch scratch = SCRATCH.get();

        ByteBuffer inBuf = null;
        if (in != null) {
            inBuf = scratch.packetBuffer(Math.max(1, inLength));
            inBuf.clear();
            inBuf.put(in, inOffset, inLength);
            inBuf.flip();
        }

        ShortBuffer sb = scratch.pcmShortBuffer(requiredShorts);
        int fecFlag = decodeFec ? 1 : 0;
        int decodedSamples;
        long pcmAddr = scratch.pcmAddress();
        long pktAddr = scratch.packetAddress();
        if (pcmAddr != 0L && (inBuf == null || pktAddr != 0L)) {
            decodedSamples = Opus.decodeAddress(
                    dec, inBuf != null ? pktAddr : 0L, inLength, pcmAddr, frameSize, fecFlag);
        } else {
            sb.clear();
            sb.limit(requiredShorts);
            decodedSamples = Opus.decode(dec, inBuf, sb, frameSize, fecFlag);
        }

        sb.position(0);
        sb.limit(decodedSamples * channels);
        sb.get(pcmOut, pcmOutOffset, decodedSamples * channels);
        return decodedSamples;
    }

    @Override
    public void close() {
        long h = handle.getAndSet(0L);
        if (h != 0L) {
            Opus.destroyDecoder(h);
        }
    }

    private long requireHandle() {
        long h = handle.get();
        if (h == 0L) {
            throw new IllegalStateException("OpusDecoder is closed");
        }
        return h;
    }
}
