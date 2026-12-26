package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class TripMap(val trip: Trip, val vehicle: Vehicle?, val points: List<GeoPt>?, val engine: EngineLog)

/** Strecke einer Fahrt bildschirmfüllend, verschieb- und zoombar; darunter der Verlauf von Geschwindigkeit und Motorwerten. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripMapScreen(nav: NavController, tripId: String) {
    val ctx = LocalContext.current
    val data by produceState<TripMap?>(null, tripId) {
        value = withContext(Dispatchers.IO) {
            val t = ctx.repo.db.trips().get(tripId) ?: return@withContext null
            TripMap(t, ctx.repo.db.vehicles().get(t.vehicleId), Route.load(ctx, t.id), Route.engine(ctx, t.id))
        }
    }
    val d = data
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(d?.run { "${trip.startTime.dayDate()}, ${trip.startTime.time()} · ${trip.distance.dist(Units.dist(vehicle))}" } ?: "")
                },
                navigationIcon = { BackButton(nav) },
                actions = {
                    val scope = rememberCoroutineScope()
                    if (d?.points != null) IconButton(onClick = { scope.launch { Gpx.share(ctx, d.vehicle, listOf(d.trip)) } }) {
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripDayScreen(nav: NavController, vehicleId: String, day: Int) {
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
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(g?.let { "${it.start.dayDate()} · ${it.distance.dist(du)}" } ?: "") },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (g != null && g.routes.isNotEmpty()) IconButton(onClick = { scope.launch { Gpx.share(ctx, v, trips) } }) {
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
            LazyColumn(
                Modifier.fillMaxWidth().then(if (segs.isNotEmpty()) Modifier.height(240.dp) else Modifier.weight(1f)),
                contentPadding = PaddingValues(12.dp),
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
