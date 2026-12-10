plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.s23hype.iosvolume"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.s23hype.iosvolume.a11y"
        minSdk = 33
        targetSdk = 36
        versionCode = 34
        versionName = "1.3.7-rootless-liveblur"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        debug { isMinifyEnabled = false }
        release { isMinifyEnabled = false }
    }
}
