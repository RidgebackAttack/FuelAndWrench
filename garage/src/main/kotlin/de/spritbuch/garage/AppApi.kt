package de.spritbuch.garage

import de.spritbuch.app.DeviceInfo
import de.spritbuch.app.GarageInfo
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.count
import de.spritbuch.app.isEmpty
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

private val log = LoggerFactory.getLogger("garage")

/** Schnittstelle für die App, angemeldet mit dem Geräteschlüssel. */
fun Route.appApi(g: Garage) = route("/api/v1") {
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
