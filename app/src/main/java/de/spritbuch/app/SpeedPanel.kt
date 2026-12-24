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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Farben der Stufen aus [RouteSpeed.limits], langsam (hell) nach schnell (dunkel). */
val SPEED_COLORS = listOf(0xFF86B6EF, 0xFF5598E7, 0xFF2A78D6, 0xFF1C5CAB, 0xFF0D366B).map { Color(it) }
private val LEGEND_TEXT = Color(0xFF1B1B1F)

/** Farberklärung auf der Karte; hell wie diese, auch im dunklen Design. */
@Composable
fun SpeedLegend(miles: Boolean, modifier: Modifier = Modifier) {
    val limits = RouteSpeed.limits(miles)
    val labels = listOf(str(R.string.speed_upto, limits.first())) + limits.drop(1).map { it.toString() } + str(R.string.speed_over, limits.last())
    Row(
        modifier.background(Color.White.copy(alpha = 0.94f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(speedUnit(miles), style = MaterialTheme.typography.labelSmall, color = LEGEND_TEXT)
        labels.forEachIndexed { i, l ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp, 5.dp).background(SPEED_COLORS[i], RoundedCornerShape(3.dp)))
                Text(l, style = MaterialTheme.typography.labelSmall, color = LEGEND_TEXT)
            }
        }
    }
}

fun speedUnit(miles: Boolean) = if (miles) "mph" else "km/h"

/** Geschwindigkeitsverlauf unter der Karte; Antippen oder Ziehen wählt einen Punkt, den die Karte mit anzeigt. */
@Composable
fun SpeedPanel(speed: RouteSpeed, trip: Trip, miles: Boolean, selected: GeoPt?, onSelect: (GeoPt) -> Unit) {
    fun text(kmh: Int) = "${RouteSpeed.shown(kmh, miles)} ${speedUnit(miles)}"
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                if (selected != null) {
                    Text(text(selected.kmh ?: 0), style = MaterialTheme.typography.titleLarge)
                    Text(str(R.string.speed_at, selected.t.time()), style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(bottom = 2.dp))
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
            }
        }
        SpeedChart(speed, miles, selected, onSelect)
    }
}

@Composable
private fun SpeedChart(speed: RouteSpeed, miles: Boolean, selected: GeoPt?, onSelect: (GeoPt) -> Unit) {
    val line = SPEED_COLORS[2]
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
        for (section in speed.sections) {
            val path = Path()
            section.forEachIndexed { i, p ->
                val at = Offset(x(p.t), y(RouteSpeed.shown(p.kmh ?: 0, miles).toFloat()))
                if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (selected != null) {
            val at = Offset(x(selected.t), y(RouteSpeed.shown(selected.kmh ?: 0, miles).toFloat()))
            drawLine(cursor, Offset(at.x, 0f), Offset(at.x, bottom), 1.dp.toPx())
            drawCircle(surface, 6.dp.toPx(), at)
            drawCircle(cursor, 4.5.dp.toPx(), at)
        }
    }
}
