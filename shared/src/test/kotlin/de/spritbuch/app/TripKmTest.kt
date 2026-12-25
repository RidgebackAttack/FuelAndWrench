package de.spritbuch.app

import de.spritbuch.app.TripKm.Reading
import de.spritbuch.app.TripKm.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TripKmTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    /** Gerade Strecke, ein Kilometer je Minute. */
    private fun track(km: Int) = (0..km).map { GeoPt(54.0 + it / 111.195, 9.0, t0 + it * min) }

    @Test fun readingsCountWhenComplete() {
        assertEquals(Span(100, 110, false), TripKm.span(Reading(100, t0), Reading(110, t0 + 10 * min), track(10), 100))
        // Letzte Lesung kurz vor dem Ziel: kein Anlass zu schätzen
        assertEquals(Span(100, 109, false), TripKm.span(Reading(100, t0), Reading(109, t0 + 9 * min), track(10), 100))
        assertNull(TripKm.span(Reading(100, t0), Reading(100, t0 + min), track(0), 100), "Zündung an, nicht gefahren")
        assertEquals(Span(100, 107, false), TripKm.span(Reading(100, t0), Reading(107, t0 + min), emptyList(), 100), "ohne Strecke")
    }

    @Test fun silentAdapterIsBridgedByGps() {
        assertEquals(Span(100, 112, true), TripKm.span(null, null, track(12), 100))
        assertNull(TripKm.span(null, null, track(12), 0), "kein Stand bekannt")
        assertNull(TripKm.span(null, null, emptyList(), 100))
        // Adapter fällt unterwegs aus
        assertEquals(Span(100, 112, true), TripKm.span(Reading(100, t0), Reading(104, t0 + 4 * min), track(12), 100))
        assertEquals(Span(100, 112, true), TripKm.span(Reading(100, t0), Reading(100, t0), track(12), 100), "nur eine Lesung")
        // Adapter kommt erst unterwegs dazu: Der Stand der vorigen Fahrt schließt an
        assertEquals(Span(100, 112, false), TripKm.span(Reading(105, t0 + 5 * min), Reading(112, t0 + 12 * min), track(12), 100))
        // … oder nicht, dann zählt die Strecke
        assertEquals(Span(200, 212, true), TripKm.span(Reading(205, t0 + 5 * min), Reading(212, t0 + 12 * min), track(12), 100))
    }

    private fun trip(a: Int, b: Int, nr: Int, estimated: Boolean = false) =
        Trip(id = "t$nr", vehicleId = "v", startTime = t0 + nr * 60 * min, endTime = t0 + nr * 60 * min + 30 * min, startKm = a, endKm = b, estimated = estimated)

    @Test fun nextReadingSettlesTheEstimate() {
        val trips = listOf(trip(100, 150, 1), trip(150, 170, 2, true), trip(170, 250, 3, true))
        assertEquals(listOf(150 to 171, 171 to 255), TripKm.settle(trips, 255, t0).map { it.startKm to it.endKm })
        assertEquals(listOf(false, false), TripKm.settle(trips, 255, t0).map { it.estimated })
        assertEquals(emptyList(), TripKm.settle(trips, 400, t0), "dazwischen fehlt eine Fahrt")
        assertEquals(emptyList(), TripKm.settle(trips, 150, t0))
        assertEquals(emptyList(), TripKm.settle(listOf(trip(100, 150, 1)), 160, t0))
        assertEquals(emptyList(), TripKm.settle(emptyList(), 160, t0))
    }

    @Test fun gapsBetweenTrips() {
        val trips = listOf(trip(180, 200, 3), trip(100, 150, 1), trip(151, 170, 2), trip(200, 230, 4).copy(deleted = true), trip(230, 240, 5))
        assertEquals(listOf(10, 30), TripKm.gaps(trips).map { it.distance })
        assertEquals("t2" to "t3", TripKm.gaps(trips).first().let { it.after.id to it.before.id })
    }
}
