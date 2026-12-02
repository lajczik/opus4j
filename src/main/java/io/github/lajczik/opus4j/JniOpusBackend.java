package io.github.lajczik.opus4j;

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

/**
 * Pure JNI bindings ({@code Java_io_github_lajczik_opus4j_JniOpusBackend_*}) and {@link OpusBackend} adapter
 * targeting Java 8+.
 */
final class JniOpusBackend {
    static final OpusBackend INSTANCE = new Adapter();

    private JniOpusBackend() {
    }

    static native String getVersionString();

    static native String strerror(int errorCode);

    static native long createEncoder(int sampleRate, int channels, int application, int[] errorOut);

    static native void destroyEncoder(long encoder);

    static native int encoderCtl(long encoder, int request, int value);

    static native int encoderCtlNoArg(long encoder, int request);

    static native int encoderCtlGet(long encoder, int request, int[] outValue);

    static native int encodeAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes);

    static native int encodeFloatAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes);

    static native int encodeBuffer(
            long encoder, Buffer pcm, int pcmOffsetBytes, int frameSize,
            Buffer out, int outOffsetBytes, int maxOutBytes);

    static native long createDecoder(int sampleRate, int channels, int[] errorOut);

    static native void destroyDecoder(long decoder);

    static native int decoderCtl(long decoder, int request, int value);

    static native int decoderCtlNoArg(long decoder, int request);

    static native int decoderCtlGet(long decoder, int request, int[] outValue);

    static native int decodeAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec);

    static native int decodeFloatAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec);

    static native int decodeBuffer(
            long decoder, Buffer in, int inOffsetBytes, int inLength,
            Buffer pcmOut, int pcmOutOffsetBytes, int frameSize, int decodeFec);

    static native long directBufferAddress(Buffer buffer);

    private static final class Adapter implements OpusBackend {
        @Override
        public String name() {
            return "JNI";
        }

        @Override
        public String getVersionString() {
            return JniOpusBackend.getVersionString();
        }

        @Override
        public String strerror(int errorCode) {
            return JniOpusBackend.strerror(errorCode);
        }

        @Override
        public long createEncoder(int sampleRate, int channels, int application, int[] errorOut) {
            return JniOpusBackend.createEncoder(sampleRate, channels, application, errorOut);
        }

        @Override
        public void destroyEncoder(long encoder) {
            JniOpusBackend.destroyEncoder(encoder);
        }

        @Override
        public int encoderCtl(long encoder, int request, int value) {
            return JniOpusBackend.encoderCtl(encoder, request, value);
        }

        @Override
        public int encoderCtlNoArg(long encoder, int request) {
            return JniOpusBackend.encoderCtlNoArg(encoder, request);
        }

        @Override
        public int encoderCtlGet(long encoder, int request, int[] outValue) {
            return JniOpusBackend.encoderCtlGet(encoder, request, outValue);
        }

        @Override
        public int encodeAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
            return JniOpusBackend.encodeAddress(encoder, pcmAddress, frameSize, outAddress, maxOutBytes);
        }

        @Override
        public int encodeFloatAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
            return JniOpusBackend.encodeFloatAddress(encoder, pcmAddress, frameSize, outAddress, maxOutBytes);
        }

        @Override
        public int encodeBuffer(long encoder, ShortBuffer pcm, int frameSize, ByteBuffer out) {
            if (!pcm.isDirect() || !out.isDirect()) {
                throw new IllegalArgumentException("Both pcm and out buffers must be direct");
            }
            return JniOpusBackend.encodeBuffer(
                    encoder, pcm, pcm.position() << 1, frameSize, out, out.position(), out.remaining());
        }

        @Override
        public int encodeBytesBuffer(long encoder, ByteBuffer pcmBytes, int frameSize, ByteBuffer out) {
            if (!pcmBytes.isDirect() || !out.isDirect()) {
                throw new IllegalArgumentException("Both pcmBytes and out buffers must be direct");
            }
            return JniOpusBackend.encodeBuffer(
                    encoder, pcmBytes, pcmBytes.position(), frameSize, out, out.position(), out.remaining());
        }

        @Override
        public long createDecoder(int sampleRate, int channels, int[] errorOut) {
            return JniOpusBackend.createDecoder(sampleRate, channels, errorOut);
        }

        @Override
        public void destroyDecoder(long decoder) {
            JniOpusBackend.destroyDecoder(decoder);
        }

        @Override
        public int decoderCtl(long decoder, int request, int value) {
            return JniOpusBackend.decoderCtl(decoder, request, value);
        }

        @Override
        public int decoderCtlNoArg(long decoder, int request) {
            return JniOpusBackend.decoderCtlNoArg(decoder, request);
        }

        @Override
        public int decoderCtlGet(long decoder, int request, int[] outValue) {
            return JniOpusBackend.decoderCtlGet(decoder, request, outValue);
        }

        @Override
        public int decodeAddress(
                long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
            return JniOpusBackend.decodeAddress(decoder, inAddress, inLength, pcmOutAddress, frameSize, decodeFec);
        }

        @Override
        public int decodeFloatAddress(
                long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
            return JniOpusBackend.decodeFloatAddress(decoder, inAddress, inLength, pcmOutAddress, frameSize, decodeFec);
        }

        @Override
        public int decodeBuffer(long decoder, ByteBuffer in, ShortBuffer pcmOut, int frameSize, int decodeFec) {
            if (!pcmOut.isDirect() || (in != null && !in.isDirect())) {
                throw new IllegalArgumentException("Buffers must be direct");
            }
            int inOffset = in != null ? in.position() : 0;
            int inLen = in != null ? in.remaining() : 0;
            return JniOpusBackend.decodeBuffer(
                    decoder, in, inOffset, inLen, pcmOut, pcmOut.position() << 1, frameSize, decodeFec);
        }

        @Override
        public int decodeBytesBuffer(long decoder, ByteBuffer in, ByteBuffer pcmOutBytes, int frameSize, int decodeFec) {
            if (!pcmOutBytes.isDirect() || (in != null && !in.isDirect())) {
                throw new IllegalArgumentException("Buffers must be direct");
            }
            int inOffset = in != null ? in.position() : 0;
            int inLen = in != null ? in.remaining() : 0;
            return JniOpusBackend.decodeBuffer(
                    decoder, in, inOffset, inLen, pcmOutBytes, pcmOutBytes.position(), frameSize, decodeFec);
        }
    }
}
