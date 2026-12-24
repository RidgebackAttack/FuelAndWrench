plugins { id("com.android.application") version "9.5.1" }
android {
    namespace = "de.spritbuch.app"; compileSdk = 37
    defaultConfig { applicationId = "check.page"; minSdk = 26; targetSdk = 37 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}
dependencies { implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2") }
