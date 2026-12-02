package io.github.lajczik.opus4j;

import io.netty.buffer.ByteBuf;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Dedicated Netty {@link ByteBuf} integration for {@code opus4j}.
 * <p>
 * This is the only class in the library that imports {@code io.netty.buffer.ByteBuf};
 * users without Netty on the runtime classpath can use {@link Opus}, {@link OpusEncoder},
 * and {@link OpusDecoder} with zero dependencies.
 * <p>
 * When both buffers expose a native memory address ({@link ByteBuf#hasMemoryAddress()},
 * standard for {@code PooledByteBufAllocator} and {@code AdaptiveByteBufAllocator} direct buffers),
 * {@link #encode} and {@link #decode} operate directly on {@code memoryAddress() + index}
 * with 0 B/op heap allocations and without creating intermediate NIO {@code ByteBuffer} views.
 * Heap and {@code CompositeByteBuf} instances are handled transparently via reusable
 * thread-local direct scratch buffers.
 */
public final class NettyOpus {
    private static final ThreadLocal<ByteBuffer> SCRATCH_PCM =
            ThreadLocal.withInitial(() -> ByteBuffer.allocateDirect(16384).order(ByteOrder.nativeOrder()));
    private static final ThreadLocal<ByteBuffer> SCRATCH_PACKET =
            ThreadLocal.withInitial(() -> ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE));

    private NettyOpus() {
    }

    /**
     * Encodes 16-bit native-endian PCM from {@code pcmIn} into {@code opusOut},
     * advancing {@code pcmIn.readerIndex()} and {@code opusOut.writerIndex()}.
     */
    public static int encode(OpusEncoder encoder, ByteBuf pcmIn, int frameSize, ByteBuf opusOut) {
        if (encoder == null) {
            throw new IllegalArgumentException("encoder must not be null");
        }
        return encode(encoder.getHandle(), pcmIn, frameSize, encoder.getChannels(), opusOut);
    }

    /**
     * Encodes 16-bit native-endian PCM from {@code pcmIn} into {@code opusOut} using the channel count
     * associated with {@code encoderHandle} (defaults to stereo for unregistered handles).
     */
    public static int encode(long encoderHandle, ByteBuf pcmIn, int frameSize, ByteBuf opusOut) {
        return encode(encoderHandle, pcmIn, frameSize, Opus.encoderChannels(encoderHandle), opusOut);
    }

    /**
     * Encodes 16-bit native-endian PCM from {@code pcmIn} into {@code opusOut} with explicit channel count,
     * advancing {@code pcmIn.readerIndex()} and {@code opusOut.writerIndex()}.
     */
    public static int encode(long encoderHandle, ByteBuf pcmIn, int frameSize, int channels, ByteBuf opusOut) {
        if (pcmIn == null || opusOut == null) {
            throw new IllegalArgumentException("ByteBuf arguments must not be null");
        }
        if (frameSize <= 0 || channels <= 0) {
            throw new IllegalArgumentException("frameSize and channels must be positive");
        }
        int pcmBytes = frameSize * channels * Short.BYTES;
        if (pcmIn.readableBytes() < pcmBytes) {
            throw new IllegalArgumentException(
                    "Insufficient PCM bytes in ByteBuf: required=" + pcmBytes + ", readable=" + pcmIn.readableBytes());
        }

        if (opusOut.writableBytes() == 0 && opusOut.maxWritableBytes() > 0) {
            opusOut.ensureWritable(Math.min(Opus.MAX_PACKET_SIZE, opusOut.maxWritableBytes()));
        } else {
            opusOut.ensureWritable(opusOut.writableBytes());
        }
        int maxOutBytes = opusOut.writableBytes();
        if (maxOutBytes == 0) {
            throw new OpusException(Opus.OPUS_BUFFER_TOO_SMALL, Opus.strerror(Opus.OPUS_BUFFER_TOO_SMALL));
        }

        if (pcmIn.hasMemoryAddress() && opusOut.hasMemoryAddress()) {
            long pcmAddr = pcmIn.memoryAddress() + pcmIn.readerIndex();
            long outAddr = opusOut.memoryAddress() + opusOut.writerIndex();
            int encoded = Opus.encodeAddress(encoderHandle, pcmAddr, frameSize, outAddr, maxOutBytes);
            pcmIn.readerIndex(pcmIn.readerIndex() + pcmBytes);
            opusOut.writerIndex(opusOut.writerIndex() + encoded);
            return encoded;
        }

        return encodeFallback(encoderHandle, pcmIn, pcmBytes, frameSize, opusOut, maxOutBytes);
    }

    /**
     * Decodes an Opus packet from {@code opusIn} (or runs PLC if {@code opusIn == null}) into {@code pcmOut},
     * advancing {@code opusIn.readerIndex()} (when non-null) and {@code pcmOut.writerIndex()}.
     */
    public static int decode(OpusDecoder decoder, ByteBuf opusIn, ByteBuf pcmOut, int frameSize, boolean decodeFec) {
        if (decoder == null) {
            throw new IllegalArgumentException("decoder must not be null");
        }
        return decode(decoder.getHandle(), opusIn, pcmOut, frameSize, decoder.getChannels(), decodeFec);
    }

    /**
     * Decodes an Opus packet from {@code opusIn} (or runs PLC if {@code opusIn == null}) into {@code pcmOut},
     * using the channel count associated with {@code decoderHandle}.
     */
    public static int decode(long decoderHandle, ByteBuf opusIn, ByteBuf pcmOut, int frameSize, boolean decodeFec) {
        return decode(decoderHandle, opusIn, pcmOut, frameSize, Opus.decoderChannels(decoderHandle), decodeFec);
    }

    /**
     * Decodes an Opus packet from {@code opusIn} (or runs PLC if {@code opusIn == null}) into {@code pcmOut}
     * with explicit channel count, advancing buffer indices automatically.
     */
    public static int decode(
            long decoderHandle, ByteBuf opusIn, ByteBuf pcmOut, int frameSize, int channels, boolean decodeFec) {
        if (pcmOut == null) {
            throw new IllegalArgumentException("pcmOut must not be null");
        }
        if (frameSize <= 0 || channels <= 0) {
            throw new IllegalArgumentException("frameSize and channels must be positive");
        }
        int maxPcmBytes = frameSize * channels * Short.BYTES;
        pcmOut.ensureWritable(maxPcmBytes);

        int inLen = opusIn != null ? opusIn.readableBytes() : 0;
        int fecFlag = decodeFec ? 1 : 0;

        if ((opusIn == null || opusIn.hasMemoryAddress()) && pcmOut.hasMemoryAddress()) {
            long inAddr = opusIn != null ? opusIn.memoryAddress() + opusIn.readerIndex() : 0L;
            long outAddr = pcmOut.memoryAddress() + pcmOut.writerIndex();
            int decodedSamples = Opus.decodeAddress(decoderHandle, inAddr, inLen, outAddr, frameSize, fecFlag);
            if (opusIn != null) {
                opusIn.readerIndex(opusIn.readerIndex() + inLen);
            }
            pcmOut.writerIndex(pcmOut.writerIndex() + decodedSamples * channels * Short.BYTES);
            return decodedSamples;
        }

        return decodeFallback(decoderHandle, opusIn, inLen, pcmOut, maxPcmBytes, frameSize, channels, fecFlag);
    }

    private static int encodeFallback(
            long encoderHandle, ByteBuf pcmIn, int pcmBytes, int frameSize, ByteBuf opusOut, int maxOutBytes) {
        ByteBuffer pcmBuf = ensureCapacity(SCRATCH_PCM, pcmBytes, true);
        pcmBuf.clear();
        pcmBuf.limit(pcmBytes);
        pcmIn.getBytes(pcmIn.readerIndex(), pcmBuf);
        pcmBuf.flip();

        ByteBuffer outBuf = ensureCapacity(SCRATCH_PACKET, maxOutBytes, false);
        outBuf.clear();
        outBuf.limit(maxOutBytes);

        int encoded = Opus.encodeByteBuffer(encoderHandle, pcmBuf, frameSize, outBuf);
        outBuf.position(0);
        outBuf.limit(encoded);
        opusOut.writeBytes(outBuf);
        pcmIn.readerIndex(pcmIn.readerIndex() + pcmBytes);
        return encoded;
    }

    private static int decodeFallback(
            long decoderHandle, ByteBuf opusIn, int inLen, ByteBuf pcmOut,
            int maxPcmBytes, int frameSize, int channels, int fecFlag) {
        ByteBuffer inBuf = null;
        if (opusIn != null) {
            inBuf = ensureCapacity(SCRATCH_PACKET, Math.max(1, inLen), false);
            inBuf.clear();
            inBuf.limit(inLen);
            opusIn.getBytes(opusIn.readerIndex(), inBuf);
            inBuf.flip();
        }

        ByteBuffer pcmBuf = ensureCapacity(SCRATCH_PCM, maxPcmBytes, true);
        pcmBuf.clear();
        pcmBuf.limit(maxPcmBytes);

        int decodedSamples = Opus.decodeByteBuffer(decoderHandle, inBuf, pcmBuf, frameSize, fecFlag);
        int writtenBytes = decodedSamples * channels * Short.BYTES;
        pcmBuf.position(0);
        pcmBuf.limit(writtenBytes);
        pcmOut.writeBytes(pcmBuf);
        if (opusIn != null) {
            opusIn.readerIndex(opusIn.readerIndex() + inLen);
        }
        return decodedSamples;
    }

    private static ByteBuffer ensureCapacity(ThreadLocal<ByteBuffer> holder, int requiredBytes, boolean nativeOrder) {
        ByteBuffer buf = holder.get();
        if (buf.capacity() < requiredBytes) {
            buf = ByteBuffer.allocateDirect(requiredBytes);
            if (nativeOrder) {
                buf.order(ByteOrder.nativeOrder());
            }
            holder.set(buf);
        }
        return buf;
    }
}
