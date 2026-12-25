package de.spritbuch.app

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Geschwindigkeit entlang einer Strecke, für Karte und Verlauf. Ab 1.33 misst sie das GPS an jedem Punkt; wo sie fehlt
 * (ältere Fahrten mit Uhrzeiten), wird sie aus Weg und Zeit zu den Nachbarpunkten berechnet.
 */
class RouteSpeed private constructor(
    /** Gemessen oder nur berechnet: Dann fehlen kurze Spitzen. */
    val measured: Boolean,
    /** Punkte mit Geschwindigkeit und Uhrzeit, an Pausen geteilt; bei jedem Halt fällt sie auf 0. */
    val sections: List<List<GeoPt>>,
    /** Halte in zeitlicher Folge. */
    val stops: List<Stop>,
) {
    /** Stück gleicher Farbe (Stelle in [COLORS]); beginnt am letzten Punkt des vorigen. */
    class Run(val level: Int, val points: List<GeoPt>)

    /** Stillstand vom Beginn des ersten bis zum Ende des letzten Halts auf [path]; davon [standing] ms ohne Bewegung. */
    class Stop(val path: List<GeoPt>, val standing: Long, val count: Int) {
        val from get() = path.first().t
        val to get() = path.last().t
        /** Mehrere Halte dicht hintereinander, sonst ein einzelner wie an einer Ampel. */
        val stopAndGo get() = count > 1
        /** Lang genug für ein Schild auf der Karte; gewöhnliche Ampeln bekommen nur einen Punkt. */
        val labelled get() = stopAndGo || standing >= LABEL_MS
    }

    val points: List<GeoPt> = sections.flatten()
    val max: Int = points.maxOf { it.kmh ?: 0 }
    /** Gesamte Standzeit in ms, ohne Pausen. */
    val standing: Long = stops.sumOf { it.standing }

    /**
     * Farbspanne dieser Fahrt in km/h: die langsamsten und schnellsten 5 % des Wegs liegen außerhalb, damit einzelne
     * Ausreißer nicht alles andere gleich färben. Mindestens [MIN_SPAN], sonst wirkte eine gleichmäßige Fahrt bunt.
     */
    val scale: IntRange by lazy {
        val parts = sections.flatMap { it.zipWithNext() }.flatMap { (a, b) ->
            val m = Route.meters(a, b)
            val n = (m / SAMPLE_M).toInt() + 1
            List(n) { between(a, b, (it + 0.5) / n).kmh!! to m / n }
        }.sortedBy { it.first }
        val way = parts.sumOf { it.second }
        fun at(share: Double): Int {
            var left = way * share
            return parts.firstOrNull { left -= it.second; left <= 0 }?.first ?: max
        }
        val low = at(0.05)
        val high = at(0.95)
        if (high - low >= MIN_SPAN) low..high
        else ((low + high - MIN_SPAN) / 2).coerceAtLeast(0).let { it..it + MIN_SPAN }
    }

    private fun level(p: GeoPt) = ((p.kmh!! - scale.first).toDouble() / (scale.last - scale.first) * COLORS.lastIndex).roundToInt().coerceIn(COLORS.indices)

    /** Strecke in Stücken gleicher Farbe. */
    val runs: List<Run> by lazy {
        val out = mutableListOf<Pair<Int, MutableList<GeoPt>>>()
        fun add(level: Int, a: GeoPt, b: GeoPt) {
            if (out.lastOrNull()?.first != level) out += level to mutableListOf(a)
            out.last().second += b
        }
        var end: GeoPt? = null
        for (section in sections) {
            end?.let { add(level(section.first()), it, section.first()) }
            for ((a, b) in section.zipWithNext()) {
                val from = level(a)
                val change = level(b) - from
                val n = abs(change) + 1
                var p = a
                for (i in 1..n) {
                    val q = if (i == n) b else between(a, b, i.toDouble() / n)
                    add(from + change.sign * (i - 1), p, q)
                    p = q
                }
            }
            end = section.last()
        }
        out.map { (level, points) -> Run(level, points) }
    }

    fun stopAt(t: Long): Stop? = stops.firstOrNull { t in it.from..it.to }

    /** Stelle der Strecke zum Zeitpunkt [t]; in einer Pause der nähere Rand. */
    fun at(t: Long): GeoPt {
        val part = sections.firstOrNull { t in it.first().t..it.last().t }
            ?: return sections.flatMap { listOf(it.first(), it.last()) }.minBy { abs(it.t - t) }
        val i = part.indexOfFirst { it.t >= t }
        val b = part[i]
        return if (b.t == t) b else between(part[i - 1], b, (t - part[i - 1].t).toDouble() / (b.t - part[i - 1].t))
    }

    companion object {
        /** Farbverlauf von der langsamsten (grün) bis zur schnellsten Stelle einer Fahrt (rot), als RGB. */
        val COLORS: List<Int> = listOf(0x128A3E, 0x7FAE1F, 0xF0B400, 0xEE7A1A, 0xD2201F).let { main ->
            val steps = 5
            List((main.size - 1) * steps + 1) { i ->
                val a = main[i / steps]
                val b = main[(i / steps + 1).coerceAtMost(main.lastIndex)]
                listOf(16, 8, 0).fold(0) { rgb, shift ->
                    val from = a shr shift and 0xFF
                    rgb or (from + ((b shr shift and 0xFF) - from) * (i % steps) / steps shl shift)
                }
            }
        }
        const val MIN_SPAN = 30
        private const val LABEL_MS = 90_000L
        private const val SAMPLE_M = 50.0
        /** Halte, zwischen denen höchstens so viele Meter liegen, gehören zusammen – ab [GROUP] sind sie Stop-and-go. */
        private const val GROUP_M = 300.0
        private const val GROUP = 3
        private const val KM_PER_MILE = 1.609344

        fun shown(kmh: Int, miles: Boolean) = if (miles) (kmh / KM_PER_MILE).roundToInt() else kmh

        /** Dauer eines Halts: auf 5 s genau, ab einer Minute auf Minuten. */
        fun duration(ms: Long) = if (ms < 57_500) "${(ms + 2_500) / 5_000 * 5} s" else "${(ms + 30_000) / 60_000} min"

        /** null ohne Uhrzeiten. */
        fun of(track: List<GeoPt>): RouteSpeed? {
            if (!Route.timed(track) || track.size < 2) return null
            val points = withSpeeds(track)
            val sections = mutableListOf(mutableListOf(points.first()))
            val halts = mutableListOf<Halt>()
            var way = 0.0
            for (i in 1..points.lastIndex) {
                val a = points[i - 1]
                val b = points[i]
                if (b.t - a.t >= Route.PAUSE_MS) { sections += mutableListOf(b); continue }
                val m = Route.meters(a, b)
                // Losfahren und Einparken sind kein Halt unterwegs
                val standing = if (i == 1 || i == points.lastIndex) 0L else Route.standing(track[i - 1], track[i])
                if (standing > 0) {
                    val h = halt(a, b, standing)
                    sections.last() += h
                    halts += Halt(h, way + Route.meters(a, h.first()))
                }
                sections.last() += b
                way += m
            }
            return RouteSpeed(track.any { it.kmh != null }, sections, stops(halts, sections.flatten()))
        }

        private class Halt(val points: List<GeoPt>, val way: Double) {
            val standing get() = points.last().t - points.first().t
        }

        /** Beginn und Ende des Halts zwischen zwei Punkten: Aus höherem Tempo ist der Bremsweg länger. */
        private fun halt(a: GeoPt, b: GeoPt, standing: Long): List<GeoPt> {
            val va = a.kmh!!.coerceAtLeast(1).toDouble()
            val vb = b.kmh!!.coerceAtLeast(1).toDouble()
            val from = a.t + ((b.t - a.t - standing) * va / (va + vb)).toLong()
            val at = between(a, b, va * va / (va * va + vb * vb)).copy(t = from, kmh = 0)
            return listOf(at, at.copy(t = from + standing))
        }

        private fun stops(halts: List<Halt>, points: List<GeoPt>): List<Stop> {
            val groups = mutableListOf<MutableList<Halt>>()
            for (h in halts) {
                if (groups.isNotEmpty() && h.way - groups.last().last().way <= GROUP_M) groups.last() += h else groups += mutableListOf(h)
            }
            return groups.flatMap { g ->
                if (g.size < GROUP) g.map { Stop(it.points, it.standing, 1) }
                else listOf(Stop(points.filter { it.t in g.first().points.first().t..g.last().points.last().t }, g.sumOf { it.standing }, g.size))
            }
        }

        /** Fehlende Geschwindigkeiten: Mittel der beiden angrenzenden Abschnitte, ohne Standzeit und Pausen. */
        private fun withSpeeds(track: List<GeoPt>): List<GeoPt> {
            if (track.all { it.kmh != null }) return track
            val parts = track.zipWithNext { a, b ->
                val ms = b.t - a.t - Route.standing(a, b)
                if (ms <= 0 || b.t - a.t >= Route.PAUSE_MS) null else Route.meters(a, b) / ms * 3600
            }
            return track.mapIndexed { i, p ->
                if (p.kmh != null) p
                else p.copy(kmh = listOfNotNull(parts.getOrNull(i - 1), parts.getOrNull(i)).ifEmpty { listOf(0.0) }.average().roundToInt())
            }
        }

        private fun between(a: GeoPt, b: GeoPt, f: Double) = GeoPt(
            a.lat + (b.lat - a.lat) * f, a.lon + (b.lon - a.lon) * f, a.t + ((b.t - a.t) * f).toLong(),
            (a.kmh!! + (b.kmh!! - a.kmh) * f).roundToInt(),
        )
    }
}
