package de.spritbuch.garage

import de.spritbuch.app.SyncData
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.EntityTagVersion
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.authenticate
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.condition
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.path
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("garage")

/** Alles, was die Anwendung braucht – im Betrieb aus [Config], in Tests von Hand gebaut. */
class Garage(val cfg: Config, val db: Db, val updates: Updates = Updates()) {
    val users = Users(db)
    val records = Records(db)
    val throttle = LoginThrottle()
    /** Bremse für „Passwort vergessen“: je Konto und je Absender höchstens vier Mails in 15 Minuten. */
    val mailThrottle = LoginThrottle(max = 4)
    val mailer = Mailer(db)
    val links = AccessLinks(db, users)
    val letters = Letters(this)
    val oidc = cfg.oidc?.let { Oidc(it, cfg.publicUrl + "/auth/callback") }
    val files = FileStore(cfg.dataDir)
    val previews = Previews(files)
    val backups = Backups(users, records, files)
    val nextcloudLinks = NextcloudLinks(db)
    val nextcloud = NextcloudSync(nextcloudLinks, records, files)
    /** Offene Anmeldungen bei Nextcloud je Konto (Login im Browser noch nicht bestätigt). */
    val nextcloudLogins = ConcurrentHashMap<String, NextcloudServer.Login>()
    /** Letzter Import je Konto zum Zurücknehmen: gespeicherte Einträge und der Bestand davor (bis zum Neustart). */
    val lastImports = ConcurrentHashMap<String, Pair<SyncData, SyncData>>()
    val deviceLogins = DeviceLogins()
    val dav = DavStore(this)
    /** Schlüssel für die Sitzungs-Cookies; liegt in der Datenbank, damit Anmeldungen einen Neustart überstehen. */
    val sessionKey: ByteArray = Totp.unbase32(db.setting("session_key") { Totp.base32(randomBytes(32)) })
}

/** Server mit allen Seiten und Schnittstellen. */
fun Application.garage(g: Garage) {
    install(XForwardedHeaders)
    logRequests()
    install(ContentNegotiation) { json(Records.json) }
    readableErrors()
    compress()
    installSessions(g)
    installAuthentication(g)
    routing {
        health(g)
        loginPages(g)
        accessPages(g)
        deviceLogin(g)
        // Weboberfläche (angemeldet): Seite im Browser, Daten über /api/web
        staticFiles()
        authenticate("web") {
            get("/") { call.respondText(INDEX_HTML, ContentType.Text.Html) }
            webApi(g)
        }
        // App: WebDAV wie im Nextcloud-Ordner und die eigene Schnittstelle, beides mit Geräteschlüssel
        authenticate("dav") { dav(g) }
        authenticate("device") { appApi(g) }
    }
}

/** Absichtliche Absagen als lesbarer Text, alles andere ins Protokoll. */
private fun Application.readableErrors() {
    install(StatusPages) {
        exception<IllegalArgumentException> { call, e -> call.respondText(e.message ?: "Ungültige Anfrage", status = HttpStatusCode.BadRequest) }
        exception<Throwable> { call, e ->
            log.error("Fehler bei ${call.request.local.uri}", e)
            call.respondText("Interner Fehler", status = HttpStatusCode.InternalServerError)
        }
    }
}

/** Skripte schrumpfen auf gut ein Drittel, Daten noch stärker. Nicht bei WebDAV: Dort prüft die App Größe und ETag. */
private fun Application.compress() {
    install(Compression) {
        gzip {
            minimumSize(1024)
            condition { request.path().let { !it.startsWith("/dav") && !it.startsWith("/remote.php") } }
        }
    }
}

/** Lebenszeichen; auch die Datenbank muss antworten (Prüfung im Dockerfile). */
private fun Route.health(g: Garage) {
    get("/health") {
        val ok = withContext(Dispatchers.IO) { runCatching { g.db.readSetting("session_key") }.isSuccess }
        call.respondText(if (ok) "ok" else "Datenbank nicht erreichbar", status = if (ok) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable)
    }
}

private fun Route.staticFiles() {
    route("/static") {
        // Der Browser fragt jedes Mal nach, bekommt die Datei aber nur, wenn es eine neue Version gibt
        install(ConditionalHeaders) { version { _, _ -> listOf(ASSETS) } }
        staticResources("", "web") {
            // Nach einem Update sofort die neue Oberfläche; nur fremde Bibliotheken dürfen liegen bleiben
            cacheControl { url -> listOf(if ("/vendor/" in url.path) CacheControl.MaxAge(7 * 24 * 3600) else CacheControl.NoCache(null)) }
        }
    }
}

/** Startseite der Weboberfläche (lädt /static/app.js). */
private val INDEX_HTML: String by lazy { Garage::class.java.getResource("/web/index.html")!!.readText() }

/** Version des Servers aus dem Programmpaket (garage/build.gradle.kts). */
val VERSION: String = Garage::class.java.`package`.implementationVersion ?: "dev"

/** Kennung der ausgelieferten Oberfläche: neu mit jeder Version, bei der Entwicklung mit jedem Start. */
private val ASSETS = EntityTagVersion(if (VERSION == "dev") "dev-${System.currentTimeMillis()}" else VERSION)
