package de.spritbuch.garage

import de.spritbuch.app.EngineCurve
import de.spritbuch.app.EngineLog
import de.spritbuch.app.EngineValue
import de.spritbuch.app.GeoPt
import de.spritbuch.app.GpxImport
import de.spritbuch.app.Route as Track
import de.spritbuch.app.RouteSpeed
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.Trip
import de.spritbuch.app.TripSplit
import de.spritbuch.app.UnitChange
import de.spritbuch.app.Vehicle
import de.spritbuch.app.mergedTrip
import de.spritbuch.app.odometer
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import java.util.Base64
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class MergeForm(val id: String)

/** Fahrt [id] am Zeitpunkt [at] aufteilen; [place] = Ort dort. */
@Serializable
data class SplitForm(val id: String, val at: Long, val place: String = "")

/** Vorlage zum Aufteilen einer Fahrt, siehe [TripSplit]; getrennt wird zwischen [from] und [to]. */
@Serializable
data class SplitView(val from: Long, val to: Long, val points: List<Point>, val rests: List<Rest>, val places: List<Place>) {
    /** Punkt der Strecke mit dem Kilometerstand dort. */
    @Serializable
    data class Point(val at: LatLon, val t: Long, val km: Double)

    @Serializable
    data class Rest(val from: Long, val to: Long, val pause: Boolean)

    /** Bekannter Ort. */
    @Serializable
    data class Place(val at: LatLon, val name: String)

    companion object {
        fun of(split: TripSplit, places: KnownPlaces) = SplitView(
            split.range.first, split.range.last,
            split.points.zip(split.odometer) { p, km -> Point(p.latLon(), p.t, (km * 1000).roundToLong() / 1000.0) },
            split.rests.map { Rest(it.from.t, it.to.t, it.isPause) },
            places.all.distinctBy { it.second }.map { (p, name) -> Place(p.latLon(), name) },
        )
    }
}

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

/** Strecke für Karte und Verlauf im Fahrtenbuch, an Pausen geteilt; [LatLon] = Breite und Länge, [engine] = Motorwerte. */
@Serializable
data class TrackView(val parts: List<List<LatLon>>, val pauses: List<Pause>, val speed: Speed?, val engine: List<Curve> = emptyList()) {
    @Serializable
    data class Pause(val at: LatLon, val ms: Long)

    /** Punkt des Verlaufs. */
    @Serializable
    data class Point(val at: LatLon, val t: Long, val kmh: Int)

    @Serializable
    data class Stop(val from: Long, val to: Long, val path: List<LatLon>, val stopAndGo: Boolean, val labelled: Boolean, val text: String)

    /** Stück der Strecke in einer Farbe ([level] = Stelle in [Speed.colors]) mit den Zeitpunkten seiner Punkte. */
    @Serializable
    data class Run(val level: Int, val path: List<LatLon>, val times: List<Long>)

    /** Siehe [RouteSpeed]. */
    @Serializable
    data class Speed(
        val measured: Boolean, val max: Int, val low: Int, val high: Int, val colors: List<String>, val runs: List<Run>,
        val sections: List<List<Point>>, val stops: List<Stop>, val standing: String?,
    )

    /** Motorwert über die Fahrt, siehe [EngineValue]; [sections] aus Zeitpunkt und Wert, [facts] = Kennwerte als Text, [axis] = mindestens gezeigter Bereich. */
    @Serializable
    data class Curve(
        val key: String, val name: String, val unit: String, val divisor: Int, val digits: Int, val axis: List<Int>,
        val sections: List<List<List<Long>>>, val facts: List<String>,
    )

    companion object {
        fun of(points: List<GeoPt>, engine: EngineLog = EngineLog()): TrackView {
            val speed = RouteSpeed.of(points)
            return TrackView(
                Track.splitAtPauses(points).map { part -> part.map { it.latLon() } },
                Track.pauses(points).map { (p, ms) -> Pause(p.latLon(), ms) },
                speed?.let(::speed),
                speed?.let { s -> curves(engine, s.points.first().t, s.points.last().t) }.orEmpty(),
            )
        }

        private fun speed(s: RouteSpeed) = Speed(
            s.measured, s.max, s.scale.first, s.scale.last, RouteSpeed.COLORS.map { "#%06x".format(it) },
            s.runs.map { run -> Run(run.level, run.points.map { it.latLon() }, run.points.map { it.t }) },
            s.sections.map { part -> part.map { Point(it.latLon(), it.t, it.kmh ?: 0) } },
            s.stops.map { Stop(it.from, it.to, it.path.map { p -> p.latLon() }, it.stopAndGo, it.labelled, text(it)) },
            if (s.stops.isEmpty()) null else Texts.of("speed_standing", RouteSpeed.duration(s.standing), s.stops.sumOf { it.count }),
        )

        private fun curves(e: EngineLog, from: Long, to: Long): List<Curve> = EngineValue.entries.mapNotNull { value ->
            val curve = e[value]?.between(from, to)?.takeIf { it.sections.isNotEmpty() } ?: return@mapNotNull null
            val unit = value.unit ?: Texts.of("curve_rpm_unit")
            fun text(v: Int) = "${value.number(v, Locale.GERMAN)} $unit"
            val facts = listOfNotNull(
                if (value.lowest) Texts.of("curve_min", text(curve.min)) else Texts.of("curve_max", text(curve.max)),
                if (value.warmsUp) e[value]?.warmAfter?.let { Texts.of("curve_warm", EngineCurve.WARM, RouteSpeed.duration(it)) } else "Ø " + text(curve.mean),
            )
            Curve(
                value.key, Texts.of("curve_" + value.name.lowercase()), unit, value.divisor, value.digits, value.axis.let { listOf(it.first, it.last) },
                curve.sections.map { part -> part.map { listOf(it.t, it.value.toLong()) } }, facts,
            )
        }

        private fun text(s: RouteSpeed.Stop) = Texts.of(if (s.stopAndGo) "speed_stop_go" else "speed_stop", RouteSpeed.duration(s.to - s.from))
    }
}

typealias LatLon = List<Double>

private fun GeoPt.latLon(): LatLon = listOf(lat, lon).map { (it * 1e6).roundToLong() / 1e6 }

/** Streckendateien eines Kontos. */
class Tracks(private val files: FileStore, private val userId: String) {
    private fun files(tripId: String) = SyncFiles.routeNames(tripId).map { files.file(userId, SyncFiles.ROUTES, it) }

    fun load(tripId: String): List<GeoPt> {
        val (line, times, speeds) = files(tripId).map { f -> f.takeIf { it.isFile }?.readText() }
        return line?.let { runCatching { Track.unpack(it, times, speeds) }.getOrNull() }.orEmpty()
    }

    fun engine(tripId: String) = EngineLog.decode(files.file(userId, SyncFiles.ROUTES, SyncFiles.routeEngineName(tripId)).takeIf { it.isFile }?.readText())

    fun save(tripId: String, points: List<GeoPt>, engine: EngineLog = EngineLog()) {
        val text = Track.pack(Track.simplify(points))
        SyncFiles.routeNames(tripId).zip(listOf(text.line, text.times, text.speeds, engine.encode())).forEach { (name, s) ->
            if (s != null) files.write(userId, SyncFiles.ROUTES, name, s.toByteArray())
        }
    }

    fun delete(tripId: String) = files(tripId).forEach { it.delete() }
}

/** Orte aus den eigenen Fahrten, die neuesten zuerst; so braucht es keinen fremden Kartendienst. */
class KnownPlaces(trips: List<Trip>, tracks: Tracks) {
    val all: List<Pair<GeoPt, String>> = trips.filter { !it.deleted && it.route }.sortedByDescending { it.startTime }.take(500).flatMap { t ->
        val pts = tracks.load(t.id)
        if (pts.isEmpty()) emptyList() else listOf(pts.first() to t.startPlace, pts.last() to t.endPlace).filter { it.second.isNotBlank() }
    }

    fun nearest(p: GeoPt): String = all.minByOrNull { Track.meters(it.first, p) }?.takeIf { Track.meters(it.first, p) <= 300 }?.second.orEmpty()
}

private fun SyncData.trip(id: String): Trip = requireNotNull(trips.firstOrNull { it.id == id && !it.deleted }) { "Diese Fahrt gibt es nicht mehr." }

/** Aufteilen vorbereiten; Fehler, wenn es bei dieser Fahrt nicht geht. */
fun splitOf(data: SyncData, tracks: Tracks, id: String): TripSplit =
    requireNotNull(TripSplit.of(data.trip(id), tracks.load(id))) { "Diese Fahrt lässt sich nicht aufteilen: Sie ist zu kurz, oder zu ihrer Strecke fehlen die Uhrzeiten." }

/** Fahrt aufteilen; Strecke und Motorwerte gehen an die jeweilige neue Fahrt. */
fun splitTrip(data: SyncData, tracks: Tracks, f: SplitForm, now: Long): SyncData {
    val parts = splitOf(data, tracks, f.id).at(f.at, f.place.trim())
    val engine = tracks.engine(f.id)
    val new = listOf(parts.first, parts.second).onEach { tracks.save(it.trip.id, it.track, it.engine(engine)) }
    return SyncData(trips = new.map { it.trip.copy(updatedAt = now) } + data.trip(f.id).copy(deleted = true, updatedAt = now))
}

/** Fahrt mit der zeitlich vorigen desselben Fahrzeugs vereinen; Strecken werden aneinandergesetzt. */
fun mergeWithPrevious(data: SyncData, tracks: Tracks, id: String, now: Long): SyncData {
    val second = data.trip(id)
    val first = requireNotNull(data.trips.filter { it.vehicleId == second.vehicleId && !it.deleted && it.id != id && it.startTime < second.startTime }.maxByOrNull { it.startTime }) {
        "Davor gibt es keine Fahrt."
    }
    val points = tracks.load(first.id) + tracks.load(second.id)
    val merged = mergedTrip(first, second, hasRoute = points.size >= 2).copy(updatedAt = now)
    if (merged.route) tracks.save(merged.id, points, tracks.engine(first.id) + tracks.engine(second.id))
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
        val places = KnownPlaces(data.trips, tracks)
        val known = trips.toMutableList()
        return drafts.mapIndexed { i, d ->
            // Strecke dieser und der folgenden Fahrten der Datei bis zur nächsten bekannten Fahrt
            val next = known.filter { it.startTime >= d.end }.minOfOrNull { it.startTime } ?: Long.MAX_VALUE
            val rest = drafts.drop(i).filter { it.start < next }.sumOf { it.distance() }
            val (a, b) = GpxImport.suggestKm(known, d.start, d.end, d.distance(), km, rest)
            known += Trip(vehicleId = v.id, startTime = d.start, endTime = d.end, startKm = a, endKm = b)
            GpxTrip(
                d.start, d.end, d.distance(), a, b, places.nearest(d.points.first()), places.nearest(d.points.last()),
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
}

fun Route.tripApi(g: Garage) = route("/trips") {
    /** Fahrten durch andere ersetzen; die Strecken der bisherigen verschwinden danach. */
    suspend fun ApplicationCall.replace(message: String, action: (SyncData, Tracks, Long) -> SyncData) {
        val tracks = Tracks(g.files, webUser().id)
        var old = emptyList<String>()
        change(g, message) { d, now -> action(d, tracks, now).also { x -> old = x.trips.filter { it.deleted }.map { it.id } } }
        withContext(Dispatchers.IO) { old.forEach(tracks::delete) }
    }

    get("/{id}/track") {
        val tracks = Tracks(g.files, call.webUser().id)
        val view = withContext(Dispatchers.IO) {
            val id = call.parameters["id"].orEmpty()
            val points = tracks.load(id)
            require(points.size >= 2) { "Strecke nicht lesbar." }
            TrackView.of(points, tracks.engine(id))
        }
        call.respond(view)
    }
    post("/merge") {
        val id = call.receive<MergeForm>().id
        call.replace("Fahrten vereint.") { d, tracks, now -> mergeWithPrevious(d, tracks, id, now) }
    }
    get("/{id}/split") {
        val u = call.webUser()
        val tracks = Tracks(g.files, u.id)
        call.respond(withContext(Dispatchers.IO) {
            val data = g.records.all(u.id)
            SplitView.of(splitOf(data, tracks, call.parameters["id"].orEmpty()), KnownPlaces(data.trips, tracks))
        })
    }
    post("/split") {
        val f = call.receive<SplitForm>()
        call.replace("Fahrt aufgeteilt.") { d, tracks, now -> splitTrip(d, tracks, f, now) }
    }
    post("/gpx/preview") {
        val u = call.webUser()
        val f = call.receive<GpxForm>()
        call.respond(withContext(Dispatchers.IO) { GpxTrips(GpxReader(g.records.all(u.id), Tracks(g.files, u.id), f).preview()) })
    }
    post("/gpx") {
        val f = call.receive<GpxForm>()
        val tracks = Tracks(g.files, call.webUser().id)
        call.change(g, if (f.trips.size == 1) "1 Fahrt übernommen." else "${f.trips.size} Fahrten übernommen.") { d, now -> GpxReader(d, tracks, f).take(now) }
    }
}
