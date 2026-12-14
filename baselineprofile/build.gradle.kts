plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

android {
    namespace = "de.spritbuch.baselineprofile"
    compileSdk = 37
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // wie in der App: Texterkennung ohne OpenMP
        missingDimensionStrategy("parallelization", "standard")
        missingDimensionStrategy("dist", "github")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    targetProjectPath = ":app"
}

// Läuft auf dem Emulator, den der Workflow startet
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}
