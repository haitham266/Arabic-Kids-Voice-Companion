plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.jetbrains.kotlin.android)
}

android {
    namespace = "com.haitham.kidsvoice"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.haitham.kidsvoice"
        minSdk = 21
        targetSdk = 36
        versionCode = 13
        versionName = "0.3.3-online"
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
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1") // last line that still runs on Android 5
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
