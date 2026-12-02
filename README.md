# Opus4j

<div align="center">

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](https://opensource.org/licenses/MIT)
[![Java: 8 - 25](https://img.shields.io/badge/Java-8%20--%2025-orange.svg)](https://openjdk.org/)
[![libopus: 1.6.1](https://img.shields.io/badge/libopus-1.6.1-green.svg)](https://opus-codec.org/)
[![Architecture: Multi-Release JAR](https://img.shields.io/badge/JAR-Multi--Release%20(JNI%20%2B%20FFM)-purple.svg)]()
[![Zero Dependencies](https://img.shields.io/badge/Dependencies-Zero%20Runtime-brightgreen.svg)]()
[![Platform: Win / macOS / Linux](https://img.shields.io/badge/Platform-Windows%20%7C%20macOS%20%7C%20Linux-brightgreen.svg)]()

**Lightweight, zero-dependency Java wrapper for Xiph.Org `libopus` 1.6.1 — built for Discord / JDA bots, real-time 48 kHz stereo VoIP, zero-copy Netty `ByteBuf`, and 0 B/op GC allocation.**

[Key Features](#-key-features) • [Installation](#-installation) • [Quick Start](#-quick-start) • [Netty Zero-Copy](#-netty-zero-copy-discord--jda) • [Low-Level API](#-low-level-zero-allocation-api) • [Architecture](#-architecture--multi-release-jar) • [Building](#-building-from-source)

</div>

---

## 🌟 Overview

**Opus4j** bridges modern Java applications directly to **[Xiph.Org `libopus` 1.6.1](https://opus-codec.org/)** with **zero required runtime dependencies** (no JNA, no LWJGL, no SLF4J). It ships as a **Multi-Release JAR** that targets **Java 8+** via pure JNI and automatically activates **Java 22+ Foreign Function & Memory (FFM, JEP 454)** on newer runtimes — calling exported `opus_*` C symbols directly, with seamless automatic fallback to JNI if FFM native access is restricted (`IllegalCallerException`).

Designed specifically for latency-sensitive audio pipelines such as **Discord / JDA voice bots** (48 kHz stereo, 20 ms frames), `Opus4j` provides a dedicated `NettyOpus` integration operating directly on Netty `ByteBuf.memoryAddress()` at **0 bytes/op** heap allocation.

---

## ⚡ Key Features

- 🪶 **Zero Runtime Dependencies**:
  - `io.netty:netty-buffer` is strictly `compileOnly` and omitted from the published POM.
  - Core APIs (`Opus`, `OpusEncoder`, `OpusDecoder`, direct `ShortBuffer`/`ByteBuffer`, `long` memory addresses, and `short[]`/`byte[]`) work with no Netty on the classpath and zero `NoClassDefFoundError`.
- ☕ **Multi-Release JAR (`Java 8+` JNI & `Java 22+` FFM)**:
  - **Base (`--release 8`, bytecode 52)**: pure JNI (`JniOpusBackend`) compatible with Java 8 through 21+.
  - **Overlay (`META-INF/versions/22`, `--release 22`, bytecode 66)**: FFM (`FfmOpusBackend`) binding directly to exported `opus_*` symbols via `Linker.nativeLinker()`.
  - Automatic fallback to JNI if FFM native access is denied.
- 🚀 **0 B/op Hot-Path Zero-Copy**:
  - Dedicated `NettyOpus` class reads and writes directly via `ByteBuf.memoryAddress() + readerIndex/writerIndex` (for `PooledByteBufAllocator` / `AdaptiveByteBufAllocator` / `Unpooled.directBuffer`) without allocating intermediate `nioBuffer()` views.
  - Automatic buffer index advancement (`pcmIn.readerIndex`, `opusOut.writerIndex`) and transparent fallback via reusable thread-local direct scratch buffers for heap and `CompositeByteBuf` inputs.
  - Verified **0 bytes/op** heap allocation under `ThreadMXBean.getThreadAllocatedBytes` for both `NettyOpus` direct `ByteBuf` and direct `ShortBuffer`/`ByteBuffer`.
- 🎧 **Full `libopus` 1.6.1 Feature Set for Real-Time VoIP**:
  - `OpusEncoder` and `OpusDecoder` (`AutoCloseable`) with idempotent `close()` safe against double-free.
  - Packet Loss Concealment (PLC) via `null` packet input and in-band FEC (`setInbandFec`, `setPacketLossPerc`).
  - Full CTL configuration (`setBitrate`, `setComplexity`, `setSignal`, `reset`, and generic `encoderCtl`/`decoderCtl`).
- 📦 **Compact Static Native Binaries**:
  - Single native shared library per platform (`opus4j.dll` / `libopus4j.so` / `libopus4j.dylib`) statically linking `libopus` `v1.6.1` with heavy ML weights disabled (`OPUS_DRED=OFF`, `OPUS_OSCE=OFF`, `OPUS_DEEP_PLC=OFF`) and portable runtime SIMD detection (SSE/AVX2 on x86_64, NEON on ARM64).

---

## 📦 Installation

### Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("io.github.lajczik:opus4j:1.0.0")
    // Optional: only required if you use NettyOpus
    // implementation("io.netty:netty-buffer:4.2.21.Final")
}
```

### Maven

```xml
<dependency>
    <groupId>io.github.lajczik</groupId>
    <artifactId>opus4j</artifactId>
    <version>1.0.0</version>
</dependency>
```

> **Java 22+ FFM Note:** To avoid JVM restricted-method warnings when using the FFM backend on Java 22+, pass `--enable-native-access=ALL-UNNAMED` (or add `Enable-Native-Access: ALL-UNNAMED` to your application manifest). If native access is disallowed, Opus4j automatically falls back to the JNI backend.

### Supported Platforms

| Operating System | Architecture | Bundled Native Library |
|:---|:---|:---|
| Windows | `x64` (`amd64`) | `natives/windows-x64/opus4j.dll` |
| Windows | `arm64` (`aarch64`) | `natives/windows-arm64/opus4j.dll` |
| Linux (glibc 2.35+) | `x64` (`amd64`) | `natives/linux-x64/libopus4j.so` |
| Linux (glibc 2.35+) | `arm64` (`aarch64`) | `natives/linux-arm64/libopus4j.so` |
| macOS | `x64` (`x86_64`) | `natives/macos-x64/libopus4j.dylib` |
| macOS (Apple Silicon) | `arm64` (`aarch64`) | `natives/macos-arm64/libopus4j.dylib` |

---

## 🚀 Quick Start

### Object API (`OpusEncoder` / `OpusDecoder`)

```java
import io.github.lajczik.opus4j.Opus;
import io.github.lajczik.opus4j.OpusDecoder;
import io.github.lajczik.opus4j.OpusEncoder;

try (OpusEncoder encoder = new OpusEncoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO, Opus.APPLICATION_VOIP);
     OpusDecoder decoder = new OpusDecoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO)) {

    encoder.setBitrate(96_000);
    encoder.setComplexity(10);
    encoder.setInbandFec(true);
    encoder.setPacketLossPerc(10);
    encoder.setSignal(Opus.SIGNAL_VOICE);

    short[] pcmIn = new short[Opus.FRAME_SIZE_20MS * Opus.CHANNELS_STEREO];
    byte[] packet = new byte[Opus.MAX_PACKET_SIZE];
    short[] pcmOut = new short[Opus.FRAME_SIZE_20MS * Opus.CHANNELS_STEREO];

    int encodedBytes = encoder.encode(pcmIn, Opus.FRAME_SIZE_20MS, packet);
    int decodedSamples = decoder.decode(packet, 0, encodedBytes, pcmOut, 0, Opus.FRAME_SIZE_20MS, false);

    // Packet Loss Concealment (PLC) on dropped frame:
    int concealedSamples = decoder.decode((byte[]) null, pcmOut, Opus.FRAME_SIZE_20MS, false);
}
```

### Direct NIO Buffers (Zero-Copy)

```java
ByteBuffer pcmDirect = ByteBuffer.allocateDirect(Opus.FRAME_SIZE_20MS * Opus.CHANNELS_STEREO * Short.BYTES)
        .order(ByteOrder.nativeOrder());
ShortBuffer pcmShorts = pcmDirect.asShortBuffer();
ByteBuffer opusPacket = ByteBuffer.allocateDirect(Opus.MAX_PACKET_SIZE);

int encodedBytes = encoder.encode(pcmShorts, Opus.FRAME_SIZE_20MS, opusPacket);
opusPacket.limit(encodedBytes);

int decodedSamples = decoder.decode(opusPacket, pcmShorts, Opus.FRAME_SIZE_20MS, false);
```

---

## ⚡ Netty Zero-Copy (Discord / JDA)

`NettyOpus` is the **only** class that imports `io.netty.buffer.ByteBuf`. On direct `ByteBuf` instances exposing `hasMemoryAddress()` (default for `PooledByteBufAllocator` and `AdaptiveByteBufAllocator`), encoding and decoding execute straight against `memoryAddress()` with **0 B/op** heap allocations and automatically advance `readerIndex` and `writerIndex`:

```java
import io.github.lajczik.opus4j.NettyOpus;
import io.github.lajczik.opus4j.Opus;
import io.github.lajczik.opus4j.OpusDecoder;
import io.github.lajczik.opus4j.OpusEncoder;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;

int pcmBytes = Opus.FRAME_SIZE_20MS * Opus.CHANNELS_STEREO * Short.BYTES;
ByteBuf pcmIn = PooledByteBufAllocator.DEFAULT.directBuffer(pcmBytes);
ByteBuf opusOut = PooledByteBufAllocator.DEFAULT.directBuffer(Opus.MAX_PACKET_SIZE);
ByteBuf pcmOut = PooledByteBufAllocator.DEFAULT.directBuffer(pcmBytes);

try (OpusEncoder encoder = new OpusEncoder();
     OpusDecoder decoder = new OpusDecoder()) {

    // Fill pcmIn with 960 stereo 16-bit native-endian samples (3840 bytes)...
    int encoded = NettyOpus.encode(encoder, pcmIn, Opus.FRAME_SIZE_20MS, opusOut);
    // pcmIn.readerIndex() advanced by 3840; opusOut.writerIndex() advanced by encoded

    int decodedSamples = NettyOpus.decode(decoder, opusOut, pcmOut, Opus.FRAME_SIZE_20MS, false);
    // opusOut.readerIndex() advanced by encoded; pcmOut.writerIndex() advanced by 3840

    // PLC on direct ByteBuf (opusIn == null):
    NettyOpus.decode(decoder, null, pcmOut, Opus.FRAME_SIZE_20MS, false);
} finally {
    pcmIn.release();
    opusOut.release();
    pcmOut.release();
}
```

Heap `ByteBuf` and `CompositeByteBuf` instances are also supported seamlessly via reusable thread-local direct scratch buffers.

---

## 🔧 Low-Level Zero-Allocation API

For custom off-heap arenas (`MemorySegment`, `Unsafe`, Netty `memoryAddress()`), `Opus` exposes raw `long` address primitives directly:

```java
long enc = Opus.createEncoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO, Opus.APPLICATION_AUDIO);
long dec = Opus.createDecoder(Opus.SAMPLE_RATE_48K, Opus.CHANNELS_STEREO);
try {
    int packetLen = Opus.encodeAddress(enc, pcmNativeAddr, Opus.FRAME_SIZE_20MS, outNativeAddr, Opus.MAX_PACKET_SIZE);
    int samples = Opus.decodeAddress(dec, outNativeAddr, packetLen, pcmOutNativeAddr, Opus.FRAME_SIZE_20MS, 0);
    // PLC: pass 0L as inAddress
    int plcSamples = Opus.decodeAddress(dec, 0L, 0, pcmOutNativeAddr, Opus.FRAME_SIZE_20MS, 0);
} finally {
    Opus.destroyEncoder(enc);
    Opus.destroyDecoder(dec);
}
```

---

## 🏗️ Architecture & Multi-Release JAR

```text
opus4j/
├── native/
│   ├── CMakeLists.txt                   # FetchContent xiph/opus v1.6.1 (static, ML weights OFF)
│   └── src/
│       ├── opus4j_jni.c                 # Thin JNI bridge (raw long addresses + GetDirectBufferAddress)
│       ├── opus4j.def / .map / .exp     # Dual symbol export: opus_* (FFM) + Java_*_JniOpusBackend_* (JNI)
├── src/main/java/io/github/lajczik/opus4j/       # Compiled with --release 8 (bytecode 52)
│   ├── Opus.java                        # Core constants, handles, raw address & NIO buffer API
│   ├── OpusEncoder.java / OpusDecoder.java
│   ├── NettyOpus.java                   # Isolated Netty ByteBuf zero-copy layer
│   ├── OpusNativeLoader.java            # Platform detection, extraction, fallback loader
│   ├── JniOpusBackend.java              # Pure JNI backend
│   └── OpusBackendFactory.java          # Java 8-21 selector (JNI)
└── src/main/java22/io/github/lajczik/opus4j/     # Packaged under META-INF/versions/22 (bytecode 66)
    ├── FfmOpusBackend.java              # Java 22+ FFM backend (static final MethodHandles)
    └── OpusBackendFactory.java          # Java 22+ selector (FFM with automatic JNI fallback)
```

### Native Loading & Backend Overrides

- **Custom binary path**: `-Dopus4j.library.path=/path/to/libopus4j.so` or `Opus.loadFrom(Path)` (useful for Alpine/musl or custom builds).
- **Force JNI on Java 22+**: `-Dopus4j.backend=jni`
- **Inspect runtime state**: `Opus.getBackendName()` (`"FFM"` or `"JNI"`) and `Opus.getVersionString()` (`"libopus 1.6.1"`).

---

## 🔨 Building from Source

Prerequisites: **JDK 25** (used as Gradle toolchain for `--release 8` and `--release 22`), **CMake 3.20+**, and a C11 compiler (`MSVC`, `GCC`/`MinGW`, or `Clang`).

```bash
# 1. Build native library for the host platform and stage it into src/main/resources/natives/
./gradlew buildNatives

# 2. Compile Multi-Release JAR, verify bytecode versions (52 / 66), and run tests on Java 25 (FFM + Interop)
./gradlew check -PtestJavaVersion=25

# 3. Run full test suite on Java 21 or Java 8 (JNI)
./gradlew test -PtestJavaVersion=21 --rerun-tasks
```

---

## 📄 License

This project is licensed under the [MIT License](https://opensource.org/licenses/MIT).  
Native audio coding is powered by [Xiph.Org `libopus` 1.6.1](https://opus-codec.org/) (BSD-3-Clause).
