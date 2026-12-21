// Gemeinsames Modul: Datenmodell und Zusammenführung für App und Garage-Server (reines Kotlin, kein Android)
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // Nur die Anmerkungen (Tabellen der App), keine Datenbank
    api("androidx.room:room-common:2.8.5")
    api("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0")
    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
}
tasks.test { useJUnitPlatform() }
