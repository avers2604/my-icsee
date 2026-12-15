plugins {
    id("com.android.application")
}
android {
    namespace = "myicsee.gpuilab"
    compileSdk = 35
    defaultConfig {
        applicationId = "myicsee.gpuilab"
        minSdk = 30
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
