package de.spritbuch.garage

import de.spritbuch.app.EngineCurve
import de.spritbuch.app.EngineLog
import de.spritbuch.app.EngineRecorder
import de.spritbuch.app.EngineValue
import de.spritbuch.app.GeoPt
import de.spritbuch.app.Sample
import de.spritbuch.app.SyncData
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import java.time.Instant
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TripApiTest {
    private val files = FileStore(kotlin.io.path.createTempDirectory("t").toFile())
    private val tracks = Tracks(files, "u")
    private val t0 = Instant.parse("2026-06-01T08:00:00Z").toEpochMilli()
    private val min = 60_000L
    private val base = SyncData(vehicles = listOf(Vehicle(id = "v", manualOdometer = 5000)))
    private fun line(from: Double, start: Long) = (0..20).map { GeoPt(54.0 + from + it * 0.01, 9.0, start + it * min) }

    @Test
    fun mergeJoinsTracksAndCountsThePause() {
        val a = Trip(id = "a", vehicleId = "v", startTime = t0, endTime = t0 + 20 * min, startKm = 100, endKm = 120, startPlace = "A", endPlace = "B", route = true)
        val b = Trip(id = "b", vehicleId = "v", startTime = t0 + 30 * min, endTime = t0 + 50 * min, startKm = 120, endKm = 140, startPlace = "B", endPlace = "C", route = true)
        fun engine(rpm: Int, from: Long) = EngineLog(mapOf(EngineValue.RPM to EngineCurve(listOf(listOf(Sample(from, rpm), Sample(from + min, rpm))))))
        tracks.save("a", line(0.0, a.startTime), engine(1500, a.startTime)); tracks.save("b", line(0.2, b.startTime), engine(2500, b.startTime))
        val x = mergeWithPrevious(base.copy(trips = listOf(b, a)), tracks, "b", 9)
        val m = x.trips.single { !it.deleted }
        assertEquals(listOf("A", "C", 100, 140, 10 * min), listOf(m.startPlace, m.endPlace, m.startKm, m.endKm, m.pauseMs))
        assertEquals(setOf("a", "b"), x.trips.filter { it.deleted }.map { it.id }.toSet())
        assertEquals(b.endTime, tracks.load(m.id).last().t)
        assertEquals(engine(1500, a.startTime) + engine(2500, b.startTime), tracks.engine(m.id))
        assertFailsWith<IllegalArgumentException> { mergeWithPrevious(base.copy(trips = listOf(a)), tracks, "a", 9) }
    }

    @Test
    fun speedStaysWithTheTrack() {
        tracks.save("t", (0..20).map { GeoPt(54.0 + it * 0.001, 9.0, t0 + it * 5_000L, if (it < 10) 50 else 100) })
        val p = tracks.load("t")
        assertEquals(listOf(50, 100), listOf(p.first().kmh, p.last().kmh))
        val out = de.spritbuch.garage.export.Plain.gpx(listOf(Trip(id = "t", startTime = t0) to p))
        assertEquals(p.map { it.kmh }, de.spritbuch.app.GpxImport.parse(out).map { it.kmh })
        tracks.delete("t")
        assertEquals(emptyList(), tracks.load("t"))
    }

    @Test
    fun trackForTheMap() {
        // Je 100 m bei 50 km/h, nach dem zehnten Punkt eine Minute Halt, später zehn Minuten Pause
        val pts = (0..40).map { GeoPt(54.0 + it * 0.0009, 9.0, t0 + it * 7_200L + (if (it > 10) min else 0) + if (it > 30) 10 * min else 0, 50) }
        val v = TrackView.of(pts)
        assertEquals(listOf(2, 1), listOf(v.parts.size, v.pauses.size))
        assertEquals(listOf(54.0, 9.0), v.parts.first().first())
        val s = v.speed!!
        assertTrue(s.runs.all { it.level in s.colors.indices && it.path.size == it.times.size })
        assertEquals(listOf(pts.first().t, pts.last().t), listOf(s.runs.first().times.first(), s.runs.last().times.last()))
        assertEquals("Halt 45 s", s.stops.single().text)
        assertEquals("Stillstand 45 s · 1×", s.standing)
        assertEquals(null, TrackView.of(pts.map { GeoPt(it.lat, it.lon) }).speed)
        assertEquals(emptyList(), v.engine)
    }

    @Test
    fun engineValuesBelowTheMap() {
        val pts = (0..40).map { GeoPt(54.0 + it * 0.0009, 9.0, t0 + it * 7_200L, 50) }
        val e = EngineRecorder().apply {
            for (s in 0L..290) {
                add(EngineValue.RPM, s * 1000, if (s == 100L) 4150 else 2000)
                add(EngineValue.BOOST, s * 1000, if (s == 100L) 188 else 50)
                if (s % 10 != 0L) continue
                add(EngineValue.COOLANT, s * 1000, 20 + (s / 4).toInt())
                add(EngineValue.OIL, s * 1000, 20 + (s / 5).toInt())
                add(EngineValue.BATTERY, s * 1000, if (s == 0L) 1190 else 1430)
            }
        }.log { t0 + it }
        val (rpm, boost, coolant, oil, battery) = TrackView.of(pts, e).engine
        assertEquals(listOf("boost", "Ladedruck", "bar", 100, 2, listOf(0, 50)), listOf(boost.key, boost.name, boost.unit, boost.divisor, boost.digits, boost.axis))
        assertEquals(listOf("Höchstwert 1,88 bar", "Ø 0,50 bar"), boost.facts)
        assertEquals(listOf("Batterie", "Tiefstwert 11,9 V", "Ø 14,3 V"), listOf(battery.name) + battery.facts)
        assertEquals(listOf("Drehzahl", "U/min", "Höchstwert 4.150 U/min"), listOf(rpm.name, rpm.unit, rpm.facts.first()))
        assertEquals(listOf("Kühlmittel", "°C", "80 °C nach 4 min"), listOf(coolant.name, coolant.unit, coolant.facts.last()))
        assertEquals(listOf("Öl", "°C", "Höchstwert 78 °C"), listOf(oil.name, oil.unit, oil.facts.single()))
        assertEquals(true, rpm.sections.flatten().all { it[0] in pts.first().t..pts.last().t })
    }

    private fun gpx(points: List<GeoPt>) = Base64.getEncoder().encodeToString(
        ("<?xml version=\"1.0\"?><gpx xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>" +
            points.joinToString("") { """<trkpt lat="${it.lat}" lon="${it.lon}"><time>${Instant.ofEpochMilli(it.t)}</time></trkpt>""" } + "</trkseg></trk></gpx>").toByteArray(),
    )

    @Test
    fun gpxBecomesTripsWithSuggestedKilometers() {
        val old = Trip(id = "o", vehicleId = "v", startTime = t0 - 90 * min, endTime = t0 - 60 * min, startKm = 4000, endKm = 4100, startPlace = "Werkstatt", endPlace = "Zuhause", route = true, driver = "Anna")
        tracks.save("o", listOf(GeoPt(53.0, 9.0, old.startTime), GeoPt(54.0, 9.0, old.endTime)))
        val d = base.copy(trips = listOf(old))
        val form = GpxForm("v", gpx(line(0.0, t0) + line(0.2, t0 + 60 * min)))
        val p = GpxReader(d, tracks, form).preview()
        assertEquals(2, p.size)
        assertEquals(listOf(4100, 4122), listOf(p[0].startKm, p[0].endKm))
        assertEquals(4122, p[1].startKm)
        assertEquals("Zuhause" to "Anna", p[0].startPlace to p[0].driver)
        val saved = GpxReader(d, tracks, form.copy(trips = p.take(1))).take(9).trips.single()
        assertTrue(saved.route && tracks.load(saved.id).size >= 2)
        assertFailsWith<IllegalArgumentException> { GpxReader(d, tracks, form.copy(data = Base64.getEncoder().encodeToString("kein xml".toByteArray()))) }
        // Fremde Inhalte werden nicht nachgeladen
        val evil = "<!DOCTYPE g [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><gpx><trk>&x;</trk></gpx>"
        assertFailsWith<IllegalArgumentException> { GpxReader(d, tracks, form.copy(data = Base64.getEncoder().encodeToString(evil.toByteArray()))) }
    }
}
