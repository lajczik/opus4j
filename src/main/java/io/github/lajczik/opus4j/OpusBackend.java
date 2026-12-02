package io.github.lajczik.opus4j;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

/**
 * Internal backend abstraction implemented by {@link JniOpusBackend} (Java 8+)
 * and {@code FfmOpusBackend} (Java 22+ Multi-Release overlay).
 */
interface OpusBackend {
    String name();

    String getVersionString();

    String strerror(int errorCode);

    long createEncoder(int sampleRate, int channels, int application, int[] errorOut);

    void destroyEncoder(long encoder);

    int encoderCtl(long encoder, int request, int value);

    int encoderCtlNoArg(long encoder, int request);

    int encoderCtlGet(long encoder, int request, int[] outValue);

    int encodeAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes);

    int encodeFloatAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes);

    int encodeBuffer(long encoder, ShortBuffer pcm, int frameSize, ByteBuffer out);

    int encodeBytesBuffer(long encoder, ByteBuffer pcmBytes, int frameSize, ByteBuffer out);

    long createDecoder(int sampleRate, int channels, int[] errorOut);

    void destroyDecoder(long decoder);

    int decoderCtl(long decoder, int request, int value);

    int decoderCtlNoArg(long decoder, int request);

    int decoderCtlGet(long decoder, int request, int[] outValue);

    int decodeAddress(long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec);

    int decodeFloatAddress(long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec);

    int decodeBuffer(long decoder, ByteBuffer in, ShortBuffer pcmOut, int frameSize, int decodeFec);

    int decodeBytesBuffer(long decoder, ByteBuffer in, ByteBuffer pcmOutBytes, int frameSize, int decodeFec);
}
