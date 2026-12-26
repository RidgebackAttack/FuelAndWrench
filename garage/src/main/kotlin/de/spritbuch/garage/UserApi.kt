package de.spritbuch.garage

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory

/** Konto in der Benutzerverwaltung. [oidc]: schon einmal über den Anmeldedienst angemeldet; [local]: eigenes Passwort mit Code. */
@Serializable
data class UserView(
    val id: String, val name: String, val admin: Boolean, val self: Boolean, val oidc: Boolean, val local: Boolean,
    val email: String?, val createdAt: Long, val vehicles: Int, val devices: List<DeviceView>,
    /** Version des Profilbilds; null = keines. */
    val photo: Long?,
)

/** [oidc]/[local]: Welche Anmeldungen dieser Server überhaupt anbietet. */
@Serializable
data class UserList(val users: List<UserView>, val oidc: Boolean, val local: Boolean, /** Mailversand eingerichtet. */ val mail: Boolean)

@Serializable
data class UserForm(val name: String, val admin: Boolean, /** Beim Anlegen: eigenes Passwort mit Code erzeugen. */ val local: Boolean = false, val email: String = "", /** Beim Anlegen: Einladung schicken statt Zugangsdaten anzeigen. */ val invite: Boolean = false)

/** Zugangsdaten, nur einmal sichtbar; [qr]: Pfad für ein SVG mit [size] Feldern Kantenlänge. */
@Serializable
data class CredentialsView(val name: String, val password: String, val totpSecret: String, val qr: String, val size: Int)

@Serializable
data class UserSaved(val message: String, val credentials: CredentialsView? = null)

private val log = LoggerFactory.getLogger("garage")

/** Benutzerverwaltung für Verwalter. */
fun Route.userApi(g: Garage) = route("/users") {
    get {
        val me = call.admin(g) ?: return@get
        call.respond(withContext(Dispatchers.IO) {
            UserList(g.users.all().map { it.view(g, me) }, oidc = g.oidc != null, local = g.cfg.localLogin, mail = g.mailer.config() != null)
        })
    }
    post {
        val me = call.admin(g) ?: return@post
        val f = call.receive<UserForm>()
        call.respond(withContext(Dispatchers.IO) {
            val email = f.email.trim().ifEmpty { null }?.let(Mailer::address)
            require(!f.invite || email != null) { "Für die Einladung fehlt die Mailadresse." }
            val credentials = if (f.local && !f.invite) g.users.createLocal(f.name, f.admin) else null
            val u = credentials?.user ?: g.users.create(f.name, f.admin)
            g.users.setEmail(u.id, email)
            // Das Konto steht schon: Ein Fehler beim Verschicken wird gemeldet, nimmt es aber nicht zurück
            val sent = if (!f.invite) "Benutzer angelegt." else runCatching { g.letters.invite(u.copy(email = email), own = f.local) }
                .fold({ "Benutzer angelegt, Einladung an $email verschickt." }, { "Benutzer angelegt, aber die Einladung ging nicht hinaus: ${it.message}" })
            UserSaved(sent, credentials?.view())
        })
        log.info("Benutzer ${f.name.trim()} angelegt von ${me.name}")
    }
    get("/{id}/photo") {
        call.admin(g) ?: return@get
        call.respondAvatar(g, withContext(Dispatchers.IO) { call.target(g).id })
    }
    post("/{id}") {
        val me = call.admin(g) ?: return@post
        val f = call.receive<UserForm>()
        withContext(Dispatchers.IO) {
            val u = call.target(g)
            val email = f.email.trim().ifEmpty { null }?.let(Mailer::address)
            if (u.admin && !f.admin) require(u.id != me.id) { "Sie können sich die Verwaltung nicht selbst entziehen." }
            g.users.rename(u.id, f.name)
            g.users.setAdmin(f.name.trim(), f.admin)
            g.users.setEmail(u.id, email)
        }
        call.respond(UserSaved("Gespeichert."))
    }
    delete("/{id}") {
        val me = call.admin(g) ?: return@delete
        withContext(Dispatchers.IO) {
            val u = call.target(g)
            require(u.id != me.id) { "Das eigene Konto lässt sich hier nicht löschen." }
            g.users.delete(u.name)
            g.files.deleteAll(u.id)
            log.info("Benutzer ${u.name} gelöscht von ${me.name}")
        }
        call.respond(UserSaved("Benutzer gelöscht."))
    }
    ownLogins(g)
    delete("/{id}/devices/{device}") {
        call.admin(g) ?: return@delete
        withContext(Dispatchers.IO) { g.users.removeDevice(call.target(g).id, call.parameters["device"].orEmpty()) }
        call.respond(UserSaved("Gerät entfernt."))
    }
}

/** Eigene Passwörter mit Code und Einladungen dazu. */
private fun Route.ownLogins(g: Garage) {
    // Neu vergeben, auch zum ersten Mal
    post("/{id}/login") {
        val me = call.admin(g) ?: return@post
        call.respond(withContext(Dispatchers.IO) {
            val u = call.target(g)
            log.info("Neue Zugangsdaten für ${u.name} von ${me.name}")
            UserSaved("Neue Zugangsdaten erzeugt.", g.users.resetLocal(u.name).view())
        })
    }
    // Einladung (erneut) schicken: neues Passwort und neuer Code, sobald der Link benutzt wird
    post("/{id}/invite") {
        val me = call.admin(g) ?: return@post
        withContext(Dispatchers.IO) {
            val u = call.target(g)
            require(g.cfg.localLogin) { "Eigene Passwörter sind auf diesem Server abgeschaltet." }
            g.letters.invite(u, own = true)
            log.info("Einladung für ${u.name} von ${me.name}")
        }
        call.respond(UserSaved("Einladung verschickt."))
    }
    delete("/{id}/login") {
        call.admin(g) ?: return@delete
        withContext(Dispatchers.IO) {
            val u = call.target(g)
            require(g.oidc != null) { "Ohne eigenes Passwort käme „${u.name}“ nicht mehr hinein." }
            g.users.removeLocal(u.name)
        }
        call.respond(UserSaved("Eigenes Passwort entfernt."))
    }
}

/** Angemeldeter Verwalter; alle anderen bekommen eine Absage, und die Anfrage ist beantwortet. */
suspend fun ApplicationCall.admin(g: Garage): User? {
    val u = webUser()
    if (u.admin) return u
    respond(HttpStatusCode.Forbidden, Message(false, "Nur für Verwalter."))
    return null
}

private fun ApplicationCall.target(g: Garage): User = requireNotNull(g.users.byId(parameters["id"].orEmpty())) { "Diesen Benutzer gibt es nicht." }

private fun User.view(g: Garage, me: User) = UserView(
    id, name, admin, id == me.id, oidcSub != null, hasLocalLogin, email, createdAt,
    g.records.all(id).vehicles.count { !it.deleted }, g.users.devices(id).map { it.view() }, g.files.avatarVersion(id),
)

private fun LocalCredentials.view(): CredentialsView = Qr.of(Totp.uri(user.name, totpSecret)).let { CredentialsView(user.name, password, totpSecret, it.path, it.size) }

/** QR-Code als Pfad für ein SVG mit [size] Feldern Kantenlänge. */
class Qr private constructor(val path: String, val size: Int) {
    companion object {
        fun of(text: String): Qr {
            val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2)
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
            return Qr(buildString { for (y in 0 until m.height) for (x in 0 until m.width) if (m[x, y]) append("M$x ${y}h1v1h-1z") }, m.width)
        }
    }
}
