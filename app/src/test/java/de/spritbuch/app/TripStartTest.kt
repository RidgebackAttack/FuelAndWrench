package de.spritbuch.app

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fahrtbeginn im Parkhaus: alte Positionen dürfen nicht Startpunkt werden. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TripStartTest {
    private val start = 1_000_000_000L
    private val garage = GeoPt(54.7800, 9.4300, start - 3_600_000)
    /** Rund 9 km entfernt: ein Punkt vom Anfang der vorigen Fahrt. */
    private val earlier = GeoPt(54.7000, 9.4000)

    private fun at(p: GeoPt, seconds: Int) = p.copy(t = start + seconds * 1000L)

    @Test fun oldPositionAtStartIsDropped() {
        val exit = at(GeoPt(54.7815, 9.4310), 180)
        val next = at(GeoPt(54.7830, 9.4330), 190)
        val t = TripStart.track(listOf(at(earlier, 4), exit, next), start, garage)
        assertEquals(listOf(garage.copy(t = start), exit, next), t)
    }

    @Test fun normalStartStaysAsItIs() {
        val pts = listOf(at(GeoPt(54.7801, 9.4301), 3), at(GeoPt(54.7830, 9.4330), 20))
        assertEquals(pts, TripStart.track(pts, start, garage))
    }

    @Test fun lateGpsStartsAtParkingPlace() {
        // Erst nach zehn Minuten Empfang, 8 km weiter: Punkt ist möglich, die Linie beginnt am Abstellort
        val far = at(GeoPt(54.8500, 9.4500), 600)
        val t = TripStart.track(listOf(far), start, garage)
        assertEquals(listOf(garage.lat, far.lat), t.map { it.lat })
        assertEquals("fehlender Empfang ist keine Pause", emptyList<Pair<GeoPt, Long>>(), Route.pauses(t))
    }

    @Test fun wrongParkingPlaceChangesNothing() {
        val pts = listOf(at(earlier, 3), at(GeoPt(54.7010, 9.4010), 8))
        assertEquals(pts, TripStart.track(pts, start, garage))
        assertEquals(emptyList<GeoPt>(), TripStart.track(emptyList(), start, garage))
    }

    @Test fun recorderSkipsStoredPosition() {
        SystemClock.setCurrentTimeMillis(10_000_000)
        val r = RouteRecorder(ApplicationProvider.getApplicationContext<Context>())
        fun fix(lat: Double, ageS: Long) = Location("gps").apply {
            latitude = lat; longitude = 9.4; accuracy = 5f; time = start
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - ageS * 1_000_000_000
        }
        r.onLocationChanged(fix(54.70, 1200))
        assertTrue(r.peek().isEmpty())
        r.onLocationChanged(fix(54.78, 1))
        assertEquals(listOf(54.78), r.peek().map { it.lat })
        assertFalse(TripStart.ageMs(fix(54.0, 20)) < 20_000)
    }
}
