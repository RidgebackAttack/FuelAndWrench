package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripLogTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun tripFromObdReadings() {
        val v = Vehicle(id = "t1", name = "Kombi")
        val t = TripLog.build(v, 1_000, 2_000, TripKm.Span(153_900, 153_931, false), "A", "B", "Fahrer")!!
        assertEquals(31, t.distance)
        assertEquals("Fahrer", t.driver)
        assertEquals("A", t.startPlace)
        // Stillstand oder fehlende Zeit: keine Fahrt
        assertNull(TripLog.build(v, 1_000, 2_000, TripKm.Span(153_900, 153_900, false), "", "", ""))
        assertNull(TripLog.build(v, 2_000, 1_000, TripKm.Span(153_900, 153_931, false), "", "", ""))
        assertNull(TripLog.build(null, 1_000, 2_000, TripKm.Span(1, 5, false), "", "", ""))
    }

    @Test fun milesVehicleStoresMiles() {
        val v = Vehicle(id = "t2", name = "US", distanceUnit = "mi")
        val t = TripLog.build(v, 1_000, 2_000, TripKm.Span(16_093, 16_254, false), "", "", "")!!
        assertEquals(10_000, t.startKm)
        assertEquals(100, t.distance)
    }

    @Test fun tripsSyncBackupAndDeleteWithVehicle() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "t3", name = "Weg"))
        repo.saveTrip(Trip(id = "tr", vehicleId = "t3", startTime = 1, endTime = 2, startKm = 10, endKm = 20))
        assertEquals(1, repo.db.trips().forVehicle("t3").size)
        // Abgleich: neuere Fassung gewinnt wie bei allen Einträgen
        val (_, toWrite) = mergeRecords(
            repo.db.trips().getAllRaw(), listOf(Trip(id = "tr", vehicleId = "t3", driver = "Neu", updatedAt = now() + 10_000)),
            { it.id }, { it.updatedAt },
        )
        assertEquals("Neu", toWrite.single().driver)
        repo.deleteVehicle("t3")
        assertTrue(repo.db.trips().get("tr")!!.deleted)
    }

    @Test fun tabsCanBeHiddenButOverviewStays() {
        val p = Prefs(ctx)
        assertFalse("Fahrten standardmäßig aus", p.showsTab(Tabs.TRIPS))
        p.setTabShown(Tabs.COSTS, false)
        p.setTabShown(Tabs.OVERVIEW, false)
        assertFalse(p.showsTab(Tabs.COSTS))
        assertTrue(p.showsTab(Tabs.OVERVIEW))
        p.setTabShown(Tabs.COSTS, true)
        p.setTabShown(Tabs.TRIPS, true)
        assertTrue(p.showsTab(Tabs.COSTS) && p.showsTab(Tabs.TRIPS))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouteTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun polylineRoundTrip() {
        val pts = listOf(GeoPt(54.78431, 9.43961), GeoPt(54.79012, 9.42005), GeoPt(54.80177, 9.41023), GeoPt(-33.8688, 151.2093))
        val back = Route.decode(Route.encode(pts))
        assertEquals(pts.size, back.size)
        pts.zip(back).forEach { (a, b) -> assertEquals(a.lat, b.lat, 1e-5); assertEquals(a.lon, b.lon, 1e-5) }
    }

    @Test fun straightLineIsSimplified() {
        // 30 Punkte auf einer Geraden → nur Anfang und Ende bleiben; Knick bleibt erhalten
        val line = (0..29).map { GeoPt(54.0 + it * 0.001, 9.0) }
        assertEquals(2, Route.simplify(line).size)
        val bend = line + (1..10).map { GeoPt(54.029, 9.0 + it * 0.001) }
        assertEquals(3, Route.simplify(bend).size)
    }

    @Test fun saveLoadDelete() {
        Route.save(ctx, "trip-x", listOf(GeoPt(54.0, 9.0), GeoPt(54.01, 9.02), GeoPt(54.03, 9.0)))
        assertEquals(3, Route.load(ctx, "trip-x")!!.size)
        Route.delete(ctx, "trip-x")
        assertNull(Route.load(ctx, "trip-x"))
    }

    @Test fun durationAndAverage() {
        val v = Vehicle(id = "d", name = "x")
        val t = Trip(vehicleId = "d", startTime = 0, endTime = 41 * 60_000L, startKm = 100, endKm = 138)
        assertEquals("41 min · Ø 56 km/h", tripDuration(v, t))
        val long = t.copy(endTime = 72 * 60_000L)
        assertTrue(tripDuration(v, long).startsWith("1 h 12 min"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripMergeTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val min = 60_000L

    private fun setup(gapMin: Long): Pair<Trip, Trip> = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "m1", name = "Kombi"))
        val a = Trip(id = "a", vehicleId = "m1", startTime = 0, endTime = 3 * min, startKm = 100, endKm = 102,
            startPlace = "Start A", endPlace = "Ziel A", driver = "Martin", route = true)
        val b = Trip(id = "b", vehicleId = "m1", startTime = (3 + gapMin) * min, endTime = (3 + gapMin + 50) * min,
            startKm = 102, endKm = 155, startPlace = "Start B", endPlace = "Ziel B", driver = "Martin", route = true)
        Route.save(ctx, "a", listOf(GeoPt(54.0, 9.0), GeoPt(54.01, 9.01)))
        Route.save(ctx, "b", listOf(GeoPt(54.02, 9.02), GeoPt(54.2, 9.3)))
        repo.saveTrip(a); repo.saveTrip(b)
        repo.db.trips().get("a")!! to repo.db.trips().get("b")!!
    }

    @Test fun shortBreakIsMergedAutomatically() = runBlocking {
        val (_, b) = setup(16)
        val m = ctx.repo.autoMergeTrip(b, 30)
        assertTrue(m.id != "a" && m.id != "b")
        assertEquals(55, m.distance)
        assertEquals("Start A", m.startPlace)
        assertEquals("Ziel B", m.endPlace)
        assertEquals(16L, m.pauseMinutes)
        assertEquals(53L, m.driveMinutes)
        // Beide Strecken aneinandergesetzt (Punkte auf einer Geraden fallen bei der Vereinfachung weg)
        assertEquals(listOf(GeoPt(54.0, 9.0), GeoPt(54.2, 9.3)), Route.load(ctx, m.id)!!.let { listOf(it.first(), it.last()) })
        assertTrue(ctx.repo.db.trips().get("a")!!.deleted && ctx.repo.db.trips().get("b")!!.deleted)
        assertEquals(listOf(m.id), ctx.repo.db.trips().forVehicle("m1").map { it.id })
        assertTrue(tripDuration(Vehicle(id = "m1", name = "x"), m).startsWith("53 min driving · 16 min break · Ø 62"))
    }

    @Test fun longBreakOrSwitchedOffStaysSeparate() = runBlocking {
        val (_, b) = setup(45)
        assertEquals("b", ctx.repo.autoMergeTrip(b, 30).id)
        assertEquals("b", ctx.repo.autoMergeTrip(b, 0).id)
        // Von Hand geht es trotzdem
        val m = ctx.repo.mergeTrips(ctx.repo.previousTrip(b)!!, b)
        assertEquals(45L, m.pauseMinutes)
    }

    @Test fun splittingMovesRouteAndEngineValues() = runBlocking {
        val t0 = 1_800_000_000_000L
        fun track(from: Int, at: Long) = (0..10).map { GeoPt(54.0 + (from + it) * 0.01, 9.0 + (it % 2) * 0.01, t0 + (at + it) * min) }
        fun engine(at: Long) = EngineLog(mapOf(EngineValue.RPM to EngineCurve(listOf(listOf(Sample(t0 + at * min, 900), Sample(t0 + (at + 10) * min, 2100))))))
        val whole = Trip(id = "w", vehicleId = "m1", startTime = t0, endTime = t0 + 50 * min, startKm = 100, endKm = 120, startPlace = "A", endPlace = "C", route = true, pauseMs = 30 * min)
        Route.save(ctx, "w", track(0, 0) + track(10, 40), engine(0) + engine(40))
        ctx.repo.saveTrip(whole)
        val split = TripSplit.of(whole, Route.load(ctx, "w")!!)!!
        ctx.repo.splitTrip("w", split.at(split.pauses.single().from.t, "B"))
        val (first, second) = ctx.repo.db.trips().forVehicle("m1").sortedBy { it.startTime }
        assertEquals(listOf("A", "B", "B", "C"), listOf(first.startPlace, first.endPlace, second.startPlace, second.endPlace))
        assertEquals(listOf(t0 + 10 * min, t0 + 40 * min), listOf(first.endTime, second.startTime))
        assertEquals(listOf(first.endTime, second.startTime), listOf(Route.load(ctx, first.id)!!.last().t, Route.load(ctx, second.id)!!.first().t))
        assertEquals(listOf(engine(0), engine(40)), listOf(Route.engine(ctx, first.id), Route.engine(ctx, second.id)))
        assertTrue(ctx.repo.db.trips().get("w")!!.deleted && Route.files(ctx, "w").none { it.exists() })
        // Inzwischen auf einem anderen Gerät gelöscht oder schon aufgeteilt: nichts doppelt anlegen
        ctx.repo.splitTrip("w", split.at(split.range.first))
        assertEquals(2, ctx.repo.db.trips().forVehicle("m1").size)
        // Vereinen macht es rückgängig
        val m = ctx.repo.mergeTrips(first, second)
        assertEquals(listOf(whole.startKm, whole.endKm, whole.pauseMs), listOf(m.startKm, m.endKm, m.pauseMs))
        assertEquals(engine(0) + engine(40), Route.engine(ctx, m.id))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GpsPresetTest {
    @Test fun defaultIsPreviousBehaviour() {
        val p = Prefs(ApplicationProvider.getApplicationContext())
        assertEquals(100, p.tripGpsDist)
        assertEquals(5, p.tripGpsSec)
        assertFalse(p.tripGpsChargeExact)
        assertEquals(GpsPreset.BALANCED, GpsPreset.of(p.tripGpsDist, p.tripGpsSec))
    }

    @Test fun presetsAndCustom() {
        assertEquals(GpsPreset.EXACT, GpsPreset.of(50, 1))
        assertEquals(GpsPreset.SAVE, GpsPreset.of(100, 30))
        assertNull(GpsPreset.of(150, 20))
    }

    @Test fun chargingSwitchesToExact() {
        assertEquals(50 to 1, GpsPreset.effective(100, 30, charging = true, chargeExact = true))
        assertEquals(100 to 30, GpsPreset.effective(100, 30, charging = false, chargeExact = true))
        assertEquals(100 to 30, GpsPreset.effective(100, 30, charging = true, chargeExact = false))
    }

    @Test fun valuesAreClamped() {
        val p = Prefs(ApplicationProvider.getApplicationContext())
        p.tripGpsDist = 5; p.tripGpsSec = 999
        assertEquals(GpsPreset.DIST_MIN, p.tripGpsDist)
        assertEquals(GpsPreset.SEC_MAX, p.tripGpsSec)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RouteTimesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val t0 = 1_800_000_000_000L

    @Test fun timesRoundTrip() {
        val ts = listOf(t0, t0 + 5_000, t0 + 65_000, t0 + 3_600_000)
        assertEquals(ts, Route.decodeTimes(Route.encodeTimes(ts)))
    }

    @Test fun saveLoadWithTimes() {
        val pts = listOf(GeoPt(54.0, 9.0, t0), GeoPt(54.01, 9.02, t0 + 60_000), GeoPt(54.03, 9.0, t0 + 120_000))
        Route.save(ctx, "timed", pts)
        assertEquals("Linie und Uhrzeiten, keine Geschwindigkeit und keine Motorwerte", listOf(true, true, false, false), Route.files(ctx, "timed").map { it.isFile })
        assertEquals(pts, Route.load(ctx, "timed"))
        Route.delete(ctx, "timed")
        assertTrue(Route.files(ctx, "timed").none { it.exists() })
    }

    /** Gerade Straße: 50 km/h, dann 100 km/h, dann Halt. */
    private fun straight(): List<GeoPt> = (0..60).map { i ->
        GeoPt(54.0 + i * 0.001, 9.0, t0 + i * 5_000L, when { i < 20 -> 50; i < 50 -> 100; else -> 100 - (i - 50) * 10 })
    }

    @Test fun speedSurvivesSavingAndSimplifying() {
        val pts = straight()
        Route.save(ctx, "tempo", pts)
        val r = Route.load(ctx, "tempo")!!
        assertTrue("gleichmäßige Fahrt braucht kaum Punkte: ${r.size}", r.size in 4..12)
        assertEquals(100, r.maxOf { it.kmh!! })
        assertEquals(0, r.last().kmh)
        // An jedem ursprünglichen Punkt stimmt die abgelesene Geschwindigkeit auf 5 km/h
        for (p in pts) {
            val (a, b) = r.zipWithNext().first { (a, b) -> p.t in a.t..b.t }
            val v = a.kmh!! + (b.kmh!! - a.kmh!!) * (p.t - a.t).toDouble() / (b.t - a.t)
            assertEquals(p.kmh!!.toDouble(), v, 6.0)
        }
        Route.delete(ctx, "tempo")
        assertTrue(Route.files(ctx, "tempo").none { it.exists() })
    }

    @Test fun missingSpeedStaysUnknown() {
        val v = listOf(0, null, 87, 130, null)
        assertEquals(v, Route.decodeSpeeds(Route.encodeSpeeds(v)))
        // Datei passt nicht zur Linie: Strecke bleibt lesbar
        val pts = listOf(GeoPt(54.0, 9.0), GeoPt(54.01, 9.02))
        assertEquals(pts, Route.unpack(Route.encode(pts), null, Route.encodeSpeeds(v)))
    }

    @Test fun speedInRunningTripAndGpx() {
        val pts = straight()
        TripStore.save(ctx, TripStore.Saved(t0, "v1", t0, TripKm.Reading(100, t0), TripKm.Reading(107, t0 + 300_000), pts, ""))
        assertEquals(pts, TripStore.all(ctx).single().track)
        TripStore.clear(ctx, t0)
        val t = Trip(id = "g", vehicleId = "v", startTime = t0, endTime = t0 + 300_000, startKm = 100, endKm = 107)
        assertEquals(pts.map { it.kmh }, GpxImport.parse(Gpx.build(null, TripGroup(listOf(t), mapOf("g" to pts)))).map { it.kmh })
    }

    @Test fun oldRoutesWithoutTimesStillLoad() {
        Route.save(ctx, "old", listOf(GeoPt(54.0, 9.0), GeoPt(54.01, 9.02)))
        assertEquals(listOf(true, false, false, false), Route.files(ctx, "old").map { it.isFile })
        val pts = Route.load(ctx, "old")!!
        assertFalse(Route.timed(pts))
        // Zeiten gleichmäßig verteilt
        val w = Route.withTimes(pts, t0, t0 + 600_000)
        assertEquals(t0, w.first().t)
        assertEquals(t0 + 600_000, w.last().t)
    }

    @Test fun pausesAndPins() {
        val a = Trip(id = "a", vehicleId = "v", startTime = t0, endTime = t0 + 1_200_000, startKm = 100, endKm = 120)
        val b = Trip(id = "b", vehicleId = "v", startTime = t0 + 2_400_000, endTime = t0 + 3_600_000, startKm = 120, endKm = 140)
        val ra = listOf(GeoPt(54.0, 9.0, t0), GeoPt(54.05, 9.05, t0 + 60_000), GeoPt(54.06, 9.06, t0 + 660_000), GeoPt(54.1, 9.1, t0 + 720_000))
        val rb = (0..20).map { i -> GeoPt(54.1 + i * 0.005, 9.1 + i * 0.005, t0 + 2_400_000 + i * 60_000L) }
        val pins = TripGroup(listOf(b, a), mapOf("a" to ra, "b" to rb)).pins()
        assertEquals(TripPin.Kind.START, pins.first().kind)
        assertEquals(t0, pins.first().time)
        assertEquals(TripPin.Kind.END, pins.last().kind)
        assertEquals(t0 + 3_600_000, pins.last().time)
        // 10 min Lücke in Fahrt a, 20 min zwischen a und b
        assertEquals(listOf(600_000L, 1_200_000L), pins.filter { it.kind == TripPin.Kind.PAUSE }.map { it.pauseMs })
        val gpx = Gpx.build(null, TripGroup(listOf(a, b), mapOf("a" to ra, "b" to rb)))
        assertTrue(gpx.contains("<trkpt lat=\"54.000000\" lon=\"9.000000\"><time>"))
        assertEquals(2, Regex("<trk>").findAll(gpx).count())
        assertEquals(4, Regex("<wpt ").findAll(gpx).count())
    }

    @Test fun dawarichFormat() {
        assertEquals("https://dw.example.org", Dawarich.base(" dw.example.org/ "))
        assertEquals("http://10.0.0.2:3000", Dawarich.base("http://10.0.0.2:3000"))
        val f = Dawarich.feature(54.5, 9.25, 1_800_000_000_000L, 4f, 12.0, 13.9f)
        assertEquals("Feature", f.getString("type"))
        val c = f.getJSONObject("geometry").getJSONArray("coordinates")
        assertEquals(9.25, c.getDouble(0), 1e-9)
        assertEquals(54.5, c.getDouble(1), 1e-9)
        val p = f.getJSONObject("properties")
        assertEquals("2027-01-15T08:00:00Z", p.getString("timestamp"))
        assertEquals(4.0, p.getDouble("horizontal_accuracy"), 1e-9)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripStoreTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun rpmParse() {
        // 41 0C 1A F8 = 0x1AF8 / 4 = 1726 1/min
        assertEquals(1726, ObdParse.mode01("410C1AF8", 0x0C)?.let { ObdParse.rpm(it) })
        assertEquals(0, ObdParse.mode01("410C0000", 0x0C)?.let { ObdParse.rpm(it) })
        assertNull(ObdParse.mode01("NO DATA", 0x0C))
    }

    @Test fun engineStateSurvivesLostConnection() {
        fun on(rpm: Int?, before: Boolean, missing: Int = 0, lost: Boolean = false, moving: Boolean = false) =
            ObdDriveService.engineOn(rpm, before, missing, lost, moving)
        assertTrue(on(800, before = false))
        assertFalse("Drehzahl 0 beendet sofort", on(0, before = true, moving = true))
        assertTrue("eine Antwort darf fehlen", on(null, before = true, missing = 2))
        assertFalse("Steuergerät schweigt: Zündung aus", on(null, before = true, missing = 3, moving = true))
        assertTrue("Adapter weg, Auto fährt", on(null, before = true, missing = 30, lost = true, moving = true))
        assertFalse("Adapter weg, Auto steht", on(null, before = true, missing = 3, lost = true))
        assertFalse(on(null, before = false, missing = 3, lost = true, moving = true))
    }

    @Test fun saveLoadClear() {
        val t0 = 1_800_000_000_000L
        val pts = listOf(GeoPt(54.0, 9.0, t0), GeoPt(54.01, 9.01, t0 + 30_000))
        // Die Kennung bleibt, auch wenn sich der Beginn mit der richtiggestellten Uhr verschiebt
        val saved = TripStore.Saved(5, "v1", t0, TripKm.Reading(100, t0 + 2_000), TripKm.Reading(112, t0 + 600_000), pts, "Zuhause")
        TripStore.save(ctx, saved.copy(started = t0 - 86_400_000L))
        TripStore.save(ctx, saved)
        assertEquals(listOf(saved), TripStore.all(ctx))
        TripStore.clear(ctx, 5)
        // Adapter schwieg: nur die Strecke
        TripStore.save(ctx, saved.copy(first = null, last = null))
        assertEquals(listOf(saved.copy(first = null, last = null)), TripStore.all(ctx))
        TripStore.clear(ctx, 5)
        assertTrue(TripStore.all(ctx).isEmpty())
    }

    @Test fun tripsAreBackedUpSeparately() {
        val t0 = 1_800_000_000_000L
        fun stored(start: Long) = TripStore.Saved(start, "v1", start, TripKm.Reading(100, start), TripKm.Reading(107, start + 60_000), emptyList(), "")
        // Neue Fahrt beginnt, bevor die vorige gespeichert ist
        TripStore.save(ctx, stored(t0 + 600_000)); TripStore.save(ctx, stored(t0))
        assertEquals(listOf(t0, t0 + 600_000), TripStore.all(ctx).map { it.started })
        TripStore.clear(ctx, t0)
        assertEquals(listOf(t0 + 600_000), TripStore.all(ctx).map { it.started })
        TripStore.clear(ctx, t0 + 600_000)
        // Sicherung der Version 1.34 und eine beschädigte
        java.io.File(ctx.filesDir, "running_trip_$t0.json").writeText("""{"v":"v1","start":$t0,"a":100,"b":107,"at":${t0 + 60_000},"from":"","poly":"","times":""}""")
        java.io.File(ctx.filesDir, "running_trip_5.json").writeText("{")
        assertEquals(listOf(stored(t0)), TripStore.all(ctx))
        TripStore.clear(ctx, t0)
        assertTrue(TripStore.all(ctx).isEmpty())
    }

    @Test fun savedTripIsNotAddedTwice() {
        val t0 = 1_800_000_000_000L
        fun stored(start: Long) = TripStore.Saved(start, "v1", start, TripKm.Reading(100, start), TripKm.Reading(107, t0 + 700_000), emptyList(), "")
        val trip = Trip(id = "a", vehicleId = "v1", startTime = t0, endTime = t0 + 600_000, startKm = 100, endKm = 107)
        assertTrue("dieselbe Fahrt", TripStore.isKnown(stored(t0), listOf(trip)))
        assertTrue("an die vorige angehängt", TripStore.isKnown(stored(t0 + 300_000), listOf(trip)))
        assertTrue("gelöscht bleibt gelöscht", TripStore.isKnown(stored(t0), listOf(trip.copy(deleted = true))))
        assertTrue("Stand ohne Fahrt", TripStore.isKnown(stored(0), emptyList()))
        assertFalse("nächste Fahrt", TripStore.isKnown(stored(t0 + 600_000), listOf(trip)))
        assertFalse("anderes Fahrzeug", TripStore.isKnown(stored(t0), listOf(trip.copy(vehicleId = "v2"))))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GpxImportTest {
    private val gpx = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Dawarich" xmlns="http://www.topografix.com/GPX/1/1">
<trk><trkseg>
<trkpt lat="54.0" lon="9.0"><ele>10</ele><time>2026-12-18T10:00:00Z</time></trkpt>
<trkpt lat="54.01" lon="9.0"><time>2026-12-18T10:01:00.500Z</time></trkpt>
<trkpt lat="54.02" lon="9.0"><time>2026-12-18T11:01:00+01:00</time></trkpt>
<trkpt lat="54.5" lon="9.5"></trkpt>
<trkpt lat="54.20" lon="9.0"><time>2026-12-18T12:00:00Z</time></trkpt>
<trkpt lat="54.30" lon="9.0"><time>2026-12-18T12:05:00Z</time></trkpt>
</trkseg></trk></gpx>"""

    @Test fun parseSkipsPointsWithoutTime() {
        val pts = GpxImport.parse(gpx)
        assertEquals(5, pts.size)
        assertEquals(GpxImport.parseTime("2026-12-18T10:00:00Z"), pts.first().t)
        // Versatz +01:00 = 10:01 UTC, sortiert vor 10:01:00,5
        assertEquals(GpxImport.parseTime("2026-12-18T10:01:00Z"), pts[1].t)
        assertEquals(54.02, pts[1].lat, 1e-9)
    }

    @Test fun splitAtGaps() {
        val drafts = GpxImport.split(GpxImport.parse(gpx), gapMs = 10 * 60_000L, minKm = 1.0)
        assertEquals(2, drafts.size)
        assertEquals(GpxImport.parseTime("2026-12-18T12:00:00Z"), drafts[1].start)
        assertTrue(drafts[1].km > 10)
    }

    @Test fun suggestKmFromNeighbours() {
        val t0 = 1_800_000_000_000L
        val prev = Trip(id = "p", vehicleId = "v", startTime = t0, endTime = t0 + 1_000, startKm = 100, endKm = 120)
        val next = Trip(id = "n", vehicleId = "v", startTime = t0 + 10_000, endTime = t0 + 11_000, startKm = 151, endKm = 160)
        // Lücke 120 → 151 passt zur GPX-Länge 30 km: Ende = Beginn der nächsten Fahrt
        assertEquals(120 to 151, GpxImport.suggestKm(listOf(prev, next), t0 + 2_000, t0 + 9_000, 30, 0))
        // Passt nicht (z. B. weitere fehlende Fahrten): Start + Länge
        assertEquals(120 to 130, GpxImport.suggestKm(listOf(prev, next), t0 + 2_000, t0 + 9_000, 10, 0))
        // Keine Nachbarn: vom Kilometerstand des Fahrzeugs rückwärts
        assertEquals(990 to 1000, GpxImport.suggestKm(emptyList(), t0, t0 + 1, 10, 1000))
        // mehrere Fahrten in der Datei: erste Fahrt rechnet um alle folgenden zurück
        assertEquals(940 to 950, GpxImport.suggestKm(emptyList(), t0, t0 + 1, 10, 1000, rest = 60))
    }
}

class RouteSplitTest {
    private fun p(t: Long, lat: Double = 54.0) = GeoPt(lat, 9.0, t)

    @Test fun splitsAtPauses() {
        val m = 60_000L
        val pts = listOf(p(1 * m), p(2 * m, 54.01), p(10 * m, 54.01), p(11 * m, 54.02), p(30 * m, 54.03), p(31 * m, 54.04))
        val parts = Route.splitAtPauses(pts)
        org.junit.Assert.assertEquals(3, parts.size)
        // nächster Abschnitt beginnt am letzten Punkt vor der Pause – keine Lücke
        org.junit.Assert.assertEquals(parts[0].last(), parts[1].first())
    }

    @Test fun noTimesNoSplit() {
        val pts = listOf(GeoPt(54.0, 9.0), GeoPt(54.1, 9.0), GeoPt(54.2, 9.0))
        org.junit.Assert.assertEquals(listOf(pts), Route.splitAtPauses(pts))
    }
}
