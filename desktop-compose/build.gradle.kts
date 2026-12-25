import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.concurrent.TimeUnit

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin { jvmToolchain(17) }

// The same verification bundle Android ships (built by `npm run build:verifier` at the repo root).
sourceSets.main { resources.srcDir(rootProject.file("../verifier/dist")) }

dependencies {
    implementation(project(":shared"))
    implementation(project(":ui"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    implementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
    implementation("org.jmdns:jmdns:3.5.9")
    // MPRIS2 (media keys/headset controls) over the session D-Bus; native-unixsocket uses JNA,
    // already a dependency for the WebKitGTK verifier.
    implementation("com.github.hypfvieh:dbus-java-core:5.1.1")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.1.1")
    runtimeOnly("org.slf4j:slf4j-jdk14:2.0.16")
    // System WebKitGTK for playback verification, called directly (no bundled browser).
    implementation("net.java.dev.jna:jna:5.14.0")
    testImplementation(kotlin("test"))
    testImplementation(compose.desktop.uiTestJUnit4)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}

val packagingJdk = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
    .get().metadata.installationPath.asFile

// Build variant: `-PkasaneChannel=nightly` produces the parallel-install nightly build
// (own package name, XDG dirs and OTA channel — see `BuildInfo` and DEVELOPMENT.md).
val kasaneChannel = (project.findProperty("kasaneChannel") as? String)?.lowercase() ?: "stable"
val isNightly = kasaneChannel == "nightly"
val kasaneVersion = "0.2.2-alpha"
val kasanePackage = if (isNightly) "kasane-nightly" else "kasane-compose"

/** Bakes channel/version into `kasane-build.properties` on the runtime classpath. */
// Crash-report ingestion: `-PkasaneSentryDsn=https://<key>@<host>/<project>` or
// KASANE_SENTRY_DSN env. Empty bakes an empty DSN → the uploader stays disabled.
val kasaneSentryDsn = (project.findProperty("kasaneSentryDsn") as? String)
    ?: System.getenv("KASANE_SENTRY_DSN") ?: ""
val kasaneStanzaIngestUrl = (project.findProperty("kasaneStanzaIngestUrl") as? String)
    ?: System.getenv("KASANE_STANZA_INGEST_URL")
    ?: "https://stanza-api.biryuknikita842.workers.dev/v1/ingest/plays"
val kasaneNightlyRun = (project.findProperty("kasaneNightlyRun") as? String)?.toIntOrNull() ?: 0
val kasaneBuildTag = (project.findProperty("kasaneBuildTag") as? String) ?: ""

val generateBuildInfo = tasks.register("generateBuildInfo") {
    inputs.property("channel", kasaneChannel)
    inputs.property("version", kasaneVersion)
    inputs.property("package", kasanePackage)
    inputs.property("sentryDsn", kasaneSentryDsn)
    inputs.property("stanzaIngestUrl", kasaneStanzaIngestUrl)
    inputs.property("nightlyBuildNumber", kasaneNightlyRun)
    inputs.property("buildTag", kasaneBuildTag)
    val outDir = layout.buildDirectory.dir("generated/buildInfo/resources")
    outputs.dir(outDir)
    doLast {
        File(outDir.get().asFile, "kasane-build.properties").writeText(
            "channel=$kasaneChannel\nversion=$kasaneVersion\npackage=$kasanePackage\nsentryDsn=$kasaneSentryDsn\nstanzaIngestUrl=$kasaneStanzaIngestUrl\nnightlyBuildNumber=$kasaneNightlyRun\nbuildTag=$kasaneBuildTag\n"
        )
    }
}
sourceSets.main { resources.srcDir(layout.buildDirectory.dir("generated/buildInfo/resources")) }
tasks.named("processResources") { dependsOn(generateBuildInfo) }
tasks.named("processTestResources") { dependsOn(generateBuildInfo) }

tasks.withType<Test>().configureEach {
    testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
}

compose.desktop {
    application {
        mainClass = "cord.kasane.desktop.MainKt"
        // X11WmClass sets the window class per channel so launchers match the running window.
        jvmArgs += listOf("--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED")
        // JDK 21 is still affected by the launcher's exit-time crash on current glibc.
        javaHome = packagingJdk.absolutePath
        nativeDistributions {
            targetFormats(TargetFormat.AppImage)
            // dbus-java's SASL auth reads the UID via com.sun.security.auth.module.UnixSystem
            // (module jdk.security.auth), and StanzaPlaybackBridge uses com.sun.net.httpserver
            // (module jdk.httpserver) — jlink strips both without explicit includes.
            modules("jdk.security.auth", "jdk.httpserver")
            packageName = kasanePackage
            // Windows executable version fields are numeric. Keep the suffix in BuildInfo and ZIP names.
            packageVersion = if (System.getProperty("os.name").startsWith("Windows"))
                kasaneVersion.substringBefore('-') else kasaneVersion
            linux {
                // Nightly icon slot: `assets/logo-nightly.png` (from @designer); the stable
                // spiral is used until that file exists.
                val nightlyIcon = rootDir.resolve("../assets/logo-nightly.png")
                iconFile.set(if (isNightly && nightlyIcon.exists()) nightlyIcon
                    else rootDir.resolve("../assets/logo.png"))
            }
        }
        buildTypes.release.proguard {
            isEnabled.set(true)
            obfuscate.set(false)
            configurationFiles.from(project.file("proguard-rules.pro"))
        }
    }
}

// The jpackage launcher crashes on this platform: a forked child aborts in Logger teardown at
// startup and the main process does the same at exit, dumping core on every launch (KDE shows a
// crash notification per spawned helper). Ship the JDK's own `java` binary inside the runtime so
// helpers and launch scripts can run the JVM directly and skip the buggy launcher entirely.
tasks.matching { it.name == "createDistributable" || it.name == "createReleaseDistributable" }.configureEach {
    doLast {
        if (System.getProperty("os.name") != "Linux") return@doLast
        val variantDir = if (name == "createReleaseDistributable") "main-release" else "main"
        val appDir = layout.buildDirectory.dir("compose/binaries/$variantDir/app/$kasanePackage").get().asFile
        val javaBin = File(appDir, "lib/runtime/bin/java")
        javaBin.parentFile.mkdirs()
        File(packagingJdk, "bin/java").copyTo(javaBin, overwrite = true)
        javaBin.setExecutable(true)
        // Generate a base CDS archive for the jlink runtime so core JDK/AWT classes map from
        // shared memory on every launch (jlink strips the JDK's default classes.jsa).
        runCatching {
            val p = ProcessBuilder(javaBin.absolutePath, "-Xshare:dump")
                .redirectErrorStream(true)
                .start()
            p.inputStream.bufferedReader().readText()
            p.waitFor(60, TimeUnit.SECONDS)
        }
        // Desktop entry points use this script instead of the crashing ELF launcher.
        val script = File(appDir, "bin/$kasanePackage-java")
        script.writeText(
            """
            |#!/bin/sh
            |SELF="${'$'}0"
            |if command -v readlink >/dev/null 2>&1; then
            |    SELF="${'$'}(readlink -f -- "${'$'}0" 2>/dev/null || printf '%s' "${'$'}0")"
            |fi
            |APP_ROOT="${'$'}(CDPATH= cd -- "${'$'}(dirname -- "${'$'}SELF")/.." && pwd)"
            |exec "${'$'}APP_ROOT/lib/runtime/bin/java" \
            |    -Dcompose.application.resources.dir="${'$'}APP_ROOT/lib/app/resources" \
            |    -Dcompose.application.configure.swing.globals=true \
            |    -Dskiko.library.path="${'$'}APP_ROOT/lib/app" \
            |    --add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED \
            |    -cp "${'$'}APP_ROOT/lib/app/*" \
            |    cord.kasane.desktop.MainKt "${'$'}@"
            |""".trimMargin()
        )
        script.setExecutable(true)
    }
}
