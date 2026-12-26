package de.spritbuch.garage

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class NextcloudForm(
    val server: String,
    val username: String = "",
    val password: String = "",
    /** Beim Speichern der gewählte Ordner, in der Ordnerauswahl der angezeigte. */
    val folder: String = "",
    val e2ePassword: String = "",
)

@Serializable
data class LoginStart(val loginUrl: String)

@Serializable
data class Folders(val folders: List<String>)

/** Abgleich mit Nextcloud einrichten: anmelden, Ordner wählen, speichern. */
fun Route.nextcloudApi(g: Garage) = route("/nextcloud") {
    post("/login") {
        val u = call.webUser()
        val server = NextcloudServer.normalize(call.receive<NextcloudForm>().server)
        val login = withContext(Dispatchers.IO) { nextcloudCall { NextcloudServer.startLogin(server) } }
        g.nextcloudLogins[u.id] = login
        call.respond(LoginStart(login.loginUrl))
    }
    // 204 = im Browser noch nicht bestätigt
    post("/login/poll") {
        val u = call.webUser()
        val login = requireNotNull(g.nextcloudLogins[u.id]) { "Keine Anmeldung offen." }
        val r = withContext(Dispatchers.IO) { nextcloudCall { NextcloudServer.poll(login) } } ?: return@post call.respond(HttpStatusCode.NoContent)
        g.nextcloudLogins.remove(u.id)
        call.respond(r)
    }
    post("/folders") {
        val u = call.webUser()
        val f = call.receive<NextcloudForm>()
        call.respond(withContext(Dispatchers.IO) {
            nextcloudCall {
                val a = access(g, u, f)
                Folders(WebDavFiles(a.root, a.username, a.password).folders(NextcloudServer.encodePath(f.folder)) ?: throw IOException("Diesen Ordner gibt es nicht."))
            }
        })
    }
    post("/folders/new") {
        val u = call.webUser()
        val f = call.receive<NextcloudForm>()
        withContext(Dispatchers.IO) {
            nextcloudCall {
                val a = access(g, u, f)
                WebDavFiles(a.root, a.username, a.password).mkdir(NextcloudServer.encodePath(f.folder))
            }
        }
        call.respond(Message(true, "Ordner angelegt."))
    }
    post {
        val u = call.webUser()
        val f = call.receive<NextcloudForm>()
        val (ok, msg) = withContext(Dispatchers.IO) {
            val a = access(g, u, f)
            val e2e = if (f.e2ePassword == KEEP) g.nextcloudLinks.get(u.id)?.e2ePassword else f.e2ePassword
            g.nextcloudLinks.save(NextcloudLink(u.id, NextcloudServer.url(a.root, f.folder), a.username, a.password, e2e?.ifEmpty { null }))
            g.nextcloud.run(u.id)
        }
        call.respond(Message(ok, msg))
    }
    post("/sync") {
        val u = call.webUser()
        val (ok, msg) = withContext(Dispatchers.IO) { g.nextcloud.run(u.id) }
        call.respond(Message(ok, msg))
    }
    delete {
        val u = call.webUser()
        withContext(Dispatchers.IO) { g.nextcloudLinks.remove(u.id) }
        call.respond(Message(true, "Nextcloud-Abgleich entfernt. Die Daten bleiben in Garage und in Nextcloud."))
    }
}

/** Platzhalter für „Passwort unverändert lassen“ aus dem Formular. */
const val KEEP = "\u0000keep"

private class Access(val root: String, val username: String, val password: String)

/** Zugangsdaten aus dem Formular; das gespeicherte Passwort geht nur an den Server, für den es eingetragen wurde. */
private fun access(g: Garage, u: User, f: NextcloudForm): Access {
    val server = NextcloudServer.normalize(f.server)
    val user = f.username.trim()
    require(user.isNotEmpty()) { "Benutzername fehlt – bitte zuerst anmelden." }
    val old = g.nextcloudLinks.get(u.id)?.takeIf { NextcloudServer.split(it.url).first == server && it.username == user }
    val password = if (f.password == KEEP) requireNotNull(old) { "Server oder Benutzer geändert – bitte neu anmelden." }.password else f.password
    require(password.isNotEmpty()) { "App-Passwort fehlt – bitte zuerst anmelden." }
    return Access(old?.let { NextcloudServer.rootOf(it.url) } ?: NextcloudServer.root(server, user), user, password)
}

/** Fehler der Verbindung als lesbare Meldung ans Formular statt „Interner Fehler“. */
private inline fun <T> nextcloudCall(block: () -> T): T = try {
    block()
} catch (e: java.net.ConnectException) {
    throw IllegalArgumentException("Der Server ist nicht erreichbar.")
} catch (e: IOException) {
    throw IllegalArgumentException(e.message ?: "Der Server ist nicht erreichbar.")
}
