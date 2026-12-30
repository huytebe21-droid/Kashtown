plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android { namespace = "local.glasstv.v2"; compileSdk = 35
defaultConfig { applicationId = "local.glasstv.v2"; minSdk = 26; targetSdk = 34; versionCode = 1; versionName = "2.0-alpha1" }
compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlinOptions { jvmTarget = "17" } }