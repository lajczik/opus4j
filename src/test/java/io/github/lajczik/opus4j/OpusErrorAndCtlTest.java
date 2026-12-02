package io.github.lajczik.opus4j;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpusErrorAndCtlTest {
    private static final int FRAME = Opus.FRAME_SIZE_20MS;
    private static final int CHANNELS = Opus.CHANNELS_STEREO;

    @Test
    void invalidCreateArgsThrowOpusException() {
        OpusException badRate = assertThrows(OpusException.class,
                () -> Opus.createEncoder(12345, CHANNELS, Opus.APPLICATION_VOIP));
        assertEquals(Opus.OPUS_BAD_ARG, badRate.getErrorCode());

        OpusException badChannels = assertThrows(OpusException.class,
                () -> Opus.createDecoder(Opus.SAMPLE_RATE_48K, 9));
        assertEquals(Opus.OPUS_BAD_ARG, badChannels.getErrorCode());

        OpusException badApp = assertThrows(OpusException.class,
                () -> Opus.createEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, 99999));
        assertEquals(Opus.OPUS_BAD_ARG, badApp.getErrorCode());
    }

    @Test
    void bufferTooSmallThrowsOpusBufferTooSmall() {
        try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_AUDIO);
             OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, CHANNELS)) {
            // 100 ms frame (4800 samples at 48 kHz) cannot fit into 1 byte (opus_encoder.c)
            int frame100ms = Opus.SAMPLE_RATE_48K / 10;
            ShortBuffer pcm100 = ByteBuffer.allocateDirect(frame100ms * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer tiny = ByteBuffer.allocateDirect(1);

            OpusException ex = assertThrows(OpusException.class, () -> encoder.encode(pcm100, frame100ms, tiny));
            assertEquals(Opus.OPUS_BUFFER_TOO_SMALL, ex.getErrorCode());

            ByteBuf nettyPcm = Unpooled.directBuffer(frame100ms * CHANNELS * Short.BYTES);
            nettyPcm.writeZero(frame100ms * CHANNELS * Short.BYTES);
            ByteBuf nettyTiny = Unpooled.directBuffer(1, 1);
            try {
                OpusException nettyEx = assertThrows(OpusException.class,
                        () -> NettyOpus.encode(encoder, nettyPcm, frame100ms, nettyTiny));
                assertEquals(Opus.OPUS_BUFFER_TOO_SMALL, nettyEx.getErrorCode());
            } finally {
                nettyPcm.release();
                nettyTiny.release();
            }

            // Decoding a 20 ms packet into a 10 ms output buffer triggers OPUS_BUFFER_TOO_SMALL in opus_decode
            short[] sine = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(sine, FRAME, CHANNELS, 0);
            byte[] packet = new byte[Opus.MAX_PACKET_SIZE];
            int len = encoder.encode(sine, FRAME, packet);
            OpusException decEx = assertThrows(OpusException.class,
                    () -> decoder.decode(packet, 0, len, new short[Opus.FRAME_SIZE_10MS * CHANNELS], 0,
                            Opus.FRAME_SIZE_10MS, false));
            assertEquals(Opus.OPUS_BUFFER_TOO_SMALL, decEx.getErrorCode());
        }
    }

    @Test
    void corruptedPacketThrowsOpusInvalidPacket() {
        try (OpusDecoder decoder = new OpusDecoder()) {
            // Code-3 arbitrary frame count with 0 frames (invalid TOC packet)
            ByteBuffer badPacket = ByteBuffer.allocateDirect(2);
            badPacket.put((byte) 0x03);
            badPacket.put((byte) 0x00);
            badPacket.flip();
            ShortBuffer pcmOut = ByteBuffer.allocateDirect(FRAME * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();

            OpusException ex = assertThrows(OpusException.class,
                    () -> decoder.decode(badPacket, pcmOut, FRAME, false));
            assertEquals(Opus.OPUS_INVALID_PACKET, ex.getErrorCode());
        }
    }

    @Test
    void closedEncoderAndDecoderAreIdempotentAndRejectOperations() {
        OpusEncoder encoder = new OpusEncoder();
        assertFalse(encoder.isClosed());
        encoder.close();
        assertTrue(encoder.isClosed());
        encoder.close(); // idempotent

        assertThrows(IllegalStateException.class, () -> encoder.setBitrate(64_000));
        assertThrows(IllegalStateException.class, () -> encoder.encode(new short[FRAME * CHANNELS], FRAME, new byte[100]));

        OpusDecoder decoder = new OpusDecoder();
        assertFalse(decoder.isClosed());
        decoder.close();
        assertTrue(decoder.isClosed());
        decoder.close(); // idempotent

        assertThrows(IllegalStateException.class, () -> decoder.reset());
        assertThrows(IllegalStateException.class, () -> decoder.decode((byte[]) null, new short[FRAME * CHANNELS], FRAME, false));
    }

    @Test
    void ctlOptionsAndArrayPlcWork() {
        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {
            encoder.setBitrate(64_000);
            assertEquals(64_000, encoder.getBitrate());
            encoder.setComplexity(5);
            encoder.setInbandFec(true);
            encoder.setPacketLossPerc(15);
            encoder.setSignal(Opus.SIGNAL_VOICE);
            encoder.reset();
            decoder.reset();

            short[] pcm = new short[FRAME * CHANNELS];
            OpusRoundtripTest.fillSine440Hz(pcm, FRAME, CHANNELS, 0);
            byte[] packet = new byte[Opus.MAX_PACKET_SIZE];
            int len = encoder.encode(pcm, FRAME, packet);
            assertTrue(len > 5);

            short[] decoded = new short[FRAME * CHANNELS];
            assertEquals(FRAME, decoder.decode(packet, 0, len, decoded, 0, FRAME, false));
            // Array PLC (null input)
            assertEquals(FRAME, decoder.decode((byte[]) null, decoded, FRAME, false));
        }
    }
}
