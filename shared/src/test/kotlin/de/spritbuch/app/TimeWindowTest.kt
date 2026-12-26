package de.spritbuch.app

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TimeWindowTest {
    private val hour = TimeWindow(1_000_000, 4_600_000)

    @Test fun startsWithTheWholeTrip() {
        assertFalse(hour.zoomed)
        assertEquals(3_600_000, hour.span)
        assertEquals(hour, hour.zoom(0.5f, 0.3f))
        assertEquals(hour, hour.zoom(1f, 0.5f, 0.2f), "ganze Fahrt lässt sich nicht verschieben")
    }

    @Test fun keepsTheTimeUnderTheFingers() {
        val at = hour.from + hour.span / 4
        val near = hour.zoom(4f, 0.25f)
        assertEquals(900_000, near.span)
        assertTrue(abs(near.from + near.span / 4 - at) < 5)
        // Finger wandern um ein Zehntel nach rechts: Der Zeitpunkt wandert mit
        val moved = near.zoom(1f, 0.35f, 0.1f)
        assertEquals(near.span, moved.span)
        assertTrue(abs(moved.from + moved.span * 35 / 100 - at) < 5)
    }

    @Test fun staysInsideTheTrip() {
        val near = hour.zoom(6f, 0.5f)
        assertEquals(hour.first, near.zoom(1f, 0f, 20f).from)
        assertEquals(hour.last, near.zoom(1f, 0f, -20f).to)
        assertEquals(30_000, hour.zoom(10_000f, 0.5f).span)
        assertEquals(hour, near.whole)
        assertTrue(near.zoomed && near.from in near && hour.first !in near)
    }

    @Test fun shortTrips() {
        val blink = TimeWindow(0, 10_000)
        assertEquals(blink, blink.zoom(5f, 0.5f))
        assertTrue(blink.short && !hour.short)
        assertEquals(TimeWindow(7, 7), TimeWindow(7, 7).zoom(2f, 0.5f))
    }
}
