package de.spritbuch.garage.export

import de.spritbuch.app.Trip
import java.time.Instant

/** Einfache Textformate: CSV für Tabellenprogramme, GPX für aufgezeichnete Strecken. */
object Plain {
    /** Deutsches Excel-CSV: Semikolon, Dezimalkomma, UTF-8 mit Kennung. Einheiten stehen in der Kopfzeile. */
    fun csv(r: Report, s: Section): String = buildString {
        append('\uFEFF')
        fun line(cells: List<String>) = append(cells.joinToString(";") { c -> if (c.any { it in ";\"\n\r" }) "\"" + c.replace("\"", "\"\"") + "\"" else c }).append("\r\n")
        s.blocks.forEach { b ->
            when (b) {
                is Sub -> line(listOf(b.text))
                is Note -> line(listOf(b.text))
                is Pairs -> b.items.forEach { line(it.toList()) }
                is Table -> {
                    // Einheit in die Kopfzeile, wenn sie für die ganze Spalte gilt; sonst bleibt sie am Wert
                    val units = b.columns.indices.map { i -> b.rows.mapNotNull { (it[i] as? Num)?.takeIf { n -> n.value != null }?.unit }.distinct().singleOrNull() }
                    line(b.columns.mapIndexed { i, c -> c.title + units[i].orEmpty().let { if (it.isEmpty()) "" else " ($it)" } })
                    b.rows.forEach { row ->
                        line(row.mapIndexed { i, c -> if (c is Num && c.value != null) Report.number(c.value, c.decimals, grouping = false) + if (units[i] == null) " " + c.unit else "" else r.text(c) })
                    }
                }
            }
        }
    }

    /** Aufgezeichneter Punkt; [t] fehlt bei Strecken aus älteren App-Versionen. */
    class Point(val lat: Double, val lon: Double, val t: Long?)

    /** Eine Datei mit einer Spur je Fahrt. */
    fun gpx(trips: List<Pair<Trip, List<Point>>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Fuel &amp; Wrench Garage" xmlns="http://www.topografix.com/GPX/1/1">""")
        trips.forEach { (t, points) ->
            val name = listOf(t.startPlace, t.endPlace).filter { it.isNotBlank() }.joinToString(" → ").ifEmpty { "Fahrt" }
            append("<trk><name>${xml(name)}</name><desc>${Instant.ofEpochMilli(t.startTime)}</desc><trkseg>")
            points.forEach { p -> append("""<trkpt lat="${p.lat}" lon="${p.lon}">${p.t?.let { "<time>${Instant.ofEpochMilli(it)}</time>" }.orEmpty()}</trkpt>""") }
            append("</trkseg></trk>")
        }
        append("</gpx>")
    }

    /** Streckendateien der App: Google-Polyline und, wenn vorhanden, die Uhrzeiten dazu. */
    fun route(polyline: String, times: String?): List<Point> {
        val steps = differences(polyline.trim())
        val at = times?.let { t -> differences(t.trim()).runningReduce(Long::plus).map { it * 1000 } }?.takeIf { it.size == steps.size / 2 }
        var lat = 0L
        var lon = 0L
        return List(steps.size / 2) { i ->
            lat += steps[2 * i]
            lon += steps[2 * i + 1]
            Point(lat / 1e5, lon / 1e5, at?.get(i))
        }
    }

    private fun differences(s: String): List<Long> {
        val out = mutableListOf<Long>()
        var value = 0L
        var shift = 0
        for (c in s) {
            val b = c.code - 63
            value = value or ((b and 0x1f).toLong() shl shift)
            shift += 5
            if (b < 0x20) {
                out += if (value and 1L != 0L) (value shr 1).inv() else value shr 1
                value = 0
                shift = 0
            }
        }
        return out
    }
}
