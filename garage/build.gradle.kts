// Garage: Server für Fuel & Wrench – Abgleich, Konten, Weboberfläche. Läuft als Docker-Image.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    application
}

/** Version des Servers (unabhängig von der App); ein neues Docker-Image entsteht, wenn sie sich ändert. */
version = "0.13.0"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

application {
    mainClass.set("de.spritbuch.garage.MainKt")
    applicationName = "garage"
}

val ktor = "3.6.2"

dependencies {
    implementation(project(":shared"))
    implementation("io.ktor:ktor-server-netty:$ktor")
    implementation("io.ktor:ktor-server-content-negotiation:$ktor")
    implementation("io.ktor:ktor-server-sessions:$ktor")
    implementation("io.ktor:ktor-server-auth:$ktor")
    implementation("io.ktor:ktor-server-status-pages:$ktor")
    implementation("io.ktor:ktor-server-compression:$ktor")
    implementation("io.ktor:ktor-server-conditional-headers:$ktor")
    implementation("io.ktor:ktor-server-forwarded-header:$ktor")
    implementation("io.ktor:ktor-serialization-kotlinx-json:$ktor")
    implementation("io.ktor:ktor-client-cio:$ktor")
    implementation("io.ktor:ktor-client-content-negotiation:$ktor")
    implementation("org.postgresql:postgresql:42.7.7")
    implementation("com.zaxxer:HikariCP:6.3.0")
    implementation("at.favre.lib:bcrypt:0.10.2")
    implementation("org.apache.pdfbox:pdfbox:3.0.5")
    implementation("org.apache.pdfbox:jbig2-imageio:3.0.4") // Schwarz-Weiß-Scans in PDFs
    implementation("org.eclipse.angus:angus-mail:2.0.3") // Mailversand
    implementation("com.google.zxing:core:3.5.3") // QR-Code für die Authenticator-App
    implementation("ch.qos.logback:logback-classic:1.5.18")

    testImplementation(kotlin("test"))
    testImplementation("io.ktor:ktor-server-test-host:$ktor")
    testImplementation("com.icegreen:greenmail:2.1.3") // Mailserver für Tests
    testImplementation("com.h2database:h2:2.3.232")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // Gemessene Zeiten (LoadTest) im Protokoll des Builds zeigen
    addTestOutputListener { _, e -> if (e.message.startsWith("Dauer:")) logger.lifecycle(e.message.trim()) }
}

// Sprachmodelle der App für die Texterkennung (Dockerfile setzt TESSDATA_PREFIX)
distributions { main { contents { from(rootProject.file("app/src/main/assets/tessdata")) { into("tessdata") } } } }

tasks.jar { manifest { attributes("Implementation-Version" to project.version) } }

// Die deutschen Bezeichnungen (z. B. der Steckbrief-Felder) kommen aus derselben Tabelle wie in der App
tasks.processResources { from(rootProject.file("tools/i18n/strings.tsv")) { into("i18n") } }
