package de.spritbuch.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToLong

/**
 * Punkt einer Streckenaufzeichnung (Grad); [t] = Zeitpunkt in ms (0 = unbekannt, ältere Aufzeichnungen),
 * [kmh] = dort gemessene Geschwindigkeit (null = nicht gemessen).
 */
data class GeoPt(val lat: Double, val lon: Double, val t: Long = 0L, val kmh: Int? = null)

/** Strecke in der gespeicherten Form: Linie sowie – falls aufgezeichnet – Uhrzeiten und Geschwindigkeiten der Punkte. */
class RouteText(val line: String, val times: String?, val speeds: String?)

/**
 * Streckenverlauf einer Fahrt: wird während der OBD-Fahrt alle ~100 m aufgezeichnet, vereinfacht und als
 * eigene kleine Datei je Fahrt gespeichert (Google-Polyline-Format) – nicht in der großen Datendatei.
 */
object Route {
    const val DIR = SyncFiles.ROUTES
    /** Toleranz der Vereinfachung in Metern (gerade Abschnitte brauchen kaum Punkte). */
    private const val SIMPLIFY_M = 15.0
    /** Ebenso für die Geschwindigkeit: Beschleunigen und Bremsen auf gerader Straße bleibt erhalten. */
    private const val SIMPLIFY_KMH = 5.0

    /** Hat die Strecke echte Uhrzeiten (ab Version 1.26)? */
    fun timed(points: List<GeoPt>) = points.isNotEmpty() && points.all { it.t > 0 }

    /**
     * Uhrzeiten für ältere Strecken ohne Zeiten: gleichmäßig nach Weg zwischen Beginn und Ende verteilt.
     * Strecken mit echten Zeiten bleiben unverändert.
     */
    fun withTimes(points: List<GeoPt>, start: Long, end: Long): List<GeoPt> {
        if (timed(points) || points.size < 2) return points
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) cum[i] = cum[i - 1] + meters(points[i - 1], points[i])
        val total = cum.last().takeIf { it > 0 } ?: return points.mapIndexed { i, p -> p.copy(t = start + (end - start) * i / (points.size - 1)) }
        return points.mapIndexed { i, p -> p.copy(t = start + ((end - start) * (cum[i] / total)).toLong()) }
    }

    /** Abstand zweier Punkte in Metern (für kurze Strecken genau genug). */
    fun meters(a: GeoPt, b: GeoPt): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = kotlin.math.sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * kotlin.math.sin(dLon / 2).let { it * it }
        return 2 * r * kotlin.math.asin(kotlin.math.sqrt(h.coerceIn(0.0, 1.0)))
    }

    /**
     * Pausen innerhalb einer Strecke: Zeitlücken ab [minMs] zwischen zwei Punkten (nur mit echten Zeiten).
     * 5 min, damit Ampeln und Stau nicht als Pause zählen.
     */
    fun pauses(points: List<GeoPt>, minMs: Long = PAUSE_MS): List<Pair<GeoPt, Long>> =
        if (!timed(points)) emptyList()
        else points.zipWithNext().mapNotNull { (a, b) -> (b.t - a.t).takeIf { it >= minMs }?.let { a to it } }

    const val PAUSE_MS = 5 * 60_000L

    /**
     * Zeit (ms), die ein Fahrzeug zwischen zwei Punkten gestanden hat; 0 = keine. Im Stand kommen keine neuen Punkte, also
     * ist es alles, was über Bremsen, Anfahren und die Fahrt dazwischen hinausgeht – im Zweifel eher zu wenig.
     */
    fun standing(a: GeoPt, b: GeoPt): Long {
        if (a.t <= 0 || b.t - a.t < STAND_MS) return 0
        val va = (a.kmh ?: 0) / 3.6
        val vb = (b.kmh ?: 0) / 3.6
        // Aus dem Stand oder ohne Messung ist das Tempo dazwischen unbekannt
        val speed = if (minOf(va, vb) < 1) maxOf((va + vb) / 2, SLOW) else (va + vb) / 2
        val way = (meters(a, b) - (va * va + vb * vb) / 2 / BRAKE).coerceAtLeast(0.0)
        val drive = way / speed * 1.1 + (va + vb) / BRAKE
        return (b.t - a.t - (drive * 1000).toLong()).takeIf { it >= STAND_MS } ?: 0
    }

    /** Kürzester Halt, der sich sicher erkennen lässt. */
    private const val STAND_MS = 10_000L
    /** Angenommenes Tempo, wo es unbekannt ist (m/s, 15 km/h). */
    private const val SLOW = 15 / 3.6
    /** Übliches Bremsen und Anfahren (m/s²). */
    private const val BRAKE = 1.4

    /** Strecke an Pausen teilen (für Abschnittsfarben); der nächste Abschnitt beginnt am letzten Punkt vor der Pause. */
    fun splitAtPauses(points: List<GeoPt>, minMs: Long = PAUSE_MS): List<List<GeoPt>> {
        if (!timed(points) || points.size < 2) return listOf(points)
        val out = mutableListOf<List<GeoPt>>()
        var cur = mutableListOf(points[0])
        for ((a, b) in points.zipWithNext()) {
            if (b.t - a.t >= minMs && cur.size >= 2) { out += cur; cur = mutableListOf(a) }
            cur += b
        }
        out += cur
        return out
    }

    // --- Speicherform: Zahlenfolgen als Differenzen im Zeichenformat der Google-Polyline ---

    fun pack(points: List<GeoPt>) = RouteText(
        encode(points),
        if (timed(points)) encodeTimes(points.map { it.t }) else null,
        if (points.any { it.kmh != null }) encodeSpeeds(points.map { it.kmh }) else null,
    )

    /** Gegenstück zu [pack]; Uhrzeiten und Geschwindigkeiten, die nicht zur Linie passen, bleiben weg. */
    fun unpack(line: String, times: String?, speeds: String?): List<GeoPt> {
        val pts = decode(line.trim())
        fun <T> fitting(s: String?, read: (String) -> List<T>) = s?.let { runCatching { read(it.trim()) }.getOrNull() }?.takeIf { it.size == pts.size }
        val t = fitting(times, ::decodeTimes)
        val v = fitting(speeds, ::decodeSpeeds)
        return if (t == null && v == null) pts else pts.mapIndexed { i, p -> p.copy(t = t?.get(i) ?: 0L, kmh = v?.get(i)) }
    }

    /** Uhrzeiten (ms), auf Sekunden genau. */
    fun encodeTimes(times: List<Long>) = differences(times.map { it / 1000 })
    fun decodeTimes(s: String) = sums(s).map { it * 1000 }

    /** Geschwindigkeiten, um 1 erhöht; 0 = nicht gemessen. */
    fun encodeSpeeds(kmh: List<Int?>) = differences(kmh.map { it?.plus(1L) ?: 0L })
    fun decodeSpeeds(s: String): List<Int?> = sums(s).map { v -> (v - 1).toInt().takeIf { it >= 0 } }

    fun encodeValues(values: List<Int>) = differences(values.map { it.toLong() })
    fun decodeValues(s: String) = sums(s).map { it.toInt() }

    /** Google-Polyline (5 Nachkommastellen ≈ 1 m). */
    fun encode(points: List<GeoPt>): String {
        val sb = StringBuilder()
        var pLat = 0L
        var pLon = 0L
        for (p in points) {
            val lat = (p.lat * 1e5).roundToLong()
            val lon = (p.lon * 1e5).roundToLong()
            sb.number(lat - pLat); sb.number(lon - pLon)
            pLat = lat; pLon = lon
        }
        return sb.toString()
    }

    fun decode(s: String): List<GeoPt> {
        var lat = 0L
        var lon = 0L
        return numbers(s).chunked(2).map { (a, b) ->
            lat += a; lon += b
            GeoPt(lat / 1e5, lon / 1e5)
        }
    }

    private fun differences(values: List<Long>): String {
        val sb = StringBuilder()
        var prev = 0L
        for (v in values) { sb.number(v - prev); prev = v }
        return sb.toString()
    }

    private fun sums(s: String): List<Long> {
        var acc = 0L
        return numbers(s).map { d -> acc += d; acc }
    }

    private fun StringBuilder.number(v: Long) {
        var x = if (v < 0) (v shl 1).inv() else v shl 1
        while (x >= 0x20) { append(((0x20 or (x and 0x1f).toInt()) + 63).toChar()); x = x shr 5 }
        append((x + 63).toInt().toChar())
    }

    private fun numbers(s: String): List<Long> {
        val out = ArrayList<Long>()
        var i = 0
        while (i < s.length) {
            var shift = 0
            var result = 0L
            while (true) {
                val b = s[i++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
                if (b < 0x20) break
            }
            out += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
        }
        return out
    }

    // --- Vereinfachung (Douglas-Peucker in einer lokalen Ebene, Meter; dazu die Geschwindigkeit) ---

    fun simplify(points: List<GeoPt>, tol: Double = SIMPLIFY_M): List<GeoPt> {
        if (points.size <= 2) return points
        val lat0 = points.first().lat * PI / 180
        val mx = 111_320.0 * cos(lat0)
        val my = 110_540.0
        fun x(p: GeoPt) = p.lon * mx
        fun y(p: GeoPt) = p.lat * my
        // Weg bis zum Punkt: daran wird abgelesen, welche Geschwindigkeit die Vereinfachung dort ergäbe
        val way = DoubleArray(points.size)
        for (i in 1 until points.size) way[i] = way[i - 1] + kotlin.math.hypot(x(points[i]) - x(points[i - 1]), y(points[i]) - y(points[i - 1]))
        val keep = BooleanArray(points.size)
        keep[0] = true; keep[points.lastIndex] = true
        // Die Punkte vor und nach einem Halt bleiben, sonst verteilte sich die Standzeit auf den ganzen Abschnitt
        for (i in 1..points.lastIndex) if (standing(points[i - 1], points[i]) > 0) { keep[i - 1] = true; keep[i] = true }
        val stack = ArrayDeque(points.indices.filter { keep[it] }.zipWithNext())
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            if (b - a < 2) continue
            val ax = x(points[a]); val ay = y(points[a]); val bx = x(points[b]); val by = y(points[b])
            val dx = bx - ax; val dy = by - ay
            val len = kotlin.math.sqrt(dx * dx + dy * dy)
            val va = points[a].kmh; val vb = points[b].kmh
            val part = way[b] - way[a]
            var best = -1.0
            var idx = -1
            for (k in a + 1 until b) {
                val px = x(points[k]); val py = y(points[k])
                val d = if (len < 1e-6) kotlin.math.hypot(px - ax, py - ay) else abs(dy * px - dx * py + bx * ay - by * ax) / len
                val v = points[k].kmh
                val dv = when {
                    v == null || va == null || vb == null -> 0.0
                    part < 1e-6 -> abs(v - va).toDouble()
                    else -> abs(v - (va + (vb - va) * (way[k] - way[a]) / part))
                }
                // Abweichung in Vielfachen der Toleranz – die größere von Lage und Geschwindigkeit zählt
                val off = maxOf(d / tol, dv / SIMPLIFY_KMH)
                if (off > best) { best = off; idx = k }
            }
            if (best > 1) { keep[idx] = true; stack.add(a to idx); stack.add(idx to b) }
        }
        return points.filterIndexed { i, _ -> keep[i] }
    }
}
