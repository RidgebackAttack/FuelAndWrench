package de.spritbuch.garage

import de.spritbuch.app.GeoPt
import de.spritbuch.app.GpxImport
import de.spritbuch.app.Route as Track
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.Trip
import de.spritbuch.app.UnitChange
import de.spritbuch.app.Vehicle
import de.spritbuch.app.mergedTrip
import de.spritbuch.app.odometer
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.util.Base64
import kotlin.math.roundToInt

@Serializable
data class MergeForm(val id: String)

/** [data]: Dateiinhalt, Base64; [gap]: ab wie vielen Minuten Lücke eine neue Fahrt beginnt. */
@Serializable
data class GpxForm(val vehicleId: String, val data: String, val gap: Int = 10, val trips: List<GpxTrip> = emptyList())

/** Fahrt aus einer GPX-Datei: Vorschlag des Servers bzw. bestätigte Angaben; [start] und [end] kennzeichnen sie. */
@Serializable
data class GpxTrip(
    val start: Long, val end: Long, val distance: Int, val startKm: Int, val endKm: Int,
    val startPlace: String = "", val endPlace: String = "", val driver: String = "", /** Überschneidet sich mit einer vorhandenen Fahrt. */ val known: Boolean = false,
)

@Serializable
data class GpxTrips(val trips: List<GpxTrip>)

/** Streckendateien eines Kontos. */
class Tracks(private val files: FileStore, private val userId: String) {
    private fun file(name: String) = files.file(userId, SyncFiles.ROUTES, name)

    fun load(tripId: String): List<GeoPt> {
        val pts = file(SyncFiles.routeName(tripId)).takeIf { it.isFile }?.let { runCatching { Track.decode(it.readText().trim()) }.getOrNull() } ?: return emptyList()
        val times = file(SyncFiles.routeTimeName(tripId)).takeIf { it.isFile }?.let { runCatching { Track.decodeTimes(it.readText().trim()) }.getOrNull() }
        return if (times?.size == pts.size) pts.mapIndexed { i, p -> p.copy(t = times[i]) } else pts
    }

    fun save(tripId: String, points: List<GeoPt>) {
        val pts = Track.simplify(points)
        files.write(userId, SyncFiles.ROUTES, SyncFiles.routeName(tripId), Track.encode(pts).toByteArray())
        if (Track.timed(pts)) files.write(userId, SyncFiles.ROUTES, SyncFiles.routeTimeName(tripId), Track.encodeTimes(pts.map { it.t }).toByteArray())
    }

    fun delete(tripId: String) { file(SyncFiles.routeName(tripId)).delete(); file(SyncFiles.routeTimeName(tripId)).delete() }
}

/** Fahrt mit der zeitlich vorigen desselben Fahrzeugs vereinen; Strecken werden aneinandergesetzt. */
fun mergeWithPrevious(data: SyncData, tracks: Tracks, id: String, now: Long): SyncData {
    val second = requireNotNull(data.trips.firstOrNull { it.id == id && !it.deleted }) { "Diese Fahrt gibt es nicht mehr." }
    val first = requireNotNull(data.trips.filter { it.vehicleId == second.vehicleId && !it.deleted && it.id != id && it.startTime < second.startTime }.maxByOrNull { it.startTime }) {
        "Davor gibt es keine Fahrt."
    }
    val points = tracks.load(first.id) + tracks.load(second.id)
    val merged = mergedTrip(first, second, hasRoute = points.size >= 2).copy(updatedAt = now)
    if (merged.route) tracks.save(merged.id, points)
    return SyncData(trips = listOf(merged) + listOf(first, second).map { it.copy(deleted = true, updatedAt = now) })
}

/** GPX-Datei als Fahrten: Vorschlag je Fahrt und das Übernehmen der bestätigten. */
class GpxReader(private val data: SyncData, private val tracks: Tracks, f: GpxForm) {
    private val form = f
    private val v: Vehicle = Fleet(data).vehicle(f.vehicleId)
    private val trips = data.trips.filter { it.vehicleId == v.id && !it.deleted }
    private val drafts = try {
        GpxImport.split(GpxImport.parse(Base64.getDecoder().decode(f.data).decodeToString()), f.gap.coerceIn(10, 240) * 60_000L)
    } catch (e: org.xml.sax.SAXException) {
        throw IllegalArgumentException("Die Datei ist keine lesbare GPX-Datei.")
    }

    private fun GpxImport.Draft.distance() = (km / UnitChange.toKm(v.distanceUnit)).roundToInt()

    fun preview(): List<GpxTrip> {
        require(drafts.isNotEmpty()) { Texts.of("trip_import_none") }
        val km = v.odometer(data.refuels.filter { it.vehicleId == v.id && !it.deleted }.maxOfOrNull { it.odometer } ?: 0)
        val places = places()
        val known = trips.toMutableList()
        return drafts.mapIndexed { i, d ->
            // Strecke dieser und der folgenden Fahrten der Datei bis zur nächsten bekannten Fahrt
            val next = known.filter { it.startTime >= d.end }.minOfOrNull { it.startTime } ?: Long.MAX_VALUE
            val rest = drafts.drop(i).filter { it.start < next }.sumOf { it.distance() }
            val (a, b) = GpxImport.suggestKm(known, d.start, d.end, d.distance(), km, rest)
            known += Trip(vehicleId = v.id, startTime = d.start, endTime = d.end, startKm = a, endKm = b)
            GpxTrip(
                d.start, d.end, d.distance(), a, b, nearest(places, d.points.first()), nearest(places, d.points.last()),
                trips.maxByOrNull { it.startTime }?.driver.orEmpty(), known = trips.any { it.startTime < d.end && it.endTime > d.start },
            )
        }
    }

    fun take(now: Long): SyncData = SyncData(trips = form.trips.map { t ->
        val d = requireNotNull(drafts.firstOrNull { it.start == t.start && it.end == t.end }) { "Diese Fahrt steht nicht in der Datei." }
        require(t.endKm > t.startKm) { Texts.of("trip_import_km_order") }
        Trip(
            vehicleId = v.id, startTime = t.start, endTime = t.end, startKm = t.startKm, endKm = t.endKm, startPlace = t.startPlace.trim(),
            endPlace = t.endPlace.trim(), driver = t.driver.trim(), route = true, updatedAt = now,
        ).also { tracks.save(it.id, d.points) }
    })

    /** Orte aus den eigenen Fahrten; so braucht es keinen fremden Kartendienst. */
    private fun places(): List<Pair<GeoPt, String>> = data.trips.filter { !it.deleted && it.route }.sortedByDescending { it.startTime }.take(500).flatMap { t ->
        val pts = tracks.load(t.id)
        if (pts.isEmpty()) emptyList() else listOf(pts.first() to t.startPlace, pts.last() to t.endPlace).filter { it.second.isNotBlank() }
    }

    private fun nearest(places: List<Pair<GeoPt, String>>, p: GeoPt) =
        places.minByOrNull { Track.meters(it.first, p) }?.takeIf { Track.meters(it.first, p) <= 300 }?.second.orEmpty()
}

fun Route.tripApi(g: Garage) = route("/trips") {
    post("/merge") {
        val id = call.receive<MergeForm>().id
        val tracks = Tracks(g.files, call.webUser(g).id)
        var old = emptyList<String>()
        call.change(g, "Fahrten vereint.") { d, now -> mergeWithPrevious(d, tracks, id, now).also { x -> old = x.trips.filter { it.deleted }.map { it.id } } }
        withContext(Dispatchers.IO) { old.forEach(tracks::delete) }
    }
    post("/gpx/preview") {
        val u = call.webUser(g)
        val f = call.receive<GpxForm>()
        call.respond(withContext(Dispatchers.IO) { GpxTrips(GpxReader(g.records.all(u.id), Tracks(g.files, u.id), f).preview()) })
    }
    post("/gpx") {
        val f = call.receive<GpxForm>()
        val tracks = Tracks(g.files, call.webUser(g).id)
        call.change(g, if (f.trips.size == 1) "1 Fahrt übernommen." else "${f.trips.size} Fahrten übernommen.") { d, now -> GpxReader(d, tracks, f).take(now) }
    }
}
