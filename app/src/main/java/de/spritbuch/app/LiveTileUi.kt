package de.spritbuch.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

/** Knopf in der Übersicht: Live-Kachel von Hand ein- und ausblenden. */
@Composable
fun LiveTileButton(v: Vehicle) {
    val ctx = LocalContext.current
    if (v.archived || !LiveTile.possible(ctx, v.id) || !LiveTile.allowed(ctx)) return
    val shown by LiveTile.isShown.collectAsStateWithLifecycle()
    var missing by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilledTonalButton(onClick = { missing = !ObdDriveService.toggleLive(v.id) }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.Thermostat, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(str(if (shown) R.string.live_hide else R.string.live_show))
        }
        if (missing) Text(str(R.string.live_not_running), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Einstellungen der Live-Kachel; nur auf Geräten, die während der Fahrt laufend lesen. */
@Composable
fun LiveTileCard(vehicles: List<Vehicle>) {
    val ctx = LocalContext.current
    val mine = vehicles.filter { LiveTile.possible(ctx, it.id) }
    if (mine.isEmpty()) return
    val prefs = remember { Prefs(ctx) }
    var allowed by remember { mutableStateOf(LiveTile.allowed(ctx)) }
    var failed by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = LiveTile.allowed(ctx) }
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Thermostat, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(str(R.string.live_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(str(R.string.live_info), style = small)
            if (!allowed) {
                Text(str(R.string.live_permission_info), style = small, color = muted)
                Button(onClick = { runCatching { ask.launch(LiveTile.permissionIntent(ctx)) }.onFailure { failed = true } }) { Text(str(R.string.live_permission)) }
                if (failed) Text(str(R.string.live_permission_failed), style = small, color = MaterialTheme.colorScheme.error)
                return@Column
            }
            var start by remember { mutableStateOf(prefs.liveStart) }
            val starts = LiveTile.Start.entries.associateWith {
                str(when (it) {
                    LiveTile.Start.MANUAL -> R.string.live_manual
                    LiveTile.Start.ASK -> R.string.live_ask
                    LiveTile.Start.AUTO -> R.string.live_auto
                })
            }
            ChoiceField(str(R.string.live_start), starts.getValue(start), starts.values.toList()) { l ->
                start = starts.entries.first { it.value == l }.key
                prefs.liveStart = start
            }
            if (start == LiveTile.Start.ASK) Text(str(R.string.live_ask_info), style = small, color = muted)
            ValueChoice(mine)
            var rows by remember { mutableIntStateOf(prefs.liveRows) }
            val arrangements = listOf(str(R.string.live_one_row), str(R.string.live_two_rows))
            Text(str(R.string.live_rows), style = small, color = muted)
            SegmentedChoice(arrangements, arrangements[rows - 1]) { l ->
                // Antippen der gewählten Anordnung hebt sie nicht auf
                if (l.isNotEmpty()) { rows = arrangements.indexOf(l) + 1; prefs.liveRows = rows }
            }
            var size by remember { mutableStateOf(prefs.liveSize) }
            val sizes = LiveSize.entries.associateWith { str(it.label) }
            Text(str(R.string.live_size), style = small, color = muted)
            SegmentedChoice(sizes.values.toList(), sizes.getValue(size)) { l -> sizes.entries.firstOrNull { it.value == l }?.let { size = it.key; prefs.liveSize = it.key } }
            for (v in mine) key(v.id) {
                if (mine.size > 1) Text(v.name, style = MaterialTheme.typography.titleSmall)
                val ways = remember { ObdPrefs.ways(ctx, v.id) }
                if (EngineValue.OIL in ways) LimitFields(str(R.string.curve_oil), ObdPrefs.oilLimits(ctx, v.id)) { ObdPrefs.setOilLimits(ctx, v.id, it) }
                LimitFields(str(R.string.curve_coolant), ObdPrefs.coolantLimits(ctx, v.id)) { ObdPrefs.setCoolantLimits(ctx, v.id, it) }
                if (EngineValue.BATTERY in ways) BatteryField(ObdPrefs.batteryLimit(ctx, v.id)) { ObdPrefs.setBatteryLimit(ctx, v.id, it) }
            }
        }
    }
}

/** Welche Werte die Kachel zeigt: alles, was die Fahrzeuge dieses Geräts liefern; einer bleibt immer stehen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueChoice(vehicles: List<Vehicle>) {
    val ctx = LocalContext.current
    val available = remember(vehicles) { vehicles.flatMap { LiveValue.available(ctx, it.id) }.distinct().sorted() }
    var chosen by remember(vehicles) { mutableStateOf(LiveValue.chosen(ctx, vehicles.first().id)) }
    Text(str(R.string.live_values), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (value in available) FilterChip(
            selected = value in chosen, label = { Text(str(value.label)) },
            onClick = {
                val next = if (value in chosen) chosen - value else chosen + value
                if (next.isNotEmpty()) { chosen = next; Prefs(ctx).liveValues = next.map { it.name }.toSet() }
            },
        )
    }
}

/** Spannung, unter der die Batterie rot wird; [limit] in Hundertstel Volt. */
@Composable
private fun BatteryField(limit: Int, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf(EngineValue.BATTERY.number(limit, appLocale())) }
    fun volts(s: String) = s.toDoubleDe()?.let { (it * 100).roundToInt() }?.takeIf { it in 900..1400 }
    OutlinedTextField(
        text, { s -> text = s.take(5); volts(text)?.let(onChange) }, label = { Text(str(R.string.curve_battery) + ": " + str(R.string.live_low_below)) }, suffix = { Text("V") },
        singleLine = true, isError = volts(text) == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
}

/** „warm ab“ und „zu heiß ab“ einer Temperatur; gespeichert wird nur, was zusammenpasst. */
@Composable
private fun LimitFields(name: String, limits: TempLimits, onChange: (TempLimits) -> Unit) {
    var warm by remember { mutableStateOf(limits.warm.toString()) }
    var hot by remember { mutableStateOf(limits.hot.toString()) }
    fun ok() = (warm.toIntOrNull() ?: 0) < (hot.toIntOrNull() ?: 0) && warm.isNotEmpty()
    fun save() { if (ok()) onChange(TempLimits(warm.toInt(), hot.toInt())) }
    @Composable fun field(value: String, label: Int, modifier: Modifier, set: (String) -> Unit) = OutlinedTextField(
        value, { s -> set(s.filter(Char::isDigit).take(3)); save() }, label = { Text("$name: " + str(label)) }, suffix = { Text("°C") },
        singleLine = true, isError = !ok(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        field(warm, R.string.live_warm_from, Modifier.weight(1f)) { warm = it }
        field(hot, R.string.live_hot_from, Modifier.weight(1f)) { hot = it }
    }
}
