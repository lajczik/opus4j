package io.github.lajczik.opus4j;

import com.sun.management.ThreadMXBean;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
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
    void zeroHeapAllocationOnNettyPooledDirectHotPath() {
        ThreadMXBean mx = getThreadMxBean();
        long tid = currentThreadId();

        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            long enc = encoder.getHandle();
            long dec = decoder.getHandle();

            ByteBuf pcmIn = PooledByteBufAllocator.DEFAULT.directBuffer(PCM_BYTES);
            ByteBuf opusOut = PooledByteBufAllocator.DEFAULT.directBuffer(Opus.MAX_PACKET_SIZE);
            ByteBuf pcmOut = PooledByteBufAllocator.DEFAULT.directBuffer(PCM_BYTES);
            try {
                for (int i = 0; i < FRAME * CHANNELS; i++) {
                    pcmIn.writeShortLE((short) (i * 17));
                }

                // Warmup JIT
                for (int i = 0; i < 20_000; i++) {
                    pcmIn.readerIndex(0);
                    opusOut.clear();
                    NettyOpus.encode(enc, pcmIn, FRAME, CHANNELS, opusOut);
                    pcmOut.clear();
                    NettyOpus.decode(dec, opusOut, pcmOut, FRAME, CHANNELS, false);
                }

                long before = mx.getThreadAllocatedBytes(tid);
                int sink = 0;
                for (int i = 0; i < 5_000; i++) {
                    pcmIn.readerIndex(0);
                    opusOut.clear();
                    NettyOpus.encode(enc, pcmIn, FRAME, CHANNELS, opusOut);
                    pcmOut.clear();
                    sink += NettyOpus.decode(dec, opusOut, pcmOut, FRAME, CHANNELS, false);
                }
                long after = mx.getThreadAllocatedBytes(tid);
                assertEquals(5_000 * FRAME, sink);
                assertEquals(0L, after - before,
                        "Expected 0 bytes allocated on Netty direct ByteBuf hot path (backend="
                                + Opus.getBackendName() + "), got " + (after - before));
            } finally {
                pcmIn.release();
                opusOut.release();
                pcmOut.release();
            }
        }
    }
}
