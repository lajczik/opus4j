package io.github.lajczik.opus4j;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpusRoundtripTest {
    private static final int FRAME = Opus.FRAME_SIZE_20MS;
    private static final int CHANNELS = Opus.CHANNELS_STEREO;

    static void fillSine440Hz(short[] pcm, int frameSize, int channels, int frameIndex) {
        double phaseStep = 2.0 * Math.PI * 440.0 / Opus.SAMPLE_RATE_48K;
        int baseSample = frameIndex * frameSize;
        for (int i = 0; i < frameSize; i++) {
            short sample = (short) (Math.sin((baseSample + i) * phaseStep) * 16000.0);
            for (int c = 0; c < channels; c++) {
                pcm[i * channels + c] = sample;
            }
        }
    }

    static double rms(short[] pcm, int count) {
        double sumSq = 0.0;
        for (int i = 0; i < count; i++) {
            double v = pcm[i];
            sumSq += v * v;
        }
        return Math.sqrt(sumSq / count);
    }

    static double rms(ShortBuffer pcm, int offset, int count) {
        double sumSq = 0.0;
        for (int i = 0; i < count; i++) {
            double v = pcm.get(offset + i);
            sumSq += v * v;
        }
        return Math.sqrt(sumSq / count);
    }

    static int parseJavaFeature() {
        String spec = System.getProperty("java.specification.version", "8");
        if (spec.startsWith("1.")) {
            spec = spec.substring(2);
        }
        int dot = spec.indexOf('.');
        if (dot > 0) {
            spec = spec.substring(0, dot);
        }
        return Integer.parseInt(spec);
    }

    @Test
    void versionAndBackendMatchRuntimeJavaVersion() {
        Opus.ensureLoaded();
        assertTrue(Opus.isLoaded());
        String ver = Opus.getVersionString();
        assertTrue(ver.contains("1.6.1"), "Expected libopus 1.6.1, got: " + ver);

        int expectedJava = Integer.getInteger("opus4j.expected.java.version", parseJavaFeature());
        if (expectedJava >= 22) {
            assertEquals("FFM", Opus.getBackendName());
        } else {
            assertEquals("JNI", Opus.getBackendName());
        }
    }

    @Test
    void roundtripSine440HzDirectBuffersMultiFrame() {
        try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_AUDIO);
             OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, CHANNELS)) {

            encoder.setBitrate(96_000);
            encoder.setComplexity(10);

            ShortBuffer pcmIn = ByteBuffer.allocateDirect(FRAME * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer encoded = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ShortBuffer pcmOut = ByteBuffer.allocateDirect(FRAME * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();

            short[] tmp = new short[FRAME * CHANNELS];
            double lastRms = 0.0;

            for (int f = 0; f < 25; f++) {
                fillSine440Hz(tmp, FRAME, CHANNELS, f);
                pcmIn.clear();
                pcmIn.put(tmp);
                pcmIn.flip();

                encoded.clear();
                int len = encoder.encode(pcmIn, FRAME, encoded);
                assertTrue(len > 10 && len < Opus.MAX_PACKET_SIZE, "Unexpected encoded len: " + len);

                encoded.position(0);
                encoded.limit(len);
                pcmOut.clear();
                int decodedSamples = decoder.decode(encoded, pcmOut, FRAME, false);
                assertEquals(FRAME, decodedSamples);
                lastRms = rms(pcmOut, 0, FRAME * CHANNELS);
            }

            assertTrue(lastRms > 4000.0, "Decoded sine RMS too low: " + lastRms);
        }
    }

    @Test
    void roundtripArrayConvenienceAndMono() {
        try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_MONO, Opus.APPLICATION_VOIP);
             OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_MONO)) {

            short[] in = new short[FRAME];
            byte[] packet = new byte[Opus.MAX_PACKET_SIZE];
            short[] out = new short[FRAME];
            double lastRms = 0.0;

            for (int f = 0; f < 15; f++) {
                fillSine440Hz(in, FRAME, 1, f);
                int len = encoder.encode(in, FRAME, packet);
                assertTrue(len > 5);
                int decoded = decoder.decode(packet, 0, len, out, 0, FRAME, false);
                assertEquals(FRAME, decoded);
                lastRms = rms(out, FRAME);
            }
            assertTrue(lastRms > 4000.0, "Mono decoded RMS too low: " + lastRms);
        }
    }

    @Test
    void directBufferNonZeroPositionIsRespected() {
        try (OpusEncoder encoder = new OpusEncoder();
             OpusDecoder decoder = new OpusDecoder()) {

            int padShorts = 64;
            int padBytes = 37;
            ShortBuffer pcmIn = ByteBuffer.allocateDirect((padShorts + FRAME * CHANNELS) * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer encoded = ByteBuffer.allocateDirect(padBytes + Opus.MAX_PACKET_SIZE);
            ShortBuffer pcmOut = ByteBuffer.allocateDirect((padShorts + FRAME * CHANNELS) * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();

            short[] tmp = new short[FRAME * CHANNELS];
            for (int f = 0; f < 10; f++) {
                fillSine440Hz(tmp, FRAME, CHANNELS, f);
                pcmIn.clear();
                pcmIn.position(padShorts);
                pcmIn.put(tmp);
                pcmIn.position(padShorts);
                pcmIn.limit(padShorts + FRAME * CHANNELS);

                encoded.clear();
                encoded.position(padBytes);
                int len = encoder.encode(pcmIn, FRAME, encoded);
                assertTrue(len > 10);

                encoded.position(padBytes);
                encoded.limit(padBytes + len);
                pcmOut.clear();
                pcmOut.position(padShorts);
                int decoded = decoder.decode(encoded, pcmOut, FRAME, false);
                assertEquals(FRAME, decoded);
            }
            double outputRms = rms(pcmOut, padShorts, FRAME * CHANNELS);
            assertTrue(outputRms > 4000.0, "Decoded RMS at offset too low: " + outputRms);
        }
    }

    @Test
    void roundtripDirectByteBufferPcmWithOffset() {
        try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_VOIP);
             OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, CHANNELS)) {

            int padBytes = 16;
            int pcmBytes = FRAME * CHANNELS * Short.BYTES;
            ByteBuffer pcmIn = ByteBuffer.allocateDirect(padBytes + pcmBytes).order(ByteOrder.nativeOrder());
            ByteBuffer encoded = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ByteBuffer pcmOut = ByteBuffer.allocateDirect(padBytes + pcmBytes).order(ByteOrder.nativeOrder());

            short[] tmp = new short[FRAME * CHANNELS];
            for (int f = 0; f < 15; f++) {
                fillSine440Hz(tmp, FRAME, CHANNELS, f);
                pcmIn.clear();
                pcmIn.position(padBytes);
                for (int i = 0; i < tmp.length; i++) {
                    pcmIn.putShort(tmp[i]);
                }
                pcmIn.position(padBytes);
                pcmIn.limit(padBytes + pcmBytes);

                encoded.clear();
                int len = encoder.encode(pcmIn, FRAME, encoded);
                assertTrue(len > 10);

                encoded.position(0);
                encoded.limit(len);
                pcmOut.clear();
                pcmOut.position(padBytes);
                int decoded = decoder.decode(encoded, pcmOut, FRAME, false);
                assertEquals(FRAME, decoded);
            }
            pcmOut.position(padBytes);
            pcmOut.limit(padBytes + pcmBytes);
            double outputRms = rms(pcmOut.asShortBuffer(), 0, FRAME * CHANNELS);
            assertTrue(outputRms > 4000.0, "Decoded ByteBuffer PCM RMS too low: " + outputRms);
        }
    }
}
