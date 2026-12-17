package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import kotlin.math.roundToInt
import kotlin.math.cos
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.runtime.produceState
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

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
private fun dayKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
private fun Long.monthLong(): String =
    SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(appLocale(), "LLLLyyyy"), appLocale()).format(Date(this))

/** Reiter „Fahrten“: nach Monat und Tag, neueste zuerst; Antippen öffnet Fahrer/Orte zum Bearbeiten. */
fun Rows.tripItems(v: Vehicle, trips: List<Trip>, onOpenMap: (String) -> Unit) {
    if (trips.isEmpty()) {
        item(key = "trips-empty") { EmptyState(Icons.Default.Route, str(R.string.trips_empty_title), str(R.string.trips_empty_text)) }
        return
    }
    val du = Units.dist(v)
    trips.groupBy { monthKey(it.startTime) }.forEach { (month, list) ->
        item(key = "tm-$month") {
            Row(Modifier.padding(start = 4.dp, top = 8.dp)) {
                Text(
                    list.first().startTime.monthLong(), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                )
                Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, list.size), list.sumOf { it.distance }.dist(du)),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
        list.groupBy { dayKey(it.startTime) }.forEach { (day, dayTrips) ->
            item(key = "td-$day") {
                Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            }
            // Vorige Fahrt = nächste in der (neueste zuerst sortierten) Liste
            dayTrips.forEach { t -> item(key = "t-" + t.id, cell = true) { TripCard(v, t, trips.getOrNull(trips.indexOf(t) + 1), onOpenMap) } }
        }
    }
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
private fun TripCard(v: Vehicle, t: Trip, prev: Trip?, onOpenMap: (String) -> Unit) {
    var edit by remember { mutableStateOf(false) }
    val du = Units.dist(v)
    val pts = rememberRoute(t)
    Card(onClick = { edit = true }, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Text(t.distance.dist(du), fontWeight = FontWeight.SemiBold)
                }
                if (t.startPlace.isNotBlank() || t.endPlace.isNotBlank()) {
                    Text("${t.startPlace.ifBlank { "?" }} → ${t.endPlace.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    listOfNotNull(tripDuration(v, t), t.driver.takeIf { it.isNotBlank() }).joinToString(" · "),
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
    val color = MaterialTheme.colorScheme.primary.toArgb()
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
    val line = MaterialTheme.colorScheme.primary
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
        drawPath(path, line, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(ROUTE_START, 3.dp.toPx(), p(0))
        drawCircle(ROUTE_END, 3.dp.toPx(), p(pts.lastIndex))
    }
}

val ROUTE_START = androidx.compose.ui.graphics.Color(0xFF1D9E75)
val ROUTE_END = androidx.compose.ui.graphics.Color(0xFFD85A30)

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
                            Icon(Icons.Default.CallMerge, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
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

/** OSM-Karte mit der Strecke; [interactive] = verschieben/zoomen erlaubt. */
@Composable
fun RouteMap(pts: List<GeoPt>, interactive: Boolean, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val line = MaterialTheme.colorScheme.primary.toArgb()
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
        modifier = modifier,
        update = { mv ->
            if (mv.overlays.isNotEmpty()) return@AndroidView
            val geo = pts.map { org.osmdroid.util.GeoPoint(it.lat, it.lon) }
            mv.overlays.add(org.osmdroid.views.overlay.Polyline(mv).apply {
                setPoints(geo)
                outlinePaint.color = line
                outlinePaint.strokeWidth = 10f
                outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
            })
            fun dot(p: org.osmdroid.util.GeoPoint, color: Int) = org.osmdroid.views.overlay.Marker(mv).apply {
                position = p
                icon = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color); setStroke(4, android.graphics.Color.WHITE); setSize(36, 36)
                }
                setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
                setInfoWindow(null)
            }
            mv.overlays.add(dot(geo.first(), ROUTE_START.toArgb()))
            mv.overlays.add(dot(geo.last(), ROUTE_END.toArgb()))
            // Pflichthinweis der OpenStreetMap-Lizenz
            mv.overlays.add(org.osmdroid.views.overlay.CopyrightOverlay(ctx).apply { setTextSize(10) })
            val zoom = { mv.zoomToBoundingBox(org.osmdroid.util.BoundingBox.fromGeoPointsSafe(geo).increaseByScale(1.25f), false) }
            if (mv.width > 0 && mv.height > 0) zoom() else mv.addOnFirstLayoutListener { _, _, _, _, _ -> zoom() }
        },
    )
}

/** Strecke einer Fahrt bildschirmfüllend, verschieb- und zoombar. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TripMapScreen(nav: androidx.navigation.NavController, tripId: String) {
    val ctx = LocalContext.current
    val data by produceState<Triple<Trip, Vehicle?, List<GeoPt>?>?>(null, tripId) {
        value = withContext(Dispatchers.IO) {
            val t = ctx.repo.db.trips().get(tripId) ?: return@withContext null
            Triple(t, ctx.repo.db.vehicles().get(t.vehicleId), Route.load(ctx, t.id))
        }
    }
    val d = data
    androidx.compose.material3.Scaffold(
        topBar = {
            androidx.compose.material3.TopAppBar(
                title = {
                    Text(d?.let { (t, v, _) -> "${t.startTime.dayDate()}, ${t.startTime.time()} · ${t.distance.dist(Units.dist(v))}" } ?: "")
                },
                navigationIcon = { BackButton(nav) },
            )
        },
    ) { pad ->
        val pts = d?.third
        if (pts == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text(if (d == null) "" else str(R.string.trip_no_route)) }
        } else {
            RouteMap(pts, interactive = true, modifier = Modifier.padding(pad).fillMaxSize())
        }
    }
}
