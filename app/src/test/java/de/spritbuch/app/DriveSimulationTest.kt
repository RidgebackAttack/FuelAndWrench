package de.spritbuch.app

import de.spritbuch.app.DriveSimulation.Adapter
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ganze Fahrten im Festeinbau, gegen einen nachgebauten Adapter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class DriveSimulationTest {
    private lateinit var car: DriveSimulation

    @Before fun build() { car = DriveSimulation() }
    @After fun end() = car.end()

    /** Genau diese Fahrten (km), nicht mehr und nicht weniger. */
    private fun assertTrips(vararg km: Int, tolerance: Int = 1) {
        val trips = car.trips()
        assertTrue("erwartet ${km.toList()}, war ${trips.map { it.distance }}\n${car.log()}", trips.size == km.size && trips.zip(km.toList()).all { (t, k) -> abs(t.distance - k) <= tolerance })
    }

    @Test fun ordinaryTrips() {
        val start = car.now
        car.drive(30)
        car.trip(8)
        car.trip(5)
        assertTrips(8, 5)
        val (a, b) = car.trips()
        assertFalse(a.estimated || b.estimated)
        assertTrue("Beginn stimmt", abs(a.startTime - start - 30_000) < 10_000)
        assertTrue("schließt an", abs(a.endKm - b.startKm) <= 1)
        assertTrue(a.route)
    }

    @Test fun engineValuesBelongToTheTrip() {
        car.engine = true
        car.drive(300, 50)
        car.drive(30, 120)
        car.drive(300, 50)
        car.park()
        val t = car.trips().single()
        val e = Route.engine(car.ctx, t.id)
        assertEquals("Höchstdrehzahl", 3300, e[EngineValue.RPM]!!.max)
        assertEquals("ohne Lücke", 1, e[EngineValue.RPM]!!.sections.size)
        assertEquals(1900, e[EngineValue.RPM]!!.at(t.startTime + 120_000))
        assertTrue("80 °C nach etwa 350 s: ${e[EngineValue.COOLANT]?.warmAfter}", abs(e[EngineValue.COOLANT]!!.warmAfter!! - 350_000) < 20_000)
        assertEquals("Öl bleibt etwas kühler", 74, e[EngineValue.OIL]!!.max)
        assertEquals("Ladedruck folgt dem Gas", listOf(50, 190), listOf(e[EngineValue.BOOST]!!.at(t.startTime + 120_000), e[EngineValue.BOOST]!!.max))
        assertEquals("Raildruck in bar", listOf(1100, 1800), listOf(e[EngineValue.RAIL]!!.at(t.startTime + 120_000), e[EngineValue.RAIL]!!.max))
        assertEquals("Batterie", 1430, e[EngineValue.BATTERY]!!.at(t.startTime + 120_000))
        assertEquals("Ansaugluft", 18, e[EngineValue.INTAKE]!!.at(t.startTime + 120_000))
        assertEquals("Abgas folgt dem Gas", listOf(300, 510), listOf(e[EngineValue.EXHAUST]!!.at(t.startTime + 120_000), e[EngineValue.EXHAUST]!!.max))
        assertNull("nur eine Abgastemperatur", e[EngineValue.CATALYST])
    }

    /** Abgewählte Werte fragt die App nicht ab und zeichnet sie nicht auf; die Auswahl gilt schon während der Fahrt. */
    @Test fun unwantedValuesStayInTheVehicle() {
        ObdPrefs.setUnwanted(car.ctx, DriveSimulation.CAR, setOf(EngineValue.RPM, EngineValue.COOLANT, EngineValue.BOOST))
        car.engine = true
        car.drive(300, 50)
        assertEquals("Kühlmittel", 0, car.coolantReads)
        ObdPrefs.setUnwanted(car.ctx, DriveSimulation.CAR, setOf(EngineValue.RPM, EngineValue.BOOST))
        car.drive(300, 50)
        car.park()
        assertTrue("wieder gewählt", car.coolantReads > 0)
        val t = car.trips().single()
        assertEquals("Fahrt trotzdem erkannt", 8, t.distance)
        val e = Route.engine(car.ctx, t.id)
        assertEquals(DriveSimulation.WAYS.ways.keys - EngineValue.BOOST, e.curves.keys)
        assertTrue("erst ab der Wahl", e[EngineValue.COOLANT]!!.sections.first().first().t > t.startTime + 280_000)
    }

    @Test fun engineValuesSurviveAPowerCut() {
        Prefs(car.ctx).tripMergeMin = 60
        car.engine = true
        car.drive(200, 60)
        car.powerCut(600)
        car.drive(200, 60)
        car.park()
        val e = Route.engine(car.ctx, car.trips().single { !it.deleted }.id)
        assertEquals(2, e[EngineValue.RPM]!!.sections.size)
        assertTrue("kalt gestartet", e[EngineValue.COOLANT]!!.sections.first().first().value < 15)
    }

    /** Live-Kachel: erscheint mit dem Motor, zeigt gelesene Werte und verschwindet am Ende der Fahrt. */
    @Test fun liveTileFollowsTheEngine() {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        Prefs(car.ctx).liveStart = LiveTile.Start.AUTO
        car.drive(10)
        assertFalse(LiveTile.isShown.value)
        car.engine = true
        car.drive(200, 60)
        assertTrue(car.log(), LiveTile.isShown.value)
        val shown = overlays().single().contentDescription
        val (oil, water) = Regex("Öl (\\d+) °C, Kühlmittel (\\d+) °C").matchEntire(shown)?.groupValues?.drop(1)?.map(String::toDouble) ?: error("Kachel zeigt: $shown")
        assertTrue("Kühlmittel $water statt ${car.coolant}", abs(water - car.coolant) < 3)
        assertTrue("Öl $oil", abs(oil - (10 + (car.coolant - 10) * 0.8)) < 3)
        car.adapter = Adapter.GONE
        car.drive(40, 60)
        if (overlays().isNotEmpty()) assertFalse("alte Werte verschwinden", overlays().single().contentDescription.any(Char::isDigit))
        car.adapter = Adapter.OK
        car.drive(30, 60)
        car.park(90)
        assertFalse(LiveTile.isShown.value)
        assertTrue(overlays().isEmpty())
    }

    /** Mit dem Ausschalten der Zündung ist die Leseliste weg; danach kommen Öl und Ladedruck wieder, auch über eine träge Verbindung. */
    @Test fun oilAndBoostComeBackAfterAPause() {
        val shown = tileAfterPause { framesLate = true }
        assertTrue(shown(), Regex("Öl \\d+ °C, .*Ladedruck [\\d,]+ bar").containsMatchIn(shown()))
        assertTrue(car.log(), "erst in einem Stück angelegt" in car.log())
    }

    /** Kann der Adapter das nicht, schreibt die App mit, was das Fahrzeug antwortet, und versucht es weiter. */
    @Test fun missingListIsLoggedAndTriedAgain() {
        val shown = tileAfterPause { framesLate = true; sendsAtOnce = false }
        assertTrue(shown(), shown().startsWith("Öl –, Kühlmittel ") && "Ladedruck –" in shown())
        assertTrue(car.log(), Regex("keine Werte \\(1\\. Versuch\\): .*2C03F303  →  6C03F303 \\(\\d+ ms\\)").containsMatchIn(car.log()))
        car.dde.framesLate = false
        car.drive(30, 60)
        assertTrue(shown(), Regex("Öl \\d+ °C").containsMatchIn(shown()))
        assertTrue(car.log(), "BMW-Abfrage: klappt wieder nach" in car.log())
    }

    /** Fahrt, Pause mit ausgeschalteter Zündung, dann eine neue Fahrt unter den Umständen [then]; liefert, was die Live-Kachel zeigt. */
    private fun tileAfterPause(then: FakeDde.() -> Unit): () -> String {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        Prefs(car.ctx).run { liveStart = LiveTile.Start.AUTO; liveValues = setOf(LiveValue.OIL, LiveValue.COOLANT, LiveValue.BOOST).map { it.name }.toSet() }
        val shown = { overlays().single().contentDescription.toString() }
        car.engine = true
        car.drive(30, 60)
        assertTrue(shown(), Regex("Öl \\d+ °C").containsMatchIn(shown()))
        car.park(10)
        car.adapter = Adapter.SILENT
        car.drive(300)
        car.dde.ignitionOff()
        car.dde.then()
        car.adapter = Adapter.OK
        car.engine = true
        car.drive(40, 60)
        return shown
    }

    /** Nur mit sichtbarer Kachel liest die App die Temperaturen öfter; ohne Kachel und Aufzeichnung gar nicht. */
    @Test fun closedTileReadsLessOften() {
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        Prefs(car.ctx).liveStart = LiveTile.Start.AUTO
        fun readsIn(seconds: Int): Int { val before = car.coolantReads; car.drive(seconds, 60); return car.coolantReads - before }
        car.engine = true
        car.drive(30, 60)
        val open = readsIn(120)
        ObdDriveService.toggleLive(DriveSimulation.CAR)
        val closed = readsIn(120)
        assertTrue("offen alle 3 s: $open", open in 30..41)
        assertTrue("geschlossen alle 10 s: $closed", closed in 10..13)
        car.park()
        Prefs(car.ctx).tripRoute = false
        car.engine = true
        car.drive(30, 60)
        ObdDriveService.toggleLive(DriveSimulation.CAR)
        assertEquals("ohne Aufzeichnung keine Abfrage", 0, readsIn(60))
    }

    @Test fun ignitionWithoutDrivingIsNoTrip() {
        car.engine = true
        car.drive(120)
        car.park()
        assertTrips()
    }

    @Test fun trafficLightsDoNotSplit() {
        car.engine = true
        repeat(4) { car.drive(60, 50); car.drive(90) }
        car.park()
        assertTrips(3)
    }

    @Test fun silentAdapterIsReplacedByGps() {
        car.trip(5)
        car.adapter = Adapter.SILENT
        car.trip(12)
        car.drive(240)
        assertTrips(5, 12, tolerance = 2)
        assertTrue("als geschätzt markiert", car.trips()[1].estimated)
        // Der nächste echte Stand berichtigt die Schätzung
        car.adapter = Adapter.OK
        car.trip(6)
        assertTrips(5, 12, 6)
        assertTrue(car.trips().none { it.estimated })
        assertEquals(car.trips()[2].startKm, car.trips()[1].endKm)
    }

    @Test fun missingAdapterIsReplacedByGps() {
        car.adapter = Adapter.GONE
        car.drive(30)
        car.trip(10)
        car.drive(240)
        assertTrips(10, tolerance = 2)
    }

    @Test fun adapterLostOnTheWay() {
        car.engine = true
        car.drive(300, 60)
        car.adapter = Adapter.GONE
        car.drive(300, 60)
        car.adapter = Adapter.OK
        car.drive(300, 60)
        car.park()
        assertTrips(15)
        assertFalse(car.trips().single().estimated)
    }

    @Test fun adapterDiesOnTheWay() {
        car.engine = true
        car.drive(300, 60)
        car.adapter = Adapter.GONE
        car.drive(600, 60)
        car.park(240)
        assertEquals(15.0, car.trips().sumOf { it.distance }.toDouble(), 2.0)
    }

    @Test fun carWithoutReadableOdometer() {
        car.givesKm = false
        car.trip(9)
        assertTrips(9, tolerance = 2)
        assertTrue(car.trips().single().estimated)
    }

    @Test fun powerCutKeepsTheTrip() {
        car.engine = true
        car.drive(400, 60)
        car.powerCut(3_600)
        car.engine = false
        car.kmh = 0
        car.drive(30)
        assertEquals(1, car.trips().size)
        assertTrue("${car.trips()}", car.trips().single().distance in 5..7)
        car.trip(5)
        assertEquals("nichts doppelt", 2, car.trips().size)
    }

    @Test fun wrongClockIsCorrected() {
        // Das Headunit startet zwei Tage zurück; das GPS kennt die Zeit
        car.clockError = -2 * 86_400_000L
        val start = car.now
        car.trip(8)
        assertTrips(8)
        val t = car.trips().single()
        assertTrue("Beginn ${t.startTime - start} ms daneben", abs(t.startTime - start) < 10_000)
        assertTrue("Ende", abs(t.endTime - t.startTime - 490_000) < 40_000)
        assertTrue("Zeitstempel für den Abgleich", abs(t.updatedAt - car.now) < 120_000)
    }

    @Test fun clockJumpOnTheWay() {
        // Die Uhr springt unterwegs auf die richtige Zeit
        car.clockError = -3 * 3_600_000L
        car.engine = true
        car.drive(5)
        car.drive(200, 60)
        car.clockError = 0
        car.drive(200, 60)
        car.park()
        assertTrips(7)
        assertTrue(abs(car.trips().single().let { it.endTime - it.startTime } - 405_000) < 40_000)
    }
}
