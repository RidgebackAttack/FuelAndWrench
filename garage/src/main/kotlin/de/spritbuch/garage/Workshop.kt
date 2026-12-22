package de.spritbuch.garage

import de.spritbuch.app.AXLE_FRONT
import de.spritbuch.app.AXLE_REAR
import de.spritbuch.app.Options
import de.spritbuch.app.Registration
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.ServiceRules
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.TireAge
import de.spritbuch.app.TireMileage
import de.spritbuch.app.TireSeason
import de.spritbuch.app.TireSet
import de.spritbuch.app.TireWork
import de.spritbuch.app.Vehicle
import de.spritbuch.app.betterTiresFront
import de.spritbuch.app.lastTreadOf
import de.spritbuch.app.mountedSetId
import de.spritbuch.app.mountedSinceOf
import de.spritbuch.app.newId
import de.spritbuch.app.odometer
import de.spritbuch.app.stampVehicleParts
import de.spritbuch.app.wearing
import io.ktor.server.request.receive
import io.ktor.server.request.receiveStream
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Achse eines Radsatzes: Laufleistung, Alter, Profil. [tread]: mm je Position; [source]: „gemessen“, „eingelagert“ … */
@Serializable
data class AxleView(
    val km: Int, val incomplete: Boolean, val renewed: Long?, val wear: Double?, val remainingKm: Int?,
    val age: Double?, val ageLevel: Int, val tread: Map<String, Double>, val source: String?, val sourceDate: Long?,
)

@Serializable
data class StintView(val from: Long, val to: Long?, val km: Int)

/** Radsatz mit allem, was die Karte in der App zeigt (Rechnung aus `shared`). [wear]: mm je 1.000 Kilometer bzw. Meilen. */
@Serializable
data class TireSetView(
    val id: String, val label: String, val mounted: Boolean, val since: Long?,
    val km: Int, val seasonKm: Int?, val incomplete: Boolean, val renewed: Boolean, val wear: Double?,
    val limit: Double, val remainingKm: Int?, val betterFront: Boolean,
    val front: AxleView, val rear: AxleView, val stints: List<StintView>,
)

@Serializable
data class RenewForm(
    val setId: String, val front: Boolean, val rear: Boolean, val move: Boolean = false, val timestamp: Long, val odometer: Int = 0,
    val cost: Double = 0.0, val workshop: String = "", val brand: String = "", val model: String = "", val size: String = "",
    val dot: String = "", val tread: Map<String, Double> = emptyMap(),
)

@Serializable
data class MeasureForm(val setId: String, val timestamp: Long, val odometer: Int = 0, val tread: Map<String, Double>)

@Serializable
data class SwapForm(val setId: String, val odometer: Int = 0)

/** Erinnerung bzw. Fahrzeug, auf das sich „Erledigt“ bezieht. */
@Serializable
data class DoneForm(val id: String, val odometer: Int = 0)

@Serializable
data class Uploaded(val name: String)

/** Service-Einträge und Reifenarbeiten auf dem Bestand [data] eines Kontos; liefert jeweils, was zu speichern ist. */
class Workshop(private val data: SyncData) {
    /** Nächste Hauptuntersuchung, falls ein gespeicherter Eintrag sie neu festgelegt hat. */
    var huDue: Long? = null
        private set

    private fun vehicle(id: String): Vehicle = requireNotNull(data.vehicles.firstOrNull { it.id == id && !it.deleted }) { "Unbekanntes Fahrzeug." }
    private fun set(id: String): TireSet = requireNotNull(data.tireSets.firstOrNull { it.id == id && !it.deleted }) { "Unbekannter Radsatz." }
    private fun servicesOf(vehicleId: String) = data.services.filter { it.vehicleId == vehicleId && !it.deleted }

    /** Einträge samt erledigter Erinnerungen, Kilometerstand und nächster HU – wie beim Speichern in der App. */
    fun services(entries: List<ServiceEntry>, now: Long): SyncData {
        var state = data
        val touched = HashSet<String>()
        val vehicles = HashSet<String>()
        val saved = entries.map { e ->
            val set = state.tireSets.firstOrNull { it.id == e.tireSetId }
            val s = (if (set != null && !e.deleted) e.wearing(set, set.sizes()) else e).copy(updatedAt = now)
            if (!s.deleted) {
                val v = vehicle(s.vehicleId).let { v -> state.vehicles.first { it.id == v.id } }
                val refuelKm = state.refuels.filter { it.vehicleId == v.id && !it.deleted }.maxOfOrNull { it.odometer } ?: 0
                val fx = ServiceRules.after(
                    s, v, state.services.filter { it.vehicleId == v.id }, state.reminders.filter { it.vehicleId == v.id },
                    v.odometer(refuelKm), Texts.of("hu_title"), Texts.of("retorque_title"), now,
                )
                fx.huDue?.let { huDue = it }
                val ids = fx.reminders.map { it.id }.toSet()
                touched += ids
                fx.odometer?.let { vehicles += v.id }
                state = state.copy(
                    reminders = state.reminders.filter { it.id !in ids } + fx.reminders,
                    vehicles = state.vehicles.map { if (it.id == v.id && fx.odometer != null) changed(it, it.copy(manualOdometer = fx.odometer!!), now) else it },
                )
            }
            state = state.copy(services = state.services.filter { it.id != s.id } + s)
            s
        }
        return SyncData(
            services = saved, reminders = state.reminders.filter { it.id in touched }, vehicles = state.vehicles.filter { it.id in vehicles },
        )
    }

    private fun changed(old: Vehicle, new: Vehicle, now: Long) = stampVehicleParts(new, old, now).copy(updatedAt = now)

    private fun work(result: Pair<ServiceEntry, TireSet>, now: Long) =
        services(listOf(result.first), now).copy(tireSets = listOf(result.second.copy(updatedAt = now)))

    fun renew(f: RenewForm, now: Long): SyncData {
        require(f.front || f.rear) { Texts.of("tire_renew_pick_axle") }
        val s = set(f.setId)
        val moto = vehicle(s.vehicleId).vehicleType == "Motorrad"
        val axles = when {
            f.front && f.rear -> Texts.of(if (moto) "tire_renew_both_moto" else "tire_renew_both")
            f.front -> Texts.of(if (moto) "front_wheel" else "front_axle")
            else -> Texts.of(if (moto) "rear_wheel" else "rear_axle")
        }
        val r = TireWork.Renewal(f.front, f.rear, f.move && !moto, f.timestamp, f.odometer, f.cost, f.workshop, f.brand, f.model, f.size, f.dot, checked(f.tread, moto))
        return work(TireWork.renew(s, r, servicesOf(s.vehicleId), Texts.of("tire_renew_title", axles)), now)
    }

    fun swap(f: SwapForm, now: Long): SyncData {
        val s = set(f.setId)
        require(vehicle(s.vehicleId).vehicleType != "Motorrad") { "Beim Motorrad lassen sich die Räder nicht tauschen." }
        return work(TireWork.swap(s, servicesOf(s.vehicleId), f.odometer, Texts.of("tire_swap_title")), now)
    }

    fun measure(f: MeasureForm, now: Long): SyncData {
        val s = set(f.setId)
        val tread = checked(f.tread, vehicle(s.vehicleId).vehicleType == "Motorrad")
        require(tread.isNotEmpty()) { "Bitte mindestens einen Wert eintragen." }
        val mounted = mountedSetId(servicesOf(s.vehicleId)) == s.id
        return services(listOf(TireWork.measure(s, mounted, tread, f.timestamp, f.odometer, "Profiltiefe gemessen", s.sizes())), now)
    }

    private fun checked(tread: Map<String, Double>, moto: Boolean): Map<String, Double> {
        val keys = Options.tirePositionKeys(if (moto) "Motorrad" else "Auto")
        require(tread.all { it.key in keys && it.value in 0.0..20.0 }) { "Profiltiefe bitte in Millimetern angeben (0 bis 20)." }
        return tread
    }

    fun seasonDone(vehicleId: String, now: Long): SyncData {
        val v = vehicle(vehicleId)
        return SyncData(vehicles = listOf(changed(v, v.copy(tireSeasonDone = TireSeason.period(now).second), now)))
    }

    fun reminderDone(f: DoneForm, now: Long): SyncData {
        val r = requireNotNull(data.reminders.firstOrNull { it.id == f.id && !it.deleted }) { "Unbekannte Erinnerung." }
        val (entry, done) = ServiceRules.complete(r, data.reminders.filter { it.vehicleId == r.vehicleId && !it.deleted }, f.odometer, now)
        val saved = services(listOf(entry), now)
        return saved.copy(reminders = saved.reminders.filter { it.id != done.id } + done)
    }
}

fun Route.workshopApi(g: Garage) {
    /** Aktion auf dem Bestand ausführen und das Ergebnis speichern. */
    suspend fun io.ktor.server.application.ApplicationCall.work(message: String = "Gespeichert.", action: Workshop.(Long) -> SyncData) {
        val u = webUser(g)
        withContext(Dispatchers.IO) {
            g.records.save(u.id, Workshop(g.records.all(u.id)).action(System.currentTimeMillis()))
            g.nextcloud.changed(u.id)
        }
        respond(Message(true, message))
    }
    post("/tires/renew") { val f = call.receive<RenewForm>(); call.work { renew(f, it) } }
    post("/tires/swap") { val f = call.receive<SwapForm>(); call.work { swap(f, it) } }
    post("/tires/measure") { val f = call.receive<MeasureForm>(); call.work { measure(f, it) } }
    post("/tires/season-done") { val f = call.receive<DoneForm>(); call.work { seasonDone(f.id, it) } }
    post("/reminders/done") { val f = call.receive<DoneForm>(); call.work { reminderDone(f, it) } }

    // Beleg hochladen (Fotos verkleinert der Browser wie die App); der Name kommt danach in den Eintrag
    post("/attachments") {
        val u = call.webUser(g)
        val name = withContext(Dispatchers.IO) {
            val data = call.receiveStream().use { it.readNBytes(MAX_UPLOAD + 1) }
            require(data.size <= MAX_UPLOAD) { "Die Datei ist zu groß (höchstens ${MAX_UPLOAD / 1_000_000} MB)." }
            (newId() + "." + fileType(data)).also { g.files.write(u.id, SyncFiles.ATTACHMENTS, it, data) }
        }
        call.respond(Uploaded(name))
    }
}

private const val MAX_UPLOAD = 40_000_000

/** Nur was die App auch anzeigen kann, erkannt am Inhalt statt am Namen. */
private fun fileType(d: ByteArray): String {
    fun starts(vararg b: Int) = d.size > b.size && b.indices.all { d[it] == b[it].toByte() }
    return when {
        starts(0x25, 0x50, 0x44, 0x46) -> "pdf"
        starts(0xFF, 0xD8, 0xFF) -> "jpg"
        else -> throw IllegalArgumentException("Bitte ein Foto oder eine PDF-Datei wählen.")
    }
}

private fun TireSet.sizes(): String = when {
    sizeFront.isBlank() && sizeRear.isBlank() -> ""
    sizeRear.isBlank() || sizeRear == sizeFront -> sizeFront
    else -> Texts.of("sizes_front_rear", sizeFront, sizeRear)
}

private fun TireSet.label(): String {
    val tires = if (rearTire.isBlank() || rearTire == frontTire) frontTire else "$frontTire / $rearTire"
    return listOf(season, tires).filter { it.isNotBlank() }.joinToString(" – ").ifBlank { Texts.of("tire_set") }
}

fun tireViews(v: Vehicle, sets: List<TireSet>, services: List<ServiceEntry>, odometer: Int, now: Long): List<TireSetView> {
    val history = services.filter { it.category == "Reifen" }
    // Radwechsel können nach der letzten Betankung liegen – dann zählt deren Kilometerstand
    val km = maxOf(odometer, services.maxOfOrNull { it.odometer } ?: 0)
    val mounted = mountedSetId(history)
    return sets.map { set ->
        val m = TireMileage.compute(set.id, history, km)
        val tread = lastTreadOf(set, history)
        val limit = TireMileage.limitMm(set.season, v.vehicleType == "Motorrad")
        fun axle(key: String, a: TireMileage.Axle, dot: String): AxleView {
            val values = tread?.values.orEmpty().filterKeys { TireMileage.axleOf(it) == key }
            val source = values.keys.mapNotNull { tread?.sources?.get(it) }.maxByOrNull { it.ts }
            val age = TireAge.years(dot, now)
            return AxleView(
                a.km, a.incomplete, a.renewedTs, a.wearPer1000, m.remainingKm(key, limit), age, age?.let { TireAge.level(it) } ?: 0,
                values, source?.let { Texts.of(it.kind.name.lowercase() + "_lower") }, source?.ts,
            )
        }
        TireSetView(
            set.id, set.label(), set.id == mounted, mountedSinceOf(set, history), m.totalKm, m.currentKm, m.incomplete, m.renewed, m.wearPer1000,
            limit, m.remainingKm(null, limit), betterTiresFront(tread), axle(AXLE_FRONT, m.front, set.dotFront), axle(AXLE_REAR, m.rear, set.dotRear),
            m.stints.map { StintView(it.fromTs, it.toTs, it.km) },
        )
    }.sortedByDescending { it.mounted }
}

/** Hinweis „von O bis O“, solange der falsche Satz montiert und die Umrüstung nicht als erledigt markiert ist. */
fun tiresDue(v: Vehicle, sets: List<TireSet>, services: List<ServiceEntry>, now: Long): String? {
    if (v.archived || !Registration.isActive(v, now)) return null
    val due = TireSeason.decide(sets, mountedSetId(services), now)?.takeIf { it.period != v.tireSeasonDone } ?: return null
    return Texts.of(if (due.target == TireSeason.WINTER) "tires_due_winter" else "tires_due_summer")
}
