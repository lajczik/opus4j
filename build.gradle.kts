import java.io.DataInputStream
import java.util.Locale
import java.util.jar.JarFile

plugins {
    `java-library`
    `maven-publish`
    signing
    id("com.gradleup.nmcp") version "1.6.2"
    id("com.gradleup.nmcp.aggregation") version "1.6.2"
}

group = "io.github.lajczik"
version = "1.0.0"
description = "Lightweight, zero-dependency Java 8+ / FFM Java 22+ wrapper for Xiph.Org libopus 1.6.1 with zero-copy Netty ByteBuf support"

repositories {
    mavenCentral()
}

val buildJavaVersion = providers.gradleProperty("buildJavaVersion")
    .map { it.toInt() }
    .orElse(25)

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(buildJavaVersion.get())
    }
    withSourcesJar()
    withJavadocJar()
}

val java22 = sourceSets.create("java22") {
    java.srcDir("src/main/java22")
    compileClasspath += sourceSets.main.get().output + configurations.compileClasspath.get()
}

dependencies {
    compileOnly("io.netty:netty-buffer:4.2.21.Final")

    testImplementation("io.netty:netty-buffer:4.2.21.Final")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    nmcpAggregation(project(":"))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

tasks.named<JavaCompile>("compileJava") {
    options.release = 8
    options.compilerArgs.addAll(listOf("-Xlint:all,-options", "-Werror"))
}

tasks.named<JavaCompile>("compileJava22Java") {
    options.release = 22
    options.compilerArgs.addAll(listOf("-Xlint:all,-restricted,-options", "-Werror"))
}

tasks.named<JavaCompile>("compileTestJava") {
    options.release = 8
    options.compilerArgs.addAll(listOf("-Xlint:all,-options"))
}

tasks.named<Jar>("jar") {
    into("META-INF/versions/22") {
        from(java22.output)
    }
    manifest {
        attributes(
            "Multi-Release" to "true",
            "Automatic-Module-Name" to "io.github.lajczik.opus4j",
            "Implementation-Title" to project.name,
            "Implementation-Version" to project.version.toString(),
            "Enable-Native-Access" to "ALL-UNNAMED"
        )
    }
}

tasks.named<Jar>("sourcesJar") {
    into("META-INF/versions/22") {
        from(java22.allSource)
    }
}

tasks.named<Javadoc>("javadoc") {
    options {
        (this as StandardJavadocDocletOptions).apply {
            addStringOption("Xdoclint:all,-missing", "-quiet")
            encoding = "UTF-8"
        }
    }
}

fun readClassMajorVersion(bytes: ByteArray): Int {
    if (bytes.size < 8) error("Invalid class file (size=${bytes.size})")
    DataInputStream(bytes.inputStream()).use { dis ->
        val magic = dis.readInt()
        if (magic != 0xCAFEBABE.toInt()) error("Invalid class magic: 0x${magic.toString(16)}")
        dis.readUnsignedShort() // minor
        return dis.readUnsignedShort() // major
    }
}

val verifyBytecodeVersions = tasks.register("verifyBytecodeVersions") {
    group = "verification"
    description = "Verifies base classes target Java 8 (52) and java22 classes target Java 22 (66)."
    dependsOn("compileJava", "compileJava22Java")

    doLast {
        var baseCount = 0
        sourceSets.main.get().output.classesDirs.asFileTree.matching { include("**/*.class") }.forEach { file ->
            val major = readClassMajorVersion(file.readBytes())
            if (major != 52) {
                error("Expected major version 52 (Java 8) for ${file.name}, got $major")
            }
            baseCount++
        }
        var overlayCount = 0
        java22.output.classesDirs.asFileTree.matching { include("**/*.class") }.forEach { file ->
            val major = readClassMajorVersion(file.readBytes())
            if (major != 66) {
                error("Expected major version 66 (Java 22) for ${file.name}, got $major")
            }
            overlayCount++
        }
        if (baseCount == 0 || overlayCount == 0) {
            error("Missing compiled classes (base=$baseCount, java22=$overlayCount)")
        }
        logger.lifecycle("Bytecode verified: $baseCount base classes (major 52), $overlayCount java22 classes (major 66).")
    }
}

val verifyMultiReleaseJar = tasks.register("verifyMultiReleaseJar") {
    group = "verification"
    description = "Verifies the built Multi-Release JAR structure, manifest, and bytecode versions."
    dependsOn(tasks.jar)

    doLast {
        val jarFile = tasks.jar.get().archiveFile.get().asFile
        JarFile(jarFile).use { jf ->
            val manifest = jf.manifest ?: error("Missing MANIFEST.MF")
            val mr = manifest.mainAttributes.getValue("Multi-Release")
            if (!"true".equals(mr, ignoreCase = true)) {
                error("MANIFEST.MF missing Multi-Release: true (got $mr)")
            }
            var baseCount = 0
            var v22Count = 0
            val entries = jf.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.endsWith(".class")) {
                    val bytes = jf.getInputStream(entry).use { it.readAllBytes() }
                    val major = readClassMajorVersion(bytes)
                    if (entry.name.startsWith("META-INF/versions/22/")) {
                        if (major != 66) error("${entry.name} has major $major, expected 66")
                        v22Count++
                    } else if (!entry.name.startsWith("META-INF/")) {
                        if (major != 52) error("${entry.name} has major $major, expected 52")
                        baseCount++
                    }
                }
            }
            if (baseCount == 0 || v22Count == 0) {
                error("Incomplete Multi-Release JAR: base=$baseCount, v22=$v22Count")
            }
            logger.lifecycle("Multi-Release JAR verified: ${jarFile.name} (base=$baseCount, META-INF/versions/22=$v22Count)")
        }
    }
}

val buildNatives = tasks.register("buildNatives") {
    group = "build"
    description = "Builds the native opus4j shared library via CMake for the host platform and copies it into resources."

    val nativeDir = layout.projectDirectory.dir("native")
    val buildDir = layout.projectDirectory.dir("native/build")
    val resourcesNatives = layout.projectDirectory.dir("src/main/resources/natives")

    inputs.dir(nativeDir.dir("src"))
    inputs.file(nativeDir.file("CMakeLists.txt"))

    doLast {
        val osName = System.getProperty("os.name").lowercase(Locale.ROOT)
        val osArch = System.getProperty("os.arch").lowercase(Locale.ROOT)
        val arch = when (osArch) {
            "amd64", "x86_64", "x64" -> "x64"
            "aarch64", "arm64" -> "arm64"
            else -> error("Unsupported host arch: $osArch")
        }
        val (platform, libName) = when {
            osName.contains("win") -> "windows-$arch" to "opus4j.dll"
            osName.contains("mac") || osName.contains("darwin") -> "macos-$arch" to "libopus4j.dylib"
            osName.contains("linux") -> "linux-$arch" to "libopus4j.so"
            else -> error("Unsupported host OS: $osName")
        }

        val configureCmd = mutableListOf(
            "cmake",
            "-S", nativeDir.asFile.absolutePath,
            "-B", buildDir.asFile.absolutePath,
            "-DCMAKE_BUILD_TYPE=Release"
        )
        // Prefer Ninja if available on PATH (cleanest for MinGW/Clang/MSVC toolchains)
        val hasNinja = System.getenv("PATH")
            ?.split(File.pathSeparatorChar)
            ?.any { dir -> File(dir, if (osName.contains("win")) "ninja.exe" else "ninja").isFile } == true
        if (hasNinja) {
            configureCmd.addAll(listOf("-G", "Ninja"))
        }

        val procEnv = ProcessBuilder().environment()
        if (procEnv["JAVA_HOME"].isNullOrBlank()) {
            // Use Gradle's Java 25 toolchain home for JNI headers
            val javaHome = javaToolchains.launcherFor(java.toolchain).get().metadata.installationPath.asFile.absolutePath
            procEnv["JAVA_HOME"] = javaHome
        }

        fun execCmd(cmd: List<String>) {
            val pb = ProcessBuilder(cmd).inheritIO()
            pb.environment().putAll(procEnv)
            val exit = pb.start().waitFor()
            if (exit != 0) error("Command failed ($exit): ${cmd.joinToString(" ")}")
        }

        execCmd(configureCmd)
        execCmd(listOf("cmake", "--build", buildDir.asFile.absolutePath, "--config", "Release", "--parallel"))

        val builtLib = listOf(
            buildDir.file(libName).asFile,
            buildDir.file("Release/$libName").asFile
        ).firstOrNull { it.isFile } ?: error("Built native library $libName not found in ${buildDir.asFile}")

        val destDir = resourcesNatives.dir(platform).asFile
        destDir.mkdirs()
        val destFile = File(destDir, libName)
        builtLib.copyTo(destFile, overwrite = true)
        logger.lifecycle("Copied $builtLib (${destFile.length()} bytes) -> $destFile")
    }
}

val testJavaVersion = providers.gradleProperty("testJavaVersion")
    .map { it.toInt() }
    .orElse(25)

tasks.test {
    useJUnitPlatform()
    dependsOn(tasks.jar)

    val jvmVer = testJavaVersion.get()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion = JavaLanguageVersion.of(jvmVer)
    })

    // Run tests against the actual Multi-Release JAR so META-INF/versions/22 is exercised on Java 22+
    val mainOut = sourceSets.main.get().output
    classpath = files(
        sourceSets.test.get().output,
        tasks.jar.flatMap { it.archiveFile },
        configurations.testRuntimeClasspath.get() - mainOut
    )

    if (jvmVer >= 22) {
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }

    systemProperty("opus4j.jar.path", tasks.jar.get().archiveFile.get().asFile.absolutePath)
    systemProperty("opus4j.expected.java.version", jvmVer.toString())

    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}

tasks.check {
    dependsOn(verifyBytecodeVersions, verifyMultiReleaseJar)
}

////////////////////////////////////
//                                //
//    Publishing And Signing      //
//                                //
////////////////////////////////////

fun MavenPom.populate() {
    packaging = "jar"
    name.set(project.name)
    description.set(project.description)
    url.set("https://github.com/lajczik/opus4j")
    scm {
        url.set("https://github.com/lajczik/opus4j")
        connection.set("scm:git:git://github.com/lajczik/opus4j.git")
        developerConnection.set("scm:git:ssh://git@github.com:lajczik/opus4j.git")
    }
    licenses {
        license {
            name.set("MIT License")
            url.set("https://opensource.org/licenses/MIT")
            distribution.set("repo")
        }
    }
    developers {
        developer {
            id.set("lajczik")
            name.set("lajczik")
            email.set("lajczik@gmail.com")
        }
    }
}

val mavenCentralUsername: String? = (findProperty("mavenCentralUsername") as String?)
    ?: (findProperty("centralPortalUsername") as String?)
    ?: System.getenv("CENTRAL_PORTAL_USERNAME")?.takeIf { it.isNotBlank() }
    ?: System.getenv("MAVENCENTRAL_USERNAME")?.takeIf { it.isNotBlank() }
val mavenCentralPassword: String? = (findProperty("mavenCentralPassword") as String?)
    ?: (findProperty("centralPortalPassword") as String?)
    ?: System.getenv("CENTRAL_PORTAL_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: System.getenv("MAVENCENTRAL_TOKEN")?.takeIf { it.isNotBlank() }
val gpgSecretKey: String? = (findProperty("signingKey") as String?)
    ?: System.getenv("SIGNING_KEY")?.takeIf { it.isNotBlank() }
    ?: System.getenv("GPG_SECRET_KEY")?.takeIf { it.isNotBlank() }
    ?: System.getenv("GPG_PRIVATE_KEY")?.takeIf { it.isNotBlank() }
val gpgPassphrase: String? = (findProperty("signingPassword") as String?)
    ?: System.getenv("SIGNING_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: System.getenv("GPG_PASSPHRASE")?.takeIf { it.isNotBlank() }

val stagingDirectory = layout.buildDirectory.dir("staging-deploy").get()

publishing {
    publications {
        register<MavenPublication>("Release") {
            from(components["java"])

            artifactId = project.name
            groupId = project.group as String
            version = project.version as String

            pom.populate()
        }
    }
}

if (gpgSecretKey != null) {
    signing {
        val formattedKey = if (!gpgSecretKey.contains("-----BEGIN PGP PRIVATE KEY BLOCK-----")) {
            val cleanKey = gpgSecretKey.trim().replace("\\r?\\n".toRegex(), "")
            "-----BEGIN PGP PRIVATE KEY BLOCK-----\n\n$cleanKey\n-----END PGP PRIVATE KEY BLOCK-----"
        } else {
            gpgSecretKey
        }
        useInMemoryPgpKeys(formattedKey, gpgPassphrase ?: "")
        sign(publishing.publications)
    }
}

nmcpAggregation {
    localRepository {
        name = "staging-deploy"
        path = stagingDirectory.asFile.path
    }

    centralPortal {
        username.set(mavenCentralUsername ?: "")
        password.set(mavenCentralPassword ?: "")
        publishingType = "AUTOMATIC"
    }
}
