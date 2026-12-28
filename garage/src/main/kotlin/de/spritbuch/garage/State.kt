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
import de.spritbuch.app.inOrder
import de.spritbuch.app.odometer
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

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

/** Für die Anzeige zwischendurch: Zustand des Abgleichs und ob es neue Daten oder Dateien gibt. */
@Serializable
data class SyncState(val seq: Long, val files: Int, val nextcloud: NextcloudStatus?)

fun syncState(g: Garage, u: User) =
    SyncState(g.records.seq(u.id), FileStore.DIRS.sumOf { g.files.list(u.id, it).size }, g.nextcloud.status(u.id))

fun Device.view() = DeviceView(id, name, createdAt, lastSeen, status)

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
    val data = g.records.all(u.id).let { it.copy(vehicles = it.vehicles.inOrder()) }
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

/** Dokumente des Fahrzeugs, dazu die Prüfberichte aus dem Service; [available] = vorhandene Dateien. */
fun documents(v: Vehicle, services: List<ServiceEntry>, available: Set<String>): List<DocumentView> {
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
