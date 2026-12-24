package de.spritbuch.app

import kotlin.math.roundToInt

/**
 * Geschwindigkeit entlang einer Strecke, für Karte und Verlauf. Ab 1.33 misst sie das GPS an jedem Punkt; bei älteren
 * Fahrten mit Uhrzeiten wird sie aus Weg und Zeit zwischen zwei Punkten berechnet ([measured] = false).
 */
class RouteSpeed private constructor(
    val measured: Boolean,
    /** Punkte mit Geschwindigkeit und Uhrzeit, an Pausen geteilt. */
    val sections: List<List<GeoPt>>,
    /** Strecke in Stücken gleicher Stufe (siehe [LIMITS_KM]); jedes beginnt am letzten Punkt des vorigen. */
    val runs: List<Run>,
) {
    class Run(val level: Int, val points: List<GeoPt>)

    val points: List<GeoPt> by lazy { sections.flatten() }
    val max: Int by lazy { points.maxOf { it.kmh ?: 0 } }

    companion object {
        /** Obergrenzen der Stufen in km/h bzw. mph; darüber beginnt die letzte. */
        val LIMITS_KM = listOf(30, 50, 70, 100)
        val LIMITS_MI = listOf(20, 30, 45, 60)
        const val KM_PER_MILE = 1.609344

        fun limits(miles: Boolean) = if (miles) LIMITS_MI else LIMITS_KM
        fun shown(kmh: Int, miles: Boolean) = if (miles) (kmh / KM_PER_MILE).roundToInt() else kmh

        /** null, wenn weder Geschwindigkeiten noch Uhrzeiten aufgezeichnet sind. */
        fun of(track: List<GeoPt>, miles: Boolean = false): RouteSpeed? {
            if (!Route.timed(track) || track.size < 2) return null
            val measured = track.any { it.kmh != null }
            val sections = mutableListOf(mutableListOf<GeoPt>())
            val runs = mutableListOf<Pair<Int, MutableList<GeoPt>>>()
            if (measured) track.first().takeIf { it.kmh != null }?.let { sections.last() += it }
            for ((a, b) in track.zipWithNext()) {
                val pause = b.t - a.t >= Route.PAUSE_MS
                val kmh = when {
                    pause -> null
                    measured -> listOfNotNull(a.kmh, b.kmh).takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                    b.t > a.t -> (Route.meters(a, b) / (b.t - a.t) * 3600).roundToInt()
                    else -> null
                }
                if (pause && sections.last().isNotEmpty()) sections += mutableListOf<GeoPt>()
                if (measured) b.takeIf { it.kmh != null }?.let { sections.last() += it }
                else if (kmh != null) sections.last() += GeoPt((a.lat + b.lat) / 2, (a.lon + b.lon) / 2, (a.t + b.t) / 2, kmh)
                val level = kmh?.let { v -> limits(miles).count { shown(v, miles) > it } } ?: runs.lastOrNull()?.first ?: 0
                if (runs.lastOrNull()?.first != level) runs += level to mutableListOf(a)
                runs.last().second += b
            }
            val filled = sections.filter { it.isNotEmpty() }
            return if (filled.sumOf { it.size } < 2) null else RouteSpeed(measured, filled, runs.map { (l, p) -> Run(l, p) })
        }
    }
}
