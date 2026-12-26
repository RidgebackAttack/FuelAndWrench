package de.spritbuch.garage

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.basic
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.auth.session
import io.ktor.server.plugins.origin
import io.ktor.server.request.path
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.respond
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.sessions.SessionSerializer
import io.ktor.server.sessions.SessionTransportTransformerMessageAuthentication
import io.ktor.server.sessions.Sessions
import io.ktor.server.sessions.SessionsConfig
import io.ktor.server.sessions.clear
import io.ktor.server.sessions.cookie
import io.ktor.server.sessions.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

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

/** Signierte Cookies: Anmeldung, laufende Anmeldung beim Anmeldedienst und das Ziel danach. */
fun Application.installSessions(g: Garage) {
    install(Sessions) {
        signed(g, "garage", WebSession.serializer(), "/", 30L * 24 * 3600)
        signed(g, "garage_login", Oidc.Pending.serializer(), "/auth", 600)
        signed(g, "garage_next", LoginNext.serializer(), "/", 1200)
    }
}

private inline fun <reified T : Any> SessionsConfig.signed(g: Garage, name: String, format: KSerializer<T>, path: String, seconds: Long) = cookie<T>(name) {
    serializer = jsonSession(format)
    cookie.path = path
    cookie.httpOnly = true
    cookie.secure = g.cfg.secureCookies
    cookie.maxAgeInSeconds = seconds
    cookie.extensions["SameSite"] = "Lax"
    transform(SessionTransportTransformerMessageAuthentication(g.sessionKey))
}

/** Wer etwas darf: Browser mit Sitzung, App mit Geräteschlüssel. */
fun Application.installAuthentication(g: Garage) {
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
}

/** Anmeldung im Browser: über den Anmeldedienst (OIDC) oder mit eigenem Passwort und Code. */
fun Route.loginPages(g: Garage) {
    get("/login") {
        call.respondHtml(Pages.login(g.cfg, withContext(Dispatchers.IO) { g.mailer.config() != null }, call.request.queryParameters["error"]))
    }
    oidcLogin(g)
    localLogin(g)
    post("/logout") {
        call.sessions.clear<WebSession>()
        call.respondRedirect("/login")
    }
}

private fun Route.oidcLogin(g: Garage) {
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
            return@get call.respondRedirect("/login?error=" + urlEncode("Anmeldung abgebrochen – bitte erneut versuchen."))
        }
        val info = runCatching { o.finish(code, pending) }.getOrElse {
            log.warn("OIDC: ${it.message}")
            return@get call.respondRedirect("/login?error=" + urlEncode("Der Anmeldedienst hat die Anmeldung nicht bestätigt."))
        }
        val user = withContext(Dispatchers.IO) { g.users.fromOidc(info.sub, info.accountName, g.cfg.oidc!!.autoCreate, info.email) }
            ?: return@get call.respondRedirect("/login?error=" + urlEncode("Für „${info.accountName}“ gibt es kein Konto in Garage."))
        log.info("Anmeldung über OIDC: ${user.name} von ${call.request.origin.remoteHost}")
        call.signedIn(user)
    }
}

private fun Route.localLogin(g: Garage) {
    post("/auth/local") {
        if (!g.cfg.localLogin) return@post call.respond(HttpStatusCode.NotFound)
        val p = call.receiveParameters()
        val name = p["name"].orEmpty().trim()
        val ip = call.request.origin.remoteHost
        if (g.throttle.blocked("ip:$ip", "user:$name")) {
            log.warn("Anmeldung gesperrt für $name von $ip (zu viele Fehlversuche)")
            return@post call.respondRedirect("/login?error=" + urlEncode("Zu viele Fehlversuche – bitte später erneut versuchen."))
        }
        val user = withContext(Dispatchers.IO) { g.users.checkLocal(name, p["password"].orEmpty(), p["code"].orEmpty()) }
        if (user == null) {
            g.throttle.fail("ip:$ip", "user:$name")
            log.warn("Anmeldung fehlgeschlagen für $name von $ip")
            return@post call.respondRedirect("/login?error=" + urlEncode("Name, Passwort oder Code stimmt nicht."))
        }
        g.throttle.success("user:$name")
        log.info("Anmeldung mit eigenem Konto: ${user.name} von $ip")
        call.signedIn(user)
    }
}

/** Nach erfolgreicher Anmeldung: Sitzung setzen und dorthin, wo der Nutzer hinwollte. */
private suspend fun ApplicationCall.signedIn(user: User) {
    val next = sessions.get<LoginNext>()?.path
    sessions.clear<LoginNext>()
    sessions.set(WebSession(user.id, System.currentTimeMillis()))
    respondRedirect(next ?: "/")
}

fun ApplicationCall.webUser(): User = principal<WebPrincipal>()!!.user

private suspend fun ApplicationCall.respondHtml(html: String) = respondText(html, ContentType.Text.Html)

private fun <T> jsonSession(s: KSerializer<T>) = object : SessionSerializer<T> {
    override fun serialize(session: T): String = Json.encodeToString(s, session)
    override fun deserialize(text: String): T = Json.decodeFromString(s, text)
}
