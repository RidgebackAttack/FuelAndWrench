package de.spritbuch.app

import android.bluetooth.BluetoothDevice
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Einstellungsseite „OBD2-Adapter“: je Fahrzeug Adapter, Auslöse-Gerät und Automatik. */
@Composable
fun ObdSection(nav: NavController) {
    val ctx = LocalContext.current
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }

    Text(str(R.string.obd_auto_info), style = MaterialTheme.typography.bodyMedium)
    if (!permission) { BluetoothPermission { permission = it }; return }
    if (devices.isEmpty()) Text(str(R.string.obd_no_devices), style = MaterialTheme.typography.bodySmall)
    // Festeinbau: höchstens ein Fahrzeug je Gerät
    var fixed by remember { mutableStateOf(Prefs(ctx).fixedVehicle) }
    // Zählt mit, damit die Live-Kachel nur anbietet, was die App noch liest
    var choices by remember { mutableIntStateOf(0) }
    vehicles.filter { !it.archived }.forEach { v ->
        ObdVehicleCard(v, devices, fixed == v.id, onValues = { choices++ }) { on ->
            fixed = if (on) v.id else ""
            Prefs(ctx).fixedVehicle = fixed
            FixedInstall.ensure(ctx)
        }
    }
    TripLogCard()
    key(choices) { LiveTileCard(vehicles.filter { !it.archived }) }
    Text(str(R.string.obd_pair_hint), style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { nav.navigate("settings/obdtest") }) {
        Icon(Icons.Default.MedicalServices, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(str(R.string.obd_test_link))
    }
}

@Composable
private fun ObdVehicleCard(v: Vehicle, devices: List<BluetoothDevice>, fixed: Boolean, onValues: () -> Unit, onFixed: (Boolean) -> Unit) {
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
            if (adapter.isNotEmpty()) RecordedValues(v, onValues)
        }
    }
}

/** Welche der gefundenen Motorwerte die App liest und zu den Fahrten speichert. */
@Composable
private fun RecordedValues(v: Vehicle, onChange: () -> Unit) {
    val ctx = LocalContext.current
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val available = remember(v.id) { ObdPrefs.available(ctx, v.id) }
    var chosen by remember(v.id) { mutableStateOf(available.toSet() - ObdPrefs.unwanted(ctx, v.id)) }
    Text(str(R.string.obd_values), style = small, color = muted)
    MultiChips(available, chosen, { str(it.label) }) {
        chosen = it
        // Was diesmal nicht zur Wahl steht, findet eine spätere Prüfung vielleicht wieder
        ObdPrefs.setUnwanted(ctx, v.id, ObdPrefs.unwanted(ctx, v.id) - available.toSet() + (available - it))
        onChange()
    }
    Text(str(R.string.obd_values_info), style = small, color = muted)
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
