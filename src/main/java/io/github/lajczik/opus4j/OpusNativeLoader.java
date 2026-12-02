package io.github.lajczik.opus4j;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Loads the bundled {@code opus4j} native library (containing statically linked {@code libopus})
 * for the host OS and CPU architecture, with support for explicit paths and system library fallback.
 */
public final class OpusNativeLoader {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final Object LOCK = new Object();
    private static volatile boolean loaded;
    private static volatile Path loadedPath;

    private OpusNativeLoader() {
    }

    /**
     * Ensures the native library is loaded. Safe to call repeatedly across multiple threads.
     */
    public static void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (LOCK) {
            if (loaded) {
                return;
            }
            String explicitPath = System.getProperty("opus4j.library.path");
            if (explicitPath != null && !explicitPath.trim().isEmpty()) {
                loadFromInternal(Paths.get(explicitPath));
                return;
            }

            String platform = getPlatformId();
            String libName = getLibraryFileName();
            String resourcePath = "/natives/" + platform + "/" + libName;

            byte[] libBytes = readResource(resourcePath);
            if (libBytes != null) {
                Path extracted = extractLibrary(platform, libName, libBytes);
                System.load(extracted.toAbsolutePath().toString());
                loadedPath = extracted;
                loaded = true;
                return;
            }

            // Fallback to system library paths
            UnsatisfiedLinkError lastError = null;
            for (String candidate : new String[]{"opus4j", "opus"}) {
                try {
                    System.loadLibrary(candidate);
                    loaded = true;
                    return;
                } catch (UnsatisfiedLinkError e) {
                    lastError = e;
                }
            }

            UnsatisfiedLinkError error = new UnsatisfiedLinkError(
                    "Failed to load opus4j native library. Missing resource " + resourcePath
                            + " and system fallback (opus4j/opus) failed.");
            if (lastError != null) {
                error.initCause(lastError);
            }
            throw error;
        }
    }

    /**
     * Loads the native library from an explicit filesystem path.
     *
     * @param libraryPath path to {@code opus4j.dll}, {@code libopus4j.so}, or {@code libopus4j.dylib}
     */
    public static void loadFrom(Path libraryPath) {
        Objects.requireNonNull(libraryPath, "libraryPath");
        synchronized (LOCK) {
            loadFromInternal(libraryPath);
        }
    }

    private static void loadFromInternal(Path libraryPath) {
        Path normalized = libraryPath.toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalized)) {
            throw new UnsatisfiedLinkError("Native library not found at: " + normalized);
        }
        if (loaded && normalized.equals(loadedPath)) {
            return;
        }
        System.load(normalized.toString());
        loadedPath = normalized;
        loaded = true;
    }

    /**
     * Returns whether the native library has already been loaded in this JVM.
     *
     * @return {@code true} if loaded
     */
    public static boolean isLoaded() {
        return loaded;
    }

    /**
     * Detects the normalized {@code <os>-<arch>} identifier for the current platform.
     *
     * @return one of {@code windows-x64}, {@code windows-arm64}, {@code linux-x64},
     * {@code linux-arm64}, {@code macos-x64}, {@code macos-arm64}
     */
    public static String getPlatformId() {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String osArch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

        String arch;
        if ("amd64".equals(osArch) || "x86_64".equals(osArch) || "x64".equals(osArch)) {
            arch = "x64";
        } else if ("aarch64".equals(osArch) || "arm64".equals(osArch)) {
            arch = "arm64";
        } else {
            throw new UnsupportedOperationException("Unsupported CPU architecture: " + osArch);
        }

        String os;
        if (osName.contains("win")) {
            os = "windows";
        } else if (osName.contains("mac") || osName.contains("darwin")) {
            os = "macos";
        } else if (osName.contains("linux")) {
            os = "linux";
        } else {
            throw new UnsupportedOperationException("Unsupported operating system: " + osName);
        }

        return os + "-" + arch;
    }

    /**
     * Returns the native library file name for the current operating system.
     *
     * @return {@code opus4j.dll}, {@code libopus4j.so}, or {@code libopus4j.dylib}
     */
    public static String getLibraryFileName() {
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (osName.contains("win")) {
            return "opus4j.dll";
        }
        if (osName.contains("mac") || osName.contains("darwin")) {
            return "libopus4j.dylib";
        }
        return "libopus4j.so";
    }

    private static byte[] readResource(String resourcePath) {
        try (InputStream in = OpusNativeLoader.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                return null;
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(65536);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new UnsatisfiedLinkError("Failed to read bundled native resource " + resourcePath + ": " + e);
        }
    }

    private static Path extractLibrary(String platform, String libName, byte[] bytes) {
        String hash = shortSha256(bytes);
        Path baseTmp = Paths.get(System.getProperty("java.io.tmpdir"), "opus4j-natives", platform + "-" + hash);
        Path target = baseTmp.resolve(libName);

        try {
            Files.createDirectories(baseTmp);
            if (Files.isRegularFile(target) && Files.size(target) == bytes.length) {
                return target;
            }

            Path staging = baseTmp.resolve(libName + "." + UUID.randomUUID() + ".tmp");
            Files.write(staging, bytes);
            try {
                try {
                    Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException atomicUnsupported) {
                    Files.move(staging, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return target;
            } catch (IOException lockedOrRace) {
                // Another JVM may hold a file lock on target (especially on Windows)
                if (Files.isRegularFile(target) && Files.size(target) == bytes.length) {
                    Files.deleteIfExists(staging);
                    return target;
                }
                staging.toFile().deleteOnExit();
                return staging;
            }
        } catch (IOException e) {
            throw new UnsatisfiedLinkError("Failed to extract native library to " + target + ": " + e);
        }
    }

    private static String shortSha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            char[] chars = new char[16];
            for (int i = 0; i < 8; i++) {
                int v = digest[i] & 0xFF;
                chars[i * 2] = HEX[v >>> 4];
                chars[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(chars);
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(bytes.length);
        }
    }
}
