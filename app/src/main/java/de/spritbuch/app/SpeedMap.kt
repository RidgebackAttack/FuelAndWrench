package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.advancedpolyline.PolychromaticPaintList

/** Farbverlauf langsam–schnell und Farbe der Halte. */
internal val SPEED_COLORS = RouteSpeed.COLORS.map { Color(0xFF000000 or it.toLong()) }
private val STOP_COLOR = Color(0xFF1B1B1F)

/** Farberklärung auf der Karte mit den Werten dieser Fahrt; hell wie die Karte, auch im dunklen Design. */
@Composable
fun SpeedLegend(speed: RouteSpeed, miles: Boolean, modifier: Modifier = Modifier) {
    @Composable fun label(text: String) = Text(text, style = MaterialTheme.typography.labelSmall, color = STOP_COLOR)
    Row(
        modifier.background(Color.White.copy(alpha = 0.94f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        label("${RouteSpeed.shown(speed.scale.first, miles)}")
        Box(Modifier.size(72.dp, 6.dp).background(Brush.horizontalGradient(SPEED_COLORS), RoundedCornerShape(3.dp)))
        label("${RouteSpeed.shown(speed.scale.last, miles)} ${speedUnit(miles)}")
        if (speed.stops.isNotEmpty()) {
            Box(Modifier.padding(start = 6.dp).size(9.dp).background(STOP_COLOR, CircleShape))
            label(str(R.string.speed_stops))
        }
    }
}

/** „Halt 45 s“ oder „Stop-and-go 8 min“. */
internal fun RouteSpeed.Stop.text() = str(if (stopAndGo) R.string.speed_stop_go else R.string.speed_stop, RouteSpeed.duration(to - from))

/** Teilstück der Strecke zwischen zwei Punkten. */
private class Part(val from: Long, val to: Long, color: Color) {
    private val strong = color.toArgb()
    private val pale = lerp(color, Color.White, 0.72f).toArgb()
    fun color(section: TimeWindow?) = if (section == null || (to > section.from && from < section.to)) strong else pale
}

/**
 * Strecke für die Karte, nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, lange mit Schild,
 * Stop-and-go zusätzlich dunkel umrandet. Außerhalb von [section], dem vergrößerten Ausschnitt des Verlaufs, ist sie blass.
 */
fun speedOverlays(
    mv: MapView, speed: RouteSpeed, pinBg: Int, pinText: Int, line: (List<GeoPt>, Int, Float) -> Polyline, section: () -> TimeWindow?, onStop: (RouteSpeed.Stop) -> Unit,
): List<Overlay> {
    val stopColor = STOP_COLOR.toArgb()
    // Eine Linie mit eigener Farbe je Teilstück: zeichnet sich viel schneller als hunderte einzelne
    val parts = speed.runs.flatMap { r -> r.points.zipWithNext { a, b -> Part(a.t, b.t, SPEED_COLORS[r.level]) } }
    val track = line(listOf(speed.runs.first().points.first()) + speed.runs.flatMap { it.points.drop(1) }, stopColor, 4f)
    val paint = track.outlinePaint
    track.outlinePaintLists.add(PolychromaticPaintList(paint, { parts[it.coerceIn(parts.indices)].color(section()) }, false))
    val markers = speed.stops.map { s ->
        val at = s.path[s.path.size / 2]
        val marker = if (s.labelled) mapPin(mv, at, s.text(), stopColor, pinBg, pinText)
        else routeDot(mv, stopColor, android.graphics.Color.WHITE, ((if (s.standing < 30_000) 11 else 14) * mv.resources.displayMetrics.density).toInt())
            .apply { position = GeoPoint(at.lat, at.lon) }
        marker.apply { setOnMarkerClickListener { _, _ -> onStop(s); true } }
    }
    return speed.stops.filter { it.stopAndGo }.map { line(it.path, stopColor, 9f) } + track + markers
}

fun speedUnit(miles: Boolean) = if (miles) "mph" else "km/h"
