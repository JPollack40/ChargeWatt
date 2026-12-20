plugins {
    id("com.android.application")
}

android {
    namespace = "com.serena.chargewatt"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.serena.chargewatt"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
// No dependencies: uses only the Android platform APIs.
