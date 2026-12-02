package io.github.lajczik.opus4j;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Thread-local reusable direct scratch buffers with cached {@link ShortBuffer} view
 * and pre-resolved native addresses so array-backed encode/decode calls allocate 0 B/op.
 */
final class DirectScratch {
    private ByteBuffer pcmByteBuf;
    private ShortBuffer pcmShortBuf;
    private long pcmAddress;

    private ByteBuffer packetBuf;
    private long packetAddress;

    private DirectScratch() {
        allocatePcm(8192);
        allocatePacket(Opus.MAX_PACKET_SIZE);
    }

    static ThreadLocal<DirectScratch> threadLocal() {
        return ThreadLocal.withInitial(DirectScratch::new);
    }

    ShortBuffer pcmShortBuffer(int requiredShorts) {
        int requiredBytes = requiredShorts * Short.BYTES;
        if (pcmByteBuf.capacity() < requiredBytes) {
            allocatePcm(requiredBytes);
        }
        return pcmShortBuf;
    }

    long pcmAddress() {
        return pcmAddress;
    }

    ByteBuffer packetBuffer(int requiredBytes) {
        if (packetBuf.capacity() < requiredBytes) {
            allocatePacket(requiredBytes);
        }
        return packetBuf;
    }

    long packetAddress() {
        return packetAddress;
    }

    private void allocatePcm(int bytes) {
        pcmByteBuf = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        pcmShortBuf = pcmByteBuf.asShortBuffer();
        pcmAddress = resolveAddress(pcmByteBuf);
    }

    private void allocatePacket(int bytes) {
        packetBuf = ByteBuffer.allocateDirect(bytes);
        packetAddress = resolveAddress(packetBuf);
    }

    private static long resolveAddress(ByteBuffer buf) {
        try {
            return JniOpusBackend.directBufferAddress(buf);
        } catch (Throwable ignored) {
            return 0L;
        }
    }
}
