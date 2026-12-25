plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "cord.kasane.music"
    // Compress JNI payloads in APKs. Android extracts only the device's ABI on install.
    packaging.jniLibs.useLegacyPackaging = true

    // Release automation and the updater expect the default, unsuffixed universal APK.
    // Pass `-PkasaneAbi=arm64-v8a` for a lean single-ABI APK, or `-PkasaneAbiSplits=true` for all splits.
    val singleAbi = providers.gradleProperty("kasaneAbi").orNull?.trim()?.takeIf { it.isNotEmpty() }
    if (singleAbi != null) {
        splits.abi {
            isEnable = true
            reset()
            include(singleAbi)
            isUniversalApk = false
        }
    } else if (providers.gradleProperty("kasaneAbiSplits").orNull == "true") {
        splits.abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "cord.kasane.music"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "0.2.2-alpha"
        // Crash-upload DSN baked into the build only when explicitly provided:
        // `-PkasaneSentryDsn=…` or `KASANE_SENTRY_DSN` env. Absent → "" → uploader off.
        // Debug builds ship without it unless someone sets it on purpose.
        val sentryDsn = providers.gradleProperty("kasaneSentryDsn").orNull
            ?: System.getenv("KASANE_SENTRY_DSN").orEmpty()
        buildConfigField("String", "SENTRY_DSN",
            "\"${sentryDsn.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        val stanzaIngestUrl = providers.gradleProperty("kasaneStanzaIngestUrl").orNull
            ?: System.getenv("KASANE_STANZA_INGEST_URL")
            ?: "https://stanza-api.biryuknikita842.workers.dev/v1/ingest/plays"
        buildConfigField("String", "STANZA_INGEST_URL",
            "\"${stanzaIngestUrl.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        val nightlyRun = providers.gradleProperty("kasaneNightlyRun").orNull?.toIntOrNull() ?: 0
        val buildTag = providers.gradleProperty("kasaneBuildTag").orNull.orEmpty()
        buildConfigField("int", "NIGHTLY_BUILD_NUMBER", "$nightlyRun")
        buildConfigField("String", "BUILD_TAG",
            "\"${buildTag.replace("\\", "\\\\").replace("\"", "\\\"")}\"")
        testInstrumentationRunner = if (providers.gradleProperty("kasaneCacheProbe").orNull == "true")
            "cord.kasane.music.CatalogCacheInstrumentation"
        else if (providers.gradleProperty("kasanePlaylistProbe").orNull == "true")
            "cord.kasane.music.PlaylistUiInstrumentation"
        else if (providers.gradleProperty("kasaneProofProbe").orNull == "true")
            "cord.kasane.music.WebAttestationInstrumentation"
        else if (providers.gradleProperty("kasaneSabrProbe").orNull == "true")
            "cord.kasane.music.SabrPlaybackInstrumentation"
        else if (providers.gradleProperty("kasaneHlsProbe").orNull == "true")
            "cord.kasane.music.HlsPlaybackInstrumentation"
        else if (providers.gradleProperty("kasanePlaybackProbe").orNull == "true")
            "cord.kasane.music.GuestPlaybackInstrumentation"
        else "androidx.test.runner.AndroidJUnitRunner"
    }

    // Instrumentation is debug-only and isolated from the user's release package/data.
    testBuildType = "debug"
    // Shared verification runtime (built by `npm ci && npm run build:verifier` at the repo root).
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../verifier/dist"))
    if (providers.gradleProperty("kasaneProofProbe").orNull == "true") {
        sourceSets.getByName("androidTest").assets.srcDir(layout.buildDirectory.dir("generated/attestationProbeAssets"))
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
        // Robolectric installs Conscrypt process-wide; on JDK 17+ its TLS server
        // handshake reflects into java.net, which the Connect socket tests use.
        unitTests.all { test ->
            test.jvmArgs("--add-opens=java.base/java.net=ALL-UNNAMED")
            System.getenv("KASANE_ROBOLECTRIC_DIR")?.let { dir ->
                test.systemProperty("robolectric.dependency.dir", dir)
            }
        }
        managedDevices {
            localDevices {
                create("kasaneApi35") {
                    device = "Pixel 6"
                    apiLevel = 35
                    systemImageSource = "aosp"
                }
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }



    signingConfigs {
        create("release") {
            val privateDir = file(System.getProperty("user.home") + "/.glazegram")
            val envFile = listOf(
                file(privateDir.absolutePath + "/.env"),
                file(privateDir.absolutePath + "/secrets.env"),
            ).firstOrNull { it.isFile }
            val values = if (envFile != null) {
                envFile.readLines()
                    .mapNotNull { line -> line.substringBefore('#').trim().takeIf { it.contains('=') } }
                    .associate { line -> line.substringBefore('=').trim() to line.substringAfter('=').trim().trim('"', '\'') }
            } else {
                emptyMap()
            }
            val storeFilePath = values["RELEASE_KEYSTORE"] ?: values["KEYSTORE_PATH"] ?:
                file(privateDir.absolutePath + "/release.keystore").takeIf { it.isFile }?.absolutePath
            if (!storeFilePath.isNullOrBlank() && values["RELEASE_KEY_ALIAS"] != null &&
                values["RELEASE_STORE_PASSWORD"] != null && values["RELEASE_KEY_PASSWORD"] != null
            ) {
                storeFile = file(storeFilePath)
                keyAlias = values["RELEASE_KEY_ALIAS"]
                storePassword = values["RELEASE_STORE_PASSWORD"]
                keyPassword = values["RELEASE_KEY_PASSWORD"]
            }
        }
    }

    // Nightly is a build TYPE (not a flavor) so `assembleRelease` keeps producing
    // the stable APK while `assembleNightlyRelease` produces a co-installable
    // cord.kasane.music.nightly build signed with the same release key.
    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".dev"
            isDebuggable = true
            isMinifyEnabled = false
            buildConfigField("String", "UPDATE_CHANNEL", "\"nightly\"")
        }
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
            buildConfigField("String", "UPDATE_CHANNEL", "\"stable\"")
        }
        create("nightlyRelease") {
            initWith(getByName("release"))
            applicationIdSuffix = ".nightly"
            matchingFallbacks += "release"
            buildConfigField("String", "UPDATE_CHANNEL", "\"nightly\"")
        }
    }

    sourceSets.getByName("nightlyRelease").res.srcDir("src/nightly/res")
}

// Gradle's connected-test runner installs its target and test APKs and may
// uninstall both during cleanup, even when setup fails. Never use it here:
// instrumentation runs on the disposable managed emulator below instead.
gradle.taskGraph.whenReady {
    if (allTasks.any { task ->
            task.name.startsWith("connected") &&
                (task.name.endsWith("AndroidTest") || task.name == "connectedCheck")
        }) {
        throw GradleException("Connected Android instrumentation is blocked for Kasane. Use kasaneApi35DebugAndroidTest on the disposable managed emulator.")
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":ui"))
    val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.animation:animation")

    // Seed-based Material 3 palettes for the fallback and custom accents (HCT, same algorithm as Material You)
    // Drag-and-drop reordering for the queue
    implementation("sh.calvin.reorderable:reorderable:2.5.1")

    // Image loading
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Media3
    val media3Version = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-exoplayer-hls:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")

    // Room
    val roomVersion = "2.8.5"
    implementation("androidx.room:room-runtime:$roomVersion")
    implementation("androidx.room:room-ktx:$roomVersion")
    ksp("androidx.room:room-compiler:$roomVersion")

    // Network & Serialization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.robolectric:robolectric:4.14.1") // JVM tests of real Media3 cache classes need android.net.Uri

    debugImplementation("androidx.compose.ui:ui-tooling")
    // Compose UI regression tests run on the JVM under Robolectric (no device, no install)
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

val verifierBundle = rootProject.file("../verifier/dist/kasane-verifier.js")
tasks.named("preBuild") {
    doFirst {
        if (!verifierBundle.isFile) {
            throw GradleException("Missing ${verifierBundle.path}: run `npm ci && npm run build:verifier` in the repository root.")
        }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
