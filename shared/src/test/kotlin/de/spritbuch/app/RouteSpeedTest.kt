package de.spritbuch.app

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RouteSpeedTest {
    private val t0 = 1_800_000_000_000L

    /** Gerade Strecke mit einem Punkt je 100 m; [stands]: Standzeit (s) vor dem Punkt mit dieser Nummer. */
    private fun track(speeds: List<Int>, stands: Map<Int, Int> = emptyMap()): List<GeoPt> {
        var t = t0
        return speeds.mapIndexed { i, v ->
            if (i > 0) t += (100 / ((v + speeds[i - 1]) / 2.0).coerceAtLeast(5.0) * 3600).toLong() + (stands[i] ?: 0) * 1000L
            GeoPt(54.0 + i * 100 / 111_195.0, 9.0, t, v)
        }
    }

    private fun levels(s: RouteSpeed) = s.runs.map { it.level }

    @Test fun colorsFollowTheTrip() {
        val last = RouteSpeed.COLORS.lastIndex
        for (speeds in listOf(List(40) { 20 + it % 20 * 2 }, List(40) { 80 + it % 20 * 3 })) {
            val s = RouteSpeed.of(track(speeds))!!
            assertEquals(listOf(0, last), listOf(levels(s).min(), levels(s).max()), "Stadt wie Autobahn nutzen alle Farben")
            assertTrue(s.runs.zipWithNext().all { (a, b) -> a.points.last() == b.points.first() }, "Stücke schließen aneinander an")
        }
        // Ein einzelner Ausreißer verschiebt die Farben nicht
        assertTrue(RouteSpeed.of(track(List(100) { if (it == 50) 180 else 50 + it % 50 }))!!.scale.last < 110)
        // Gleichmäßige Fahrt: Spanne mindestens 30 km/h, also nur mittlere Farben
        val even = RouteSpeed.of(track(List(40) { 118 + it % 5 }))!!
        assertEquals(RouteSpeed.MIN_SPAN, even.scale.last - even.scale.first)
        assertTrue(levels(even).all { it in 6..14 })
        assertEquals("#128a3e" to "#d2201f", "#%06x".format(RouteSpeed.COLORS.first()) to "#%06x".format(RouteSpeed.COLORS.last()))
    }

    @Test fun trafficLightIsAStop() {
        val s = RouteSpeed.of(track(List(30) { 50 }, mapOf(12 to 60)))!!
        val stop = s.stops.single()
        assertFalse(stop.stopAndGo || stop.labelled)
        assertTrue(stop.standing in 45_000L..60_000L, "${stop.standing}")
        assertEquals(stop.standing, s.standing)
        // Der Verlauf fällt dort auf 0, und die Stelle liegt zwischen den beiden Punkten
        assertEquals(2, s.points.count { it.kmh == 0 })
        assertEquals(stop, s.stopAt(stop.from + 1000))
        assertTrue(stop.path.first().lat in 54.0 + 11 * 100 / 111_195.0..54.0 + 12 * 100 / 111_195.0)
        assertTrue(s.points.zipWithNext().all { (a, b) -> a.t <= b.t })
    }

    @Test fun trafficJamIsOneStopAndGo() {
        val jam = (10..16).associateWith { 30 }
        val s = RouteSpeed.of(track(List(40) { if (it in 9..17) 12 else 90 }, jam + (30 to 60)))!!
        assertEquals(listOf(true, false), s.stops.map { it.stopAndGo })
        assertEquals(7, s.stops[0].count)
        assertTrue(s.stops[0].labelled)
        assertTrue(s.stops[0].let { it.to - it.from > it.standing })
        assertTrue(s.stops[0].path.size > 7)
    }

    @Test fun drivingIsNoStop() {
        // Losfahren, Einparken und Schrittgeschwindigkeit
        assertEquals(emptyList(), RouteSpeed.of(track(List(20) { 40 }, mapOf(1 to 90, 19 to 60)))!!.stops)
        assertEquals(emptyList(), RouteSpeed.of(track(List(20) { 8 }))!!.stops)
        // Langes gerades Stück mit wenigen Punkten nach dem Vereinfachen
        assertEquals(emptyList(), RouteSpeed.of(Route.simplify(track(List(200) { 60 + it / 4 })))!!.stops)
        // Ab fünf Minuten ist es eine Pause: Sie teilt den Verlauf
        val pause = RouteSpeed.of(track(List(20) { 50 }, mapOf(10 to 400)))!!
        assertEquals(listOf(0, 2), listOf(pause.stops.size, pause.sections.size))
    }

    @Test fun stopSurvivesSaving() {
        val raw = track(List(60) { 50 }, mapOf(20 to 25, 40 to 70))
        val saved = Route.pack(Route.simplify(raw)).let { Route.unpack(it.line, it.times, it.speeds) }
        assertTrue(saved.size <= 8, "${saved.size}")
        val (a, b) = listOf(raw, saved).map { RouteSpeed.of(it)!!.stops }
        assertEquals(2, b.size)
        a.zip(b).forEach { (x, y) -> assertTrue(abs(x.standing - y.standing) < 2_000 && abs(x.from - y.from) < 2_000) }
    }

    @Test fun olderTripsAreCalculated() {
        // Aus Weg und Zeit; der Halt zählt nicht zur Geschwindigkeit
        val s = RouteSpeed.of(track(List(30) { 72 }, mapOf(15 to 90)).map { it.copy(kmh = null) })!!
        assertFalse(s.measured)
        assertTrue(s.max in 71..73, "${s.max}")
        assertEquals(1, s.stops.size)
        assertNull(RouteSpeed.of(listOf(GeoPt(54.0, 9.0), GeoPt(54.01, 9.0))), "ohne Uhrzeiten")
        assertTrue(RouteSpeed.of(track(List(5) { 50 }))!!.measured)
    }

    @Test fun durations() {
        assertEquals(listOf("10 s", "45 s", "55 s", "1 min", "2 min", "75 min"), listOf(11_000L, 43_000L, 57_000L, 58_000L, 100_000L, 4_500_000L).map(RouteSpeed::duration))
    }
}
