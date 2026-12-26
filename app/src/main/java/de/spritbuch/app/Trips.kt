package de.spritbuch.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reiter der Fahrzeugseite; in den Einstellungen einzeln ausblendbar (außer der Übersicht). */
object Tabs {
    const val OVERVIEW = "overview"
    const val REFUELS = "refuels"
    const val SERVICE = "service"
    const val COSTS = "costs"
    const val TRIPS = "trips"
    val ALL = listOf(OVERVIEW, REFUELS, SERVICE, COSTS, TRIPS)

    fun title(key: String): String = when (key) {
        REFUELS -> str(R.string.tab_refuels_short)
        SERVICE -> str(R.string.tab_service)
        COSTS -> str(R.string.tab_costs)
        TRIPS -> str(R.string.tab_trips)
        else -> str(R.string.tab_overview)
    }

    fun icon(key: String): ImageVector = when (key) {
        REFUELS -> Icons.Default.LocalGasStation
        SERVICE -> Icons.Default.Build
        COSTS -> Icons.Default.Payments
        TRIPS -> Icons.Default.Route
        else -> Icons.Default.Dashboard
    }
}

private fun monthKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 100 + it.get(Calendar.MONTH) }
fun dayKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
private fun Long.monthLong(): String =
    SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(appLocale(), "LLLLyyyy"), appLocale()).format(Date(this))

/** Fahrten eines Monats (Jahr · 100 + Monat), neueste zuerst; [previous] = zeitlich vorige Fahrt je Kennung. */
/** [gaps]: nicht aufgezeichnete Kilometer vor einer Fahrt, nach deren Kennung. */
data class TripMonth(val month: Int, val trips: List<Trip>, val days: Map<Int, List<Trip>>, val previous: Map<String, Trip>, val gaps: Map<String, TripKm.Gap>)

/** Einmal je Änderung der Fahrten, nicht bei jedem Neuzeichnen der Liste. */
fun tripMonths(trips: List<Trip>): List<TripMonth> {
    val previous = trips.zipWithNext().associate { (t, before) -> t.id to before }
    val gaps = TripKm.gaps(trips).associateBy { it.before.id }
    return trips.groupBy { monthKey(it.startTime) }.map { (month, list) -> TripMonth(month, list, list.groupBy { dayKey(it.startTime) }, previous, gaps) }
}

/**
 * Reiter „Fahrten“: nach Monat und Tag, neueste zuerst; Antippen öffnet Fahrer/Orte zum Bearbeiten. [sel] = ausgewählte Fahrten im Auswahlmodus (null = kein Auswahlmodus); [onSel] setzt die Auswahl,
 * langes Drücken außerhalb des Auswahlmodus startet ihn mit dieser Fahrt.
 */
fun Rows.tripItems(
    v: Vehicle, months: List<TripMonth>, dayView: Boolean = false, sel: Set<String>? = null, onSel: (Set<String>) -> Unit = {},
    onOpenDay: (Int) -> Unit = {}, onOpenMap: (String) -> Unit,
) {
    if (months.isEmpty()) {
        item(key = "trips-empty") { EmptyState(Icons.Default.Route, str(R.string.trips_empty_title), str(R.string.trips_empty_text)) }
        return
    }
    val du = Units.dist(v)
    // Im Auswahlmodus Jahre als eigene Überschrift (zum Auswählen ganzer Jahre)
    var lastYear = -1
    for (m in months) {
        val (month, list) = m
        val year = month / 100
        if (sel != null && year != lastYear) {
            lastYear = year
            val yt = months.filter { it.month / 100 == year }.flatMap { it.trips }
            item(key = "ty-$year") {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SelectBox(yt, sel, onSel)
                    Text(year.toString(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, yt.size), yt.sumOf { it.distance }.dist(du)),
                        style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        item(key = "tm-$month") {
            Row(Modifier.padding(start = if (sel != null) 0.dp else 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sel != null) SelectBox(list, sel, onSel)
                Text(
                    list.first().startTime.monthLong(), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                )
                Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, list.size), list.sumOf { it.distance }.dist(du)),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
        if (dayView && sel == null) {
            for ((day, dayTrips) in m.days) {
                item(key = "tdv-$day") {
                    Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                }
                item(key = "day-$day", cell = true) { DayCard(v, dayTrips, onLong = { onSel(dayTrips.map { it.id }.toSet()) }) { onOpenDay(day) } }
            }
            continue
        }
        for ((day, dayTrips) in m.days) {
            item(key = "td-$day") {
                Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            }
            dayTrips.forEach { t ->
                item(key = "t-" + t.id, cell = true) {
                    TripCard(
                        v, t, m.previous[t.id], onOpenMap,
                        selected = sel?.let { t.id in it },
                        onToggle = { sel?.let { s -> onSel(if (t.id in s) s - t.id else s + t.id) } },
                        onLong = { onSel(setOf(t.id)) },
                    )
                }
                if (sel == null) m.gaps[t.id]?.let { g -> item(key = "gap-" + t.id) { GapRow(v, g) } }
            }
        }
    }
}

/** Häkchen für Jahr bzw. Monat: alle, keine oder ein Teil der Fahrten ausgewählt. */
@Composable
private fun SelectBox(list: List<Trip>, sel: Set<String>, onSel: (Set<String>) -> Unit) {
    val ids = list.map { it.id }
    val n = ids.count { it in sel }
    val state = when (n) { 0 -> ToggleableState.Off; ids.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
    TriStateCheckbox(state, onClick = { onSel(if (n == ids.size) sel - ids.toSet() else sel + ids) })
}

/** „41 min · Ø 56 km/h“ – Dauer der Fahrt und Durchschnitt über die Strecke. */
fun durText(m: Long): String =
    if (m >= 60) str(R.string.trip_dur_h, (m / 60).toInt(), (m % 60).toInt()) else str(R.string.trip_dur_min, m.toInt())

/** Mit Pause: „53 min Fahrt · 16 min Pause · Ø 62 km/h“ – der Durchschnitt zählt nur die Fahrzeit. */
fun tripDuration(v: Vehicle?, t: Trip): String {
    val m = t.driveMinutes
    val dur = if (t.pauseMinutes > 0) str(R.string.trip_drive, durText(m)) + " · " + str(R.string.trip_pause, durText(t.pauseMinutes)) else durText(m)
    if (m <= 0 || t.distance <= 0) return dur
    val speed = (t.distance * 60.0 / m).roundToInt()
    return dur + " · " + str(R.string.trip_avg, speed, if (Units.dist(v) == "mi") "mph" else "km/h")
}

/** Strecke einer Fahrt (aus der lokalen Datei); null, solange keine da ist. */
@Composable
fun rememberRoute(t: Trip): List<GeoPt>? {
    val ctx = LocalContext.current
    val pts by produceState<List<GeoPt>?>(null, t.id, t.route, t.updatedAt) {
        value = if (t.route) withContext(Dispatchers.IO) { Route.load(ctx, t.id) } else null
    }
    return pts
}

@Composable
private fun TripCard(
    v: Vehicle, t: Trip, prev: Trip?, onOpenMap: (String) -> Unit,
    selected: Boolean? = null, onToggle: () -> Unit = {}, onLong: () -> Unit = {},
) {
    var edit by remember { mutableStateOf(false) }
    val du = Units.dist(v)
    val pts = rememberRoute(t)
    val haptic = LocalHapticFeedback.current
    Card(
        modifier = Modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(
            onClick = { if (selected != null) onToggle() else edit = true },
            onLongClick = { if (selected != null) onToggle() else { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong() } },
        ),
        colors = if (selected == true) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selected != null) Checkbox(selected, onCheckedChange = { onToggle() }, modifier = Modifier.align(Alignment.CenterVertically))
            // Mini-Karte: einmal je Fahrt geladen und zwischengespeichert; bis dahin bzw. offline nur die Streckenform
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (pts != null) MiniMap(t.id, pts)
                else Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row {
                    Text("${t.startTime.time()} – ${t.endTime.time()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text((if (t.estimated) "≈ " else "") + t.distance.dist(du), fontWeight = FontWeight.SemiBold)
                }
                if (t.startPlace.isNotBlank() || t.endPlace.isNotBlank()) {
                    Text("${t.startPlace.ifBlank { "?" }} → ${t.endPlace.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    listOfNotNull(tripDuration(v, t), t.driver.takeIf { it.isNotBlank() }, if (t.estimated) str(R.string.trip_estimated) else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (edit) TripEditDialog(v, t, prev, pts, onOpenMap = { edit = false; onOpenMap(t.id) }) { edit = false }
}

@Composable
private fun MiniMap(tripId: String, pts: List<GeoPt>) {
    val ctx = LocalContext.current
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.roundToPx() }
    val color = ROUTE_COLORS[0].toArgb()
    val img by produceState<androidx.compose.ui.graphics.ImageBitmap?>(RouteThumbs.cached(ctx, tripId, px)?.asImageBitmap(), tripId, pts) {
        if (value == null) value = withContext(Dispatchers.IO) { RouteThumbs.build(ctx, tripId, pts, px, color) }?.asImageBitmap()
    }
    val i = img
    if (i != null) androidx.compose.foundation.Image(i, contentDescription = null, modifier = Modifier.fillMaxSize())
    else RouteThumb(pts, Modifier.fillMaxSize().padding(6.dp))
}

/** Form der Strecke, eingepasst; Start grün, Ziel rot. */
@Composable
fun RouteThumb(pts: List<GeoPt>, modifier: Modifier = Modifier) {
    val line = ROUTE_COLORS[0]
    Canvas(modifier) {
        val k = cos(pts.first().lat * Math.PI / 180)
        val xs = pts.map { it.lon * k }
        val ys = pts.map { it.lat }
        val w = (xs.max() - xs.min()).coerceAtLeast(1e-6)
        val h = (ys.max() - ys.min()).coerceAtLeast(1e-6)
        val scale = minOf(size.width / w, size.height / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(i: Int) = Offset((ox + (xs[i] - xs.min()) * scale).toFloat(), (oy + (ys.max() - ys[i]) * scale).toFloat())
        val path = Path().apply { moveTo(p(0).x, p(0).y); for (i in 1 until pts.size) lineTo(p(i).x, p(i).y) }
        drawPath(path, androidx.compose.ui.graphics.Color.White, style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(ROUTE_START, 3.dp.toPx(), p(0))
        drawCircle(ROUTE_END, 3.dp.toPx(), p(pts.lastIndex))
    }
}

val ROUTE_START = androidx.compose.ui.graphics.Color(0xFF1D9E75)
val ROUTE_END = androidx.compose.ui.graphics.Color(0xFFD85A30)
val ROUTE_PAUSE = androidx.compose.ui.graphics.Color(0xFFBA7517)

/** Streckenfarben je Abschnitt (nach jeder Pause die nächste): kräftig, nicht Grün/Gelb/Orange (Pins) und nicht Hellblau (Wasser). */
val ROUTE_COLORS = listOf(0xFF1A3FB8, 0xFF8E24AA, 0xFFC2185B, 0xFF00838F, 0xFF455A64).map { androidx.compose.ui.graphics.Color(it) }

/** Beschriftete Markierung: Schild mit Text über einem Punkt in der Farbe der Art. */
private fun pinBitmap(label: String, color: Int, bg: Int, fg: Int, density: Float, below: Boolean = false): android.graphics.Bitmap {
    val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f * density; this.color = fg; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    val pad = 6f * density
    val dotR = 6f * density
    val bar = 4f * density
    val tw = text.measureText(label)
    val boxH = text.textSize + 2 * pad
    val w = (tw + 2 * pad + bar).toInt() + 2
    val h = (boxH + 4 * density + 2 * dotR).toInt() + 2
    val bmp = android.graphics.Bitmap.createBitmap(maxOf(w, (2 * dotR).toInt() + 2), h, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    // Schild über dem Punkt, beim Ziel darunter
    val top = if (below) h - boxH else 0f
    c.save(); c.translate(0f, top)
    val box = android.graphics.RectF(0f, 0f, w - 1f, boxH)
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    fill.color = bg; c.drawRoundRect(box, 6f * density, 6f * density, fill)
    fill.color = color; c.drawRoundRect(android.graphics.RectF(0f, 0f, bar + 6f * density, boxH), 6f * density, 6f * density, fill)
    fill.color = bg; c.drawRect(bar, 0f, bar + 6f * density, boxH, fill)
    c.drawText(label, bar + pad, pad - text.ascent() - (text.descent() + text.ascent() + text.textSize) / 2 + text.textSize / 2 - text.descent() / 2, text)
    c.restore()
    val cx = bmp.width / 2f
    val cy = if (below) dotR + 1 else h - dotR - 1
    fill.color = android.graphics.Color.WHITE; c.drawCircle(cx, cy, dotR, fill)
    fill.color = color; c.drawCircle(cx, cy, dotR - 1.5f * density, fill)
    return bmp
}

/** Fahrer und Orte nachtragen oder korrigieren; Fahrt löschen. */
@Composable
private fun TripEditDialog(v: Vehicle, t: Trip, prev: Trip?, pts: List<GeoPt>?, onOpenMap: () -> Unit, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var driver by remember { mutableStateOf(t.driver) }
    var from by remember { mutableStateOf(t.startPlace) }
    var to by remember { mutableStateOf(t.endPlace) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${t.startTime.dayDate()}, ${t.startTime.time()} – ${t.endTime.time()}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val du = Units.dist(v)
                Text(
                    "${String.format(appLocale(), "%,d", t.startKm)} → ${t.endKm.dist(du)} · ${t.distance.dist(du)} · ${tripDuration(v, t)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Kleine Karte; antippen öffnet sie groß und zoombar
                if (pts != null) {
                    Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp))) {
                        RouteMap(pts, interactive = false, modifier = Modifier.fillMaxSize())
                        Box(Modifier.matchParentSize().clickable(onClick = onOpenMap))
                        Icon(
                            Icons.Default.OpenInFull, contentDescription = str(R.string.trip_map_open),
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(4.dp).size(18.dp),
                        )
                    }
                }
                if (pts != null) {
                    val ctx = LocalContext.current
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable { scope.launch { Gpx.share(ctx, v, listOf(t)) } }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(" " + str(R.string.gpx_share), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, modifier = Modifier.fillMaxWidth())
                // Mit der zeitlich vorigen Fahrt vereinen (z. B. nach einer längeren Pause)
                if (prev != null) {
                    val gap = ((t.startTime - prev.endTime) / 60_000L).coerceAtLeast(0)
                    val du = Units.dist(v)
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable {
                            scope.launch { repo.mergeTrips(prev, t.copy(driver = driver.trim(), startPlace = from.trim(), endPlace = to.trim())) }
                            onClose()
                        }.padding(vertical = 6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text(" " + str(R.string.trip_merge_prev), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                        }
                        Text(
                            listOf(
                                (if (dayKey(prev.startTime) != dayKey(t.startTime)) prev.startTime.dayDate() + ", " else "") +
                                    "${prev.startTime.time()} – ${prev.endTime.time()}",
                                prev.distance.dist(du),
                                str(R.string.trip_merge_gap, durText(gap)),
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (confirmDelete) Text(str(R.string.trip_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { repo.saveTrip(t.copy(driver = driver.trim(), startPlace = from.trim(), endPlace = to.trim())) }
                onClose()
            }) { Text(str(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = {
                if (!confirmDelete) confirmDelete = true
                else { scope.launch { repo.deleteTrip(t.id) }; onClose() }
            }) { Text(str(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
    )
}

/**
 * OSM-Karte mit der Strecke; [interactive] = verschieben/zoomen erlaubt. [segments] = mehrere Fahrten
 * (Tagesansicht), [pins] = beschriftete Markierungen für Start, Pausen und Ziel, [speed] = Linie nach Geschwindigkeit
 * gefärbt, [cursor] = im Verlauf gewählter Punkt, [section] = dort vergrößerter Ausschnitt.
 */
@Composable
fun RouteMap(
    pts: List<GeoPt>, interactive: Boolean, modifier: Modifier = Modifier,
    segments: List<List<GeoPt>> = listOf(pts), pins: List<TripPin> = emptyList(),
    speed: RouteSpeed? = null, cursor: GeoPt? = null, section: TimeWindow? = null, onStop: (RouteSpeed.Stop) -> Unit = {},
) {
    val pinBg = MaterialTheme.colorScheme.surface.toArgb()
    val pinText = MaterialTheme.colorScheme.onSurface.toArgb()
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val ctx = LocalContext.current
    remember {
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = ctx.packageName
            osmdroidBasePath = java.io.File(ctx.cacheDir, "osmdroid")
            osmdroidTileCache = java.io.File(ctx.cacheDir, "osmdroid/tiles")
        }
    }
    val mapView = remember {
        org.osmdroid.views.MapView(ctx).apply {
            setTileSource(org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK)
            setMultiTouchControls(interactive)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            if (!interactive) setOnTouchListener { _, _ -> true }
        }
    }
    val shownSection = rememberUpdatedState(section)
    val cursorDot = remember { routeDot(mapView, android.graphics.Color.WHITE, 0xFF1B1B1F.toInt()) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> mapView.onResume()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> {}
            }
        }
        owner.lifecycle.addObserver(obs)
        mapView.onResume()
        onDispose { owner.lifecycle.removeObserver(obs); mapView.onDetach() }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { mapView },
        modifier = modifier.clipToBounds(),
        update = { mv ->
            if (mv.overlays.isEmpty()) {
                val geo = pts.map { org.osmdroid.util.GeoPoint(it.lat, it.lon) }
                // Jede Fahrt und jeder Abschnitt nach einer Pause in der nächsten Farbe, mit weißem Rand darunter
                val parts = segments.flatMap { Route.splitAtPauses(it) }.filter { it.size >= 2 }
                fun line(seg: List<GeoPt>, color: Int, width: Float) = org.osmdroid.views.overlay.Polyline(mv).apply {
                    setPoints(seg.map { org.osmdroid.util.GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = color
                    outlinePaint.strokeWidth = width * density
                    outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                    outlinePaint.strokeJoin = android.graphics.Paint.Join.ROUND
                }
                for (seg in parts) mv.overlays.add(line(seg, android.graphics.Color.WHITE, 7f))
                if (speed != null) mv.overlays.addAll(speedOverlays(mv, speed, pinBg, pinText, ::line, shownSection::value, onStop))
                else for ((i, seg) in parts.withIndex()) mv.overlays.add(line(seg, ROUTE_COLORS[i % ROUTE_COLORS.size].toArgb(), 4f))
                fun dot(p: org.osmdroid.util.GeoPoint, color: Int) = routeDot(mv, color, android.graphics.Color.WHITE).apply { position = p }
                if (pins.isEmpty()) {
                    mv.overlays.add(dot(geo.first(), ROUTE_START.toArgb()))
                    mv.overlays.add(dot(geo.last(), ROUTE_END.toArgb()))
                } else for (pin in pins) {
                    val color = when (pin.kind) {
                        TripPin.Kind.START -> ROUTE_START
                        TripPin.Kind.PAUSE -> ROUTE_PAUSE
                        TripPin.Kind.END -> ROUTE_END
                    }.toArgb()
                    val label = when (pin.kind) {
                        TripPin.Kind.START -> str(R.string.pin_start, pin.time.time())
                        TripPin.Kind.PAUSE -> str(R.string.pin_pause, durText(pin.pauseMs / 60_000L))
                        TripPin.Kind.END -> str(R.string.pin_end, pin.time.time())
                    }
                    // Ziel-Schild unter dem Punkt, damit es bei Rundfahrten den Start nicht verdeckt
                    mv.overlays.add(mapPin(mv, pin.at, label, color, pinBg, pinText, below = pin.kind == TripPin.Kind.END))
                }
                // Pflichthinweis der OpenStreetMap-Lizenz
                mv.overlays.add(org.osmdroid.views.overlay.CopyrightOverlay(ctx).apply { setTextSize(10) })
                mv.fitRoute(org.osmdroid.util.BoundingBox.fromGeoPointsSafe(geo))
            }
            // Gewählter Punkt: liegt immer obenauf
            mv.overlays.remove(cursorDot)
            if (cursor != null) {
                cursorDot.position = org.osmdroid.util.GeoPoint(cursor.lat, cursor.lon)
                mv.overlays.add(cursorDot)
            }
            mv.invalidate()
        },
    )
}

/** Ganze Strecke zeigen, auch nachdem die Karte ihre Größe geändert hat – solange niemand selbst gezoomt hat. */
private fun org.osmdroid.views.MapView.fitRoute(box: org.osmdroid.util.BoundingBox) {
    var fitted = 0.0
    fun fit() {
        // Rand für die Schilder von Start und Ziel und den Kartenhinweis am unteren Rand
        val border = minOf(58 * resources.displayMetrics.density, minOf(width, height) * 0.2f).toInt()
        zoomToBoundingBox(box, false, border)
        fitted = zoomLevelDouble
    }
    if (width > 0 && height > 0) fit() else addOnFirstLayoutListener { _, _, _, _, _ -> fit() }
    addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        val resized = oldR > oldL && (r - l != oldR - oldL || b - t != oldB - oldT)
        if (resized && zoomLevelDouble == fitted) post { fit() }
    }
}

/** Runder Punkt auf der Karte; [size] in Pixeln. */
fun routeDot(mv: org.osmdroid.views.MapView, fill: Int, rim: Int, size: Int = 36) = org.osmdroid.views.overlay.Marker(mv).apply {
    icon = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.OVAL
        setColor(fill); setStroke(4, rim); setSize(size, size)
    }
    setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
    setInfoWindow(null)
}

/** Punkt mit Schild auf der Karte; der Punkt (unten bzw. oben im Bild) liegt auf der Strecke. */
fun mapPin(mv: org.osmdroid.views.MapView, at: GeoPt, label: String, color: Int, bg: Int, fg: Int, below: Boolean = false) = org.osmdroid.views.overlay.Marker(mv).apply {
    val density = mv.resources.displayMetrics.density
    val bmp = pinBitmap(label, color, bg, fg, density, below)
    val dotR = 6f * density
    position = org.osmdroid.util.GeoPoint(at.lat, at.lon)
    icon = android.graphics.drawable.BitmapDrawable(mv.resources, bmp)
    setAnchor(0.5f, (if (below) dotR + 1 else bmp.height - dotR - 1) / bmp.height)
    setInfoWindow(null)
    title = label
}

private class TripMap(val trip: Trip, val vehicle: Vehicle?, val points: List<GeoPt>?, val engine: EngineLog)

/** Strecke einer Fahrt bildschirmfüllend, verschieb- und zoombar; darunter der Verlauf von Geschwindigkeit und Motorwerten. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TripMapScreen(nav: androidx.navigation.NavController, tripId: String) {
    val ctx = LocalContext.current
    val data by produceState<TripMap?>(null, tripId) {
        value = withContext(Dispatchers.IO) {
            val t = ctx.repo.db.trips().get(tripId) ?: return@withContext null
            TripMap(t, ctx.repo.db.vehicles().get(t.vehicleId), Route.load(ctx, t.id), Route.engine(ctx, t.id))
        }
    }
    val d = data
    androidx.compose.material3.Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = {
                    Text(d?.run { "${trip.startTime.dayDate()}, ${trip.startTime.time()} · ${trip.distance.dist(Units.dist(vehicle))}" } ?: "")
                },
                navigationIcon = { BackButton(nav) },
                actions = {
                    val scope = rememberCoroutineScope()
                    if (d?.points != null) androidx.compose.material3.IconButton(onClick = { scope.launch { Gpx.share(ctx, d.vehicle, listOf(d.trip)) } }) {
                        Icon(Icons.Default.Share, contentDescription = str(R.string.gpx_share))
                    }
                },
            )
        },
    ) { pad ->
        val pts = d?.points
        if (pts == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text(if (d == null) "" else str(R.string.trip_no_route)) }
        } else {
            val pins = remember(pts) { TripGroup(listOf(d.trip), mapOf(d.trip.id to pts)).pins() }
            val miles = Units.dist(d.vehicle) == "mi"
            val speed = remember(pts) { RouteSpeed.of(pts) }
            val focus = remember(speed) { speed?.let(::TripFocus) }
            val map: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    RouteMap(
                        pts, interactive = true, modifier = Modifier.fillMaxSize(), pins = pins, speed = speed,
                        cursor = focus?.point, section = focus?.window?.takeIf { it.zoomed },
                    ) { focus?.point = it.path.first() }
                    if (speed != null) SpeedLegend(speed, miles, Modifier.align(Alignment.TopStart).padding(10.dp))
                }
            }
            BoxWithConstraints(Modifier.padding(pad).fillMaxSize()) {
                val height = maxHeight
                if (speed == null || focus == null) map(Modifier.fillMaxSize())
                // Im Querformat (Headunit, Tablet) nimmt der Verlauf der Karte sonst die ganze Höhe
                else if (maxWidth > height) Row(Modifier.fillMaxSize()) {
                    map(Modifier.weight(1f).fillMaxHeight())
                    TripCurves(speed, d.engine, d.trip, miles, focus, height, Modifier.weight(1f).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    map(Modifier.fillMaxWidth().weight(1f))
                    TripCurves(speed, d.engine, d.trip, miles, focus, height * 0.55f, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** Ganzer Tag: alle Fahrten auf einer Karte mit Start, Pausen und Ziel; darunter die Einzelfahrten. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TripDayScreen(nav: androidx.navigation.NavController, vehicleId: String, day: Int) {
    val ctx = LocalContext.current
    val v by ctx.repo.vehicle(vehicleId).collectAsStateWithLifecycle(null)
    val all by ctx.repo.trips(vehicleId).collectAsStateWithLifecycle(emptyList())
    val trips = remember(all, day) { all.filter { dayKey(it.startTime) == day } }
    val group by produceState<TripGroup?>(null, trips) {
        value = if (trips.isEmpty()) null else withContext(Dispatchers.IO) {
            TripGroup(trips, trips.filter { it.route }.mapNotNull { t -> Route.load(ctx, t.id)?.let { t.id to it } }.toMap())
        }
    }
    val scope = rememberCoroutineScope()
    val g = group
    val du = Units.dist(v)
    androidx.compose.material3.Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = { Text(g?.let { "${it.start.dayDate()} · ${it.distance.dist(du)}" } ?: "") },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (g != null && g.routes.isNotEmpty()) androidx.compose.material3.IconButton(onClick = { scope.launch { Gpx.share(ctx, v, trips) } }) {
                        Icon(Icons.Default.Share, contentDescription = str(R.string.gpx_share))
                    }
                },
            )
        },
    ) { pad ->
        if (g == null) return@Scaffold
        val segs = g.ordered.mapNotNull { g.routes[it.id] }
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (segs.isNotEmpty()) {
                val pins = remember(g) { g.pins() }
                RouteMap(segs.flatten(), interactive = true, modifier = Modifier.fillMaxWidth().weight(1f), segments = segs, pins = pins)
            }
            androidx.compose.foundation.lazy.LazyColumn(
                Modifier.fillMaxWidth().then(if (segs.isNotEmpty()) Modifier.height(240.dp) else Modifier.weight(1f)),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { DaySummary(v, g) }
                val vv = v
                if (vv != null) g.ordered.reversed().forEach { t ->
                    item(key = t.id) { TripCard(vv, t, all.getOrNull(all.indexOf(t) + 1), onOpenMap = { nav.navigate("tripMap/$it") }) }
                }
            }
        }
    }
}

/** „09:12 – 17:40 · 3 Fahrten · 2 h 10 min Fahrt · 1 h 5 min Pause“ */
@Composable
private fun DaySummary(v: Vehicle?, g: TripGroup) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("${g.start.time()} – ${g.end.time()} · ${plural(R.plurals.pl_trips, g.trips.size)}", style = MaterialTheme.typography.titleSmall)
        val parts = listOfNotNull(
            str(R.string.trip_drive, durText(g.driveMinutes)),
            g.pauseMinutes.takeIf { it > 0 }?.let { str(R.string.trip_pause, durText(it)) },
        )
        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val from = g.ordered.first().startPlace
        val to = g.ordered.last().endPlace
        if (from.isNotBlank() || to.isNotBlank()) Text("${from.ifBlank { "?" }} → ${to.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
    }
}

/** Tageskarte in der Liste (Einstellung „Ganzen Tag als eine Fahrt“). */
@Composable
private fun DayCard(v: Vehicle, dayTrips: List<Trip>, onLong: () -> Unit = {}, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val du = Units.dist(v)
    val key = remember(dayTrips) { "day-" + dayTrips.joinToString("") { it.id.take(6) + it.updatedAt }.hashCode().toUInt().toString(16) }
    val g by produceState<TripGroup?>(null, dayTrips) {
        value = withContext(Dispatchers.IO) {
            TripGroup(dayTrips, dayTrips.filter { it.route }.mapNotNull { t -> Route.load(ctx, t.id)?.let { t.id to it } }.toMap())
        }
    }
    val haptic = LocalHapticFeedback.current
    Card(modifier = Modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(
        onClick = onOpen,
        onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong() },
    )) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                val pts = g?.let { gr -> gr.ordered.mapNotNull { gr.routes[it.id] }.flatten() }
                if (pts != null && pts.size >= 2) MiniMap(key, pts)
                else Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val sorted = dayTrips.sortedBy { it.startTime }
                Row {
                    Text("${sorted.first().startTime.time()} – ${sorted.last().endTime.time()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(dayTrips.sumOf { it.distance }.dist(du), fontWeight = FontWeight.SemiBold)
                }
                g?.let { gr ->
                    val from = gr.ordered.first().startPlace
                    val to = gr.ordered.last().endPlace
                    if (from.isNotBlank() || to.isNotBlank()) Text("${from.ifBlank { "?" }} → ${to.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(
                            plural(R.plurals.pl_trips, dayTrips.size),
                            str(R.string.trip_drive, durText(gr.driveMinutes)),
                            gr.pauseMinutes.takeIf { it > 0 }?.let { str(R.string.trip_pause, durText(it)) },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
