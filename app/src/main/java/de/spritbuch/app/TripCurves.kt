package de.spritbuch.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Was im Verlauf gewählt ist; die Karte zeigt es mit an: ein Zeitpunkt und der vergrößerte Ausschnitt. */
@Stable
class TripFocus(speed: RouteSpeed) {
    var point by mutableStateOf<GeoPt?>(null)
    var window by mutableStateOf(TimeWindow(speed.points.first().t, speed.points.last().t))
}

/** Kurve im Verlauf einer Fahrt; Werte wie angezeigt (Einheit des Fahrzeugs). */
private class Curve(
    /** Kennung in [Prefs.tripCurves]. */
    val key: String,
    val name: String, val sections: List<List<Sample>>, val text: (Int) -> String,
    /** Kennwerte der ganzen Fahrt. */
    val facts: List<String>,
    /** Wert zu einem Zeitpunkt; null = dort nicht gemessen. */
    val at: (Long) -> Int?,
    /** Werte, zwischen denen der Farbverlauf der Karte liegt. */
    val colors: IntRange? = null,
    /** Motorwert mit eigener Farbe; null bei der Geschwindigkeit. */
    val value: EngineValue? = null,
    val tint: Color = Color.Unspecified,
) {
    /** Kühlmittel und Öl teilen sich auf Wunsch ein Feld. */
    val warmsUp get() = value?.warmsUp == true
    /** Name und Farbe vor den Kennwerten: Mehrere Werte haben dieselbe Einheit. */
    val isNamed get() = value != null && value != EngineValue.RPM
    fun line(v: Int) = value?.line(v, appLocale()) ?: v.toString()

    val min = sections.minOf { part -> part.minOf { it.value } }
    val max = sections.maxOf { part -> part.maxOf { it.value } }
}

@Composable
private fun curves(speed: RouteSpeed, engine: EngineLog, trip: Trip, miles: Boolean): List<Curve> {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    fun shown(kmh: Int?) = RouteSpeed.shown(kmh ?: 0, miles)
    val drive = trip.driveMinutes
    val from = speed.points.first().t
    val to = speed.points.last().t
    @Composable fun of(value: EngineValue): Curve? {
        val curve = engine[value]
        val part = remember(curve, speed) { curve?.between(from, to)?.takeIf { it.sections.isNotEmpty() } } ?: return null
        val facts = listOfNotNull(
            if (value.lowest) str(R.string.curve_min, value.text(part.min)) else str(R.string.curve_max, value.text(part.max)),
            if (value.warmsUp) curve?.warmAfter?.let { str(R.string.curve_warm, EngineCurve.WARM, RouteSpeed.duration(it)) } else "Ø " + value.text(part.mean),
        )
        return Curve(value.key, str(value.label), part.sections, value::text, facts, part::at, value = value, tint = value.tint(dark) ?: MaterialTheme.colorScheme.primary)
    }
    return listOfNotNull(
        Curve(
            "speed", str(R.string.curve_speed), remember(speed, miles) { speed.sections.map { part -> part.map { Sample(it.t, shown(it.kmh)) } } }, { "$it ${speedUnit(miles)}" },
            listOfNotNull(
                // Aus Weg und Zeit berechnet ist nur der Schnitt zwischen zwei Punkten bekannt, kein Höchstwert
                if (speed.measured) str(R.string.curve_max, "${shown(speed.max)} ${speedUnit(miles)}") else str(R.string.speed_derived),
                if (drive > 0 && trip.distance > 0) str(R.string.trip_avg, (trip.distance * 60.0 / drive).roundToInt(), speedUnit(miles)) else null,
                if (speed.stops.isNotEmpty()) str(R.string.speed_standing, RouteSpeed.duration(speed.standing), speed.stops.sumOf { it.count }) else null,
            ),
            { shown(speed.at(it).kmh) }, shown(speed.scale.first)..shown(speed.scale.last),
        ),
    ) + EngineValue.entries.mapNotNull { of(it) }
}

/** Farbe einer Kurve; null = Akzentfarbe des Designs. */
private fun EngineValue.tint(dark: Boolean): Color? = when (this) {
    EngineValue.RPM -> null
    EngineValue.BOOST -> Color(if (dark) 0xFFC08BE8 else 0xFF7A3FA8)
    EngineValue.RAIL -> Color(if (dark) 0xFF4DB6AC else 0xFF00796B)
    EngineValue.COOLANT -> Color(if (dark) 0xFF5A9BF0 else 0xFF2F6FD0)
    EngineValue.OIL -> Color(if (dark) 0xFFCF8E1F else 0xFFB86E00)
    EngineValue.OIL_PRESSURE -> Color(if (dark) 0xFFDD92CF else 0xFFA03D8F)
    EngineValue.INTAKE -> Color(if (dark) 0xFF9FB0C3 else 0xFF5D6D7E)
    // Ein Fahrzeug hat nur einen der beiden
    EngineValue.EXHAUST, EngineValue.CATALYST -> Color(if (dark) 0xFFE58A9B else 0xFFB3405A)
    EngineValue.BATTERY -> Color(if (dark) 0xFF9CB85A else 0xFF56721A)
}

/**
 * Verlauf einer Fahrt: Geschwindigkeit und Motorwerte, einzeln zu- und abschaltbar; die beiden Temperaturen auf Wunsch in
 * einem gemeinsamen Feld. Antippen oder Ziehen wählt einen Zeitpunkt, zwei Finger vergrößern die Zeitachse aller
 * Kurven; beides steht in [focus]. [maxHeight]: so hoch darf er werden, damit die Karte Platz behält.
 */
@Composable
fun TripCurves(speed: RouteSpeed, engine: EngineLog, trip: Trip, miles: Boolean, focus: TripFocus, maxHeight: Dp, modifier: Modifier = Modifier) {
    val selected = focus.point
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val curves = curves(speed, engine, trip, miles)
    var keys by remember { mutableStateOf(prefs.tripCurves) }
    var joined by remember { mutableStateOf(prefs.tripTempsJoined) }
    val shown = curves.filter { it.key in keys }.ifEmpty { curves.take(1) }
    val temperatures = shown.filter { it.warmsUp }
    val lanes = if (joined && temperatures.size > 1) (shown - temperatures.toSet()).map { listOf(it) } + listOf(temperatures) else shown.map { listOf(it) }
    // Zwei Knöpfe neben der Uhrzeit passen nur auf breite Bildschirme
    val linksBelow = focus.window.zoomed && temperatures.size > 1 && windowWidth() < 440.dp
    fun value(c: Curve) = selected?.let { c.at(it.t) }?.let(c.text) ?: "–"
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surface).heightIn(max = maxHeight * MORE_HEIGHT)) {
        // So wenige Reihen von Schaltern, wie deren Breite zulässt; bis zu vier passen immer nebeneinander
        val rows = (1..curves.size).first { n -> perRow(curves.size, n) <= 4 || (maxWidth - 32.dp) / perRow(curves.size, n) >= SWITCH_WIDTH }
        val perRow = perRow(curves.size, rows)
        Column(Modifier.verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (curves.size > 1) CurveSwitches(curves, perRow, shown, ::value) { c ->
                // Eine Kurve bleibt immer stehen
                val next = curves.filter { (it in shown) != (it === c) }.map { it.key }.toSet()
                if (next.isNotEmpty()) { keys = next; prefs.tripCurves = next }
            }
            val links: @Composable () -> Unit = {
                if (focus.window.zoomed) Link(R.string.curve_whole) { focus.window = focus.window.whole }
                if (temperatures.size > 1) Link(if (joined) R.string.temps_split else R.string.temps_join) { joined = !joined; prefs.tripTempsJoined = joined }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (selected != null && curves.size == 1) Text(value(curves.first()), style = MaterialTheme.typography.titleMedium)
                val stop = selected?.takeIf { it.kmh == 0 }?.let { speed.stopAt(it.t) }
                Text(
                    if (selected == null) str(R.string.speed_hint) else listOfNotNull(str(R.string.speed_at, selected.t.clock(focus.window)), stop?.text()).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f),
                )
                if (!linksBelow) links()
            }
            if (linksBelow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) { links() }
            // Was nach Schaltern, Uhrzeit, Zeitachse und Kennwerten übrig ist, teilen sich die Felder
            val free = maxHeight - (if (linksBelow) 148.dp else 124.dp) - 50.dp * (rows - 1) - lanes.fold(0.dp) { sum, l -> sum + factsHeight(l) }
            CurveChart(lanes, speed, focus, scrolls = scroll.maxValue in 1 until Int.MAX_VALUE, (free / lanes.size).coerceIn(32.dp, if (lanes.size == 1) 100.dp else 66.dp))
        }
    }
}

/** Mit vielen Kurven darf der Verlauf so viel höher werden als vorgesehen; darüber hinaus lässt er sich schieben. */
private const val MORE_HEIGHT = 1.25f
private val SWITCH_WIDTH = 84.dp

/** So viele Schalter stehen nebeneinander, wenn sich [curves] auf [rows] Reihen verteilen. */
private fun perRow(curves: Int, rows: Int) = (curves + rows - 1) / rows

@Composable
private fun Link(text: Int, onClick: () -> Unit) = Text(
    str(text), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp),
)

/** Uhrzeit, in kurzen Ausschnitten mit Sekunden. */
private fun Long.clock(w: TimeWindow) = if (w.short) timeSeconds() else time()

/** Messwerte im Ausschnitt, dazu je einer davor und danach: Die Linie läuft bis an den Rand. */
private fun List<Sample>.inside(w: TimeWindow): List<Sample> {
    if (first().t > w.to || last().t < w.from) return emptyList()
    val start = indexOfLast { it.t <= w.from }.coerceAtLeast(0)
    val end = indexOfFirst { it.t >= w.to }.let { if (it < 0) lastIndex else it }
    return subList(start, end + 1)
}

/**
 * Ein Finger wählt den Zeitpunkt, zwei vergrößern und schieben den Ausschnitt, ein Doppeltipp zeigt wieder die ganze Fahrt.
 * Links der Kurven stehen [left] Pixel Achse. [scrolls]: Senkrecht schiebt ein Finger den ganzen Verlauf.
 */
private suspend fun PointerInputScope.curveGestures(speed: RouteSpeed, focus: TripFocus, left: Float, scrolls: Boolean) {
    var tap: PointerInputChange? = null
    awaitEachGesture {
        val down = awaitFirstDown()
        val before = focus.point
        val width = size.width - left
        fun part(x: Float) = ((x - left) / width).coerceIn(0f, 1f)
        fun pick(x: Float) { focus.point = focus.window.run { speed.at(from + (part(x) * span).toLong()) } }
        down.consume()
        pick(down.position.x)
        var pinched = false
        // Bis die Richtung feststeht, gehört die Bewegung noch niemandem
        var mine = !scrolls
        var last = down
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } > 1) {
                // Der erste Finger gehörte schon zum Vergrößern: Auswahl von vorher wiederherstellen
                if (!pinched) focus.point = before
                pinched = true
                val center = event.calculateCentroid()
                if (center.isSpecified) focus.window = focus.window.zoom(event.calculateZoom(), part(center.x), event.calculatePan().x / width)
            } else if (!pinched) {
                last = event.changes.first()
                val way = last.position - down.position
                if (!mine && abs(way.y) > viewConfiguration.touchSlop && abs(way.y) > abs(way.x)) {
                    focus.point = before
                    return@awaitEachGesture
                }
                if (abs(way.x) > viewConfiguration.touchSlop) mine = true
                if (last.positionChanged()) pick(last.position.x)
            }
            if (mine || pinched) event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        fun near(a: Offset, b: Offset) = (a - b).getDistance() < 4 * viewConfiguration.touchSlop
        val tapped = last.takeIf { !pinched && near(down.position, it.position) }
        val again = tapped != null && tap?.let { down.uptimeMillis - it.uptimeMillis < viewConfiguration.doubleTapTimeoutMillis && near(it.position, down.position) } == true
        if (again) focus.window = focus.window.whole
        tap = tapped.takeIf { !again }
    }
}

/** Schalter je Kurve, [perRow] nebeneinander; darin steht zugleich ihr Wert zum gewählten Zeitpunkt, auch wenn sie ausgeblendet ist. */
@Composable
private fun CurveSwitches(curves: List<Curve>, perRow: Int, shown: List<Curve>, value: (Curve) -> String, onToggle: (Curve) -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, outline, shape)) {
        curves.chunked(perRow).forEachIndexed { r, row ->
            if (r > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(outline))
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                row.forEachIndexed { i, c ->
                    if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(outline))
                    CurveSwitch(c, c in shown, value(c), Modifier.weight(1f)) { onToggle(c) }
                }
                // Lücken in der letzten Reihe, damit die Schalter untereinander stehen
                repeat(perRow - row.size) {
                    Box(Modifier.width(1.dp).fillMaxHeight().background(outline))
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun CurveSwitch(c: Curve, on: Boolean, value: String, modifier: Modifier, onToggle: () -> Unit) {
    val color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    Column(
        modifier.background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).toggleable(on) { onToggle() }.padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(c.name, style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = MaterialTheme.typography.titleSmall, color = color, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Platz über einem Feld für die Kennwerte, je Kurve eine Zeile. */
private fun factsHeight(lane: List<Curve>) = 10.dp + FACTS_LINE * lane.size
private val FACTS_LINE = 16.dp
private val TIMES = 18.dp

/** Felder untereinander, jedes [height] hoch mit eigener Achse für seine Kurven, alle über demselben Ausschnitt der Zeit. */
@Composable
private fun CurveChart(lanes: List<List<Curve>>, speed: RouteSpeed, focus: TripFocus, scrolls: Boolean, height: Dp) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val cursor = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val label = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val window = focus.window
    val selected = focus.point?.t?.takeIf { it in window }
    val description = str(R.string.curve_chart, lanes.flatten().joinToString { it.name })
    val left = 38.dp
    Canvas(
        Modifier.fillMaxWidth().height(lanes.fold(TIMES) { sum, l -> sum + factsHeight(l) + height }).semantics { contentDescription = description }
            .pointerInput(speed, focus, scrolls) { curveGestures(speed, focus, left.toPx(), scrolls) },
    ) {
        fun x(t: Long) = left.toPx() + (size.width - left.toPx()) * (t - window.from) / window.span
        listOf(0f, 0.5f, 1f).forEach { f ->
            val t = window.from + (window.span * f).toLong()
            val m = measurer.measure(t.clock(window), label)
            drawText(m, topLeft = Offset(x(t) - m.size.width * f, size.height - m.size.height))
        }
        if (selected != null) drawLine(cursor, Offset(x(selected), factsHeight(lanes.first()).toPx()), Offset(x(selected), size.height - TIMES.toPx()), 1.dp.toPx())
        var bottom = 0f
        for (lane in lanes) {
            lane.forEachIndexed { i, c ->
                val y = bottom + (8.dp + FACTS_LINE * i).toPx()
                val indent = if (c.isNamed) 14.dp.toPx() else 0f
                val text = (if (c.isNamed) c.name + ": " else "") + c.facts.joinToString(" · ")
                val m = measurer.measure(text, label, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (size.width - indent).toInt()))
                if (c.isNamed) drawCircle(c.tint, 4.dp.toPx(), Offset(4.dp.toPx(), y + m.size.height / 2f))
                drawText(m, topLeft = Offset(indent, y))
            }
            bottom += (factsHeight(lane) + height).toPx()
            val base = bottom
            val axis = ChartAxis.of(lane.minOf { it.min }, lane.maxOf { it.max }, if (height > 80.dp) 5 else if (height > 48.dp) 4 else 2, lane.first().value?.axis ?: 0..10)
            fun y(v: Int) = base - (height.toPx() - 4.dp.toPx()) * (v - axis.from) / (axis.to - axis.from).toFloat()
            for (v in axis.lines) {
                drawLine(grid, Offset(left.toPx(), y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val m = measurer.measure(lane.first().line(v), label)
                drawText(m, topLeft = Offset(left.toPx() - m.size.width - 6.dp.toPx(), y(v) - m.size.height / 2f))
            }
            clipRect(left.toPx() - 1.dp.toPx()) {
                for (c in lane) {
                    // Die Höhe bestimmt die Geschwindigkeit und damit die Farbe – wie auf der Karte
                    val line = c.colors?.let { Brush.verticalGradient(SPEED_COLORS, startY = y(it.first), endY = y(it.last)) } ?: SolidColor(c.tint)
                    for (section in c.sections) {
                        val path = Path()
                        section.inside(window).forEachIndexed { k, p -> if (k == 0) path.moveTo(x(p.t), y(p.value)) else path.lineTo(x(p.t), y(p.value)) }
                        drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                // Halte als Balken auf der Grundlinie, so lang wie die Standzeit
                for (s in speed.stops) drawLine(cursor, Offset(x(s.from), base), Offset(x(s.to).coerceAtLeast(x(s.from) + 2.dp.toPx()), base), 5.dp.toPx())
            }
            if (selected != null) for (c in lane) c.at(selected)?.let {
                drawCircle(surface, 6.dp.toPx(), Offset(x(selected), y(it)))
                drawCircle(if (c.isNamed) c.tint else cursor, 4.5.dp.toPx(), Offset(x(selected), y(it)))
            }
        }
    }
}
