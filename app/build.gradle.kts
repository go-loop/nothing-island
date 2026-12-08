plugins {
    id("com.android.application")
}

android {
    namespace = "com.nothingisland.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.nothingisland.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 11
        versionName = "0.8.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
