plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "local.glasstv.v2"
    compileSdk = 35
    defaultConfig {
        applicationId = "local.glasstv.v2"
        minSdk = 26
        targetSdk = 34
        versionCode = 11
        versionName = "2.0-beta2-alpine"
    }
    val password = System.getenv("GLASS_KEYSTORE_PASSWORD")
    if (!password.isNullOrBlank()) {
        val stable = signingConfigs.create("stable") {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = password
            keyAlias = "androiddebugkey"
            keyPassword = password
        }
        buildTypes.getByName("release").signingConfig = stable
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
