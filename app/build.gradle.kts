plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.phonebridge.companion"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.phonebridge.companion"
        minSdk = 26 // ForegroundServiceType.CAMERA/MICROPHONE needs 26+
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0-skeleton"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    // Core / coroutines
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-service:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Compose UI
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.1")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // CameraX (camera capture + preview, also feeds the WebRTC video source)
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    // QR scanning for the pairing flow
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    // Encrypted local storage for the paired-device shared token
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // WebRTC. Maintained prebuilt fork of org.webrtc:google-webrtc.
    // Swap for whichever build you standardize on; API surface (org.webrtc.*) is the same.
    implementation("io.github.webrtc-sdk:android:125.6422.06.1")

    // JSON
    implementation("org.json:json:20240303")
}
