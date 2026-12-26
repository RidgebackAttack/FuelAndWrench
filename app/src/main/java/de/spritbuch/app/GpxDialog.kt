package de.spritbuch.app

import android.location.Location
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Startet den GPX-Import für das Fahrtenbuch und zeigt je Fahrt einen Bestätigungsdialog. */
@Composable
fun rememberGpxImporter(vehicle: Vehicle?, trips: List<Trip>, currentOdo: Int, snackbar: SnackbarHostState): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<GpxImport.Draft>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var saved by remember { mutableIntStateOf(0) }
    // in diesem Import schon gespeicherte Fahrten – die Datenbank-Liste kommt erst verzögert an
    var done by remember { mutableStateOf<List<Trip>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || vehicle == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: ""
                    // Lücken ab der Pausengrenze trennen Fahrten – mindestens 10 min, damit spärliche Ortung nicht zerteilt
                    val gap = maxOf(Prefs(ctx).tripMergeMin, 10) * 60_000L
                    GpxImport.split(GpxImport.parse(text), gap)
                }
            }
            res.onSuccess {
                if (it.isEmpty()) snackbar.showSnackbar(str(R.string.trip_import_none))
                else { drafts = it; index = 0; saved = 0 }
            }.onFailure { snackbar.showSnackbar(str(R.string.import_failed, it.message ?: "")) }
        }
    }
    val v = vehicle
    val d = drafts.getOrNull(index)
    if (v != null && d != null) {
        fun next() {
            if (index + 1 < drafts.size) index++ else {
                val n = saved
                drafts = emptyList()
                if (n > 0) scope.launch { snackbar.showSnackbar(str(R.string.trip_import_done, plural(R.plurals.pl_trips, n))) }
            }
        }
        val known = remember(trips, done) { trips + done.filter { t -> trips.none { it.id == t.id } } }
        // Strecke dieser und aller folgenden Fahrten der Datei bis zur nächsten bekannten Fahrt
        val rest = remember(known, index, drafts) {
            val nextStart = known.filter { !it.deleted && it.startTime >= d.end }.minOfOrNull { it.startTime } ?: Long.MAX_VALUE
            drafts.drop(index).filter { it.start < nextStart }.sumOf { it.km.roundToInt().toUnitOf(v) }
        }
        GpxTripDialog(v, known, currentOdo, rest, d, index, drafts.size, onSkip = { next() }, onCancel = { drafts = emptyList(); done = emptyList() }) { t ->
            done = done + t
            scope.launch {
                withContext(Dispatchers.IO) {
                    Route.save(ctx, t.id, d.points)
                    ctx.repo.saveTrip(t.copy(route = true))
                }
                saved++
                next()
            }
        }
    }
    return { launcher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")) }
}

@Composable
private fun GpxTripDialog(
    v: Vehicle, trips: List<Trip>, currentOdo: Int, rest: Int, d: GpxImport.Draft, index: Int, count: Int,
    onSkip: () -> Unit, onCancel: () -> Unit, onSave: (Trip) -> Unit,
) {
    val ctx = LocalContext.current
    val dist = remember(d) { d.km.roundToInt().toUnitOf(v) }
    val (sa, sb) = remember(d, trips, rest) { GpxImport.suggestKm(trips, d.start, d.end, dist, maxOf(currentOdo, v.manualOdometer), rest) }
    var startKm by remember(d) { mutableStateOf(sa.toString()) }
    var endKm by remember(d) { mutableStateOf(sb.toString()) }
    // Ankunft rechnet mit, solange sie nicht von Hand geändert wurde
    var startTouched by remember(d) { mutableStateOf(false) }
    var endTouched by remember(d) { mutableStateOf(false) }
    // Vorschlag ändert sich (z. B. vorige Fahrt gerade gespeichert) → nicht von Hand geänderte Felder nachziehen
    LaunchedEffect(sa, sb) {
        if (!startTouched) startKm = sa.toString()
        if (!endTouched) endKm = if (startTouched) ((startKm.toIntOrNull() ?: sa) + maxOf(dist, 1)).toString() else sb.toString()
    }
    var from by remember(d) { mutableStateOf("") }
    var to by remember(d) { mutableStateOf("") }
    var driver by remember(d) { mutableStateOf(Prefs(ctx).tripDriver) }
    // Orte aus Anfang und Ende der Strecke (wie bei aufgezeichneten Fahrten)
    LaunchedEffect(d) {
        if (!TripLog.placesOn(ctx)) return@LaunchedEffect
        fun loc(p: GeoPt) = Location("gpx").apply { latitude = p.lat; longitude = p.lon }
        if (from.isEmpty()) from = TripLog.place(ctx, loc(d.points.first()))
        if (to.isEmpty()) to = TripLog.place(ctx, loc(d.points.last()))
    }
    val a = startKm.toIntOrNull()
    val b = endKm.toIntOrNull()
    val valid = a != null && b != null && b > a
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (count > 1) str(R.string.trip_import_n, index + 1, count) else str(R.string.trip_import)) },
        text = {
            // scrollbar, damit bei offener Tastatur (Tablet quer) nichts unerreichbar wird
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${d.start.dayDate()}, ${d.start.time()} – ${d.end.time()}", style = MaterialTheme.typography.titleSmall)
                Text(str(R.string.trip_import_gpx, dist.dist(Units.dist(v))), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                NumberField(str(R.string.trip_import_start_km), startKm, {
                    startKm = it
                    startTouched = true
                    if (!endTouched) it.toIntOrNull()?.let { s -> endKm = (s + maxOf(dist, 1)).toString() }
                }, suffix = Units.dist(v), decimal = false)
                NumberField(str(R.string.trip_import_end_km), endKm, { endKm = it; endTouched = true }, suffix = Units.dist(v), decimal = false)
                if (a != null && b != null && b <= a) Text(str(R.string.trip_import_km_order), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(str(R.string.trip_import_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(
                    Trip(
                        vehicleId = v.id, startTime = d.start, endTime = d.end, startKm = a ?: 0, endKm = b ?: 0,
                        startPlace = from.trim(), endPlace = to.trim(), driver = driver.trim(),
                    ),
                )
            }) { Text(str(R.string.trip_import_take)) }
        },
        dismissButton = {
            TextButton(onClick = if (count > 1) onSkip else onCancel) {
                Text(str(if (count > 1) R.string.trip_import_skip else R.string.cancel))
            }
        },
    )
}
