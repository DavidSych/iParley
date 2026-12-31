import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// iParley: one Kotlin code base for iPhone and Android (Compose Multiplatform).
//   src/commonMain   everything shared: chat, quizzes, notes, sign-in, screens
//   src/androidMain  Android-only parts (storage, voices, mic) + the Android app
//   src/iosMain      iPhone-only parts (Keychain, voices, mic) + the iPhone entry point
// The Android app is mainly for testing the shared code on your Pixel; the iPhone app is
// built on a Mac (GitHub Actions, see .github/workflows/build-ios.yml).
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.compose")
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    sourceSets {
        all {
            languageSettings.optIn("kotlin.io.encoding.ExperimentalEncodingApi")
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            languageSettings.optIn("kotlinx.cinterop.BetaInteropApi")
            languageSettings.optIn("org.jetbrains.compose.resources.ExperimentalResourceApi")
        }
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
            implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.9.1")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            implementation("io.ktor:ktor-client-core:3.2.0")
            implementation("io.ktor:ktor-network:3.2.0")
            implementation("com.squareup.okio:okio:3.9.1")
        }
        androidMain.dependencies {
            implementation("androidx.activity:activity-compose:1.10.1")
            implementation("io.ktor:ktor-client-okhttp:3.2.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
        }
        iosMain.dependencies {
            implementation("io.ktor:ktor-client-darwin:3.2.0")
        }
    }
}

compose.resources {
    packageOfResClass = "com.languagechat.app.resources"
    publicResClass = false
}

android {
    namespace = "com.languagechat.app"
    compileSdk = 35

    defaultConfig {
        // Different from Parley, so both can be installed on your phone side by side.
        applicationId = "com.languagechat.iparley"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}
