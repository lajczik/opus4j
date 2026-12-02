package io.github.lajczik.opus4j;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.CompositeByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NettyOpusTest {
    private static final int FRAME = Opus.FRAME_SIZE_20MS;
    private static final int CHANNELS = Opus.CHANNELS_STEREO;
    private static final int PCM_BYTES = FRAME * CHANNELS * Short.BYTES;

    private static void writeSinePcmLE(ByteBuf buf, int frameIndex) {
        double phaseStep = 2.0 * Math.PI * 440.0 / Opus.SAMPLE_RATE_48K;
        int baseSample = frameIndex * FRAME;
        for (int i = 0; i < FRAME; i++) {
            short sample = (short) (Math.sin((baseSample + i) * phaseStep) * 16000.0);
            buf.writeShortLE(sample);
            buf.writeShortLE(sample);
        }
    }

    private static double readRmsLE(ByteBuf buf, int offset, int sampleCount) {
        double sumSq = 0.0;
        for (int i = 0; i < sampleCount; i++) {
            short v = buf.getShortLE(offset + i * Short.BYTES);
            sumSq += (double) v * v;
        }
        return Math.sqrt(sumSq / sampleCount);
    }

    @Test
    void pooledDirectZeroCopyRoundtripAndIndices() {
        try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_VOIP);
             OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, CHANNELS)) {

            ByteBuf pcmIn = PooledByteBufAllocator.DEFAULT.directBuffer(PCM_BYTES + 32);
            ByteBuf opusBuf = PooledByteBufAllocator.DEFAULT.directBuffer(Opus.MAX_PACKET_SIZE + 32);
            ByteBuf pcmOut = PooledByteBufAllocator.DEFAULT.directBuffer(PCM_BYTES + 32);
            try {
                assertTrue(pcmIn.hasMemoryAddress());
                assertTrue(opusBuf.hasMemoryAddress());
                assertTrue(pcmOut.hasMemoryAddress());

                double lastRms = 0.0;
                for (int f = 0; f < 15; f++) {
                    pcmIn.clear();
                    // Start at non-zero readerIndex / writerIndex to verify index math
                    pcmIn.writeZero(16);
                    pcmIn.skipBytes(16);
                    writeSinePcmLE(pcmIn, f);

                    opusBuf.clear();
                    opusBuf.writeZero(8);
                    opusBuf.skipBytes(8);

                    int encoded = NettyOpus.encode(encoder, pcmIn, FRAME, opusBuf);
                    assertEquals(16 + PCM_BYTES, pcmIn.readerIndex());
                    assertEquals(0, pcmIn.readableBytes());
                    assertEquals(8 + encoded, opusBuf.writerIndex());
                    assertEquals(encoded, opusBuf.readableBytes());

                    pcmOut.clear();
                    pcmOut.writeZero(12);
                    pcmOut.skipBytes(12);

                    int decodedSamples = NettyOpus.decode(decoder, opusBuf, pcmOut, FRAME, false);
                    assertEquals(FRAME, decodedSamples);
                    assertEquals(8 + encoded, opusBuf.readerIndex());
                    assertEquals(0, opusBuf.readableBytes());
                    assertEquals(12 + PCM_BYTES, pcmOut.writerIndex());
                    assertEquals(PCM_BYTES, pcmOut.readableBytes());

                    lastRms = readRmsLE(pcmOut, 12, FRAME * CHANNELS);
                }
                assertTrue(lastRms > 4000.0, "Netty direct decoded RMS too low: " + lastRms);

                // Verify PLC on direct ByteBuf (opusIn == null)
                pcmOut.clear();
                int plcSamples = NettyOpus.decode(decoder, null, pcmOut, FRAME, false);
                assertEquals(FRAME, plcSamples);
                assertEquals(PCM_BYTES, pcmOut.writerIndex());
                assertTrue(readRmsLE(pcmOut, 0, FRAME * CHANNELS) > 500.0, "PLC produced silence");
            } finally {
                pcmIn.release();
                opusBuf.release();
                pcmOut.release();
            }
        }
    }

    @Test
    void unpooledDirectRoundtripByHandle() {
        long enc = Opus.createEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_AUDIO);
        long dec = Opus.createDecoder(Opus.SAMPLE_RATE_48K, CHANNELS);
        ByteBuf pcmIn = Unpooled.directBuffer(PCM_BYTES);
        ByteBuf opusBuf = Unpooled.directBuffer(Opus.MAX_PACKET_SIZE);
        ByteBuf pcmOut = Unpooled.directBuffer(PCM_BYTES);
        try {
            double lastRms = 0.0;
            for (int f = 0; f < 10; f++) {
                pcmIn.clear();
                writeSinePcmLE(pcmIn, f);
                opusBuf.clear();
                int encoded = NettyOpus.encode(enc, pcmIn, FRAME, opusBuf);
                assertEquals(encoded, opusBuf.readableBytes());

                pcmOut.clear();
                int decoded = NettyOpus.decode(dec, opusBuf, pcmOut, FRAME, false);
                assertEquals(FRAME, decoded);
                assertEquals(PCM_BYTES, pcmOut.readableBytes());
                lastRms = readRmsLE(pcmOut, 0, FRAME * CHANNELS);
            }
            assertTrue(lastRms > 4000.0);
        } finally {
            pcmIn.release();
            opusBuf.release();
            pcmOut.release();
            Opus.destroyEncoder(enc);
            Opus.destroyDecoder(dec);
        }
    }

    @Test
    void heapAndCompositeFallbackWorks() {
        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            ByteBuf heapPcm = Unpooled.buffer(PCM_BYTES);
            ByteBuf heapOpus = Unpooled.buffer(Opus.MAX_PACKET_SIZE);
            ByteBuf heapOut = Unpooled.buffer(PCM_BYTES);

            ByteBuf part1 = Unpooled.buffer(PCM_BYTES / 2);
            ByteBuf part2 = Unpooled.buffer(PCM_BYTES / 2);
            CompositeByteBuf compositePcm = Unpooled.compositeBuffer();

            try {
                assertFalse(heapPcm.hasMemoryAddress());
                assertFalse(heapOpus.hasMemoryAddress());

                for (int f = 0; f < 10; f++) {
                    heapPcm.clear();
                    writeSinePcmLE(heapPcm, f);
                    heapOpus.clear();
                    int len = NettyOpus.encode(encoder, heapPcm, FRAME, heapOpus);
                    assertEquals(PCM_BYTES, heapPcm.readerIndex());
                    assertEquals(len, heapOpus.writerIndex());

                    heapOut.clear();
                    int decoded = NettyOpus.decode(decoder, heapOpus, heapOut, FRAME, false);
                    assertEquals(FRAME, decoded);
                    assertEquals(PCM_BYTES, heapOut.writerIndex());
                }
                assertTrue(readRmsLE(heapOut, 0, FRAME * CHANNELS) > 4000.0);

                // CompositeByteBuf fallback
                heapPcm.clear();
                writeSinePcmLE(heapPcm, 10);
                part1.writeBytes(heapPcm, 0, PCM_BYTES / 2);
                part2.writeBytes(heapPcm, PCM_BYTES / 2, PCM_BYTES / 2);
                compositePcm.addComponents(true, part1, part2);
                assertFalse(compositePcm.hasMemoryAddress());

                heapOpus.clear();
                int len = NettyOpus.encode(encoder, compositePcm, FRAME, heapOpus);
                assertEquals(PCM_BYTES, compositePcm.readerIndex());
                assertTrue(len > 10);

                heapOut.clear();
                int decoded = NettyOpus.decode(decoder, heapOpus, heapOut, FRAME, false);
                assertEquals(FRAME, decoded);
                assertTrue(readRmsLE(heapOut, 0, FRAME * CHANNELS) > 4000.0);
            } finally {
                heapPcm.release();
                heapOpus.release();
                heapOut.release();
                compositePcm.release();
            }
        }
    }
}
