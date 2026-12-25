package de.spritbuch.garage

import de.spritbuch.app.CostForecast
import de.spritbuch.app.DeviceStatus
import de.spritbuch.app.Expense
import de.spritbuch.app.HU_CATEGORY
import de.spritbuch.app.OilStats
import de.spritbuch.app.Options
import de.spritbuch.app.Refuel
import de.spritbuch.app.Registration
import de.spritbuch.app.Reminder
import de.spritbuch.app.ReminderState
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SpecField
import de.spritbuch.app.SpecGroups
import de.spritbuch.app.Specs
import de.spritbuch.app.Stats
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.TireSeason
import de.spritbuch.app.TripKm
import de.spritbuch.app.Vehicle
import de.spritbuch.app.VehicleDoc
import de.spritbuch.app.computeStats
import de.spritbuch.app.distancesSincePrevious
import de.spritbuch.app.odometer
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
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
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
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

/** Fällige Erinnerung, wie sie die App anzeigt (Rechnung aus `shared`). */
@Serializable
data class ReminderView(val id: String, val title: String, val remainingKm: Int?, val remainingDays: Int?, val overdue: Boolean, val warn: Boolean, /** Wie weit das Intervall abgelaufen ist, 0 bis 1. */ val progress: Double)

/** Dokument mit seinen Seiten; TÜV-Berichte stammen wie in der App aus den Service-Einträgen. */
@Serializable
data class DocumentView(
    val title: String, val date: Long?, val pages: List<PageView>,
    /** Zum Bearbeiten: das Dokument selbst bzw. der Service-Eintrag, aus dem es stammt. */
    val doc: VehicleDoc? = null, val service: String? = null,
)

@Serializable
data class PageView(val name: String, val available: Boolean)

/** Abschnitt des Steckbriefs; [kind] bestimmt das Symbol ([SpecGroups.kind]). */
@Serializable
data class SpecGroupView(val title: String?, val kind: String, val fields: List<SpecView>)

/** Feld des Steckbriefs; [heading] = Zwischenüberschrift (nur [value]). */
@Serializable
data class SpecView(val name: String, val value: String, val heading: Boolean)

/** Kennzahlen eines Fahrzeugs: Verbrauch nach Voll-zu-voll, Kilometerstand, Erinnerungen. */
@Serializable
data class VehicleSummary(
    val odometer: Int,
    val stats: Stats,
    val reminders: List<ReminderView>,
    val documents: List<DocumentView>,
    val specs: List<SpecGroupView>,
    /** Steckbrief in gespeicherter Reihenfolge samt Abschnitten, zum Bearbeiten. */
    val specFields: List<SpecField>,
    /** Zum Fahrzeug passende Kraftstoffe. */
    val fuels: List<String>,
    val tires: List<TireSetView>,
    /** Fällige Umrüstung („Zeit für Winterreifen …“) oder null. */
    val tiresDue: String?,
    val analysis: AnalysisView,
    /** Lücken im Fahrtenbuch, die jüngste zuerst. */
    val gaps: List<GapView>,
)

/** Gefahrene, aber nicht aufgezeichnete Strecke zwischen zwei Fahrten; dazu die Vorgaben zum Nachtragen. */
@Serializable
data class GapView(val from: Long, val to: Long, val startKm: Int, val endKm: Int, val startPlace: String, val endPlace: String)

/** Für die Auswertung: Strecke je Betankung, Hochrechnung fürs laufende Jahr und Nachfüllungen von Öl. */
@Serializable
data class AnalysisView(val distances: Map<String, Int>, val forecast: CostForecast.Result?, val oil: List<OilStats.Year>)

/** Foto mit den gewählten Ausschnitten „x,y,Zoom“ wie in der App ([VehicleImage]). */
@Serializable
data class PhotoView(val name: String, val large: String, val thumb: String)

@Serializable
data class DeviceView(val id: String, val name: String, val createdAt: Long, val lastSeen: Long, val status: DeviceStatus?)

/** Alles, was die Weboberfläche beim Öffnen braucht. */
@Serializable
data class WebState(
    /** Version des Servers; ändert sie sich, lädt sich die offene Seite neu. */
    val version: String,
    /** Neuere Version, nur für Verwalter; null = keine bekannt. */
    val update: String?,
    val user: String,
    val admin: Boolean,
    val email: String?,
    /** Eigenes Passwort in Garage vorhanden. */
    val ownPassword: Boolean,
    /** Version des Profilbilds; null = keines. */
    val photo: Long?,
    val data: SyncData,
    val summaries: Map<String, VehicleSummary>,
    val devices: List<DeviceView>,
    val sync: SyncState,
    /** Vorhandene Streckendatei je Fahrt (für die Karte). */
    val routeOf: Map<String, String>,
    /** Vorhandene Fotos je Fahrzeug, Hauptbild zuerst. */
    val photosOf: Map<String, List<PhotoView>>,
    /** Vorhandene Belege und Dokumentseiten. */
    val attachments: List<String>,
    val options: WebOptions = WebOptions(),
    /** Reifenart der Jahreszeit nach „von O bis O“, für den Vorschlag beim Radwechsel. */
    val season: String = TireSeason.period().first,
    /** Bons lassen sich lesen (Texterkennung vorhanden). */
    val ocr: Boolean = Ocr.available,
)

/** Auswahllisten der Formulare – dieselben wie in der App. */
@Serializable
data class WebOptions(
    val fuels: List<String> = Options.fuelTypes,
    val brands: List<String> = Options.brands,
    val chargeNetworks: List<String> = Options.chargeNetworks,
    val chargeLocations: List<String> = Options.chargeLocations,
    val extras: List<String> = Options.extras,
    val drivingStyles: List<String> = Options.drivingStyles,
    val routeTypes: List<String> = Options.routeTypes,
    val tireTypes: List<String> = Options.tireTypes,
    val tireBrands: List<String> = Options.tireBrands,
    val serviceCategories: List<String> = Options.serviceCategories,
    val huResults: List<String> = Options.huResults,
    val expenseCategories: List<String> = Options.expenseCategories,
    val serviceTitles: List<String> = Texts.list("list_service_suggestions"),
    val reminderTitles: List<String> = listOf(Texts.of("hu_title")) + Texts.list("list_reminder_suggestions"),
    val expiryTitles: List<String> = Texts.list("list_expiry_suggestions"),
    val currencies: List<String> = Options.currencies,
    val driveTypes: List<String> = Options.driveTypes,
    val vehicleTypes: List<String> = Options.vehicleTypes,
    val documentTypes: List<String> = VehicleDoc.selectable,
    /** Vordefinierte Felder des Steckbriefs je Fahrzeugart: Schlüssel → Bezeichnung. */
    val specFields: Map<String, Map<String, String>> = Options.vehicleTypes.associateWith { t -> Specs.keys(t).associateWith { Texts.of("spec_$it") } },
    val specLabels: List<String> = listOf("designation", "part", "qty", "spec", "maker").map { Texts.of("spec_sug_$it") },
)

@Serializable
data class NextcloudForm(
    val server: String,
    val username: String = "",
    val password: String = "",
    /** Beim Speichern der gewählte Ordner, in der Ordnerauswahl der angezeigte. */
    val folder: String = "",
    val e2ePassword: String = "",
)

/** Für die Anzeige zwischendurch: Zustand des Abgleichs und ob es neue Daten oder Dateien gibt. */
@Serializable
data class SyncState(val seq: Long, val files: Int, val nextcloud: NextcloudStatus?)

/** Zum Übernehmen ausgewählte Zeilen der Import-Vorschau. */
@Serializable
data class ImportSelection(val items: List<ImportItem>)

@Serializable
data class LoginStart(val loginUrl: String)

@Serializable
data class Folders(val folders: List<String>)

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

    // Export: Inhalt in der Adresse, Fahrzeug (fehlt = alle), Format, Jahr und Zeitzone des Browsers als Angaben dahinter
    get("/export/{content}") {
        val u = call.webUser()
        val q = call.request.queryParameters
        val f = withContext(Dispatchers.IO) { export(g, u, call.parameters["content"].orEmpty(), q["vehicle"], q["format"].orEmpty(), q["year"], q["zone"]) }
        call.response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileNameAsterisk, f.name).toString())
        call.respondBytes(f.data, ContentType.parse(f.mime))
    }

    get("/state") {
        val u = call.webUser()
        call.respond(withContext(Dispatchers.IO) { state(g, u) })
    }

    // Bearbeiten im Browser: ein oder mehrere Einträge (auch Löschvermerke), Zeitstempel setzt der Server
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

    workshopApi(g)
    fleetApi(g)
    tripApi(g)
    receiptApi(g)
    backupApi(g)
    userApi(g)
    accountApi(g)
    logApi(g)

    // Import: Vorschau zu einer Datei (speichert nichts), Übernehmen der ausgewählten Zeilen, letzten Import zurücknehmen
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

    get("/sync-state") {
        val u = call.webUser()
        call.respond(withContext(Dispatchers.IO) { syncState(g, u) })
    }

    // ---- Nextcloud: anmelden, Ordner wählen, speichern ----
    post("/nextcloud/login") {
        val u = call.webUser()
        val server = NextcloudServer.normalize(call.receive<NextcloudForm>().server)
        val login = withContext(Dispatchers.IO) { nextcloudCall { NextcloudServer.startLogin(server) } }
        g.nextcloudLogins[u.id] = login
        call.respond(LoginStart(login.loginUrl))
    }
    // 204 = im Browser noch nicht bestätigt
    post("/nextcloud/login/poll") {
        val u = call.webUser()
        val login = requireNotNull(g.nextcloudLogins[u.id]) { "Keine Anmeldung offen." }
        val r = withContext(Dispatchers.IO) { nextcloudCall { NextcloudServer.poll(login) } } ?: return@post call.respond(HttpStatusCode.NoContent)
        g.nextcloudLogins.remove(u.id)
        call.respond(r)
    }
    post("/nextcloud/folders") {
        val u = call.webUser()
        val f = call.receive<NextcloudForm>()
        call.respond(withContext(Dispatchers.IO) {
            nextcloudCall {
                val a = access(g, u, f)
                Folders(WebDavFiles(a.root, a.username, a.password).folders(NextcloudServer.encodePath(f.folder)) ?: throw IOException("Diesen Ordner gibt es nicht."))
            }
        })
    }
    post("/nextcloud/folders/new") {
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
    post("/nextcloud") {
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
    post("/nextcloud/sync") {
        val u = call.webUser()
        val (ok, msg) = withContext(Dispatchers.IO) { g.nextcloud.run(u.id) }
        call.respond(Message(ok, msg))
    }
    delete("/nextcloud") {
        val u = call.webUser()
        withContext(Dispatchers.IO) { g.nextcloudLinks.remove(u.id) }
        call.respond(Message(true, "Nextcloud-Abgleich entfernt. Die Daten bleiben in Garage und in Nextcloud."))
    }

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

private fun syncState(g: Garage, u: User) =
    SyncState(g.records.seq(u.id), FileStore.DIRS.sumOf { g.files.list(u.id, it).size }, g.nextcloud.status(u.id))

fun Device.view() = DeviceView(id, name, createdAt, lastSeen, status)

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

private fun analysis(v: Vehicle, refuels: List<Refuel>, services: List<ServiceEntry>, expenses: List<Expense>, now: Long): AnalysisView {
    val distances = distancesSincePrevious(refuels)
    fun yearOf(ts: Long) = Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).year
    fun costs(year: Int): CostForecast.Year? {
        val r = refuels.filter { yearOf(it.timestamp) == year }
        val s = services.filter { yearOf(it.timestamp) == year }
        val e = expenses.filter { yearOf(it.timestamp) == year }
        if (r.isEmpty() && s.isEmpty() && e.isEmpty()) return null
        return CostForecast.Year(r.sumOf { it.totalPrice }, s.sumOf { it.cost }, e.sumOf { it.amount }, r.sumOf { distances[it.id] ?: 0 })
    }
    val current = costs(yearOf(now))
    val previous = costs(yearOf(now) - 1)
    val forecast = if (current == null && previous == null) null
    else CostForecast.compute(current ?: CostForecast.Year(0.0, 0.0, 0.0, 0), previous, CostForecast.elapsedFraction(now, Registration.parse(v.registration)))
    return AnalysisView(distances, forecast, OilStats.perYear(services, refuels))
}

fun state(g: Garage, u: User): WebState {
    // Vor den Daten gelesen: Was währenddessen dazukommt, bemerkt die Oberfläche beim nächsten Nachsehen
    val sync = syncState(g, u)
    val data = g.records.all(u.id)
    val now = System.currentTimeMillis()
    val attachments = g.files.list(u.id, SyncFiles.ATTACHMENTS).map { it.name }.toSet()
    val summaries = data.vehicles.filter { !it.deleted }.associate { v ->
        val refuels = data.refuels.filter { it.vehicleId == v.id && !it.deleted }
        val odo = v.odometer(refuels.maxOfOrNull { it.odometer } ?: 0)
        val reminders = data.reminders.filter { it.vehicleId == v.id && !it.deleted }
            .map { it to it.state(odo, now) }
            .sortedBy { it.second.urgency }
            .map { (r: Reminder, s) -> ReminderView(r.id, r.title, s.remainingKm, s.remainingDays, s.overdue, s.warn, progress(r, s)) }
        val services = data.services.filter { it.vehicleId == v.id && !it.deleted }
        val sets = data.tireSets.filter { it.vehicleId == v.id && !it.deleted }
        v.id to VehicleSummary(
            odo, computeStats(refuels, v.batteryCapacity), reminders, documents(v, services, attachments), specs(v), Specs.of(v),
            Options.fuelsFor(v), tireViews(v, sets, services, odo, now), tiresDue(v, sets, services, now),
            analysis(v, refuels, services, data.expenses.filter { it.vehicleId == v.id && !it.deleted }, now),
            TripKm.gaps(data.trips.filter { it.vehicleId == v.id }).reversed().map { GapView(it.after.endTime, it.before.startTime, it.after.endKm, it.before.startKm, it.after.endPlace, it.before.startPlace) },
        )
    }
    return WebState(
        version = VERSION,
        update = g.updates.latest.takeIf { u.admin },
        user = u.name,
        admin = u.admin,
        email = u.email,
        ownPassword = u.hasLocalLogin,
        photo = g.files.avatarVersion(u.id),
        data = data,
        summaries = summaries,
        devices = g.users.devices(u.id).map { it.view() },
        sync = sync,
        routeOf = run {
            val have = g.files.list(u.id, SyncFiles.ROUTES).map { it.name }.toSet()
            data.trips.filter { !it.deleted && SyncFiles.routeName(it.id) in have }.associate { it.id to SyncFiles.routeName(it.id) }
        },
        photosOf = run {
            val have = g.files.list(u.id, SyncFiles.PHOTOS).map { it.name }.toSet()
            data.vehicles.filter { !it.deleted }.associate { v -> v.id to v.images().map { PhotoView(SyncFiles.photoName(v.id, it.version), it.largePos, it.thumbPos) }.filter { it.name in have } }
        },
        attachments = attachments.toList(),
    )
}

/** Anteil des abgelaufenen Intervalls – nach Kilometern oder Zeit, je nachdem, was weiter ist. */
private fun progress(r: Reminder, s: ReminderState): Double {
    val km = s.remainingKm?.let { 1 - it.toDouble() / r.intervalKm }
    // Festes Ablaufdatum hat kein Intervall: über das letzte Jahr zeigen
    val time = s.remainingDays?.let { 1 - it / (if (r.byExpiry) 365.0 else r.intervalMonths * 30.44) }
    return maxOf(km ?: 0.0, time ?: 0.0).coerceIn(0.0, 1.0)
}

private fun documents(v: Vehicle, services: List<ServiceEntry>, available: Set<String>): List<DocumentView> {
    fun pages(files: List<String>) = files.map { PageView(it, it in available) }
    val own = VehicleDoc.parseList(v.documents).sortedWith(compareBy({ VehicleDoc.types.indexOf(it.type) }, { -(it.date ?: 0L) })).map {
        val name = if (it.type == VehicleDoc.TYPE_OTHER) it.title.ifBlank { it.type } else it.type + if (it.title.isNotBlank()) " – ${it.title}" else ""
        DocumentView(name, it.date, pages(it.files), doc = it)
    }
    val inspections = services.filter { it.category == HU_CATEGORY && it.attachments.isNotBlank() }.sortedByDescending { it.timestamp }
        .map { DocumentView(VehicleDoc.TYPE_INSPECTION, it.timestamp, pages(it.attachmentList()), service = it.id) }
    return own + inspections
}

private fun specs(v: Vehicle): List<SpecGroupView> = SpecGroups.of(Specs.of(v)).map { g ->
    SpecGroupView(
        g.title, SpecGroups.kind(g.title.orEmpty()),
        g.fields.map { SpecView(if (it.k == Specs.CUSTOM) it.label else Texts.german("spec_" + it.k) ?: it.k, it.v, it.isSub) },
    )
}
