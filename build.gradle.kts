plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.friends.chessassistant"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.friends.chessassistant"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        jniLibs {
            // Stockfish is an executable shipped as libstockfish.so; it must be extracted to disk to run.
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}
