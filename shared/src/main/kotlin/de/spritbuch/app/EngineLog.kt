package de.spritbuch.app

import kotlin.math.abs
import kotlin.math.roundToInt

/** Messwert zu einem Zeitpunkt (ms). */
data class Sample(val t: Long, val value: Int)

/** Verlauf eines Motorwerts in zeitlicher Folge; wo länger nicht gemessen wurde, beginnt ein neuer Abschnitt. */
data class EngineCurve(val sections: List<List<Sample>> = emptyList()) {
    val max: Int get() = sections.maxOf { part -> part.maxOf { it.value } }

    /** Mittel über die gemessene Zeit. */
    val mean: Int get() {
        val pairs = sections.flatMap { it.zipWithNext() }
        val time = pairs.sumOf { (a, b) -> b.t - a.t }
        return if (time == 0L) sections.first().first().value else (pairs.sumOf { (a, b) -> (a.value + b.value) / 2.0 * (b.t - a.t) } / time).roundToInt()
    }

    /** Wert zum Zeitpunkt [t]; null, wenn dort nicht gemessen wurde. */
    fun at(t: Long): Int? = sections.firstOrNull { t in it.first().t..it.last().t }?.let { valueIn(it, t) }

    private fun valueIn(part: List<Sample>, t: Long): Int {
        val i = part.binarySearch { it.t.compareTo(t) }
        if (i >= 0) return part[i].value
        val a = part[-i - 2]
        val b = part[-i - 1]
        return (a.value + (b.value - a.value) * (t - a.t).toDouble() / (b.t - a.t)).roundToInt()
    }

    /** So lange (ms) dauerte es bis zur Betriebstemperatur [WARM]; null bei warmem Start oder wenn sie nicht erreicht wurde. */
    val warmAfter: Long? get() {
        val part = sections.first()
        val start = part.first()
        if (start.value > COLD) return null
        // Auf der geraden Strecke dazwischen liegen keine Messwerte mehr
        val (a, b) = part.zipWithNext().firstOrNull { (_, b) -> b.value >= WARM } ?: return null
        return a.t - start.t + (b.t - a.t) * (WARM - a.value) / (b.value - a.value)
    }

    /**
     * Nur das Stück zwischen [from] und [to], damit der Verlauf dieselbe Zeit zeigt wie die Strecke. An den Rändern wird
     * geschnitten: Auf geraden Abschnitten liegt der nächste gespeicherte Punkt oft weit außerhalb.
     */
    fun between(from: Long, to: Long) = EngineCurve(sections.mapNotNull { part ->
        val start = maxOf(from, part.first().t)
        val end = minOf(to, part.last().t)
        if (start > end) return@mapNotNull null
        val edges = listOf(start, end).distinct().map { Sample(it, valueIn(part, it)) }
        edges.take(1) + part.filter { it.t > start && it.t < end } + edges.drop(1)
    })

    companion object {
        const val WARM = 80
        /** Darüber war der Motor beim Start noch warm. */
        private const val COLD = 60
    }
}

/**
 * Motorwerte einer Fahrt, über den Adapter gelesen: Drehzahl (1/min), Kühlmittel- und Öltemperatur (°C). Sie liegen als eigene
 * kleine Datei neben der Strecke und haben eigene Uhrzeiten, weil sie auch im Stand weiterlaufen.
 */
data class EngineLog(val rpm: EngineCurve? = null, val coolant: EngineCurve? = null, val oil: EngineCurve? = null) {
    /** Fortsetzung derselben Fahrt anhängen. */
    operator fun plus(next: EngineLog): EngineLog {
        fun join(a: EngineCurve?, b: EngineCurve?) = if (a == null || b == null) a ?: b else EngineCurve(a.sections + b.sections)
        return EngineLog(join(rpm, next.rpm), join(coolant, next.coolant), join(oil, next.oil))
    }

    /** Je Abschnitt eine Zeile: Name, Uhrzeiten und Werte; null ohne Messung. */
    fun encode(): String? = listOf(RPM to rpm, COOLANT to coolant, OIL to oil).flatMap { (name, curve) ->
        curve?.sections.orEmpty().map { part -> "$name ${Route.encodeTimes(part.map { it.t })} ${Route.encodeValues(part.map { it.value })}" }
    }.joinToString("\n").ifEmpty { null }

    companion object {
        private const val RPM = "rpm"
        private const val COOLANT = "coolant"
        private const val OIL = "oil"

        /** Gegenstück zu [encode]; Unlesbares und unbekannte Werte bleiben weg. */
        fun decode(s: String?): EngineLog {
            val parts = s.orEmpty().lines().mapNotNull { line ->
                val (name, times, values) = line.split(' ').takeIf { it.size == 3 } ?: return@mapNotNull null
                runCatching {
                    val t = Route.decodeTimes(times)
                    val v = Route.decodeValues(values)
                    require(t.size == v.size && t.isNotEmpty())
                    name to t.zip(v, ::Sample)
                }.getOrNull()
            }.groupBy({ it.first }, { it.second })
            return EngineLog(parts[RPM]?.let(::EngineCurve), parts[COOLANT]?.let(::EngineCurve), parts[OIL]?.let(::EngineCurve))
        }
    }
}

/** Senkrechte Achse eines Verlaufs mit runden Hilfslinien; beginnt bei 0, unter 0 bei der nächsten Linie darunter. */
class ChartAxis private constructor(val from: Int, val to: Int, val step: Int) {
    val lines: IntProgression get() = from..to step step

    companion object {
        /** [most]: höchstens so viele Hilfslinien über der Null. */
        fun of(min: Int, max: Int, most: Int): ChartAxis {
            val top = max.coerceAtLeast(10)
            val step = listOf(5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000).firstOrNull { top <= it * most } ?: (top / most)
            return ChartAxis(if (min < 0) Math.floorDiv(min, step) * step else 0, (top * 1.05).roundToInt().coerceAtLeast(top + 1), step)
        }
    }
}

/** Sammelt die Motorwerte der laufenden Fahrt; Zeitpunkte in Zeit seit dem Hochfahren. */
class EngineRecorder {
    private val rpm = ArrayList<Sample>()
    private val coolant = ArrayList<Sample>()
    private val oil = ArrayList<Sample>()

    fun rpm(at: Long, value: Int) { rpm += Sample(at, value) }
    fun coolant(at: Long, value: Int) { coolant += Sample(at, value) }
    fun oil(at: Long, value: Int) { oil += Sample(at, value) }
    fun clear() { rpm.clear(); coolant.clear(); oil.clear() }

    /** Stand bis jetzt; [clock] macht aus der Zeit seit dem Hochfahren die Uhrzeit. */
    fun log(clock: (Long) -> Long) = EngineLog(curve(rpm, RPM_TOLERANCE, clock), curve(coolant, TEMPERATURE_TOLERANCE, clock), curve(oil, TEMPERATURE_TOLERANCE, clock))

    private fun curve(samples: List<Sample>, tolerance: Double, clock: (Long) -> Long): EngineCurve? {
        if (samples.isEmpty()) return null
        val sections = mutableListOf(mutableListOf(samples.first()))
        for ((a, b) in samples.zipWithNext()) if (b.t - a.t > GAP_MS) sections += mutableListOf(b) else sections.last() += b
        return EngineCurve(sections.map { part -> simplify(part, tolerance).map { it.copy(t = clock(it.t)) } })
    }

    companion object {
        /** Länger ohne Messung (Adapter schweigt) = Lücke im Verlauf. */
        const val GAP_MS = 45_000L
        /** Zulässige Abweichung der gespeicherten Kurve; Spitzen bleiben dadurch erhalten. */
        private const val RPM_TOLERANCE = 40.0
        private const val TEMPERATURE_TOLERANCE = 0.9

        /** Punkte weglassen, die auf der Verbindungslinie der übrigen liegen (Douglas-Peucker über die Zeit). */
        fun simplify(samples: List<Sample>, tolerance: Double): List<Sample> {
            if (samples.size <= 2) return samples
            val keep = BooleanArray(samples.size)
            keep[0] = true; keep[samples.lastIndex] = true
            val stack = ArrayDeque(listOf(0 to samples.lastIndex))
            while (stack.isNotEmpty()) {
                val (from, to) = stack.removeLast()
                val a = samples[from]
                val slope = (samples[to].value - a.value).toDouble() / (samples[to].t - a.t).coerceAtLeast(1)
                fun off(i: Int) = abs(samples[i].value - a.value - slope * (samples[i].t - a.t))
                val far = (from + 1 until to).maxByOrNull(::off) ?: continue
                if (off(far) > tolerance) { keep[far] = true; stack += from to far; stack += far to to }
            }
            return samples.filterIndexed { i, _ -> keep[i] }
        }
    }
}
