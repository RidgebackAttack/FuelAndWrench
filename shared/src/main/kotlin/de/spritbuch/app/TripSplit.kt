package de.spritbuch.app

import kotlin.math.roundToInt

/**
 * Eine Fahrt in zwei aufteilen – das Gegenstück zu [mergedTrip]. Trennen lässt sie sich an einer Pause oder an jeder anderen
 * Stelle der Strecke; steht das Fahrzeug dort, fällt die Standzeit heraus.
 */
class TripSplit private constructor(
    private val trip: Trip, private val track: List<GeoPt>, private val speed: RouteSpeed,
    /** Zeitspanne, in der getrennt werden kann. */ val range: LongRange, private val allRests: List<Rest>,
) {
    /** Stillstand zwischen zwei Punkten. */
    class Rest(val from: GeoPt, val to: GeoPt) {
        val ms get() = to.t - from.t
        val isPause get() = ms >= Route.PAUSE_MS
    }

    /** Eine der beiden neuen Fahrten; [pauseMs] = Pausen, die in ihr bleiben. */
    class Part(val trip: Trip, val track: List<GeoPt>, val pauseMs: Long, private val window: LongRange) {
        fun engine(whole: EngineLog) = whole.between(window.first, window.last)
    }

    /** Beide Fahrten; [rest] = was dazwischen herausfällt. */
    class Parts(val first: Part, val second: Part, val rest: Rest?)

    /** Strecke mit allen Halten, an Pausen geteilt. */
    val sections: List<List<GeoPt>> get() = speed.sections

    /** Halte und Pausen, an denen getrennt werden kann. */
    val rests: List<Rest> = allRests.filter { it.from.t >= range.first && it.to.t <= range.last }
    val pauses: List<Rest> = rests.filter { it.isPause }
    val longestPause: Rest? = pauses.maxByOrNull { it.ms }

    /** Als Pause gezählte Zeit der Fahrt je Stillstand, die längsten zuerst: Sie liegen dort, wo Fahrten vereint wurden. */
    private val counted: Map<Rest, Long> = run {
        var left = trip.pauseMs
        allRests.sortedByDescending { it.ms }.associateWith { r -> minOf(r.ms, left).also { left -= it } }
    }

    /** Weg bis zu jedem Punkt in Metern. */
    private val ways = speed.points.zipWithNext(Route::meters).runningFold(0.0, Double::plus)

    /** Kilometerstand an jedem Punkt von [sections]: die Kilometer der Fahrt, nach dem Weg verteilt. */
    val odometer: List<Double> = ways.map { trip.startKm + if (ways.last() > 0) trip.distance * it / ways.last() else 0.0 }

    /** An der Stelle zum Zeitpunkt [t] trennen; [place] = Ort dort. */
    fun at(t: Long, place: String = ""): Parts {
        val rest = rests.firstOrNull { t in it.from.t..it.to.t }
        val end = rest?.from ?: speed.at(t.coerceIn(range))
        val start = rest?.to ?: end
        val km = odometer(end.t).roundToInt()
        return Parts(
            part(trip.copy(endTime = end.t, endKm = km, endPlace = place), track.filter { it.t < end.t } + recorded(end), Long.MIN_VALUE..end.t),
            part(trip.copy(startTime = start.t, startKm = km, startPlace = place), listOf(recorded(start)) + track.filter { it.t > start.t }, start.t..Long.MAX_VALUE),
            rest,
        )
    }

    /** Neue Kennung, damit andere Geräte die neue Strecke sicher abholen. */
    private fun part(t: Trip, track: List<GeoPt>, window: LongRange): Part {
        val inside = allRests.filter { it.from.t >= window.first && it.to.t <= window.last }
        return Part(
            t.copy(id = newId(), route = true, pauseMs = inside.sumOf(counted::getValue)), track,
            inside.filter { it.isPause }.sumOf { it.ms }, window,
        )
    }

    /** Berechnete Geschwindigkeiten nicht als gemessene speichern. */
    private fun recorded(p: GeoPt) = if (speed.measured) p else p.copy(kmh = null)

    private fun odometer(t: Long): Double {
        val i = speed.points.indexOfFirst { it.t >= t }
        val b = speed.points[i]
        if (b.t == t) return odometer[i]
        val a = speed.points[i - 1]
        return odometer[i - 1] + (odometer[i] - odometer[i - 1]) * (t - a.t) / (b.t - a.t)
    }

    companion object {
        /** So lang ist jede der beiden Fahrten mindestens. */
        private const val MIN_MS = 60_000L

        /** null, wenn sich die Fahrt nicht aufteilen lässt: ohne Strecke, ohne Uhrzeiten (ältere Aufzeichnungen) oder zu kurz. */
        fun of(trip: Trip, track: List<GeoPt>): TripSplit? {
            val speed = RouteSpeed.of(track) ?: return null
            val rests = speed.points.zipWithNext(::Rest).filter { it.isPause || (it.ms > 0 && Route.meters(it.from, it.to) == 0.0) }
            // Ein Halt dicht am Anfang oder Ende lässt für eine eigene Fahrt zu wenig übrig
            val from = rests.fold(maxOf(trip.startTime, track.first().t) + MIN_MS) { t, r -> if (r.from.t < t && r.to.t > t) r.to.t else t }
            val to = rests.foldRight(minOf(trip.endTime, track.last().t) - MIN_MS) { r, t -> if (r.to.t > t && r.from.t < t) r.from.t else t }
            return if (from > to) null else TripSplit(trip, track, speed, from..to, rests)
        }
    }
}
