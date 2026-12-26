package de.spritbuch.app

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.SettingsInputComponent
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Einstellungsseite „OBD2-Adapter“: je Fahrzeug Adapter, Auslöse-Gerät und Automatik. */
@Composable
fun ObdSection(nav: NavController) {
    val ctx = LocalContext.current
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }

    Text(str(R.string.obd_auto_info), style = MaterialTheme.typography.bodyMedium)
    if (!permission) {
        Text(str(R.string.obd_permission_info), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(str(R.string.obd_permission)) }
        return
    }
    if (devices.isEmpty()) Text(str(R.string.obd_no_devices), style = MaterialTheme.typography.bodySmall)
    // Festeinbau: höchstens ein Fahrzeug je Gerät
    var fixed by remember { mutableStateOf(Prefs(ctx).fixedVehicle) }
    vehicles.filter { !it.archived }.forEach { v ->
        ObdVehicleCard(v, devices, fixed == v.id) { on ->
            fixed = if (on) v.id else ""
            Prefs(ctx).fixedVehicle = fixed
            FixedInstall.ensure(ctx)
        }
    }
    TripLogCard()
    LiveTileCard(vehicles.filter { !it.archived })
    Text(str(R.string.obd_pair_hint), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { nav.navigate("settings/obdtest") }) {
        Icon(Icons.Default.MedicalServices, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(str(R.string.obd_test_link))
    }
}

@Composable
private fun ObdVehicleCard(v: Vehicle, devices: List<BluetoothDevice>, fixed: Boolean, onFixed: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    var adapter by remember(v.id) { mutableStateOf(ObdPrefs.adapter(ctx, v.id)) }
    var trigger by remember(v.id) { mutableStateOf(ObdPrefs.trigger(ctx, v.id)) }
    var kmMode by remember(v.id) { mutableStateOf(ObdPrefs.kmMode(ctx, v.id)) }
    val none = str(R.string.obd_none)
    val labels = devices.map { it.label() }
    fun labelOf(addr: String) = devices.firstOrNull { it.address == addr }?.label() ?: if (addr.isEmpty()) none else "…" + addr.takeLast(5)
    val bike = v.vehicleType == "Motorrad"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (bike) Icons.Default.TwoWheeler else Icons.Default.DirectionsCar, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Text(v.name, style = MaterialTheme.typography.titleMedium)
            }
            ChoiceField(str(R.string.obd_adapter), labelOf(adapter), listOf(none) + labels) { l ->
                adapter = devices.getOrNull(labels.indexOf(l))?.address ?: ""
                ObdPrefs.setAdapter(ctx, v.id, adapter)
            }
            // Festeinbau braucht keinen Auslöser: Gerät an = Fahrt, Gerät aus = Ende
            if (!fixed) ChoiceField(str(if (bike) R.string.obd_trigger_bike else R.string.obd_trigger), labelOf(trigger), listOf(none) + labels) { l ->
                trigger = devices.getOrNull(labels.indexOf(l))?.address ?: ""
                ObdPrefs.setTrigger(ctx, v.id, trigger)
            }
            if (adapter.isNotEmpty()) {
                LabeledSwitch(str(R.string.fixed_switch), fixed) { onFixed(it) }
                if (fixed) Text(str(R.string.fixed_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (fixed) {
                    var gps by remember { mutableStateOf(Prefs(ctx).tripGpsStart) }
                    LabeledSwitch(str(R.string.fixed_gps), gps) { gps = it; Prefs(ctx).tripGpsStart = it }
                    Text(str(R.string.fixed_gps_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BatteryHint()
                }
            }
            KmModeField(v, kmMode) { kmMode = it; ObdPrefs.setKmMode(ctx, v.id, it) }
            val at = ObdPrefs.lastAt(ctx, v.id)
            if (kmMode == ObdPrefs.KM_READ && at > 0) Text(
                str(R.string.obd_last, ObdPrefs.lastKm(ctx, v.id).toKmOf(v), at.dateTime()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Festeinbau: Hinweis mit Knopf, solange die App nicht von der Akku-Optimierung ausgenommen ist. */
@Composable
private fun BatteryHint() {
    val ctx = LocalContext.current
    var exempt by remember { mutableStateOf(PowerHelp.exempt(ctx)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { exempt = PowerHelp.exempt(ctx) }
    if (exempt) return
    Text(str(R.string.fixed_battery_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    TextButton(onClick = { runCatching { ask.launch(PowerHelp.requestIntent(ctx)) } }) { Text(str(R.string.fixed_battery_button)) }
}

/** Kilometerstand: nicht ermitteln, lesen oder mitzählen – beim Mitzählen mit Zählstand, Strecke seit Eingabe, Abgleich. */
@Composable
private fun KmModeField(v: Vehicle, mode: String, onMode: (String) -> Unit) {
    val ctx = LocalContext.current
    val modes = listOf(ObdPrefs.KM_OFF to R.string.obd_km_off, ObdPrefs.KM_READ to R.string.obd_km_read, ObdPrefs.KM_COUNT to R.string.obd_km_count)
        .map { (k, r) -> k to str(r) }
    ChoiceField(str(R.string.obd_km_mode), modes.first { it.first == mode }.second, modes.map { it.second }) { l ->
        modes.firstOrNull { it.second == l }?.let { onMode(it.first) }
    }
    if (mode != ObdPrefs.KM_COUNT) return
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(str(R.string.obd_km_count_info), style = MaterialTheme.typography.bodySmall, color = muted)
    // Beim Einschalten gleich den aktuellen Fahrzeugstand als Ausgangswert übernehmen
    var c by remember(v.id) { mutableStateOf(KmCounter.get(ctx, v.id)) }
    LaunchedEffect(v.id) { KmCounter.rebase(ctx, v.id); c = KmCounter.get(ctx, v.id) }
    if (c.baseAt > 0) Text(
        str(R.string.obd_km_counted, c.estimate.toKmOf(v), c.baseAt.date(), (c.estimate - c.baseKm).toKmOf(v), "%.2f".format(c.factor)),
        style = MaterialTheme.typography.bodySmall, color = muted,
    )
}

/** Fahrtenbuch: an/aus, Standardfahrer dieses Geräts, Start- und Zielort (Standort „Immer zulassen“). */
@Composable
private fun TripLogCard() {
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

/** OBD-Wert (km) in der Einheit des Fahrzeugs als Text. */
private fun Int.toKmOf(v: Vehicle?): String = toUnitOf(v).dist(Units.dist(v))

/** Während der Fahrt per OBD gelesener Stand (nur auf diesem Gerät), in der Einheit des Fahrzeugs; 0 = keiner. */
fun obdOdometer(ctx: Context, v: Vehicle): Int = ObdPrefs.lastKm(ctx, v.id).takeIf { it > 0 }?.toUnitOf(v) ?: 0

/** km in die Entfernungseinheit des Fahrzeugs umrechnen. */
fun Int.toKm(v: Vehicle?): Int = (this * Units.distFactorToKm(v?.distanceUnit ?: "km")).roundToInt()
fun Int.toUnitOf(v: Vehicle?): Int = (this / Units.distFactorToKm(v?.distanceUnit ?: "km")).roundToInt()

/**
 * Kilometerfeld: Bei neuen Einträgen trägt es den zuletzt bekannten Stand und mit OBD den Stand vom Fahrzeug ein,
 * solange man das Feld noch nicht selbst geändert hat. „Neu lesen“ fragt bei eingeschalteter Zündung frisch ab.
 */
@Composable
fun ObdOdometerField(v: Vehicle?, isNew: Boolean, loaded: Boolean, value: String, onChange: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = v?.id ?: ""
    val ready = id.isNotEmpty() && ObdPrefs.ready(ctx, id)
    var touched by rememberSaveable(id) { mutableStateOf(false) }
    var obdValue by rememberSaveable(id) { mutableStateOf("") }
    var obdAt by rememberSaveable(id) { mutableLongStateOf(0L) }
    var knownValue by rememberSaveable(id) { mutableStateOf("") }
    var knownAt by rememberSaveable(id) { mutableLongStateOf(0L) }
    var knownOld by rememberSaveable(id) { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    // Aktueller Feldinhalt auch für die Lese-Coroutine sichtbar (z. B. nach Eingabe im Beleg-Dialog)
    val current by rememberUpdatedState(value)
    fun apply(km: Int, at: Long, force: Boolean, before: String) {
        val text = km.toUnitOf(v).toString()
        // Nur eintragen, wenn seit Beginn des Lesens niemand etwas eingegeben hat (der zuletzt bekannte Stand zählt nicht)
        if (force || (!touched && (current == before || current == knownValue))) { obdValue = text; obdAt = at; onChange(text) }
    }
    fun readNow(force: Boolean) {
        if (reading) return
        reading = true; failed = false
        val before = current
        scope.launch {
            val km = ObdReader.read(ctx, id)
            reading = false
            if (km != null) apply(km, System.currentTimeMillis(), force, before) else failed = true
        }
    }
    LaunchedEffect(id, ready, loaded) {
        if (!isNew || !ready || !loaded || obdValue.isNotEmpty()) return@LaunchedEffect
        val at = ObdPrefs.lastAt(ctx, id)
        // Frisch gelesen (z. B. während der Fahrt): sofort eintragen, sonst beim Fahrzeug nachfragen
        if (System.currentTimeMillis() - at < FRESH_MS) apply(ObdPrefs.lastKm(ctx, id), at, false, current) else readNow(false)
    }

    // Zuletzt bekannter Stand, auch vom anderen Gerät (Navi am Motorrad, Headunit im Auto – getankt wird mit dem Handy).
    // Kommt während der Eingabe per Abgleich ein neuerer an, rückt er nach, solange niemand das Feld geändert hat.
    LaunchedEffect(id, loaded) {
        if (!isNew || !loaded || id.isEmpty()) return@LaunchedEffect
        ctx.repo.db.vehicles().observe(id).collect {
            val k = ctx.repo.knownOdometer(id) ?: return@collect
            if (touched || (current.isNotBlank() && current != knownValue)) return@collect
            knownValue = k.km.toString(); knownAt = k.at; knownOld = k.old
            if (current != knownValue) onChange(knownValue)
        }
    }

    NumberField(
        str(R.string.odometer), value, { touched = true; onChange(it) }, suffix = Units.dist(v), decimal = false,
    )
    if (knownValue.isNotEmpty() && knownValue == value && obdValue != value) Text(
        str(R.string.odo_known, if (knownOld) knownAt.dateTime() else ago(knownAt)), style = MaterialTheme.typography.bodySmall,
        color = if (knownOld) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!ready) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (obdValue.isNotEmpty() && obdValue == value) {
            AssistChip(
                onClick = {}, label = { Text("OBD") },
                leadingIcon = { Icon(Icons.Default.SettingsInputComponent, contentDescription = null, modifier = Modifier.size(16.dp)) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
            )
        }
        val info = when {
            reading -> str(R.string.obd_reading)
            failed -> str(R.string.obd_read_failed)
            obdValue.isNotEmpty() && obdValue == value -> str(R.string.obd_read_ago, ago(obdAt))
            else -> null
        }
        info?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)) }
            ?: Spacer(Modifier.weight(1f))
        if (!reading) Text(
            str(R.string.obd_read_again), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { readNow(true) }.padding(vertical = 8.dp),
        )
    }
}

private const val FRESH_MS = 30 * 60_000L

private fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000L).toInt()
    return if (min < 1) str(R.string.obd_just_now) else str(R.string.obd_minutes, min)
}
