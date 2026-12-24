package de.spritbuch.garage.export

import de.spritbuch.app.GeoPt
import de.spritbuch.app.GpxImport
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

    /** Eine Datei mit einer Spur je Fahrt. */
    fun gpx(trips: List<Pair<Trip, List<GeoPt>>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Fuel &amp; Wrench Garage" xmlns="http://www.topografix.com/GPX/1/1" ${GpxImport.SPEED_NS}>""")
        trips.forEach { (t, points) ->
            val name = listOf(t.startPlace, t.endPlace).filter { it.isNotBlank() }.joinToString(" → ").ifEmpty { "Fahrt" }
            append("<trk><name>${xml(name)}</name><desc>${Instant.ofEpochMilli(t.startTime)}</desc><trkseg>")
            points.forEach { p -> append("""<trkpt lat="${p.lat}" lon="${p.lon}">${if (p.t > 0) "<time>${Instant.ofEpochMilli(p.t)}</time>" else ""}${GpxImport.speedTag(p.kmh)}</trkpt>""") }
            append("</trkseg></trk>")
        }
        append("</gpx>")
    }
}
