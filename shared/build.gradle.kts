plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "cord.kasane.shared"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val ort by configurations.creating { isTransitive = false }
dependencies { add(ort.name, "com.microsoft.onnxruntime:onnxruntime:1.20.0") }
val hostOsName = System.getProperty("os.name").lowercase()
val hostOsArch = System.getProperty("os.arch").lowercase()
val ortNativePattern = when {
    hostOsName.contains("win") -> "ai/onnxruntime/native/win-x64/**"
    hostOsName.contains("mac") -> if (hostOsArch.contains("aarch64") || hostOsArch.contains("arm64"))
        "ai/onnxruntime/native/osx-arm64/**" else "ai/onnxruntime/native/osx-x64/**"
    hostOsArch.contains("aarch64") || hostOsArch.contains("arm64") -> "ai/onnxruntime/native/linux-aarch64/**"
    else -> "ai/onnxruntime/native/linux-x64/**"
}
val desktopOrt by tasks.registering(Jar::class) {
    archiveFileName.set("onnxruntime-desktop-1.20.0.jar")
    from(provider { zipTree(ort.singleFile) }) {
        include("ai/onnxruntime/**/*.class", ortNativePattern, "META-INF/*LICENSE*", "META-INF/*NOTICE*")
    }
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    jvm {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    // Android and desktop are both JVM: network, TLS and Connect code is written once in jvmCommonMain.
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmCommon") {
                withJvm()
                withAndroidTarget()
            }
        }
    }
    sourceSets {
        androidMain.dependencies { implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0") }
        jvmMain.dependencies { implementation(files(desktopOrt)) }
        commonMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
        }
        val jvmCommonMain by getting {
            dependencies {
                api("com.squareup.okhttp3:okhttp:4.12.0")
                // Android provides org.json in the platform; desktop consumers add the Apache-2.0 android-json artifact themselves.
                compileOnly("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
            }
        }
        jvmTest.dependencies {
            implementation("com.squareup.okhttp3:mockwebserver:4.12.0")
            implementation("com.vaadin.external.google:android-json:0.0.20131108.vaadin1")
        }
    }
}
