package de.spritbuch.app

import de.spritbuch.app.EngineValue.COOLANT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TripSplitTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    /** Gerade Strecke nach Norden, ein Kilometer je Minute, ab Kilometer [from] und Minute [at]. */
    private fun track(km: Int, from: Int = 0, at: Int = 0, kmh: Int? = 60) =
        (0..km).map { GeoPt(54.0 + (from + it) / 111.195, 9.0, t0 + (at + it) * min, kmh) }

    private fun trip(minutes: Int, km: Int, pause: Int = 0) = Trip(
        id = "t", vehicleId = "v", startTime = t0, endTime = t0 + minutes * min, startKm = 1000, endKm = 1000 + km,
        startPlace = "A", endPlace = "C", driver = "Alex", route = true, pauseMs = pause * min, estimated = true,
    )

    private fun Trip.minutes() = listOf(startTime, endTime).map { ((it - t0) / min).toInt() }

    @Test fun thePauseDropsOut() {
        val split = assertNotNull(TripSplit.of(trip(65, 30, pause = 35), track(10) + track(20, from = 10, at = 45)))
        val pause = split.pauses.single()
        // Anfang, Mitte und Ende der Pause meinen alle dieselbe Stelle
        for (t in listOf(pause.from.t, pause.from.t + 10 * min, pause.to.t)) {
            val p = split.at(t, "B")
            val (a, b) = p.first.trip to p.second.trip
            assertEquals(listOf(0, 10, 45, 65), a.minutes() + b.minutes())
            assertEquals(listOf(1000, 1010, 1010, 1030), listOf(a.startKm, a.endKm, b.startKm, b.endKm))
            assertEquals(listOf("A", "B", "B", "C"), listOf(a.startPlace, a.endPlace, b.startPlace, b.endPlace))
            assertEquals(listOf(0L, 0L), listOf(a.pauseMs, b.pauseMs))
            assertEquals(track(10) to track(20, from = 10, at = 45), p.first.track to p.second.track)
            assertEquals(35 * min, p.rest?.ms)
        }
        val (a, b) = split.at(pause.from.t).run { first.trip to second.trip }
        assertEquals(3, setOf(a.id, b.id, "t").size, "neue Kennungen")
        assertEquals(listOf("Alex", "v", true, true), listOf(b.driver, b.vehicleId, b.route, b.estimated))
    }

    /** Vereinen und an derselben Pause wieder aufteilen ergibt die beiden ursprünglichen Fahrten. */
    @Test fun undoesMerging() {
        val first = trip(10, 10).copy(endPlace = "B")
        val second = Trip(vehicleId = "v", startTime = t0 + 45 * min, endTime = t0 + 65 * min, startKm = 1010, endKm = 1030, startPlace = "B", endPlace = "C", driver = "Alex", route = true, estimated = true)
        val whole = track(10) + track(20, from = 10, at = 45)
        val split = TripSplit.of(mergedTrip(first, second, hasRoute = true), whole)!!
        val p = split.at(split.pauses.single().from.t, "B")
        fun Trip.plain() = copy(id = "", updatedAt = 0)
        assertEquals(first.plain() to second.plain(), p.first.trip.plain() to p.second.trip.plain())
        assertEquals(whole, p.first.track + p.second.track)
    }

    @Test fun otherPausesStay() {
        // Pausen nach 10 km (20 min) und 20 km (35 min); dazu 10 min Stand nach 25 km, die nie als Pause gezählt wurden
        val whole = track(10) + track(10, from = 10, at = 30) + track(5, from = 20, at = 75) + track(5, from = 25, at = 90)
        val split = TripSplit.of(trip(95, 30, pause = 55), whole)!!
        assertEquals(listOf(20, 35, 10), split.pauses.map { (it.ms / min).toInt() })
        val p = split.at(split.pauses[0].from.t)
        assertEquals(listOf(0L, 35 * min), listOf(p.first.trip.pauseMs, p.second.trip.pauseMs))
        assertEquals(listOf(0L, 45 * min), listOf(p.first.pauseMs, p.second.pauseMs))
        val q = split.at(split.pauses[1].from.t)
        assertEquals(listOf(20 * min, 0L), listOf(q.first.trip.pauseMs, q.second.trip.pauseMs))
    }

    @Test fun anySpotOnTheWay() {
        val split = TripSplit.of(trip(30, 33), track(30, kmh = null))!!
        assertEquals(emptyList(), split.pauses)
        val t = t0 + 10 * min + 30_000
        val p = split.at(t)
        assertNull(p.rest)
        assertEquals(t to t, p.first.trip.endTime to p.second.trip.startTime)
        // 33 km laut Tacho auf 30 km Strecke: 10,5 davon sind 11,55
        assertEquals(1012 to 1012, p.first.trip.endKm to p.second.trip.startKm)
        // Beide Strecken treffen sich genau dort; berechnete Geschwindigkeiten gelten nicht als gemessen
        assertEquals(p.first.track.last(), p.second.track.first())
        assertEquals(listOf(12, 21), listOf(p.first.track.size, p.second.track.size))
        assertEquals(true, (p.first.track + p.second.track).all { it.kmh == null })
        // Außerhalb wird auf den Rand begrenzt: Jede Fahrt dauert mindestens eine Minute
        assertEquals(listOf(0, 1, 1, 30), split.at(t0).run { first.trip.minutes() + second.trip.minutes() })
        assertEquals(listOf(0, 29, 29, 30), split.at(t0 + 99 * min).run { first.trip.minutes() + second.trip.minutes() })
    }

    /** Auch ein Halt unter fünf Minuten fällt heraus, wenn dort getrennt wird. */
    @Test fun shortStopDropsOut() {
        val pts = track(10) + GeoPt(54.0 + 11 / 111.195, 9.0, t0 + 14 * min, 60) + track(9, from = 12, at = 15)
        val split = TripSplit.of(trip(24, 21), pts)!!
        val stop = split.rests.single()
        assertEquals(emptyList(), split.pauses)
        val p = split.at((stop.from.t + stop.to.t) / 2)
        assertEquals(listOf(stop.from.t, stop.to.t), listOf(p.first.trip.endTime, p.second.trip.startTime))
        assertEquals(true, stop.ms in 2 * min..3 * min)
        assertEquals(p.first.trip.endKm, p.second.trip.startKm)
    }

    @Test fun engineValuesFollow() {
        // Der Motor lief vor der ersten Ortung und während der Pause
        val log = EngineRecorder().apply { for (s in -30..3900 step 10) add(COOLANT, s * 1000L, 20 + s / 60) }.log { t0 + it }
        val split = TripSplit.of(trip(65, 30), track(10) + track(20, from = 10, at = 45))!!
        val p = split.at(split.pauses.single().from.t)
        fun times(part: TripSplit.Part) = part.engine(log)[COOLANT]!!.sections.single().let { listOf(it.first().t, it.last().t) }.map { (it - t0) / 1000 }
        assertEquals(listOf(-30L, 600L), times(p.first))
        assertEquals(listOf(2700L, 3900L), times(p.second))
        assertEquals(EngineLog(), p.first.engine(EngineLog()))
    }

    @Test fun notPossible() {
        assertNull(TripSplit.of(trip(30, 30), emptyList()), "keine Strecke")
        assertNull(TripSplit.of(trip(30, 30), track(30).map { it.copy(t = 0) }), "keine Uhrzeiten")
        assertNull(TripSplit.of(trip(1, 1), track(1)), "zu kurz")
        assertNull(TripSplit.of(trip(30, 30).copy(startTime = t0 + 60 * min, endTime = t0 + 90 * min), track(30)), "Zeiten von Hand verschoben")
        // Nach 30 s zehn Minuten Stand: Davor bleibt keine Fahrt übrig, danach lässt sich trennen
        val split = TripSplit.of(trip(40, 30), listOf(GeoPt(54.0, 9.0, t0, 60), GeoPt(54.004, 9.0, t0 + 30_000, 60)) + track(29, from = 1, at = 11))!!
        assertEquals(emptyList(), split.pauses)
        assertEquals(t0 + 11 * min, split.range.first)
        assertNotEquals(split.at(t0).first.trip.id, split.at(t0).first.trip.id)
    }
}
