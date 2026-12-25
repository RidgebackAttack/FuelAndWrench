package de.spritbuch.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.advancedpolyline.PolychromaticPaintList
import kotlin.math.abs
import kotlin.math.roundToInt

/** Farbverlauf langsam–schnell und Farbe der Halte. */
private val SPEED_COLORS = RouteSpeed.COLORS.map { Color(0xFF000000 or it.toLong()) }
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
private fun RouteSpeed.Stop.text() = str(if (stopAndGo) R.string.speed_stop_go else R.string.speed_stop, RouteSpeed.duration(to - from))

/**
 * Strecke für die Karte, nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, ab einer Minute mit Schild,
 * Stop-and-go zusätzlich dunkel umrandet.
 */
fun speedOverlays(
    mv: MapView, speed: RouteSpeed, pinBg: Int, pinText: Int, line: (List<GeoPt>, Int, Float) -> Polyline, onStop: (RouteSpeed.Stop) -> Unit,
): List<Overlay> {
    val stopColor = STOP_COLOR.toArgb()
    // Eine Linie mit eigener Farbe je Teilstück: zeichnet sich viel schneller als hunderte einzelne
    val colors = speed.runs.flatMap { r -> List(r.points.size - 1) { SPEED_COLORS[r.level].toArgb() } }
    val track = line(listOf(speed.runs.first().points.first()) + speed.runs.flatMap { it.points.drop(1) }, stopColor, 4f)
    val paint = track.outlinePaint
    track.outlinePaintLists.add(PolychromaticPaintList(paint, { colors[it.coerceIn(colors.indices)] }, false))
    val markers = speed.stops.map { s ->
        val at = s.path[s.path.size / 2]
        val ms = s.to - s.from
        val marker = if (s.stopAndGo || ms >= LABEL_MS) mapPin(mv, at, s.text(), stopColor, pinBg, pinText)
        else routeDot(mv, stopColor, android.graphics.Color.WHITE, ((if (ms < LABEL_MS / 2) 11 else 14) * mv.resources.displayMetrics.density).toInt())
            .apply { position = GeoPoint(at.lat, at.lon) }
        marker.apply { setOnMarkerClickListener { _, _ -> onStop(s); true } }
    }
    return speed.stops.filter { it.stopAndGo }.map { line(it.path, stopColor, 9f) } + track + markers
}

/** Ab dieser Dauer steht sie auch auf der Karte. */
private const val LABEL_MS = 57_500L

fun speedUnit(miles: Boolean) = if (miles) "mph" else "km/h"

/** Geschwindigkeitsverlauf unter der Karte; Antippen oder Ziehen wählt einen Punkt, den die Karte mit anzeigt. */
@Composable
fun SpeedPanel(speed: RouteSpeed, trip: Trip, miles: Boolean, selected: GeoPt?, onSelect: (GeoPt) -> Unit) {
    fun text(kmh: Int) = "${RouteSpeed.shown(kmh, miles)} ${speedUnit(miles)}"
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val stop = selected?.takeIf { it.kmh == 0 }?.let { speed.stopAt(it.t) }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                if (selected != null) {
                    Text(stop?.text() ?: text(selected.kmh ?: 0), style = MaterialTheme.typography.titleLarge)
                    Text(str(R.string.speed_at, (stop?.from ?: selected.t).time()), style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(bottom = 2.dp))
                } else Text(str(R.string.speed_hint), style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                // Aus Weg und Zeit berechnet ist nur der Schnitt zwischen zwei Punkten bekannt, kein Höchstwert
                Text(if (speed.measured) str(R.string.speed_max, text(speed.max)) else str(R.string.speed_derived),
                    style = MaterialTheme.typography.bodySmall, color = muted, textAlign = TextAlign.End)
                val min = trip.driveMinutes
                if (min > 0 && trip.distance > 0) {
                    Text(str(R.string.trip_avg, (trip.distance * 60.0 / min).roundToInt(), speedUnit(miles)), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (speed.stops.isNotEmpty()) {
                    Text(str(R.string.speed_standing, RouteSpeed.duration(speed.standing), speed.stops.sumOf { it.count }), style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
        }
        SpeedChart(speed, miles, selected, onSelect)
    }
}

@Composable
private fun SpeedChart(speed: RouteSpeed, miles: Boolean, selected: GeoPt?, onSelect: (GeoPt) -> Unit) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursor = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val from = speed.points.first().t
    val span = (speed.points.last().t - from).coerceAtLeast(1L)
    val top = RouteSpeed.shown(speed.max, miles).coerceAtLeast(10)
    val every = if (top > 60) 50 else 20
    val description = str(R.string.speed_chart)
    val left = 34.dp
    Canvas(
        Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = description }.pointerInput(speed) {
            fun pick(x: Float) {
                val t = from + ((x - left.toPx()) / (size.width - left.toPx()) * span).toLong()
                onSelect(speed.points.minBy { abs(it.t - t) })
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                pick(down.position.x)
                horizontalDrag(down.id) { it.consume(); pick(it.position.x) }
            }
        },
    ) {
        val bottom = size.height - 18.dp.toPx()
        val head = 6.dp.toPx()
        fun x(t: Long) = left.toPx() + (size.width - left.toPx()) * (t - from) / span
        fun y(v: Float) = bottom - (bottom - head) * v / (top * 1.05f)
        for (v in 0..top step every) {
            drawLine(grid, Offset(left.toPx(), y(v.toFloat())), Offset(size.width, y(v.toFloat())), 1.dp.toPx())
            val m = measurer.measure(v.toString(), label)
            drawText(m, topLeft = Offset(left.toPx() - m.size.width - 6.dp.toPx(), y(v.toFloat()) - m.size.height / 2f))
        }
        listOf(0f, 0.5f, 1f).forEach { f ->
            val m = measurer.measure((from + (span * f).toLong()).time(), label)
            drawText(m, topLeft = Offset((x(from + (span * f).toLong()) - m.size.width * f), size.height - m.size.height))
        }
        // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
        fun height(kmh: Int) = y(RouteSpeed.shown(kmh, miles).toFloat())
        val line = Brush.verticalGradient(SPEED_COLORS, startY = height(speed.scale.first), endY = height(speed.scale.last))
        for (section in speed.sections) {
            val path = Path()
            section.forEachIndexed { i, p ->
                val at = Offset(x(p.t), height(p.kmh ?: 0))
                if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
        for (s in speed.stops) drawLine(cursor, Offset(x(s.from), bottom), Offset(x(s.to).coerceAtLeast(x(s.from) + 2.dp.toPx()), bottom), 5.dp.toPx())
        if (selected != null) {
            val at = Offset(x(selected.t), height(selected.kmh ?: 0))
            drawLine(cursor, Offset(at.x, 0f), Offset(at.x, bottom), 1.dp.toPx())
            drawCircle(surface, 6.dp.toPx(), at)
            drawCircle(cursor, 4.5.dp.toPx(), at)
        }
    }
}
