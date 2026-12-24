package de.spritbuch.garage

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respondFile
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class EmailForm(val email: String)

@Serializable
data class PasswordForm(val old: String, val new: String)

/** Einstellungen des Mailservers; das Passwort geht nie an den Browser, von dort heißt [KEEP] „unverändert“. */
@Serializable
data class MailView(val config: MailConfig?)

private const val MAX_AVATAR = 1_000_000

/** Profilbild ausliefern; die Adresse enthält die Version, deshalb darf der Browser es behalten. */
suspend fun ApplicationCall.respondAvatar(g: Garage, userId: String) {
    val f = withContext(Dispatchers.IO) { g.files.avatarFile(userId) } ?: return respond(HttpStatusCode.NotFound)
    response.header(HttpHeaders.CacheControl, "private, max-age=86400")
    respondFile(f)
}

/** Eigenes Konto (Mailadresse, Profilbild, Passwort) und, für Verwalter, der Mailversand. */
fun Route.accountApi(g: Garage) {
    post("/account/email") {
        val u = call.webUser(g)
        val email = call.receive<EmailForm>().email.trim().ifEmpty { null }?.let(Mailer::address)
        withContext(Dispatchers.IO) { g.users.setEmail(u.id, email) }
        if (u.email != null && u.email != email) {
            g.letters.notice(u.email, u, if (email == null) "Ihre Mailadresse wurde aus dem Konto entfernt." else "Für Ihr Konto ist jetzt eine andere Mailadresse eingetragen. An diese hier schickt Garage nichts mehr.")
        }
        call.respond(Message(true, if (email == null) "Mailadresse entfernt." else "Mailadresse gespeichert."))
    }
    // Profilbild: Den Ausschnitt schneidet der Browser zu, gespeichert wird nur das kleine Bild
    get("/account/photo") { call.respondAvatar(g, call.webUser(g).id) }
    post("/account/photo") {
        val u = call.webUser(g)
        withContext(Dispatchers.IO) {
            val data = call.upload()
            require(data.size <= MAX_AVATAR && fileType(data) == "jpg") { "Bitte ein Foto wählen." }
            g.files.writeAvatar(u.id, data)
        }
        call.respond(Message(true, "Profilbild gespeichert."))
    }
    delete("/account/photo") {
        val u = call.webUser(g)
        withContext(Dispatchers.IO) { g.files.deleteAvatar(u.id) }
        call.respond(Message(true, "Profilbild entfernt."))
    }
    post("/account/password") {
        val u = call.webUser(g)
        val f = call.receive<PasswordForm>()
        withContext(Dispatchers.IO) {
            val hash = requireNotNull(u.passwordHash) { "Sie haben in Garage kein eigenes Passwort." }
            require(!g.throttle.blocked("user:${u.name}")) { "Zu viele Fehlversuche – bitte später erneut versuchen." }
            if (!Passwords.verify(f.old, hash)) {
                g.throttle.fail("user:${u.name}")
                throw IllegalArgumentException("Das bisherige Passwort stimmt nicht.")
            }
            Passwords.problem(f.new)?.let { throw IllegalArgumentException(it) }
            g.users.setPassword(u.id, f.new, u.totpSecret!!)
        }
        // Alle anderen Browser sind damit abgemeldet, dieser bleibt angemeldet
        call.sessions.set(WebSession(u.id, System.currentTimeMillis()))
        g.letters.notice(u.email, u, "Ihr Passwort für Garage wurde gerade geändert. In anderen Browsern sind Sie dadurch abgemeldet.")
        call.respond(Message(true, "Passwort geändert."))
    }

    get("/mail") {
        call.admin(g) ?: return@get
        call.respond(MailView(withContext(Dispatchers.IO) { g.mailer.config() }?.copy(password = "")))
    }
    post("/mail") {
        call.admin(g) ?: return@post
        val f = call.receive<MailConfig>()
        withContext(Dispatchers.IO) {
            val c = f.copy(host = f.host.trim(), username = f.username.trim(), from = Mailer.address(f.from), fromName = f.fromName.trim().ifEmpty { "Garage" })
            require(c.host.isNotEmpty() && c.host.none { it.isWhitespace() || it == '/' }) { "Bitte den Mailserver eintragen, z. B. mail.example.org." }
            require(c.port in 1..65535) { "Der Port ist ungültig." }
            require(c.security in listOf("starttls", "ssl", "none")) { "Unbekannte Verschlüsselung." }
            // Das gespeicherte Passwort geht nur an den Server und das Konto, für die es eingetragen wurde
            val old = g.mailer.config()?.takeIf { it.host == c.host && it.username == c.username }
            val password = if (c.username.isEmpty()) "" else if (c.password == KEEP) requireNotNull(old) { "Server oder Benutzername geändert – bitte das Passwort neu eintragen." }.password else c.password
            require(c.username.isEmpty() || password.isNotEmpty()) { "Bitte das Passwort eintragen." }
            g.mailer.save(c.copy(password = password))
        }
        call.respond(Message(true, "Gespeichert."))
    }
    delete("/mail") {
        call.admin(g) ?: return@delete
        withContext(Dispatchers.IO) { g.mailer.save(null) }
        call.respond(Message(true, "Mailversand abgeschaltet."))
    }
    post("/mail/test") {
        call.admin(g) ?: return@post
        val to = Mailer.address(call.receive<EmailForm>().email)
        withContext(Dispatchers.IO) { g.letters.test(to) }
        call.respond(Message(true, "Testmail an $to verschickt."))
    }
}
