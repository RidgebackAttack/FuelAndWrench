package de.spritbuch.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Fahrtenbuch: an/aus, Standardfahrer dieses Geräts, Start- und Zielort (Standort „Immer zulassen“). */
@Composable
internal fun TripLogCard() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var on by remember { mutableStateOf(prefs.tripLog) }
    var places by remember { mutableStateOf(prefs.tripPlaces) }
    var route by remember { mutableStateOf(prefs.tripRoute) }
    var driver by remember { mutableStateOf(prefs.tripDriver) }
    var background by remember { mutableStateOf(TripLog.hasBackgroundLocation(ctx)) }
    // Erst „genauer Standort“, dann „Immer zulassen“ – Android verlangt die Reihenfolge
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        background = TripLog.hasBackgroundLocation(ctx)
        if (!background) { places = false; prefs.tripPlaces = false; route = false; prefs.tripRoute = false }
    }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        background = TripLog.hasBackgroundLocation(ctx)
        if (background) Unit
        else if (LocationHelper.hasPermission(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        else { places = false; prefs.tripPlaces = false; route = false; prefs.tripRoute = false }
    }
    fun askLocation() = when {
        background -> Unit
        !LocationHelper.hasPermission(ctx) -> fineLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        else -> Unit
    }
    // Nach Rückkehr aus den Android-Einstellungen den Stand neu prüfen
    LifecycleResumeEffect(Unit) { background = TripLog.hasBackgroundLocation(ctx); onPauseOrDispose { } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(str(R.string.trip_log), style = MaterialTheme.typography.titleMedium)
            }
            Text(str(R.string.trip_log_info), style = MaterialTheme.typography.bodySmall)
            LabeledSwitch(str(R.string.trip_log_on), on) {
                on = it; prefs.tripLog = it
                if (it) prefs.setTabShown(Tabs.TRIPS, true)
            }
            if (on) {
                OutlinedTextField(
                    driver, { driver = it; prefs.tripDriver = it }, label = { Text(str(R.string.trip_driver_default)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                LabeledSwitch(str(R.string.trip_places), places && background) { want ->
                    places = want; prefs.tripPlaces = want
                    if (want) askLocation()
                }
                LabeledSwitch(str(R.string.trip_route), route && background) { want ->
                    route = want; prefs.tripRoute = want
                    if (want) askLocation()
                }
                Text(
                    str(if ((places || route) && !background) R.string.trip_places_need_bg else R.string.trip_places_info),
                    style = MaterialTheme.typography.bodySmall,
                    color = if ((places || route) && !background) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (route) {
                    Text(str(R.string.trip_route_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    GpsSettings(prefs)
                }
                // Kurze Pausen: Fortsetzung derselben Fahrt
                var merge by remember { mutableStateOf(prefs.tripMergeMin.toString()) }
                OutlinedTextField(
                    merge, { s -> merge = s.filter { it.isDigit() }.take(4); merge.toIntOrNull()?.let { prefs.tripMergeMin = it } },
                    label = { Text(str(R.string.trip_merge_min)) }, suffix = { Text("min") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(str(R.string.trip_merge_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var dayView by remember { mutableStateOf(prefs.tripDayView) }
                LabeledSwitch(str(R.string.trip_day_view), dayView) { dayView = it; prefs.tripDayView = it }
                Text(str(R.string.trip_day_view_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (on) DawarichCard(route && background)
}

/** Dawarich: Streckenpunkte dieses Geräts an den eigenen Server – live, in Abständen oder am Fahrtende. */
@Composable
private fun DawarichCard(routeOn: Boolean) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(prefs.dawarichOn) }
    var url by remember { mutableStateOf(prefs.dawarichUrl) }
    var key by remember { mutableStateOf(prefs.dawarichKey) }
    var every by remember { mutableIntStateOf(prefs.dawarichEvery) }
    var test by remember { mutableStateOf<String?>(null) }
    var showKey by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(str(R.string.dw_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(str(R.string.dw_info), style = MaterialTheme.typography.bodySmall)
            LabeledSwitch(str(R.string.dw_on), enabled) { enabled = it; prefs.dawarichOn = it }
            if (enabled && !routeOn) Text(str(R.string.dw_need_route), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            if (enabled) {
                OutlinedTextField(
                    url, { url = it; prefs.dawarichUrl = it }, label = { Text(str(R.string.dw_url)) },
                    placeholder = { Text("https://dawarich.example.org") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    key, { key = it; prefs.dawarichKey = it }, label = { Text(str(R.string.dw_key)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    visualTransformation = if (showKey) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = str(R.string.dw_key_show))
                        }
                    },
                )
                Text(str(R.string.dw_key_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(str(R.string.dw_every), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to R.string.dw_live, 60 to R.string.dw_1min, 120 to R.string.dw_2min, 300 to R.string.dw_5min, -1 to R.string.dw_end).forEach { (sec, label) ->
                        FilterChip(selected = every == sec, onClick = { every = sec; prefs.dawarichEvery = sec }, label = { Text(str(label)) })
                    }
                }
                Text(
                    str(if (every == 0) R.string.dw_live_info else R.string.dw_every_info),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { test = str(R.string.dw_testing); scope.launch { test = Dawarich.test(url, key) } }) { Text(str(R.string.dw_test)) }
                    test?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)) }
                }
                // Stand der Übertragung
                var status by remember { mutableStateOf("") }
                LaunchedEffect(Unit) {
                    while (true) {
                        val waiting = withContext(Dispatchers.IO) { Dawarich.pending(ctx) }
                        val last = prefs.dawarichLastSent
                        status = listOfNotNull(
                            if (last > 0) str(R.string.dw_last_sent, last.dateTime()) else str(R.string.dw_never_sent),
                            waiting.takeIf { it > 0 }?.let { plural(R.plurals.pl_dw_waiting, it) },
                            prefs.dawarichLastError.takeIf { it.isNotBlank() && waiting > 0 },
                        ).joinToString(" · ")
                        delay(3_000)
                    }
                }
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (status.isNotEmpty() && Dawarich.enabled(ctx)) TextButton(onClick = { Dawarich.kick(ctx) }) { Text(str(R.string.dw_send_now)) }
            }
        }
    }
}

/** Genauigkeit der Streckenaufzeichnung: Stufen, Ladekabel-Schalter, eingeklappt die genauen Werte. */
@Composable
private fun GpsSettings(prefs: Prefs) {
    var dist by remember { mutableIntStateOf(prefs.tripGpsDist) }
    var sec by remember { mutableIntStateOf(prefs.tripGpsSec) }
    var charge by remember { mutableStateOf(prefs.tripGpsChargeExact) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val preset = GpsPreset.of(dist, sec)
    Text(str(R.string.trip_gps_title), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            GpsPreset.VERY_EXACT to R.string.trip_gps_very_exact,
            GpsPreset.EXACT to R.string.trip_gps_exact,
            GpsPreset.BALANCED to R.string.trip_gps_balanced,
            GpsPreset.SAVE to R.string.trip_gps_save,
        ).forEach { (p, label) ->
            FilterChip(
                selected = preset == p,
                onClick = { dist = p.distM; sec = p.sec; prefs.tripGpsDist = dist; prefs.tripGpsSec = sec },
                label = { Text(str(label)) },
            )
        }
    }
    Text(
        when (preset) {
            GpsPreset.VERY_EXACT -> str(R.string.trip_gps_very_exact_info, dist, sec)
            GpsPreset.EXACT -> str(R.string.trip_gps_exact_info, dist, sec)
            GpsPreset.BALANCED -> str(R.string.trip_gps_balanced_info, dist, sec)
            GpsPreset.SAVE -> str(R.string.trip_gps_save_info, sec)
            null -> str(R.string.trip_gps_custom_info, dist, sec)
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    LabeledSwitch(str(R.string.trip_gps_charge), charge) { charge = it; prefs.tripGpsChargeExact = it }
    Text(
        str(R.string.trip_gps_charge_info, GpsPreset.EXACT.distM),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = { advanced = !advanced }) {
        Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(str(R.string.trip_gps_advanced))
    }
    if (advanced) {
        Text(str(R.string.trip_gps_dist, dist), style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = dist.toFloat(),
            onValueChange = { dist = (it / 25f).roundToInt() * 25 },
            onValueChangeFinished = { prefs.tripGpsDist = dist },
            valueRange = GpsPreset.DIST_MIN.toFloat()..GpsPreset.DIST_MAX.toFloat(),
        )
        Text(str(R.string.trip_gps_sec, sec), style = MaterialTheme.typography.bodyMedium)
        Slider(
            value = sec.toFloat(),
            onValueChange = { sec = it.roundToInt() },
            onValueChangeFinished = { prefs.tripGpsSec = sec },
            valueRange = GpsPreset.SEC_MIN.toFloat()..GpsPreset.SEC_MAX.toFloat(),
        )
        Text(str(R.string.trip_gps_advanced_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
