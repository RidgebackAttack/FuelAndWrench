package de.spritbuch.garage

import de.spritbuch.app.SyncData
import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.http.content.staticResources
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.basic
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.auth.session
import io.ktor.http.content.EntityTagVersion
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.condition
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.compression.minimumSize
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.forwardedheaders.XForwardedHeaders
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.request.path
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sessions.SessionSerializer
import io.ktor.server.sessions.SessionTransportTransformerMessageAuthentication
import io.ktor.server.sessions.Sessions
import io.ktor.server.sessions.clear
import io.ktor.server.sessions.cookie
import io.ktor.server.sessions.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.serialization.kotlinx.json.json
import de.spritbuch.app.DeviceInfo
import de.spritbuch.app.GarageInfo
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.isEmpty
import de.spritbuch.app.count
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/** Angemeldet im Browser. */
@Serializable
data class WebSession(val userId: String, /** Wann angemeldet. */ val at: Long = 0)

/** Angemeldeter Nutzer der laufenden Anfrage. */
data class WebPrincipal(val user: User)

/** Wohin es nach der Anmeldung im Browser weitergeht (Seite „Gerät verbinden“). */
@Serializable
data class LoginNext(val path: String)

/** Angemeldetes Gerät (App) mit Geräteschlüssel. */
data class DevicePrincipal(val device: Device)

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

fun Application.garage(g: Garage) {
    install(XForwardedHeaders)
    logRequests()
    install(ContentNegotiation) { json(Records.json) }
    install(StatusPages) {
        exception<IllegalArgumentException> { call, e -> call.respondText(e.message ?: "Ungültige Anfrage", status = HttpStatusCode.BadRequest) }
        exception<Throwable> { call, e ->
            log.error("Fehler bei ${call.request.local.uri}", e)
            call.respondText("Interner Fehler", status = HttpStatusCode.InternalServerError)
        }
    }
    // Skripte schrumpfen auf gut ein Drittel, Daten noch stärker. Nicht bei WebDAV: Dort prüft die App Größe und ETag.
    install(Compression) {
        gzip {
            minimumSize(1024)
            condition { request.path().let { !it.startsWith("/dav") && !it.startsWith("/remote.php") } }
        }
    }
    install(Sessions) {
        cookie<WebSession>("garage") {
            serializer = jsonSession(WebSession.serializer())
            cookie.path = "/"
            cookie.httpOnly = true
            cookie.secure = g.cfg.secureCookies
            cookie.maxAgeInSeconds = 30L * 24 * 3600
            cookie.extensions["SameSite"] = "Lax"
            transform(SessionTransportTransformerMessageAuthentication(g.sessionKey))
        }
        cookie<Oidc.Pending>("garage_login") {
            serializer = jsonSession(Oidc.Pending.serializer())
            cookie.path = "/auth"
            cookie.httpOnly = true
            cookie.secure = g.cfg.secureCookies
            cookie.maxAgeInSeconds = 600
            cookie.extensions["SameSite"] = "Lax"
            transform(SessionTransportTransformerMessageAuthentication(g.sessionKey))
        }
        cookie<LoginNext>("garage_next") {
            serializer = jsonSession(LoginNext.serializer())
            cookie.path = "/"
            cookie.httpOnly = true
            cookie.secure = g.cfg.secureCookies
            cookie.maxAgeInSeconds = 1200
            cookie.extensions["SameSite"] = "Lax"
            transform(SessionTransportTransformerMessageAuthentication(g.sessionKey))
        }
    }
    install(Authentication) {
        session<WebSession>("web") {
            validate { s -> withContext(Dispatchers.IO) { g.users.byId(s.userId) }?.takeIf { s.at >= it.sessionsFrom }?.let(::WebPrincipal) }
            challenge {
                val path = call.request.path()
                if (path.startsWith(FLOW_PATH)) call.sessions.set(LoginNext(path))
                call.respondRedirect("/login")
            }
        }
        bearer("device") {
            authenticate { cred -> withContext(Dispatchers.IO) { g.users.deviceByToken(cred.token) }?.let { DevicePrincipal(it) } }
        }
        // WebDAV für die App: Benutzername beliebig (meist der eigene), Passwort = Geräteschlüssel
        basic("dav") {
            realm = "Garage"
            validate { cred -> withContext(Dispatchers.IO) { g.users.deviceByToken(cred.password) }?.let { DevicePrincipal(it) } }
        }
    }

    routing {
        // Auch die Datenbank muss antworten (Prüfung durch Docker, siehe docker-compose.example.yml)
        get("/health") {
            val ok = withContext(Dispatchers.IO) { runCatching { g.db.readSetting("session_key") }.isSuccess }
            call.respondText(if (ok) "ok" else "Datenbank nicht erreichbar", status = if (ok) HttpStatusCode.OK else HttpStatusCode.ServiceUnavailable)
        }

        // ---- Anmeldung im Browser ----
        get("/login") {
            call.respondHtml(Pages.login(g.cfg, withContext(Dispatchers.IO) { g.mailer.config() != null }, call.request.queryParameters["error"]))
        }
        get("/auth/oidc") {
            val o = g.oidc ?: return@get call.respond(HttpStatusCode.NotFound)
            val (url, pending) = o.start()
            call.sessions.set(pending)
            call.respondRedirect(url)
        }
        get("/auth/callback") {
            val o = g.oidc ?: return@get call.respond(HttpStatusCode.NotFound)
            val pending = call.sessions.get<Oidc.Pending>()
            call.sessions.clear<Oidc.Pending>()
            val q = call.request.queryParameters
            val code = q["code"]
            if (pending == null || code == null || q["state"] != pending.state) {
                return@get call.respondRedirect("/login?error=" + enc("Anmeldung abgebrochen – bitte erneut versuchen."))
            }
            val info = runCatching { o.finish(code, pending) }.getOrElse {
                log.warn("OIDC: ${it.message}")
                return@get call.respondRedirect("/login?error=" + enc("Der Anmeldedienst hat die Anmeldung nicht bestätigt."))
            }
            val user = withContext(Dispatchers.IO) { g.users.fromOidc(info.sub, info.accountName, g.cfg.oidc!!.autoCreate, info.email) }
                ?: return@get call.respondRedirect("/login?error=" + enc("Für „${info.accountName}“ gibt es kein Konto in Garage."))
            log.info("Anmeldung über OIDC: ${user.name} von ${call.request.origin.remoteHost}")
            call.signedIn(user)
        }
        post("/auth/local") {
            if (!g.cfg.localLogin) return@post call.respond(HttpStatusCode.NotFound)
            val p = call.receiveParameters()
            val name = p["name"].orEmpty().trim()
            val ip = call.request.origin.remoteHost
            if (g.throttle.blocked("ip:$ip", "user:$name")) {
                log.warn("Anmeldung gesperrt für $name von $ip (zu viele Fehlversuche)")
                return@post call.respondRedirect("/login?error=" + enc("Zu viele Fehlversuche – bitte später erneut versuchen."))
            }
            val user = withContext(Dispatchers.IO) { g.users.checkLocal(name, p["password"].orEmpty(), p["code"].orEmpty()) }
            if (user == null) {
                g.throttle.fail("ip:$ip", "user:$name")
                log.warn("Anmeldung fehlgeschlagen für $name von $ip")
                return@post call.respondRedirect("/login?error=" + enc("Name, Passwort oder Code stimmt nicht."))
            }
            g.throttle.success("user:$name")
            log.info("Anmeldung mit eigenem Konto: ${user.name} von $ip")
            call.signedIn(user)
        }
        accessPages(g)
        post("/logout") {
            call.sessions.clear<WebSession>()
            call.respondRedirect("/login")
        }

        // ---- Weboberfläche (angemeldet): Seite im Browser, Daten über /api/web ----
        route("/static") {
            // Der Browser fragt jedes Mal nach, bekommt die Datei aber nur, wenn es eine neue Version gibt
            install(ConditionalHeaders) { version { _, _ -> listOf(ASSETS) } }
            staticResources("", "web") {
                // Nach einem Update sofort die neue Oberfläche; nur fremde Bibliotheken dürfen liegen bleiben
                cacheControl { url -> listOf(if ("/vendor/" in url.path) CacheControl.MaxAge(7 * 24 * 3600) else CacheControl.NoCache(null)) }
            }
        }
        authenticate("web") {
            get("/") { call.respondText(INDEX_HTML, ContentType.Text.Html) }
            webApi(g)
        }

        deviceLogin(g)

        // ---- WebDAV für die App (wie der Nextcloud-Ordner) ----
        authenticate("dav") { dav(g) }

        // ---- Schnittstelle für die App (Geräteschlüssel) ----
        authenticate("device") {
            route("/api/v1") {
                get("/me") {
                    val d = call.principal<DevicePrincipal>()!!.device
                    val u = withContext(Dispatchers.IO) { g.users.byId(d.userId)!! }
                    call.respond(GarageInfo(VERSION, u.name, d.name, u.id))
                }
                post("/sync") {
                    val d = call.principal<DevicePrincipal>()!!.device
                    val req = call.receive<SyncRequest>()
                    val resp = withContext(Dispatchers.IO) {
                        req.status?.let { g.users.setDeviceStatus(d.id, it) }
                        g.records.sync(d.userId, req)
                    }
                    log.info("Abgleich ${d.name}: ${req.changes.count()} erhalten, ${resp.changes.count()} geschickt")
                    if (!req.changes.isEmpty()) g.nextcloud.changed(d.userId)
                    call.respond(resp)
                }
                // Geräte des Kontos mit ihrem Zustand, für die Anzeige in der App
                get("/devices") {
                    val d = call.principal<DevicePrincipal>()!!.device
                    call.respond(withContext(Dispatchers.IO) { g.users.devices(d.userId).map { DeviceInfo(it.id, it.name, it.lastSeen, it.id == d.id, it.status) } })
                }
            }
        }
    }
}

/** Startseite der Weboberfläche (lädt /static/app.js). */
private val INDEX_HTML: String by lazy { Garage::class.java.getResource("/web/index.html")!!.readText() }

/** Version des Servers aus dem Programmpaket (garage/build.gradle.kts). */
val VERSION: String = Garage::class.java.`package`.implementationVersion ?: "dev"

/** Kennung der ausgelieferten Oberfläche: neu mit jeder Version, bei der Entwicklung mit jedem Start. */
private val ASSETS = EntityTagVersion(if (VERSION == "dev") "dev-${System.currentTimeMillis()}" else VERSION)

/** Nach erfolgreicher Anmeldung: Sitzung setzen und dorthin, wo der Nutzer hinwollte. */
private suspend fun ApplicationCall.signedIn(user: User) {
    val next = sessions.get<LoginNext>()?.path
    sessions.clear<LoginNext>()
    sessions.set(WebSession(user.id, System.currentTimeMillis()))
    respondRedirect(next ?: "/")
}

fun ApplicationCall.webUser(): User = principal<WebPrincipal>()!!.user

private suspend fun ApplicationCall.respondHtml(html: String) = respondText(html, ContentType.Text.Html)

private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

private fun <T> jsonSession(s: KSerializer<T>) = object : SessionSerializer<T> {
    override fun serialize(session: T): String = Json.encodeToString(s, session)
    override fun deserialize(text: String): T = Json.decodeFromString(s, text)
}
