package io.github.lajczik.opus4j;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe {@link AutoCloseable} wrapper around a native {@code OpusEncoder}.
 * <p>
 * Supports zero-copy direct {@link ShortBuffer}/{@link ByteBuffer} encoding as well as
 * zero-allocation {@code short[]}/{@code byte[]} array overloads via {@link DirectScratch}.
 * Calling {@link #close()} is idempotent.
 */
public final class OpusEncoder implements AutoCloseable {
    private static final ThreadLocal<DirectScratch> SCRATCH = DirectScratch.threadLocal();

    private final AtomicLong handle;
    private final int sampleRate;
    private final int channels;
    private final int application;

    /**
     * Creates a new encoder with standard Discord VoIP defaults (48 kHz, stereo, {@link Opus#APPLICATION_VOIP}).
     */
    public OpusEncoder() {
        this(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO, Opus.APPLICATION_VOIP);
    }

    /**
     * Creates a new native Opus encoder.
     *
     * @param sampleRate  sample rate in Hz (e.g. 48000)
     * @param channels    number of channels (1 or 2)
     * @param application coding mode ({@link Opus#APPLICATION_VOIP}, {@link Opus#APPLICATION_AUDIO},
     *                    or {@link Opus#APPLICATION_RESTRICTED_LOWDELAY})
     */
    public OpusEncoder(int sampleRate, int channels, int application) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.application = application;
        this.handle = new AtomicLong(Opus.createEncoder(sampleRate, channels, application));
    }

    /** Returns the configured sample rate in Hz. */
    public int getSampleRate() {
        return sampleRate;
    }

    /** Returns the configured channel count. */
    public int getChannels() {
        return channels;
    }

    /** Returns the configured Opus application mode. */
    public int getApplication() {
        return application;
    }

    /**
     * Returns the raw native {@code OpusEncoder*} handle.
     *
     * @throws IllegalStateException if this encoder has been closed
     */
    public long getHandle() {
        return requireHandle();
    }

    /** Returns {@code true} if this encoder has been closed. */
    public boolean isClosed() {
        return handle.get() == 0L;
    }

    public void setBitrate(int bitrate) {
        Opus.setBitrate(requireHandle(), bitrate);
    }

    public int getBitrate() {
        return Opus.getEncoderCtl(requireHandle(), Opus.OPUS_GET_BITRATE_REQUEST);
    }

    public void setComplexity(int complexity) {
        Opus.setComplexity(requireHandle(), complexity);
    }

    public void setInbandFec(boolean enabled) {
        Opus.setInbandFec(requireHandle(), enabled);
    }

    public void setPacketLossPerc(int packetLossPerc) {
        Opus.setPacketLossPerc(requireHandle(), packetLossPerc);
    }

    public void setSignal(int signal) {
        Opus.setSignal(requireHandle(), signal);
    }

    public void reset() {
        Opus.resetEncoder(requireHandle());
    }

    /**
     * Zero-copy encode from direct {@link ShortBuffer} to direct {@link ByteBuffer}.
     *
     * @return encoded packet length in bytes
     */
    public int encode(ShortBuffer pcm, int frameSize, ByteBuffer out) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Buffers must not be null");
        }
        int requiredShorts = frameSize * channels;
        if (frameSize <= 0 || pcm.remaining() < requiredShorts) {
            throw new IllegalArgumentException(
                    "Insufficient PCM samples: required=" + requiredShorts + ", remaining=" + pcm.remaining());
        }
        return Opus.encode(requireHandle(), pcm, frameSize, out);
    }

    /**
     * Zero-copy encode from direct {@link ByteBuffer} (16-bit native-endian PCM) to direct {@link ByteBuffer}.
     *
     * @return encoded packet length in bytes
     */
    public int encode(ByteBuffer pcm, int frameSize, ByteBuffer out) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Buffers must not be null");
        }
        int requiredBytes = frameSize * channels * Short.BYTES;
        if (frameSize <= 0 || pcm.remaining() < requiredBytes) {
            throw new IllegalArgumentException(
                    "Insufficient PCM bytes: required=" + requiredBytes + ", remaining=" + pcm.remaining());
        }
        return Opus.encode(requireHandle(), pcm, frameSize, out);
    }

    /**
     * Convenience array-backed encode for {@code short[]} PCM frames (0 B/op allocation).
     *
     * @return encoded packet length in bytes
     */
    public int encode(short[] pcm, int frameSize, byte[] out) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Arrays must not be null");
        }
        return encode(pcm, 0, frameSize, out, 0, out.length);
    }

    /**
     * Convenience array-backed encode with explicit offsets (0 B/op allocation).
     *
     * @return encoded packet length in bytes
     */
    public int encode(short[] pcm, int pcmOffset, int frameSize, byte[] out, int outOffset, int maxOutBytes) {
        if (pcm == null || out == null) {
            throw new IllegalArgumentException("Arrays must not be null");
        }
        int requiredShorts = frameSize * channels;
        if (frameSize <= 0 || pcmOffset < 0 || pcmOffset + requiredShorts > pcm.length) {
            throw new IllegalArgumentException("Invalid PCM array range");
        }
        if (outOffset < 0 || maxOutBytes < 0 || outOffset + maxOutBytes > out.length) {
            throw new IllegalArgumentException("Invalid output array range");
        }
        long enc = requireHandle();
        DirectScratch scratch = SCRATCH.get();

        ShortBuffer sb = scratch.pcmShortBuffer(requiredShorts);
        ByteBuffer outBuf = scratch.packetBuffer(Math.max(1, maxOutBytes));

        sb.clear();
        sb.put(pcm, pcmOffset, requiredShorts);
        sb.flip();

        int encoded;
        long pcmAddr = scratch.pcmAddress();
        long outAddr = scratch.packetAddress();
        if (pcmAddr != 0L && outAddr != 0L && maxOutBytes > 0) {
            encoded = Opus.encodeAddress(enc, pcmAddr, frameSize, outAddr, maxOutBytes);
        } else {
            outBuf.clear();
            outBuf.limit(maxOutBytes);
            encoded = Opus.encode(enc, sb, frameSize, outBuf);
        }
        outBuf.position(0);
        outBuf.limit(encoded);
        outBuf.get(out, outOffset, encoded);
        return encoded;
    }

    @Override
    public void close() {
        long h = handle.getAndSet(0L);
        if (h != 0L) {
            Opus.destroyEncoder(h);
        }
    }

    private long requireHandle() {
        long h = handle.get();
        if (h == 0L) {
            throw new IllegalStateException("OpusEncoder is closed");
        }
        return h;
    }
}
