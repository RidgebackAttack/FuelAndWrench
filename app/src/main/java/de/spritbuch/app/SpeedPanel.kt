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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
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
 * Strecke für die Karte, nach Geschwindigkeit gefärbt; Halte als dunkle Punkte, lange mit Schild,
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
        val marker = if (s.labelled) mapPin(mv, at, s.text(), stopColor, pinBg, pinText)
        else routeDot(mv, stopColor, android.graphics.Color.WHITE, ((if (s.standing < 30_000) 11 else 14) * mv.resources.displayMetrics.density).toInt())
            .apply { position = GeoPoint(at.lat, at.lon) }
        marker.apply { setOnMarkerClickListener { _, _ -> onStop(s); true } }
    }
    return speed.stops.filter { it.stopAndGo }.map { line(it.path, stopColor, 9f) } + track + markers
}

fun speedUnit(miles: Boolean) = if (miles) "mph" else "km/h"

/** Kurve im Verlauf unter der Karte; Werte wie angezeigt (Einheit des Fahrzeugs). */
private class Curve(
    val name: String, val sections: List<List<Sample>>, val text: (Int) -> String,
    /** Kennwerte der ganzen Fahrt. */
    val facts: List<String>,
    /** Wert zu einem Zeitpunkt, als Text; null = dort nicht gemessen. */
    val at: (Long) -> Int?,
    /** Werte, zwischen denen der Farbverlauf der Karte liegt. */
    val colors: IntRange? = null,
)

@Composable
private fun curves(speed: RouteSpeed, engine: EngineLog, trip: Trip, miles: Boolean): List<Curve> {
    fun shown(kmh: Int?) = RouteSpeed.shown(kmh ?: 0, miles)
    val drive = trip.driveMinutes
    val rpmUnit = str(R.string.curve_rpm_unit)
    val from = speed.points.first().t
    val to = speed.points.last().t
    @Composable fun of(curve: EngineCurve?, name: Int, text: (Int) -> String, more: @Composable (EngineCurve) -> String?): Curve? {
        val part = remember(curve, speed) { curve?.between(from, to)?.takeIf { it.sections.isNotEmpty() } } ?: return null
        return Curve(str(name), part.sections, text, listOfNotNull(str(R.string.curve_max, text(part.max)), more(part)), part::at)
    }
    return listOfNotNull(
        Curve(
            str(R.string.curve_speed), remember(speed, miles) { speed.sections.map { part -> part.map { Sample(it.t, shown(it.kmh)) } } }, { "$it ${speedUnit(miles)}" },
            listOfNotNull(
                // Aus Weg und Zeit berechnet ist nur der Schnitt zwischen zwei Punkten bekannt, kein Höchstwert
                if (speed.measured) str(R.string.curve_max, "${shown(speed.max)} ${speedUnit(miles)}") else str(R.string.speed_derived),
                if (drive > 0 && trip.distance > 0) str(R.string.trip_avg, (trip.distance * 60.0 / drive).roundToInt(), speedUnit(miles)) else null,
                if (speed.stops.isNotEmpty()) str(R.string.speed_standing, RouteSpeed.duration(speed.standing), speed.stops.sumOf { it.count }) else null,
            ),
            { shown(speed.at(it).kmh) }, shown(speed.scale.first)..shown(speed.scale.last),
        ),
        of(engine.rpm, R.string.curve_rpm, { "%,d %s".format(it, rpmUnit) }) { "Ø %,d %s".format(it.mean, rpmUnit) },
        of(engine.coolant, R.string.curve_coolant, { "$it °C" }) { engine.warmAfter?.let { ms -> str(R.string.curve_warm, EngineLog.WARM, RouteSpeed.duration(ms)) } },
    )
}

/** Verlauf unter der Karte: Geschwindigkeit, Drehzahl oder Kühlmittel; Antippen oder Ziehen wählt einen Zeitpunkt, den die Karte mit anzeigt. */
@Composable
fun SpeedPanel(speed: RouteSpeed, engine: EngineLog, trip: Trip, miles: Boolean, selected: GeoPt?, onSelect: (GeoPt) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    val curves = curves(speed, engine, trip, miles)
    var shown by remember { mutableIntStateOf(0) }
    val curve = curves.getOrElse(shown) { curves.first() }
    val stop = selected?.takeIf { it.kmh == 0 }?.let { speed.stopAt(it.t) }
    /** Im Stand steht statt 0 km/h die Dauer des Halts. */
    @Composable fun value(c: Curve, t: Long) = if (stop != null && c === curves.first()) stop.text() else c.at(t)?.let(c.text)
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (curves.size > 1) SegmentedChoice(curves.map { it.name }, curve.name) { name -> if (name.isNotEmpty()) shown = curves.indexOfFirst { it.name == name } }
        Row(Modifier.heightIn(min = 54.dp), verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                if (selected != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                        Text(value(curve, selected.t) ?: "–", style = MaterialTheme.typography.titleLarge)
                        val time = if (curve === curves.first()) stop?.from else null
                        Text(str(R.string.speed_at, (time ?: selected.t).time()), style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    val others = curves.filter { it !== curve }.mapNotNull { value(it, selected.t) }
                    if (others.isNotEmpty()) Text(others.joinToString(" · "), style = small, color = muted)
                } else Text(str(R.string.speed_hint), style = small, color = muted)
            }
            Column(horizontalAlignment = Alignment.End) { curve.facts.forEach { Text(it, style = small, color = muted, textAlign = TextAlign.End) } }
        }
        CurveChart(curve, speed, selected?.t) { onSelect(speed.at(it)) }
    }
}

@Composable
private fun CurveChart(curve: Curve, speed: RouteSpeed, selected: Long?, onSelect: (Long) -> Unit) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursor = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val plain = MaterialTheme.colorScheme.primary
    val label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val from = speed.points.first().t
    val span = (speed.points.last().t - from).coerceAtLeast(1L)
    val axis = remember(curve.sections) { ChartAxis.of(curve.sections.minOf { part -> part.minOf { it.value } }, curve.sections.maxOf { part -> part.maxOf { it.value } }) }
    val description = str(R.string.curve_chart, curve.name)
    val left = 38.dp
    Canvas(
        Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = description }.pointerInput(speed) {
            fun pick(x: Float) = onSelect(from + ((x - left.toPx()) / (size.width - left.toPx()) * span).toLong().coerceIn(0, span))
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
        fun y(v: Int) = bottom - (bottom - head) * (v - axis.from) / (axis.to - axis.from).toFloat()
        for (v in axis.lines) {
            drawLine(grid, Offset(left.toPx(), y(v)), Offset(size.width, y(v)), 1.dp.toPx())
            val m = measurer.measure("%,d".format(v), label)
            drawText(m, topLeft = Offset(left.toPx() - m.size.width - 6.dp.toPx(), y(v) - m.size.height / 2f))
        }
        listOf(0f, 0.5f, 1f).forEach { f ->
            val m = measurer.measure((from + (span * f).toLong()).time(), label)
            drawText(m, topLeft = Offset((x(from + (span * f).toLong()) - m.size.width * f), size.height - m.size.height))
        }
        // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
        val line = curve.colors?.let { Brush.verticalGradient(SPEED_COLORS, startY = y(it.first), endY = y(it.last)) } ?: SolidColor(plain)
        for (section in curve.sections) {
            val path = Path()
            section.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.t), y(p.value)) else path.lineTo(x(p.t), y(p.value)) }
            drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
        for (s in speed.stops) drawLine(cursor, Offset(x(s.from), bottom), Offset(x(s.to).coerceAtLeast(x(s.from) + 2.dp.toPx()), bottom), 5.dp.toPx())
        if (selected != null) {
            drawLine(cursor, Offset(x(selected), 0f), Offset(x(selected), bottom), 1.dp.toPx())
            curve.at(selected)?.let {
                val at = Offset(x(selected), y(it))
                drawCircle(surface, 6.dp.toPx(), at)
                drawCircle(cursor, 4.5.dp.toPx(), at)
            }
        }
    }
}
