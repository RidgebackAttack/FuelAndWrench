package de.spritbuch.garage

import de.spritbuch.app.Reminder
import de.spritbuch.app.Stats
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.computeStats
import de.spritbuch.app.odometer
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respondFile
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

/** Fällige Erinnerung, wie sie die App anzeigt (Rechnung aus `shared`). */
@Serializable
data class ReminderView(val id: String, val title: String, val remainingKm: Int?, val remainingDays: Int?, val overdue: Boolean, val warn: Boolean)

/** Kennzahlen eines Fahrzeugs: Verbrauch nach Voll-zu-voll, Kilometerstand, Erinnerungen. */
@Serializable
data class VehicleSummary(val odometer: Int, val stats: Stats, val reminders: List<ReminderView>)

@Serializable
data class DeviceView(val id: String, val name: String, val createdAt: Long, val lastSeen: Long)

/** Alles, was die Weboberfläche beim Öffnen braucht. */
@Serializable
data class WebState(
    val user: String,
    val admin: Boolean,
    val data: SyncData,
    val summaries: Map<String, VehicleSummary>,
    val devices: List<DeviceView>,
    val nextcloud: NextcloudStatus?,
    /** Vorhandene Streckendatei je Fahrt (für die Karte). */
    val routeOf: Map<String, String>,
    /** Vorhandenes Hauptfoto je Fahrzeug. */
    val photoOf: Map<String, String>,
    /** Vorhandene Belege und Dokumentseiten. */
    val attachments: List<String>,
)

@Serializable
data class NextcloudForm(val url: String, val username: String, val password: String, val e2ePassword: String = "")

@Serializable
data class NewDevice(val name: String)

@Serializable
data class NewDeviceResult(val device: DeviceView, val token: String)

@Serializable
data class Message(val ok: Boolean, val message: String)

/** JSON-Schnittstelle der Weboberfläche (angemeldet im Browser). */
fun Route.webApi(g: Garage) = route("/api/web") {
    get("/files/{dir}/{name}") {
        val u = call.webUser(g)
        val dir = call.parameters["dir"].orEmpty()
        val name = call.parameters["name"].orEmpty()
        if (dir !in FileStore.DIRS || !FileStore.okName(name)) return@get call.respond(HttpStatusCode.NotFound)
        val f = g.files.file(u.id, dir, name)
        if (!f.isFile) return@get call.respond(HttpStatusCode.NotFound)
        call.response.header(HttpHeaders.CacheControl, "private, max-age=86400")
        call.respondFile(f)
    }

    get("/state") {
        val u = call.webUser(g)
        call.respond(withContext(Dispatchers.IO) { state(g, u) })
    }

    // Bearbeiten im Browser: ein oder mehrere Einträge (auch Löschvermerke), Zeitstempel setzt der Server
    post("/save") {
        val u = call.webUser(g)
        val d = call.receive<SyncData>()
        require(d.vehicles.isEmpty() && d.templatesUpdatedAt == 0L) { "Fahrzeuge lassen sich hier noch nicht bearbeiten." }
        val now = System.currentTimeMillis()
        val msg = withContext(Dispatchers.IO) {
            val own = g.records.all(u.id).vehicles.filter { !it.deleted }.map { it.id }.toSet()
            val ids = d.refuels.map { it.vehicleId } + d.services.map { it.vehicleId } + d.expenses.map { it.vehicleId } +
                d.trips.map { it.vehicleId } + d.tireSets.map { it.vehicleId } + d.reminders.map { it.vehicleId }
            require(ids.all { it in own }) { "Unbekanntes Fahrzeug." }
            g.records.save(
                u.id,
                d.copy(
                    refuels = d.refuels.map { it.copy(updatedAt = now) },
                    services = d.services.map { it.copy(updatedAt = now) },
                    expenses = d.expenses.map { it.copy(updatedAt = now) },
                    trips = d.trips.map { it.copy(updatedAt = now) },
                    tireSets = d.tireSets.map { it.copy(updatedAt = now) },
                    reminders = d.reminders.map { it.copy(updatedAt = now) },
                ),
            )
            g.nextcloud.changed(u.id)
            "Gespeichert."
        }
        call.respond(Message(true, msg))
    }

    post("/nextcloud") {
        val u = call.webUser(g)
        val f = call.receive<NextcloudForm>()
        require(f.url.startsWith("https://") || f.url.startsWith("http://")) { "Die Adresse muss mit https:// beginnen." }
        require(f.username.isNotBlank() && f.password.isNotBlank()) { "Benutzername und App-Passwort fehlen." }
        val old = withContext(Dispatchers.IO) { g.nextcloudLinks.get(u.id) }
        val link = NextcloudLink(
            u.id, f.url.trim(), f.username.trim(),
            // Leeres Feld beim Ändern: bisheriges Passwort behalten
            f.password.takeIf { it != KEEP } ?: old?.password.orEmpty(),
            (f.e2ePassword.takeIf { it != KEEP } ?: old?.e2ePassword)?.ifEmpty { null },
        )
        val (ok, msg) = withContext(Dispatchers.IO) {
            g.nextcloudLinks.save(link)
            g.nextcloud.run(u.id)
        }
        call.respond(Message(ok, msg))
    }
    post("/nextcloud/sync") {
        val u = call.webUser(g)
        val (ok, msg) = withContext(Dispatchers.IO) { g.nextcloud.run(u.id) }
        call.respond(Message(ok, msg))
    }
    delete("/nextcloud") {
        val u = call.webUser(g)
        withContext(Dispatchers.IO) { g.nextcloudLinks.remove(u.id) }
        call.respond(Message(true, "Nextcloud-Abgleich entfernt. Die Daten bleiben in Garage und in Nextcloud."))
    }

    post("/devices") {
        val u = call.webUser(g)
        val name = call.receive<NewDevice>().name
        val (d, token) = withContext(Dispatchers.IO) { g.users.addDevice(u.id, name) }
        call.respond(NewDeviceResult(d.view(), token))
    }
    delete("/devices/{id}") {
        val u = call.webUser(g)
        val ok = withContext(Dispatchers.IO) { g.users.removeDevice(u.id, call.parameters["id"].orEmpty()) }
        call.respond(if (ok) HttpStatusCode.OK else HttpStatusCode.NotFound, Message(ok, if (ok) "Gerät entfernt." else "Gerät nicht gefunden."))
    }
}

/** Platzhalter für „Passwort unverändert lassen“ aus dem Formular. */
const val KEEP = "\u0000keep"

private fun Device.view() = DeviceView(id, name, createdAt, lastSeen)

fun state(g: Garage, u: User): WebState {
    val data = g.records.all(u.id)
    val now = System.currentTimeMillis()
    val summaries = data.vehicles.filter { !it.deleted }.associate { v ->
        val refuels = data.refuels.filter { it.vehicleId == v.id && !it.deleted }
        val odo = v.odometer(refuels.maxOfOrNull { it.odometer } ?: 0)
        val reminders = data.reminders.filter { it.vehicleId == v.id && !it.deleted }
            .map { it to it.state(odo, now) }
            .sortedBy { it.second.urgency }
            .map { (r: Reminder, s) -> ReminderView(r.id, r.title, s.remainingKm, s.remainingDays, s.overdue, s.warn) }
        v.id to VehicleSummary(odo, computeStats(refuels, v.batteryCapacity), reminders)
    }
    return WebState(
        user = u.name,
        admin = u.admin,
        data = data,
        summaries = summaries,
        devices = g.users.devices(u.id).map { it.view() },
        nextcloud = g.nextcloudLinks.status(u.id),
        routeOf = run {
            val have = g.files.list(u.id, SyncFiles.ROUTES).map { it.name }.toSet()
            data.trips.filter { !it.deleted && SyncFiles.routeName(it.id) in have }.associate { it.id to SyncFiles.routeName(it.id) }
        },
        photoOf = run {
            val have = g.files.list(u.id, SyncFiles.PHOTOS).map { it.name }.toSet()
            data.vehicles.filter { !it.deleted }.mapNotNull { v ->
                v.images().firstOrNull()?.let { SyncFiles.photoName(v.id, it.version) }?.takeIf { it in have }?.let { v.id to it }
            }.toMap()
        },
        attachments = g.files.list(u.id, SyncFiles.ATTACHMENTS).map { it.name },
    )
}
