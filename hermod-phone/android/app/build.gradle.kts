plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "org.wyrdsekai.hermod.phone.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.wyrdsekai.hermod.phone.app"
        // From Android 13 the phone's own keystore holds the kind of key that a house uses, and never gives it out.
        minSdk = 33
        targetSdk = 36
        versionCode = 1
        versionName = "0.4.1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.wyrdsekai:hermod-phone:0.4.1")
    implementation("androidx.activity:activity:1.10.1")
    // Reads the QR code with the camera, on the phone itself.
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // The phone's own model, where it has one: Gemini Nano, which the system keeps. This asks the system for it.
    implementation("com.google.mlkit:genai-prompt:1.0.0")
}
