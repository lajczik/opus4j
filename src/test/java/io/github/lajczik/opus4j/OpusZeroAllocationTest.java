package io.github.lajczik.opus4j;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class OpusZeroAllocationTest {
    private static final int FRAME = Opus.FRAME_SIZE_20MS;
    private static final int CHANNELS = Opus.CHANNELS_STEREO;
    private static final int PCM_BYTES = FRAME * CHANNELS * Short.BYTES;

    private static ThreadMXBean getThreadMxBean() {
        java.lang.management.ThreadMXBean bean = ManagementFactory.getThreadMXBean();
        assumeTrue(bean instanceof ThreadMXBean, "com.sun.management.ThreadMXBean not available");
        ThreadMXBean sunBean = (ThreadMXBean) bean;
        assumeTrue(sunBean.isThreadAllocatedMemorySupported(), "Thread allocation tracking not supported");
        if (!sunBean.isThreadAllocatedMemoryEnabled()) {
            sunBean.setThreadAllocatedMemoryEnabled(true);
        }
        return sunBean;
    }

    @SuppressWarnings("deprecation")
    private static long currentThreadId() {
        return Thread.currentThread().getId();
    }

    @Test
    void zeroHeapAllocationOnDirectByteBufferHotPath() {
        ThreadMXBean mx = getThreadMxBean();
        long tid = currentThreadId();

        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            long enc = encoder.getHandle();
            long dec = decoder.getHandle();

            ShortBuffer pcmIn = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer outPacket = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ShortBuffer pcmOut = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder()).asShortBuffer();

            short[] sine = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(sine, FRAME, CHANNELS, 0);
            pcmIn.put(sine);
            pcmIn.flip();

            // Warmup JIT
            for (int i = 0; i < 20_000; i++) {
                pcmIn.position(0);
                outPacket.clear();
                int len = Opus.encode(enc, pcmIn, FRAME, outPacket);
                outPacket.position(0);
                outPacket.limit(len);
                pcmOut.clear();
                Opus.decode(dec, outPacket, pcmOut, FRAME, 0);
            }

            long before = mx.getThreadAllocatedBytes(tid);
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                pcmIn.position(0);
                outPacket.clear();
                int len = Opus.encode(enc, pcmIn, FRAME, outPacket);
                outPacket.position(0);
                outPacket.limit(len);
                pcmOut.clear();
                sink += Opus.decode(dec, outPacket, pcmOut, FRAME, 0);
            }
            long after = mx.getThreadAllocatedBytes(tid);
            assertEquals(5_000 * FRAME, sink);
            assertEquals(0L, after - before,
                    "Expected 0 bytes allocated on direct ShortBuffer/ByteBuffer hot path (backend="
                            + Opus.getBackendName() + "), got " + (after - before));
        }
    }

    @Test
    void zeroHeapAllocationOnRawAddressHotPath() {
        ThreadMXBean mx = getThreadMxBean();
        long tid = currentThreadId();

        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            long enc = encoder.getHandle();
            long dec = decoder.getHandle();

            ShortBuffer pcmIn = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer outPacket = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ShortBuffer pcmOut = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder()).asShortBuffer();

            short[] sine = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(sine, FRAME, CHANNELS, 0);
            pcmIn.put(sine);
            pcmIn.flip();

            long pcmInAddr = JniOpusBackend.directBufferAddress(pcmIn);
            long outAddr = JniOpusBackend.directBufferAddress(outPacket);
            long pcmOutAddr = JniOpusBackend.directBufferAddress(pcmOut);

            // Warmup JIT
            for (int i = 0; i < 20_000; i++) {
                int len = Opus.encodeAddress(enc, pcmInAddr, FRAME, outAddr, Opus.MAX_PACKET_SIZE);
                Opus.decodeAddress(dec, outAddr, len, pcmOutAddr, FRAME, 0);
            }

            long before = mx.getThreadAllocatedBytes(tid);
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                int len = Opus.encodeAddress(enc, pcmInAddr, FRAME, outAddr, Opus.MAX_PACKET_SIZE);
                sink += Opus.decodeAddress(dec, outAddr, len, pcmOutAddr, FRAME, 0);
            }
            long after = mx.getThreadAllocatedBytes(tid);
            assertEquals(5_000 * FRAME, sink);
            assertEquals(0L, after - before,
                    "Expected 0 bytes allocated on raw address hot path (backend="
                            + Opus.getBackendName() + "), got " + (after - before));
        }
    }

    @Test
    void zeroHeapAllocationOnDirectBytesBufferHotPath() {
        ThreadMXBean mx = getThreadMxBean();
        long tid = currentThreadId();

        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            ByteBuffer pcmIn = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder());
            ByteBuffer outPacket = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ByteBuffer pcmOut = ByteBuffer.allocateDirect(PCM_BYTES).order(ByteOrder.nativeOrder());

            short[] sine = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(sine, FRAME, CHANNELS, 0);
            for (int i = 0; i < sine.length; i++) {
                pcmIn.putShort(sine[i]);
            }
            pcmIn.flip();

            for (int i = 0; i < 20_000; i++) {
                pcmIn.position(0);
                outPacket.clear();
                int len = encoder.encode(pcmIn, FRAME, outPacket);
                outPacket.position(0);
                outPacket.limit(len);
                pcmOut.clear();
                decoder.decode(outPacket, pcmOut, FRAME, false);
            }

            long before = mx.getThreadAllocatedBytes(tid);
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                pcmIn.position(0);
                outPacket.clear();
                int len = encoder.encode(pcmIn, FRAME, outPacket);
                outPacket.position(0);
                outPacket.limit(len);
                pcmOut.clear();
                sink += decoder.decode(outPacket, pcmOut, FRAME, false);
            }
            long after = mx.getThreadAllocatedBytes(tid);
            assertEquals(5_000 * FRAME, sink);
            assertEquals(0L, after - before,
                    "Expected 0 bytes allocated on direct ByteBuffer PCM hot path (backend="
                            + Opus.getBackendName() + "), got " + (after - before));
        }
    }

    @Test
    void zeroHeapAllocationOnArrayHotPath() {
        ThreadMXBean mx = getThreadMxBean();
        long tid = currentThreadId();

        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            short[] pcmIn = new short[FRAME * CHANNELS];
            byte[] packet = new byte[Opus.MAX_PACKET_SIZE];
            short[] pcmOut = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(pcmIn, FRAME, CHANNELS, 0);

            for (int i = 0; i < 20_000; i++) {
                int len = encoder.encode(pcmIn, FRAME, packet);
                decoder.decode(packet, 0, len, pcmOut, 0, FRAME, false);
            }

            long before = mx.getThreadAllocatedBytes(tid);
            int sink = 0;
            for (int i = 0; i < 5_000; i++) {
                int len = encoder.encode(pcmIn, FRAME, packet);
                sink += decoder.decode(packet, 0, len, pcmOut, 0, FRAME, false);
            }
            long after = mx.getThreadAllocatedBytes(tid);
            assertEquals(5_000 * FRAME, sink);
            assertEquals(0L, after - before,
                    "Expected 0 bytes allocated on short[]/byte[] hot path (backend="
                            + Opus.getBackendName() + "), got " + (after - before));
        }
    }
}
