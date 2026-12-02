package io.github.lajczik.opus4j;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

/**
 * Java 22+ Foreign Function &amp; Memory (FFM) implementation of {@link OpusBackend},
 * invoking the exported C {@code opus_*} symbols directly via {@link Linker#nativeLinker()}.
 */
final class FfmOpusBackend implements OpusBackend {
    private static final Linker LINKER = Linker.nativeLinker();
    private static final boolean HAS_JNI_BUFFER_ADDR;

    private static final MethodHandle MH_GET_VERSION_STRING;
    private static final MethodHandle MH_STRERROR;
    private static final MethodHandle MH_CREATE_ENCODER;
    private static final MethodHandle MH_DESTROY_ENCODER;
    private static final MethodHandle MH_ENCODER_CTL_INT;
    private static final MethodHandle MH_ENCODER_CTL_VOID;
    private static final MethodHandle MH_ENCODER_CTL_PTR;
    private static final MethodHandle MH_ENCODE;
    private static final MethodHandle MH_ENCODE_FLOAT;
    private static final MethodHandle MH_CREATE_DECODER;
    private static final MethodHandle MH_DESTROY_DECODER;
    private static final MethodHandle MH_DECODER_CTL_INT;
    private static final MethodHandle MH_DECODER_CTL_VOID;
    private static final MethodHandle MH_DECODER_CTL_PTR;
    private static final MethodHandle MH_DECODE;
    private static final MethodHandle MH_DECODE_FLOAT;

    static {
        SymbolLookup lookup = SymbolLookup.loaderLookup().or(LINKER.defaultLookup());
        Linker.Option variadic2 = Linker.Option.firstVariadicArg(2);

        MH_GET_VERSION_STRING = downcall(lookup, "opus_get_version_string",
                FunctionDescriptor.of(ValueLayout.ADDRESS));
        MH_STRERROR = downcall(lookup, "opus_strerror",
                FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

        MH_CREATE_ENCODER = downcall(lookup, "opus_encoder_create",
                FunctionDescriptor.of(ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MH_DESTROY_ENCODER = downcall(lookup, "opus_encoder_destroy",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        MemorySegment encCtlSym = findSymbol(lookup, "opus_encoder_ctl");
        MH_ENCODER_CTL_INT = LINKER.downcallHandle(encCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                variadic2);
        MH_ENCODER_CTL_VOID = LINKER.downcallHandle(encCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                variadic2);
        MH_ENCODER_CTL_PTR = LINKER.downcallHandle(encCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
                variadic2);

        MH_ENCODE = downcall(lookup, "opus_encode",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        MH_ENCODE_FLOAT = downcall(lookup, "opus_encode_float",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT));

        MH_CREATE_DECODER = downcall(lookup, "opus_decoder_create",
                FunctionDescriptor.of(ValueLayout.ADDRESS,
                        ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        MH_DESTROY_DECODER = downcall(lookup, "opus_decoder_destroy",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));

        MemorySegment decCtlSym = findSymbol(lookup, "opus_decoder_ctl");
        MH_DECODER_CTL_INT = LINKER.downcallHandle(decCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT),
                variadic2);
        MH_DECODER_CTL_VOID = LINKER.downcallHandle(decCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT),
                variadic2);
        MH_DECODER_CTL_PTR = LINKER.downcallHandle(decCtlSym,
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS),
                variadic2);

        MH_DECODE = downcall(lookup, "opus_decode",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        MH_DECODE_FLOAT = downcall(lookup, "opus_decode_float",
                FunctionDescriptor.of(ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));

        boolean jniAddrAvailable = false;
        try {
            ByteBuffer probe = ByteBuffer.allocateDirect(1);
            jniAddrAvailable = JniOpusBackend.directBufferAddress(probe) != 0L;
        } catch (Throwable ignored) {
            jniAddrAvailable = false;
        }
        HAS_JNI_BUFFER_ADDR = jniAddrAvailable;
    }

    FfmOpusBackend() {
    }

    private static MemorySegment findSymbol(SymbolLookup lookup, String name) {
        return lookup.find(name)
                .orElseThrow(() -> new UnsatisfiedLinkError("Missing native symbol for FFM: " + name));
    }

    private static MethodHandle downcall(SymbolLookup lookup, String name, FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(findSymbol(lookup, name), descriptor);
    }

    @Override
    public String name() {
        return "FFM";
    }

    @Override
    public String getVersionString() {
        try {
            MemorySegment ptr = (MemorySegment) MH_GET_VERSION_STRING.invokeExact();
            return ptr.equals(MemorySegment.NULL) ? "" : ptr.reinterpret(4096).getString(0);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public String strerror(int errorCode) {
        try {
            MemorySegment ptr = (MemorySegment) MH_STRERROR.invokeExact(errorCode);
            return ptr.equals(MemorySegment.NULL) ? "unknown error" : ptr.reinterpret(4096).getString(0);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public long createEncoder(int sampleRate, int channels, int application, int[] errorOut) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment errSeg = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment enc = (MemorySegment) MH_CREATE_ENCODER.invokeExact(sampleRate, channels, application, errSeg);
            if (errorOut != null) {
                errorOut[0] = errSeg.get(ValueLayout.JAVA_INT, 0);
            }
            return enc.address();
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public void destroyEncoder(long encoder) {
        if (encoder == 0L) {
            return;
        }
        try {
            MH_DESTROY_ENCODER.invokeExact(MemorySegment.ofAddress(encoder));
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encoderCtl(long encoder, int request, int value) {
        if (encoder == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_ENCODER_CTL_INT.invokeExact(MemorySegment.ofAddress(encoder), request, value);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encoderCtlNoArg(long encoder, int request) {
        if (encoder == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_ENCODER_CTL_VOID.invokeExact(MemorySegment.ofAddress(encoder), request);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encoderCtlGet(long encoder, int request, int[] outValue) {
        if (encoder == 0L || outValue == null) {
            return Opus.OPUS_BAD_ARG;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment valSeg = arena.allocate(ValueLayout.JAVA_INT);
            int rc = (int) MH_ENCODER_CTL_PTR.invokeExact(MemorySegment.ofAddress(encoder), request, valSeg);
            if (rc == Opus.OPUS_OK) {
                outValue[0] = valSeg.get(ValueLayout.JAVA_INT, 0);
            }
            return rc;
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encodeAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
        if (encoder == 0L || pcmAddress == 0L || outAddress == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_ENCODE.invokeExact(
                    MemorySegment.ofAddress(encoder),
                    MemorySegment.ofAddress(pcmAddress),
                    frameSize,
                    MemorySegment.ofAddress(outAddress),
                    maxOutBytes);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encodeFloatAddress(long encoder, long pcmAddress, int frameSize, long outAddress, int maxOutBytes) {
        if (encoder == 0L || pcmAddress == 0L || outAddress == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_ENCODE_FLOAT.invokeExact(
                    MemorySegment.ofAddress(encoder),
                    MemorySegment.ofAddress(pcmAddress),
                    frameSize,
                    MemorySegment.ofAddress(outAddress),
                    maxOutBytes);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encodeBuffer(long encoder, ShortBuffer pcm, int frameSize, ByteBuffer out) {
        if (encoder == 0L || pcm == null || out == null) {
            return Opus.OPUS_BAD_ARG;
        }
        if (!pcm.isDirect() || !out.isDirect()) {
            throw new IllegalArgumentException("Both pcm and out buffers must be direct");
        }
        if (HAS_JNI_BUFFER_ADDR) {
            long pcmBase = JniOpusBackend.directBufferAddress(pcm);
            long outBase = JniOpusBackend.directBufferAddress(out);
            if (pcmBase != 0L && outBase != 0L) {
                return encodeAddress(
                        encoder,
                        pcmBase + ((long) pcm.position() << 1),
                        frameSize,
                        outBase + out.position(),
                        out.remaining());
            }
        }
        try {
            return (int) MH_ENCODE.invokeExact(
                    MemorySegment.ofAddress(encoder),
                    MemorySegment.ofBuffer(pcm),
                    frameSize,
                    MemorySegment.ofBuffer(out),
                    out.remaining());
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int encodeByteBuffer(long encoder, ByteBuffer pcmBytes, int frameSize, ByteBuffer out) {
        if (encoder == 0L || pcmBytes == null || out == null) {
            return Opus.OPUS_BAD_ARG;
        }
        if (!pcmBytes.isDirect() || !out.isDirect()) {
            throw new IllegalArgumentException("Both pcmBytes and out buffers must be direct");
        }
        if (HAS_JNI_BUFFER_ADDR) {
            long pcmBase = JniOpusBackend.directBufferAddress(pcmBytes);
            long outBase = JniOpusBackend.directBufferAddress(out);
            if (pcmBase != 0L && outBase != 0L) {
                return encodeAddress(
                        encoder,
                        pcmBase + pcmBytes.position(),
                        frameSize,
                        outBase + out.position(),
                        out.remaining());
            }
        }
        try {
            return (int) MH_ENCODE.invokeExact(
                    MemorySegment.ofAddress(encoder),
                    MemorySegment.ofBuffer(pcmBytes),
                    frameSize,
                    MemorySegment.ofBuffer(out),
                    out.remaining());
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public long createDecoder(int sampleRate, int channels, int[] errorOut) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment errSeg = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment dec = (MemorySegment) MH_CREATE_DECODER.invokeExact(sampleRate, channels, errSeg);
            if (errorOut != null) {
                errorOut[0] = errSeg.get(ValueLayout.JAVA_INT, 0);
            }
            return dec.address();
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public void destroyDecoder(long decoder) {
        if (decoder == 0L) {
            return;
        }
        try {
            MH_DESTROY_DECODER.invokeExact(MemorySegment.ofAddress(decoder));
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decoderCtl(long decoder, int request, int value) {
        if (decoder == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_DECODER_CTL_INT.invokeExact(MemorySegment.ofAddress(decoder), request, value);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decoderCtlNoArg(long decoder, int request) {
        if (decoder == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            return (int) MH_DECODER_CTL_VOID.invokeExact(MemorySegment.ofAddress(decoder), request);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decoderCtlGet(long decoder, int request, int[] outValue) {
        if (decoder == 0L || outValue == null) {
            return Opus.OPUS_BAD_ARG;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment valSeg = arena.allocate(ValueLayout.JAVA_INT);
            int rc = (int) MH_DECODER_CTL_PTR.invokeExact(MemorySegment.ofAddress(decoder), request, valSeg);
            if (rc == Opus.OPUS_OK) {
                outValue[0] = valSeg.get(ValueLayout.JAVA_INT, 0);
            }
            return rc;
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decodeAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
        if (decoder == 0L || pcmOutAddress == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            MemorySegment inSeg = inAddress != 0L ? MemorySegment.ofAddress(inAddress) : MemorySegment.NULL;
            return (int) MH_DECODE.invokeExact(
                    MemorySegment.ofAddress(decoder),
                    inSeg,
                    inLength,
                    MemorySegment.ofAddress(pcmOutAddress),
                    frameSize,
                    decodeFec);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decodeFloatAddress(
            long decoder, long inAddress, int inLength, long pcmOutAddress, int frameSize, int decodeFec) {
        if (decoder == 0L || pcmOutAddress == 0L) {
            return Opus.OPUS_BAD_ARG;
        }
        try {
            MemorySegment inSeg = inAddress != 0L ? MemorySegment.ofAddress(inAddress) : MemorySegment.NULL;
            return (int) MH_DECODE_FLOAT.invokeExact(
                    MemorySegment.ofAddress(decoder),
                    inSeg,
                    inLength,
                    MemorySegment.ofAddress(pcmOutAddress),
                    frameSize,
                    decodeFec);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decodeBuffer(long decoder, ByteBuffer in, ShortBuffer pcmOut, int frameSize, int decodeFec) {
        if (decoder == 0L || pcmOut == null) {
            return Opus.OPUS_BAD_ARG;
        }
        if (!pcmOut.isDirect() || (in != null && !in.isDirect())) {
            throw new IllegalArgumentException("Buffers must be direct");
        }
        if (HAS_JNI_BUFFER_ADDR) {
            long pcmOutBase = JniOpusBackend.directBufferAddress(pcmOut);
            long inAddr = 0L;
            int inLen = 0;
            boolean ok = pcmOutBase != 0L;
            if (ok && in != null) {
                long inBase = JniOpusBackend.directBufferAddress(in);
                if (inBase == 0L) {
                    ok = false;
                } else {
                    inAddr = inBase + in.position();
                    inLen = in.remaining();
                }
            }
            if (ok) {
                return decodeAddress(
                        decoder,
                        inAddr,
                        inLen,
                        pcmOutBase + ((long) pcmOut.position() << 1),
                        frameSize,
                        decodeFec);
            }
        }
        try {
            MemorySegment inSeg = in != null ? MemorySegment.ofBuffer(in) : MemorySegment.NULL;
            int inLen = in != null ? in.remaining() : 0;
            return (int) MH_DECODE.invokeExact(
                    MemorySegment.ofAddress(decoder),
                    inSeg,
                    inLen,
                    MemorySegment.ofBuffer(pcmOut),
                    frameSize,
                    decodeFec);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    @Override
    public int decodeByteBuffer(long decoder, ByteBuffer in, ByteBuffer pcmOutBytes, int frameSize, int decodeFec) {
        if (decoder == 0L || pcmOutBytes == null) {
            return Opus.OPUS_BAD_ARG;
        }
        if (!pcmOutBytes.isDirect() || (in != null && !in.isDirect())) {
            throw new IllegalArgumentException("Buffers must be direct");
        }
        if (HAS_JNI_BUFFER_ADDR) {
            long pcmOutBase = JniOpusBackend.directBufferAddress(pcmOutBytes);
            long inAddr = 0L;
            int inLen = 0;
            boolean ok = pcmOutBase != 0L;
            if (ok && in != null) {
                long inBase = JniOpusBackend.directBufferAddress(in);
                if (inBase == 0L) {
                    ok = false;
                } else {
                    inAddr = inBase + in.position();
                    inLen = in.remaining();
                }
            }
            if (ok) {
                return decodeAddress(
                        decoder,
                        inAddr,
                        inLen,
                        pcmOutBase + pcmOutBytes.position(),
                        frameSize,
                        decodeFec);
            }
        }
        try {
            MemorySegment inSeg = in != null ? MemorySegment.ofBuffer(in) : MemorySegment.NULL;
            int inLen = in != null ? in.remaining() : 0;
            return (int) MH_DECODE.invokeExact(
                    MemorySegment.ofAddress(decoder),
                    inSeg,
                    inLen,
                    MemorySegment.ofBuffer(pcmOutBytes),
                    frameSize,
                    decodeFec);
        } catch (Throwable t) {
            throw sneakyThrow(t);
        }
    }

    private static RuntimeException sneakyThrow(Throwable t) {
        if (t instanceof RuntimeException) {
            return (RuntimeException) t;
        }
        if (t instanceof Error) {
            throw (Error) t;
        }
        return new RuntimeException(t);
    }
}
