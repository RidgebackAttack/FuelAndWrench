package de.spritbuch.garage

import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/** Link aus einer Mail. [secret]: neuer TOTP-Schlüssel (Einladung); null = nur neues Passwort, der bisherige Code bleibt Pflicht. */
class AccessLink(val user: User, val secret: String?)

/**
 * Zugang per Mail: „Passwort vergessen“ und Einladungen. Gespeichert wird nur der Hash des Links; er gilt einmal und
 * begrenzt. Mit dem Postfach allein kommt niemand hinein: Beim Zurücksetzen braucht es weiter den Code der Authenticator-App.
 */
class AccessLinks(private val db: Db, private val users: Users, private val clock: () -> Long = System::currentTimeMillis) {

    fun forReset(u: User) = create(u, null, RESET_MS)
    fun forInvitation(u: User) = create(u, Totp.newSecret(), INVITE_MS)

    /** Neuer Link; ältere desselben Kontos gelten nicht mehr. */
    private fun create(u: User, secret: String?, lifetime: Long): String {
        val token = randomToken()
        db.tx { c ->
            c.update("DELETE FROM access_links WHERE user_id = ? OR expires_at < ?", u.id, clock())
            c.update("INSERT INTO access_links (token_hash, user_id, totp_secret, expires_at) VALUES (?, ?, ?, ?)", sha256Hex(token), u.id, secret, clock() + lifetime)
        }
        return token
    }

    fun open(token: String): AccessLink? = db.tx { c ->
        c.list("SELECT user_id, totp_secret FROM access_links WHERE token_hash = ? AND expires_at >= ?", sha256Hex(token), clock()) { it.getString(1) to it.getString(2) }.firstOrNull()
    }?.let { (id, secret) -> users.byId(id)?.let { AccessLink(it, secret) } }

    /** Passwort setzen; der Link ist danach verbraucht. false = Code falsch. */
    fun finish(token: String, link: AccessLink, password: String, code: String): Boolean {
        val secret = link.secret ?: link.user.totpSecret ?: return false
        if (!Totp.verify(secret, code)) return false
        val used = db.tx { c -> c.update("DELETE FROM access_links WHERE token_hash = ?", sha256Hex(token)) }
        require(used == 1) { "Dieser Link ist schon verbraucht." }
        users.setPassword(link.user.id, password, secret)
        return true
    }

    companion object {
        const val RESET_MS = 60 * 60_000L
        const val INVITE_MS = 3 * 24 * 60 * 60_000L
    }
}

private val log = LoggerFactory.getLogger("garage")

/** Alle Mails, die Garage verschickt. */
class Letters(private val g: Garage) {
    /** Im Hintergrund: Die Antwortzeit soll nicht verraten, ob es ein Konto gibt. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun later(to: String, letter: Letter) = scope.launch {
        runCatching { g.mailer.send(to, letter) }.onFailure { log.warn("Mail nicht verschickt: ${it.message}") }
    }

    /** „Passwort vergessen“ für alle Konten mit diesem Namen oder dieser Adresse. */
    fun forgotten(nameOrMail: String) = scope.launch {
        g.users.find(nameOrMail).filter { it.email != null && !g.mailThrottle.blocked("user:${it.id}") }.forEach { u ->
            g.mailThrottle.fail("user:${u.id}")
            later(u.email!!, if (u.hasLocalLogin) reset(u) else elsewhere(u))
        }
    }

    private fun reset(u: User) = Letter(
        "Neues Passwort für Garage",
        listOf("Guten Tag ${u.name},", "für Ihr Konto wurde ein neues Passwort angefordert. Über den Knopf legen Sie es fest. Halten Sie dafür den Code aus Ihrer Authenticator-App bereit."),
        "Neues Passwort festlegen" to url(g.links.forReset(u)),
        "Der Link gilt eine Stunde und nur einmal. Haben Sie das nicht angefordert, brauchen Sie nichts zu tun: Ihr bisheriges Passwort gilt weiter.",
    )

    private fun elsewhere(u: User) = Letter(
        "Anmeldung bei Garage",
        listOf("Guten Tag ${u.name},", "für Ihr Konto wurde ein neues Passwort angefordert. In Garage haben Sie aber kein eigenes Passwort, Sie melden sich über den zentralen Anmeldedienst an. Dort können Sie es auch zurücksetzen."),
        g.cfg.oidc?.let { "Zum Anmeldedienst" to it.issuer },
        "Haben Sie das nicht angefordert, brauchen Sie nichts zu tun.",
    )

    /** Einladung, gleich verschickt: Der Verwalter soll sehen, ob es geklappt hat. [own]: mit eigenem Passwort statt über OIDC. */
    fun invite(u: User, own: Boolean) {
        val to = requireNotNull(u.email) { "Für „${u.name}“ ist keine Mailadresse eingetragen." }
        g.mailer.send(to, if (own) Letter(
            "Ihr Zugang zu Garage",
            listOf("Guten Tag ${u.name},", "für Sie gibt es ein Konto in Garage, der Weboberfläche zu Fuel & Wrench. Ihr Benutzername ist „${u.name}“.",
                "Über den Knopf legen Sie Ihr Passwort fest und richten den zweiten Schutz ein. Dafür brauchen Sie eine Authenticator-App auf dem Handy."),
            "Zugang einrichten" to url(g.links.forInvitation(u)), "Der Link gilt drei Tage und nur einmal.",
        ) else Letter(
            "Ihr Zugang zu Garage",
            listOf("Guten Tag ${u.name},", "für Sie gibt es ein Konto in Garage, der Weboberfläche zu Fuel & Wrench. Sie melden sich mit dem Benutzernamen „${u.name}“ und Ihrem gewohnten Passwort über den zentralen Anmeldedienst an."),
            "Garage öffnen" to g.cfg.publicUrl,
        ))
    }

    /** Hinweis nach einer Änderung am Zugang, damit eine fremde auffällt. */
    fun notice(to: String?, u: User, what: String) {
        if (to == null || g.mailer.config() == null) return
        later(to, Letter(
            "Änderung an Ihrem Garage-Konto", listOf("Guten Tag ${u.name},", what),
            hint = "Waren Sie das nicht, wenden Sie sich bitte gleich an den Verwalter Ihrer Garage.",
        ))
    }

    fun test(to: String) = g.mailer.send(to, Letter("Testmail von Garage", listOf("Der Mailversand funktioniert.", "Garage kann jetzt Links für vergessene Passwörter und Einladungen verschicken.")))

    private fun url(token: String) = "${g.cfg.publicUrl}/zugang/$token"
}

/** Seiten zu „Passwort vergessen“ und zu den Links aus den Mails (ohne Anmeldung). */
fun Route.accessPages(g: Garage) {
    fun mayForget() = g.cfg.localLogin && g.mailer.config() != null

    get("/vergessen") { call.page(if (mayForget()) Pages.forgotten() else Pages.linkExpired()) }
    post("/vergessen") {
        val name = call.receiveParameters()["name"].orEmpty().trim()
        val ip = "ip:" + call.request.origin.remoteHost
        if (mayForget() && name.isNotEmpty() && !g.mailThrottle.blocked(ip)) {
            g.mailThrottle.fail(ip)
            log.info("Passwort vergessen angefordert von ${call.request.origin.remoteHost}")
            g.letters.forgotten(name)
        }
        // Immer dieselbe Antwort: verrät nicht, ob es das Konto gibt
        call.page(Pages.forgottenSent())
    }
    get("/zugang/{token}") {
        val link = withContext(Dispatchers.IO) { g.links.open(call.parameters["token"].orEmpty()) }
        call.page(if (link == null || !g.cfg.localLogin) Pages.linkExpired() else Pages.setPassword(link, null))
    }
    post("/zugang/{token}") {
        val token = call.parameters["token"].orEmpty()
        val p = call.receiveParameters()
        val html = withContext(Dispatchers.IO) {
            val link = g.links.open(token)?.takeIf { g.cfg.localLogin } ?: return@withContext Pages.linkExpired()
            val key = "user:${link.user.name}"
            val error = when {
                g.throttle.blocked(key) -> "Zu viele Fehlversuche – bitte später erneut versuchen."
                p["password"] != p["repeat"] -> "Die beiden Passwörter sind verschieden."
                else -> Passwords.problem(p["password"].orEmpty())
            }
            if (error != null) return@withContext Pages.setPassword(link, error)
            if (!g.links.finish(token, link, p["password"].orEmpty(), p["code"].orEmpty())) {
                g.throttle.fail(key)
                return@withContext Pages.setPassword(link, "Der Code stimmt nicht. Bitte den aktuellen aus der Authenticator-App eintippen.")
            }
            g.throttle.success(key)
            log.info("Passwort von ${link.user.name} über einen Link aus der Mail gesetzt")
            g.letters.notice(link.user.email, link.user, "Ihr Passwort für Garage wurde gerade neu festgelegt. In anderen Browsern sind Sie dadurch abgemeldet; verbundene Geräte gleichen weiter ab.")
            Pages.passwordSet()
        }
        call.page(html)
    }
}

/** Seite, deren Adresse vertraulich ist: weder zwischenspeichern noch an andere Seiten weitergeben. */
private suspend fun ApplicationCall.page(html: String) {
    response.header("Referrer-Policy", "no-referrer")
    response.header("Cache-Control", "no-store")
    respondText(html, ContentType.Text.Html)
}
