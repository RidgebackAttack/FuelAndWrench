package de.spritbuch.garage

import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.garage.export.Content
import de.spritbuch.garage.export.ExportFile
import de.spritbuch.garage.export.Exporter
import de.spritbuch.garage.export.Format
import de.spritbuch.garage.export.Reports
import de.spritbuch.garage.importing.ImportItem
import de.spritbuch.garage.importing.ImportRequest
import de.spritbuch.garage.importing.Imports
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Zum Übernehmen ausgewählte Zeilen der Import-Vorschau. */
@Serializable
data class ImportSelection(val items: List<ImportItem>)

@Serializable
data class NewDevice(val name: String)

@Serializable
data class NewDeviceResult(val device: DeviceView, val token: String)

@Serializable
data class Message(val ok: Boolean, val message: String)

/** Dateinamen sind eindeutig, ihr Inhalt ändert sich nie: Der Browser braucht sie nur einmal zu holen. */
private const val FILE_CACHE = "private, max-age=31536000, immutable"

/** JSON-Schnittstelle der Weboberfläche (angemeldet im Browser). */
fun Route.webApi(g: Garage) = route("/api/web") {
    get("/state") {
        val u = call.webUser()
        call.respond(withContext(Dispatchers.IO) { state(g, u) })
    }
    get("/sync-state") {
        val u = call.webUser()
        call.respond(withContext(Dispatchers.IO) { syncState(g, u) })
    }
    filesApi(g)
    exportApi(g)
    saveApi(g)
    importApi(g)
    nextcloudApi(g)
    devicesApi(g)
    workshopApi(g)
    fleetApi(g)
    tripApi(g)
    receiptApi(g)
    backupApi(g)
    userApi(g)
    accountApi(g)
    logApi(g)
}

/** Fotos, Belege und Strecken sowie Vorschaubilder dazu. */
private fun Route.filesApi(g: Garage) {
    get("/files/{dir}/{name}") {
        val u = call.webUser()
        val dir = call.parameters["dir"].orEmpty()
        val name = call.parameters["name"].orEmpty()
        if (dir !in FileStore.DIRS || !FileStore.okName(name)) return@get call.respond(HttpStatusCode.NotFound)
        val f = g.files.file(u.id, dir, name)
        if (!f.isFile) return@get call.respond(HttpStatusCode.NotFound)
        call.response.header(HttpHeaders.CacheControl, FILE_CACHE)
        call.respondFile(f)
    }

    get("/preview/{name}") {
        val u = call.webUser()
        val name = call.parameters["name"].orEmpty()
        val f = if (FileStore.okName(name)) withContext(Dispatchers.IO) { g.previews.of(u.id, name) } else null
        if (f == null) return@get call.respond(HttpStatusCode.NotFound)
        call.response.header(HttpHeaders.CacheControl, FILE_CACHE)
        call.respondFile(f)
    }
}

/** Export: Inhalt in der Adresse; Fahrzeug (fehlt = alle), Format, Jahr und Zeitzone des Browsers als Angaben dahinter. */
private fun Route.exportApi(g: Garage) {
    get("/export/{content}") {
        val u = call.webUser()
        val q = call.request.queryParameters
        val f = withContext(Dispatchers.IO) { export(g, u, call.parameters["content"].orEmpty(), q["vehicle"], q["format"].orEmpty(), q["year"], q["zone"]) }
        call.response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileNameAsterisk, f.name).toString())
        call.respondBytes(f.data, ContentType.parse(f.mime))
    }
}

/** Bearbeiten im Browser: ein oder mehrere Einträge (auch Löschvermerke), Zeitstempel setzt der Server. */
private fun Route.saveApi(g: Garage) {
    post("/save") {
        val u = call.webUser()
        val d = call.receive<SyncData>()
        require(d.vehicles.isEmpty() && d.templatesUpdatedAt == 0L) { "Fahrzeuge haben eine eigene Adresse." }
        val now = System.currentTimeMillis()
        val msg = withContext(Dispatchers.IO) {
            val before = g.records.all(u.id)
            val own = before.vehicles.filter { !it.deleted }.map { it.id }.toSet()
            val ids = d.refuels.map { it.vehicleId } + d.services.map { it.vehicleId } + d.expenses.map { it.vehicleId } +
                d.trips.map { it.vehicleId } + d.tireSets.map { it.vehicleId } + d.reminders.map { it.vehicleId }
            require(ids.all { it in own }) { "Unbekanntes Fahrzeug." }
            val workshop = Workshop(before)
            g.records.save(
                u.id,
                workshop.services(d.services, now).copy(
                    refuels = d.refuels.map { it.copy(updatedAt = now) },
                    expenses = d.expenses.map { it.copy(updatedAt = now) },
                    trips = d.trips.map { it.copy(updatedAt = now) },
                    tireSets = d.tireSets.map { it.copy(updatedAt = now) },
                ).let { x -> x.copy(reminders = d.reminders.map { it.copy(updatedAt = now) } + x.reminders + Fleet(before).defaultsAfter(d.refuels, now)) },
            )
            g.nextcloud.changed(u.id)
            "Gespeichert." + (workshop.huDue?.let { " Nächste HU: " + SimpleDateFormat("MM/yyyy").format(Date(it)) + "." } ?: "")
        }
        call.respond(Message(true, msg))
    }
}

/** Import: Vorschau zu einer Datei (speichert nichts), Übernehmen der ausgewählten Zeilen, letzten Import zurücknehmen. */
private fun Route.importApi(g: Garage) {
    post("/import/preview") {
        val u = call.webUser()
        val r = call.receive<ImportRequest>()
        call.respond(withContext(Dispatchers.IO) { Imports(g.records.all(u.id), r).preview() })
    }
    post("/import") {
        val u = call.webUser()
        val items = call.receive<ImportSelection>().items
        withContext(Dispatchers.IO) {
            val before = g.records.all(u.id)
            val new = Imports.build(items, before, System.currentTimeMillis())
            g.records.save(u.id, new)
            g.lastImports[u.id] = new to before
            g.nextcloud.changed(u.id)
        }
        call.respond(Message(true, if (items.size == 1) "1 Eintrag übernommen." else "${items.size} Einträge übernommen."))
    }
    post("/import/undo") {
        val u = call.webUser()
        val (saved, before) = requireNotNull(g.lastImports.remove(u.id)) { "Dieser Import lässt sich nicht mehr zurücknehmen." }
        withContext(Dispatchers.IO) {
            g.records.save(u.id, Imports.undo(saved, before, System.currentTimeMillis()))
            g.nextcloud.changed(u.id)
        }
        call.respond(Message(true, "Import zurückgenommen."))
    }
}

private fun Route.devicesApi(g: Garage) {
    post("/devices") {
        val u = call.webUser()
        val name = call.receive<NewDevice>().name
        val (d, token) = withContext(Dispatchers.IO) { g.users.addDevice(u.id, name) }
        call.respond(NewDeviceResult(d.view(), token))
    }
    delete("/devices/{id}") {
        val u = call.webUser()
        val ok = withContext(Dispatchers.IO) { g.users.removeDevice(u.id, call.parameters["id"].orEmpty()) }
        call.respond(if (ok) HttpStatusCode.OK else HttpStatusCode.NotFound, Message(ok, if (ok) "Gerät entfernt." else "Gerät nicht gefunden."))
    }
}

private fun export(g: Garage, u: User, content: String, vehicleId: String?, ext: String, year: String?, zoneId: String?): ExportFile {
    val zone = zoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
    val y = year?.ifEmpty { null }?.let { requireNotNull(it.toIntOrNull()) { "Unbekanntes Jahr." } }
    val format = requireNotNull(Format.of(ext)) { "Unbekanntes Format." }
    val data = g.records.all(u.id)
    val reports = Reports(data, zone, y)
    val exporter = Exporter(reports, zone, y) { dir, name -> g.files.file(u.id, dir, name) }
    if (vehicleId == null) return exporter.overview(format)
    val v = requireNotNull(reports.vehicle(vehicleId)) { "Unbekanntes Fahrzeug." }
    if (content == "dokumente") {
        val available = g.files.list(u.id, SyncFiles.ATTACHMENTS).map { it.name }.toSet()
        return exporter.documents(v, documents(v, data.services.filter { it.vehicleId == v.id && !it.deleted }, available))
    }
    return exporter.vehicle(requireNotNull(Content.of(content)) { "Diesen Export gibt es nicht." }, v, format)
}
