plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android { namespace = "local.glasstv.v2"; compileSdk = 35
defaultConfig { applicationId = "local.glasstv.v2"; minSdk = 26; targetSdk = 34; versionCode = 10; versionName = "2.0-beta1-alpine" }
signingConfigs {
    getByName("debug") {
        val password = System.getenv("GLASS_KEYSTORE_PASSWORD")
        if (!password.isNullOrBlank()) {
            storeFile = file(System.getProperty("user.home") + "/.android/debug.keystore")
            storePassword = password
            keyAlias = "androiddebugkey"
            keyPassword = password
        }
    }
}
compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlinOptions { jvmTarget = "17" } }
