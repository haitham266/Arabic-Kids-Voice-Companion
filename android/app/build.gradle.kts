plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
}

android {
    namespace = "com.haitham.kidsvoice"
    compileSdk = 36
    ndkVersion = "29.0.13113456"

    defaultConfig {
        applicationId = "com.haitham.kidsvoice"
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-phase1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // Test builds are signed with the debug key so they install directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    implementation(project(":llmlib"))
    // sherpa-onnx (ASR, VAD, TTS). The AAR is downloaded by CI / scripts/fetch-deps.sh.
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.commons.compress)
}
