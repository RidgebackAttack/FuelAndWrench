package de.spritbuch.app

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * GPX-Import ins Fahrtenbuch (z. B. eine Fahrt, die nur Dawarich kennt): Trackpunkte mit Uhrzeit lesen,
 * an längeren Lücken in einzelne Fahrten teilen, Kilometerstände aus den Nachbarfahrten vorschlagen.
 */
object GpxImport {
    /** Teilstück der Datei, das als eine Fahrt angeboten wird. */
    class Draft(val points: List<GeoPt>) {
        val start get() = points.first().t
        val end get() = points.last().t
        val km: Double by lazy { points.zipWithNext().sumOf { (a, b) -> Route.meters(a, b) } / 1000.0 }
    }

    /** Trackpunkte mit Uhrzeit (trkpt, sonst rtept); Punkte ohne Zeit werden übersprungen. */
    fun parse(text: String): List<GeoPt> {
        val out = ArrayList<GeoPt>()
        var lat: Double? = null
        var lon: Double? = null
        var time = 0L
        var kmh: Int? = null
        var inPoint = false
        val chars = StringBuilder()
        val handler = object : DefaultHandler() {
            private fun name(local: String?, q: String) = (local?.ifEmpty { null } ?: q).substringAfter(':')
            override fun startElement(uri: String?, local: String?, q: String, a: Attributes) {
                chars.setLength(0)
                if (name(local, q) in POINTS) {
                    inPoint = true; time = 0L; kmh = null
                    lat = a.getValue("lat")?.toDoubleOrNull()
                    lon = a.getValue("lon")?.toDoubleOrNull()
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { chars.append(ch, start, length) }
            override fun endElement(uri: String?, local: String?, q: String) {
                when (name(local, q)) {
                    "time" -> if (inPoint) time = parseTime(chars.toString().trim()) ?: 0L
                    // m/s: GPX 1.0 direkt am Punkt, sonst als Garmin-Erweiterung
                    "speed" -> if (inPoint) kmh = chars.toString().trim().toDoubleOrNull()?.takeIf { it in 0.0..150.0 }?.let { (it * 3.6).roundToInt() }
                    in POINTS -> {
                        val la = lat; val lo = lon
                        if (la != null && lo != null && time > 0) out += GeoPt(la, lo, time, kmh)
                        inPoint = false
                    }
                }
            }
            // Dateien kommen von außen: keine fremden Inhalte nachladen
            override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))
        }
        val factory = SAXParserFactory.newInstance()
        // Kennt nicht jeder Parser (Android); dort genügt resolveEntity
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        factory.newSAXParser().parse(InputSource(StringReader(text.removePrefix("\uFEFF"))), handler)
        return out.sortedBy { it.t }
    }

    /** Geschwindigkeit eines Punkts fürs GPX (Garmin-Erweiterung, m/s); leer, wenn nicht gemessen. */
    fun speedTag(kmh: Int?): String = kmh?.let {
        "<extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>${String.format(java.util.Locale.ROOT, "%.2f", it / 3.6)}</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions>"
    }.orEmpty()
    const val SPEED_NS = "xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\""

    private val POINTS = setOf("trkpt", "rtept")

    /** ISO 8601 mit „Z“ oder Zeitzonen-Versatz, mit oder ohne Sekundenbruchteile. */
    fun parseTime(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()

    /** An Lücken ab [gapMs] teilen; Stücke unter [minKm] (Fußwege, Ausreißer) fallen weg. */
    fun split(points: List<GeoPt>, gapMs: Long, minKm: Double = 1.0): List<Draft> {
        if (points.size < 2) return emptyList()
        val parts = ArrayList<MutableList<GeoPt>>()
        var cur = mutableListOf(points.first())
        for ((a, b) in points.zipWithNext()) {
            if (b.t - a.t >= gapMs) { parts += cur; cur = mutableListOf() }
            cur += b
        }
        parts += cur
        return parts.filter { it.size >= 2 }.map { Draft(it) }.filter { it.km >= minKm }
    }

    /**
     * Kilometerstände vorschlagen: Start = Ende der Fahrt davor, Ende = Beginn der Fahrt danach (wenn das zur
     * GPX-Länge passt), sonst Start + Länge. [dist] in der Einheit des Fahrzeugs. Ohne vorherige Fahrt wird vom nächsten bekannten km-Stand (nächste Fahrt oder
     * aktueller Stand) zurückgerechnet – um [rest] = diese und alle noch folgenden Fahrten der Datei bis dorthin.
     */
    fun suggestKm(trips: List<Trip>, start: Long, end: Long, dist: Int, odometer: Int, rest: Int = dist): Pair<Int, Int> {
        val live = trips.filter { !it.deleted }
        val prev = live.filter { it.endTime <= start }.maxByOrNull { it.endTime }
        val next = live.filter { it.startTime >= end }.minByOrNull { it.startTime }
        val a = prev?.endKm ?: ((next?.startKm ?: odometer) - maxOf(rest, dist))
        val fromNext = next?.startKm?.takeIf { it > a && abs(it - (a + dist)) <= maxOf(3, (dist * 0.15).roundToInt()) }
        return a to (fromNext ?: (a + dist))
    }
}
