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
        val t = TripLog.build(v, 1_000, 2_000, 153_900, 153_931, "A", "B", "Fahrer")!!
        assertEquals(31, t.distance)
        assertEquals("Fahrer", t.driver)
        assertEquals("A", t.startPlace)
        // Stillstand oder fehlende Zeit: keine Fahrt
        assertNull(TripLog.build(v, 1_000, 2_000, 153_900, 153_900, "", "", ""))
        assertNull(TripLog.build(v, 2_000, 1_000, 153_900, 153_931, "", "", ""))
        assertNull(TripLog.build(null, 1_000, 2_000, 1, 5, "", "", ""))
    }

    @Test fun milesVehicleStoresMiles() {
        val v = Vehicle(id = "t2", name = "US", distanceUnit = "mi")
        val t = TripLog.build(v, 1_000, 2_000, 16_093, 16_254, "", "", "")!!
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
