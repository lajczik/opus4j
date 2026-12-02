package io.github.lajczik.opus4j;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MultiReleaseJarTest {

    private static int readMajorVersion(byte[] classBytes) throws IOException {
        try (DataInputStream dis = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            assertEquals(0xCAFEBABE, dis.readInt());
            dis.readUnsignedShort(); // minor
            return dis.readUnsignedShort();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) != -1) {
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    @Test
    void jarIsValidMultiReleaseWithZeroNettyLeakageInCore() throws Exception {
        String jarPathProp = System.getProperty("opus4j.jar.path");
        assertNotNull(jarPathProp, "opus4j.jar.path system property must be set");
        Path jarPath = Paths.get(jarPathProp);
        assertTrue(Files.isRegularFile(jarPath), "Missing JAR: " + jarPath);

        try (JarFile jf = new JarFile(jarPath.toFile())) {
            Manifest manifest = jf.getManifest();
            assertNotNull(manifest);
            assertEquals("true", manifest.getMainAttributes().getValue("Multi-Release"));

            JarEntry ffmClass = jf.getJarEntry("META-INF/versions/22/io/github/lajczik/opus4j/FfmOpusBackend.class");
            JarEntry factory22 = jf.getJarEntry("META-INF/versions/22/io/github/lajczik/opus4j/OpusBackendFactory.class");
            JarEntry opusCore = jf.getJarEntry("io/github/lajczik/opus4j/Opus.class");
            JarEntry nettyClass = jf.getJarEntry("io/github/lajczik/opus4j/NettyOpus.class");

            assertNotNull(ffmClass, "Missing FfmOpusBackend in META-INF/versions/22");
            assertNotNull(factory22, "Missing OpusBackendFactory in META-INF/versions/22");
            assertNotNull(opusCore, "Missing Opus.class at JAR root");
            assertNotNull(nettyClass, "Missing NettyOpus.class at JAR root");

            try (InputStream is = jf.getInputStream(ffmClass)) {
                assertEquals(66, readMajorVersion(readAll(is)));
            }
            try (InputStream is = jf.getInputStream(factory22)) {
                assertEquals(66, readMajorVersion(readAll(is)));
            }
            try (InputStream is = jf.getInputStream(opusCore)) {
                assertEquals(52, readMajorVersion(readAll(is)));
            }

            // Verify only NettyOpus references io/netty/buffer/ByteBuf
            Enumeration<JarEntry> entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (!entry.isDirectory() && entry.getName().endsWith(".class")
                        && !entry.getName().endsWith("NettyOpus.class")) {
                    byte[] bytes;
                    try (InputStream is = jf.getInputStream(entry)) {
                        bytes = readAll(is);
                    }
                    String ascii = new String(bytes, StandardCharsets.ISO_8859_1);
                    assertFalse(ascii.contains("io/netty/"),
                            "Non-Netty class references io.netty: " + entry.getName());
                }
            }
        }
    }
}
