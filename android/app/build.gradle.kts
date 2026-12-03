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
        versionCode = 9
        versionName = "0.2.4-phase1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    signingConfigs {
        create("lulu") {
            // One fixed test key, decoded by CI from repo secrets into app/lulu-test.keystore,
            // so every build installs as an update over the previous one (no uninstall, models stay).
            storeFile = file("lulu-test.keystore")
            storePassword = System.getenv("LULU_STORE_PASSWORD")
            keyAlias = System.getenv("LULU_KEY_ALIAS")
            keyPassword = System.getenv("LULU_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("lulu")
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
