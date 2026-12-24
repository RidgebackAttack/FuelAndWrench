package de.spritbuch.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Markierung auf der Karte bzw. Wegpunkt im GPX: Start, Pause (mit Dauer) oder Ziel. */
data class TripPin(val kind: Kind, val at: GeoPt, val time: Long, val pauseMs: Long = 0L) {
    enum class Kind { START, PAUSE, END }
}

/** Mehrere Fahrten (z. B. eines Tages) zusammen: Strecke, Markierungen, Summen. */
class TripGroup(val trips: List<Trip>, val routes: Map<String, List<GeoPt>>) {
    /** Älteste zuerst. */
    val ordered = trips.sortedBy { it.startTime }
    val start get() = ordered.first().startTime
    val end get() = ordered.last().endTime
    val distance get() = ordered.sumOf { it.distance }
    val driveMinutes get() = ordered.sumOf { it.driveMinutes }

    /** Pausen zwischen den Fahrten und innerhalb (zusammengeführte Fahrten, nur mit Uhrzeiten). */
    val pauseMinutes: Long get() {
        val between = ordered.zipWithNext().sumOf { (a, b) -> ((b.startTime - a.endTime) / 60_000L).coerceAtLeast(0) }
        return between + ordered.sumOf { it.pauseMinutes }
    }

    /** Strecke je Fahrt mit Uhrzeiten (ältere Fahrten: gleichmäßig verteilt). */
    fun timed(t: Trip): List<GeoPt> = routes[t.id]?.let { Route.withTimes(it, t.startTime, t.endTime) }.orEmpty()

    fun pins(): List<TripPin> {
        val out = ArrayList<TripPin>()
        val withRoute = ordered.filter { (routes[it.id]?.size ?: 0) >= 2 }
        if (withRoute.isEmpty()) return out
        val first = withRoute.first()
        out += TripPin(TripPin.Kind.START, routes.getValue(first.id).first(), first.startTime)
        withRoute.forEachIndexed { i, t ->
            val pts = routes.getValue(t.id)
            // Pausen innerhalb der Fahrt (zusammengeführt) – erkennbar an Zeitlücken
            Route.pauses(pts).forEach { (at, ms) -> out += TripPin(TripPin.Kind.PAUSE, at, at.t, ms) }
            // Pause bis zur nächsten Fahrt: am Ziel dieser Fahrt
            withRoute.getOrNull(i + 1)?.let { next ->
                val gap = next.startTime - t.endTime
                if (gap > 0) out += TripPin(TripPin.Kind.PAUSE, pts.last(), t.endTime, gap)
            }
        }
        val last = withRoute.last()
        out += TripPin(TripPin.Kind.END, routes.getValue(last.id).last(), last.endTime)
        return out
    }
}

/** GPX 1.1: je Fahrt ein Track mit Uhrzeiten, dazu Wegpunkte für Start, Pausen und Ziel. */
object Gpx {
    private fun iso() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun c(d: Double) = String.format(Locale.ROOT, "%.6f", d)

    fun build(v: Vehicle?, g: TripGroup): String {
        val fmt = iso()
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Fuel &amp; Wrench\" xmlns=\"http://www.topografix.com/GPX/1/1\" ").append(GpxImport.SPEED_NS).append(">\n")
        sb.append("  <metadata><name>").append(esc(v?.name ?: "Fuel & Wrench")).append("</name><time>")
            .append(fmt.format(java.util.Date(g.start))).append("</time></metadata>\n")
        for (p in g.pins()) {
            val name = when (p.kind) {
                TripPin.Kind.START -> str(R.string.pin_start, p.time.time())
                TripPin.Kind.PAUSE -> str(R.string.pin_pause, durText(p.pauseMs / 60_000L))
                TripPin.Kind.END -> str(R.string.pin_end, p.time.time())
            }
            sb.append("  <wpt lat=\"").append(c(p.at.lat)).append("\" lon=\"").append(c(p.at.lon)).append("\"><time>")
                .append(fmt.format(java.util.Date(p.time))).append("</time><name>").append(esc(name)).append("</name></wpt>\n")
        }
        for (t in g.ordered) {
            val pts = g.timed(t)
            if (pts.size < 2) continue
            sb.append("  <trk><name>").append(esc(t.startTime.dateTime() + listOf(t.startPlace, t.endPlace).filter { it.isNotBlank() }.joinToString(" → ", prefix = " ").trimEnd()))
                .append("</name><trkseg>\n")
            for (p in pts) {
                sb.append("    <trkpt lat=\"").append(c(p.lat)).append("\" lon=\"").append(c(p.lon)).append("\">")
                if (p.t > 0) sb.append("<time>").append(fmt.format(java.util.Date(p.t))).append("</time>")
                sb.append(GpxImport.speedTag(p.kmh))
                sb.append("</trkpt>\n")
            }
            sb.append("  </trkseg></trk>\n")
        }
        sb.append("</gpx>\n")
        return sb.toString()
    }

    /** GPX-Datei erzeugen und über das Teilen-Menü anbieten. */
    suspend fun share(ctx: Context, v: Vehicle?, trips: List<Trip>) {
        val file = withContext(Dispatchers.IO) {
            val routes = trips.filter { it.route }.mapNotNull { t -> Route.load(ctx, t.id)?.let { t.id to it } }.toMap()
            val g = TripGroup(trips, routes)
            val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
            val day = java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT).format(java.util.Date(g.start))
            File(dir, SafeName.forFile((v?.name ?: "fahrt") + "-" + day) + ".gpx").apply { writeText(build(v, g)) }
        }
        val uri = AttachmentStore.uri(ctx, file)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("application/gpx+xml")
            .putExtra(android.content.Intent.EXTRA_STREAM, uri)
            .putExtra(android.content.Intent.EXTRA_SUBJECT, "Fuel & Wrench – ${v?.name ?: ""}")
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(android.content.Intent.createChooser(send, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
