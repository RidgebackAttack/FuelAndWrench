package de.spritbuch.app

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Motorwerte, die der Adapter während der Fahrt liefert, in der Reihenfolge der Anzeige. Gerechnet und gespeichert wird in
 * ganzen Zahlen: [divisor] davon sind eine Einheit, angezeigt wird sie mit [digits] Nachkommastellen. [tolerance] ist die
 * zulässige Abweichung der gespeicherten Kurve (Spitzen bleiben dadurch erhalten), [axis] der mindestens gezeigte Bereich.
 * [lowest]: Aufschlussreich ist der niedrigste statt des höchsten Werts. [unit] fehlt, wenn sie je Sprache anders heißt.
 * Außerhalb von [real] ist es keine Messung, sondern ein Füllwert der Motorsteuerung.
 */
enum class EngineValue(
    val key: String, val unit: String?, val tolerance: Double, val divisor: Int = 1, val digits: Int = 0, val axis: IntRange = 0..10,
    val lowest: Boolean = false, val real: IntRange = Int.MIN_VALUE..Int.MAX_VALUE,
) {
    RPM("rpm", null, 40.0),
    /** Über dem Luftdruck. */
    BOOST("boost", "bar", 3.0, divisor = 100, digits = 2, axis = 0..50),
    /** Kraftstoff vor den Einspritzdüsen. */
    RAIL("rail", "bar", 20.0),
    COOLANT("coolant", "°C", 0.9),
    OIL("oil", "°C", 0.9),
    /** Mancher Motor hat nur einen Schalter; bei laufendem Motor meldet seine Steuerung dann einen festen, viel zu hohen Druck. */
    OIL_PRESSURE("oilPressure", "bar", 8.0, divisor = 100, digits = 1, axis = 0..100, lowest = true, real = 0..800),
    /** Angesaugte Luft; je nach Motor vor oder hinter dem Ladeluftkühler gemessen. */
    INTAKE("intake", "°C", 0.9),
    /** Abgas zwischen Turbolader und Katalysator. */
    EXHAUST("exhaust", "°C", 8.0, real = -40..1200),
    /** Genormter Ersatz für [EXHAUST]: gemessen oder berechnet, das entscheidet der Hersteller. */
    CATALYST("catalyst", "°C", 8.0),
    /** Unter 11 V ist eine Autobatterie leer, deshalb beginnt die Achse dort. */
    BATTERY("battery", "V", 4.0, divisor = 100, digits = 1, axis = 1100..1450, lowest = true);

    /** Der Motor muss dafür erst warm werden. */
    val warmsUp get() = this == COOLANT || this == OIL

    /** Zahl ohne Einheit. */
    fun number(value: Int, locale: Locale, digits: Int = this.digits): String = "%,.${digits}f".format(locale, value.toDouble() / divisor)

    /** Beschriftung der Hilfslinien. */
    fun line(value: Int, locale: Locale) = number(value, locale, digits.coerceAtMost(1))

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

/** Messwert zu einem Zeitpunkt (ms). */
data class Sample(val t: Long, val value: Int)

/** Verlauf eines Motorwerts in zeitlicher Folge; wo länger nicht gemessen wurde, beginnt ein neuer Abschnitt. */
data class EngineCurve(val sections: List<List<Sample>> = emptyList()) {
    val max: Int get() = sections.maxOf { part -> part.maxOf { it.value } }
    val min: Int get() = sections.minOf { part -> part.minOf { it.value } }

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
 * Motorwerte einer Fahrt, über den Adapter gelesen. Sie liegen als eigene kleine Datei neben der Strecke und haben eigene
 * Uhrzeiten, weil sie auch im Stand weiterlaufen.
 */
data class EngineLog(val curves: Map<EngineValue, EngineCurve> = emptyMap()) {
    operator fun get(value: EngineValue): EngineCurve? = curves[value]

    /** Fortsetzung derselben Fahrt anhängen. */
    operator fun plus(next: EngineLog) = EngineLog(
        (curves.keys + next.curves.keys).associateWith { EngineCurve(this[it]?.sections.orEmpty() + next[it]?.sections.orEmpty()) },
    )

    /** Nur das Stück zwischen [from] und [to], siehe [EngineCurve.between]. */
    fun between(from: Long, to: Long) = EngineLog(curves.mapValues { it.value.between(from, to) }.filterValues { it.sections.isNotEmpty() })

    /** Je Abschnitt eine Zeile: Name, Uhrzeiten und Werte; null ohne Messung. */
    fun encode(): String? = curves.toSortedMap().flatMap { (value, curve) ->
        curve.sections.map { part -> "${value.key} ${Route.encodeTimes(part.map { it.t })} ${Route.encodeValues(part.map { it.value })}" }
    }.joinToString("\n").ifEmpty { null }

    companion object {
        /** Gegenstück zu [encode]; Unlesbares, unbekannte Werte und Füllwerte bleiben weg. */
        fun decode(s: String?) = EngineLog(
            s.orEmpty().lines().mapNotNull { line ->
                val (name, times, values) = line.split(' ').takeIf { it.size == 3 } ?: return@mapNotNull null
                val value = EngineValue.of(name) ?: return@mapNotNull null
                runCatching {
                    val t = Route.decodeTimes(times)
                    val v = Route.decodeValues(values)
                    require(t.size == v.size && t.isNotEmpty() && v.all { it in value.real })
                    value to t.zip(v, ::Sample)
                }.getOrNull()
            }.groupBy({ it.first }, { it.second }).mapValues { EngineCurve(it.value) },
        )
    }
}

/** Senkrechte Achse eines Verlaufs mit runden Hilfslinien; beginnt bei 0, unter 0 bei der nächsten Linie darunter. */
class ChartAxis private constructor(val from: Int, val to: Int, val step: Int) {
    val lines: IntProgression get() = from..to step step

    companion object {
        /** [most]: höchstens so viele Hilfslinien über dem Anfang; [least]: mindestens gezeigter Bereich, sein Anfang ersetzt die 0. */
        fun of(min: Int, max: Int, most: Int, least: IntRange = 0..10): ChartAxis {
            val span = maxOf(max, least.last) - least.first
            val step = listOf(5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000).firstOrNull { span <= it * most } ?: (span / most)
            val from = if (min < least.first) Math.floorDiv(min, step) * step else least.first
            return ChartAxis(from, least.first + (span * 1.05).roundToInt().coerceAtLeast(span + 1), step)
        }
    }
}

/** Sammelt die Motorwerte der laufenden Fahrt; Zeitpunkte in Zeit seit dem Hochfahren. */
class EngineRecorder {
    private val samples = sortedMapOf<EngineValue, MutableList<Sample>>()

    fun add(value: EngineValue, at: Long, reading: Int) { samples.getOrPut(value, ::mutableListOf) += Sample(at, reading) }
    fun clear() = samples.clear()

    /** Stand bis jetzt; [clock] macht aus der Zeit seit dem Hochfahren die Uhrzeit. */
    fun log(clock: (Long) -> Long) = EngineLog(
        // Ohne Turbolader baut sich nie Ladedruck auf
        samples.filterNot { (value, list) -> value == EngineValue.BOOST && list.all { it.value < NO_BOOST } }
            .mapValues { (value, list) -> curve(list, value.tolerance, clock) },
    )

    private fun curve(samples: List<Sample>, tolerance: Double, clock: (Long) -> Long): EngineCurve {
        val sections = mutableListOf(mutableListOf(samples.first()))
        for ((a, b) in samples.zipWithNext()) if (b.t - a.t > GAP_MS) sections += mutableListOf(b) else sections.last() += b
        return EngineCurve(sections.map { part -> simplify(part, tolerance).map { it.copy(t = clock(it.t)) } })
    }

    companion object {
        /** Länger ohne Messung (Adapter schweigt) = Lücke im Verlauf. */
        const val GAP_MS = 45_000L
        /** 0,1 bar */
        private const val NO_BOOST = 10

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
