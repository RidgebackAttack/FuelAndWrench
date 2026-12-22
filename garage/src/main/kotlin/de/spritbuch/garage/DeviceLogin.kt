package de.spritbuch.garage

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.userAgent
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

/**
 * Anmeldung der App im Browser. Garage spricht dafür dasselbe Verfahren wie Nextcloud („Login Flow v2“): Die App holt
 * sich hier eine Anmeldeseite, der Nutzer erlaubt dort den Zugriff, und die App bekommt ihren eigenen Geräteschlüssel.
 * In der App genügt so die Adresse von Garage – ohne Zusatz und ohne Abtippen.
 */
class DeviceLogins(private val clock: () -> Long = System::currentTimeMillis) {
    class Flow(val page: String, val token: String, val client: String, val startedAt: Long) {
        @Volatile var result: Granted? = null
    }
    class Granted(val userName: String, val key: String)

    private val flows = ConcurrentHashMap<String, Flow>()

    fun start(client: String): Flow {
        flows.values.removeIf { clock() - it.startedAt > LIFETIME_MS }
        check(flows.size < MAX_OPEN) { "Zu viele offene Anmeldungen" }
        return Flow(randomToken(), randomToken(48), client, clock()).also { flows[it.page] = it }
    }

    /** Offene Anmeldung zur Seite im Browser; null = unbekannt, abgelaufen oder schon erledigt. */
    fun open(page: String): Flow? = flows[page]?.takeIf { it.result == null && clock() - it.startedAt <= LIFETIME_MS }

    /** Abfrage der App: Der Schlüssel wird genau einmal herausgegeben. */
    fun poll(token: String): Granted? {
        val f = flows.values.firstOrNull { it.token == token } ?: return null
        val r = f.result ?: return null
        return r.takeIf { flows.remove(f.page, f) }
    }

    companion object {
        const val LIFETIME_MS = 20 * 60_000L
        const val MAX_OPEN = 200
    }
}

@Serializable private data class ServerStatus(val installed: Boolean, val maintenance: Boolean, val productname: String)
@Serializable private data class PollInfo(val token: String, val endpoint: String)
@Serializable private data class FlowInfo(val poll: PollInfo, val login: String)
@Serializable private data class FlowResult(val server: String, @SerialName("loginName") val loginName: String, @SerialName("appPassword") val appPassword: String)

const val FLOW_PATH = "/login/v2/flow/"

fun Route.deviceLogin(g: Garage) {
    get("/status.php") { call.respond(ServerStatus(installed = true, maintenance = false, productname = "Fuel & Wrench Garage")) }
    post("/index.php/login/v2") {
        val f = g.deviceLogins.start(call.request.userAgent().orEmpty().take(80))
        call.respond(FlowInfo(PollInfo(f.token, g.cfg.publicUrl + "/login/v2/poll"), g.cfg.publicUrl + FLOW_PATH + f.page))
    }
    post("/login/v2/poll") {
        val r = g.deviceLogins.poll(call.receiveParameters()["token"].orEmpty()) ?: return@post call.respond(HttpStatusCode.NotFound)
        call.respond(FlowResult(g.cfg.publicUrl, r.userName, r.key))
    }
    authenticate("web") {
        get("$FLOW_PATH{page}") {
            val f = g.deviceLogins.open(call.parameters["page"].orEmpty())
            call.html(if (f == null) Pages.connectExpired() else Pages.connect(call.webUser(g), f))
        }
        post("$FLOW_PATH{page}") {
            val f = g.deviceLogins.open(call.parameters["page"].orEmpty()) ?: return@post call.html(Pages.connectExpired())
            val u = call.webUser(g)
            val name = call.receiveParameters()["name"].orEmpty()
            val (device, key) = withContext(Dispatchers.IO) { g.users.addDevice(u.id, name) }
            f.result = DeviceLogins.Granted(u.name, key)
            call.html(Pages.connected(device.name))
        }
    }
}

private suspend fun ApplicationCall.html(s: String) = respondText(s, ContentType.Text.Html)
