package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Fahrer und Orte nachtragen oder korrigieren; Fahrt löschen. */
@Composable
internal fun TripEditDialog(v: Vehicle, t: Trip, prev: Trip?, pts: List<GeoPt>?, onOpenMap: () -> Unit, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var driver by remember { mutableStateOf(t.driver) }
    var from by remember { mutableStateOf(t.startPlace) }
    var to by remember { mutableStateOf(t.endPlace) }
    var confirmDelete by remember { mutableStateOf(false) }
    fun edited() = t.copy(driver = driver.trim(), startPlace = from.trim(), endPlace = to.trim())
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
                if (pts != null) {
                    TripPreview(pts, onOpenMap)
                    ShareGpx(v, t)
                }
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, modifier = Modifier.fillMaxWidth())
                if (prev != null) MergeWithPrevious(v, t, prev) { scope.launch { repo.mergeTrips(prev, edited()) }; onClose() }
                if (confirmDelete) Text(str(R.string.trip_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = { scope.launch { repo.saveTrip(edited()) }; onClose() }) { Text(str(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = {
                if (!confirmDelete) confirmDelete = true
                else { scope.launch { repo.deleteTrip(t.id) }; onClose() }
            }) { Text(str(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
    )
}

/** Kleine Karte; antippen öffnet sie groß und zoombar. */
@Composable
private fun TripPreview(pts: List<GeoPt>, onOpen: () -> Unit) = Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp))) {
    RouteMap(pts, interactive = false, modifier = Modifier.fillMaxSize())
    Box(Modifier.matchParentSize().clickable(onClick = onOpen))
    Icon(
        Icons.Default.OpenInFull, contentDescription = str(R.string.trip_map_open),
        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), RoundedCornerShape(6.dp)).padding(4.dp).size(18.dp),
    )
}

@Composable
private fun ShareGpx(v: Vehicle, t: Trip) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable { scope.launch { Gpx.share(ctx, v, listOf(t)) } }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { ActionLabel(Icons.Default.Share, str(R.string.gpx_share)) }
}

/** Mit der zeitlich vorigen Fahrt [prev] vereinen (z. B. nach einer längeren Pause). */
@Composable
private fun MergeWithPrevious(v: Vehicle, t: Trip, prev: Trip, onMerge: () -> Unit) {
    val gap = ((t.startTime - prev.endTime) / 60_000L).coerceAtLeast(0)
    val day = if (dayKey(prev.startTime) != dayKey(t.startTime)) prev.startTime.dayDate() + ", " else ""
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onMerge).padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { ActionLabel(Icons.AutoMirrored.Filled.CallMerge, str(R.string.trip_merge_prev)) }
        Text(
            listOf("$day${prev.startTime.time()} – ${prev.endTime.time()}", prev.distance.dist(Units.dist(v)), str(R.string.trip_merge_gap, durText(gap))).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ActionLabel(icon: ImageVector, text: String) {
    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    Text(" $text", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
}
