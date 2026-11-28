plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CPU architectures to bundle (yt-dlp + python + ffmpeg are native, per-ABI).
// Default is arm64-v8a, which covers virtually every phone made in the last ~8 years
// and keeps the APK small. Override with:  -Pabis=arm64-v8a,armeabi-v7a
val abis: List<String> = (project.findProperty("abis") as String? ?: "arm64-v8a")
    .split(",").map { it.trim() }.filter { it.isNotEmpty() }

android {
    namespace = "com.musicconverter.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.musicconverter.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters += abis
        }
    }

    // Only the debug build type is used. AGP signs it automatically with the
    // standard Android debug keystore (~/.android/debug.keystore), generating
    // one on first build if it does not exist. No signing config needed.
    buildTypes {
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        // yt-dlp's bundled Python and ffmpeg are executed straight out of the
        // native library directory, so the .so files must be extracted to disk.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")

    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // yt-dlp + Python + FFmpeg packaged for Android
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
