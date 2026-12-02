package io.github.lajczik.opus4j;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FfmJniInteropTest {
    private static final int FRAME = Opus.FRAME_SIZE_20MS;
    private static final int CHANNELS = Opus.CHANNELS_STEREO;

    @Test
    void ffmAndJniAreMutuallyCompatible() {
        Opus.ensureLoaded();
        OpusBackend active = Opus.backend();
        OpusBackend jni = Opus.jniBackend();

        assertEquals("JNI", jni.name());
        int expectedJava = Integer.getInteger("opus4j.expected.java.version", OpusRoundtripTest.parseJavaFeature());
        if (expectedJava >= 22) {
            assertEquals("FFM", active.name());
        }
        assertEquals(jni.getVersionString(), active.getVersionString());

        int[] err = new int[1];
        long activeEnc = active.createEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_AUDIO, err);
        assertEquals(Opus.OPUS_OK, err[0]);
        long activeDec = active.createDecoder(Opus.SAMPLE_RATE_48K, CHANNELS, err);
        assertEquals(Opus.OPUS_OK, err[0]);

        long jniEnc = jni.createEncoder(Opus.SAMPLE_RATE_48K, CHANNELS, Opus.APPLICATION_AUDIO, err);
        assertEquals(Opus.OPUS_OK, err[0]);
        long jniDec = jni.createDecoder(Opus.SAMPLE_RATE_48K, CHANNELS, err);
        assertEquals(Opus.OPUS_OK, err[0]);

        try {
            assertEquals(Opus.OPUS_OK, active.encoderCtl(activeEnc, Opus.OPUS_SET_BITRATE_REQUEST, 96_000));
            assertEquals(Opus.OPUS_OK, jni.encoderCtl(jniEnc, Opus.OPUS_SET_BITRATE_REQUEST, 96_000));

            int[] brActive = new int[1];
            int[] brJni = new int[1];
            assertEquals(Opus.OPUS_OK, active.encoderCtlGet(activeEnc, Opus.OPUS_GET_BITRATE_REQUEST, brActive));
            assertEquals(Opus.OPUS_OK, jni.encoderCtlGet(jniEnc, Opus.OPUS_GET_BITRATE_REQUEST, brJni));
            assertEquals(96_000, brActive[0]);
            assertEquals(96_000, brJni[0]);

            ShortBuffer pcmIn = ByteBuffer.allocateDirect(FRAME * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            ByteBuffer packet = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);
            ShortBuffer pcmOut = ByteBuffer.allocateDirect(FRAME * CHANNELS * Short.BYTES)
                    .order(ByteOrder.nativeOrder()).asShortBuffer();
            short[] samples = new short[FRAME * CHANNELS];

            double rmsActiveToJni = 0.0;
            double rmsJniToActive = 0.0;

            for (int f = 0; f < 15; f++) {
                OpusRoundtripTest.fillSine440Hz(samples, FRAME, CHANNELS, f);
                pcmIn.clear();
                pcmIn.put(samples);
                pcmIn.flip();

                // Active (FFM on Java 22+) -> JNI
                packet.clear();
                int len1 = active.encodeBuffer(activeEnc, pcmIn, FRAME, packet);
                assertTrue(len1 > 10);
                packet.position(0);
                packet.limit(len1);
                pcmOut.clear();
                int dec1 = jni.decodeBuffer(jniDec, packet, pcmOut, FRAME, 0);
                assertEquals(FRAME, dec1);
                rmsActiveToJni = OpusRoundtripTest.rms(pcmOut, 0, FRAME * CHANNELS);

                // JNI -> Active (FFM on Java 22+)
                packet.clear();
                int len2 = jni.encodeBuffer(jniEnc, pcmIn, FRAME, packet);
                assertTrue(len2 > 10);
                packet.position(0);
                packet.limit(len2);
                pcmOut.clear();
                int dec2 = active.decodeBuffer(activeDec, packet, pcmOut, FRAME, 0);
                assertEquals(FRAME, dec2);
                rmsJniToActive = OpusRoundtripTest.rms(pcmOut, 0, FRAME * CHANNELS);
            }

            assertTrue(rmsActiveToJni > 4000.0, "Active->JNI RMS too low: " + rmsActiveToJni);
            assertTrue(rmsJniToActive > 4000.0, "JNI->Active RMS too low: " + rmsJniToActive);
        } finally {
            active.destroyEncoder(activeEnc);
            active.destroyDecoder(activeDec);
            jni.destroyEncoder(jniEnc);
            jni.destroyDecoder(jniDec);
        }
    }
}
