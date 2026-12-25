plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

android {
    namespace = "cord.kasane.studio"
    compileSdk = 37
    compileSdkMinor = 1
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    androidTarget { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    jvm { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
    sourceSets {
        // Kasane Studio 2.0: Compose Foundation only. No Material 3, no material-icons, no dependency on :shared.
        commonMain.dependencies {
            api(compose.runtime)
            api(compose.foundation)
            api(compose.components.resources)
            // Pure Kotlin HCT colour science (the material-kolor artifact itself depends on Material 3).
            implementation("com.materialkolor:material-color-utilities:2.1.1")
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(compose.desktop.uiTestJUnit4)
        }
    }
}

compose.resources {
    packageOfResClass = "cord.kasane.studio.resources"
    publicResClass = true
}

tasks.withType<Test>().configureEach {
    System.getProperty("studio.updateGoldens")?.let { systemProperty("studio.updateGoldens", it) }
}
