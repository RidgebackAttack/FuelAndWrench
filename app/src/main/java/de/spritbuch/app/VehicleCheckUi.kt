package de.spritbuch.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun hasBtPermission(ctx: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal fun bondedDevices(ctx: Context): List<BluetoothDevice> =
    if (!hasBtPermission(ctx)) emptyList()
    else runCatching {
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.toList().orEmpty()
    }.getOrDefault(emptyList()).sortedBy { runCatching { it.name }.getOrNull() ?: "" }

@SuppressLint("MissingPermission")
internal fun BluetoothDevice.label(): String {
    val n = runCatching { name }.getOrNull() ?: "?"
    return "$n (…${address.takeLast(5)})"
}

/** Seite „Fahrzeug prüfen“: welche Werte das Fahrzeug liefert; darunter die Suche in den Steuergeräten für Unbekanntes. */
@SuppressLint("MissingPermission")
@Composable
fun VehicleCheckSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val active = vehicles.filter { !it.archived }
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var vehicleId by remember { mutableStateOf("") }
    LaunchedEffect(active) { if (vehicleId.isEmpty()) vehicleId = FixedInstall.vehicle(ctx) ?: active.firstOrNull()?.id ?: "" }
    val vehicle = active.firstOrNull { it.id == vehicleId }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }
    var address by remember { mutableStateOf("") }
    LaunchedEffect(vehicleId) { if (vehicleId.isNotEmpty()) address = ObdPrefs.adapter(ctx, vehicleId) }
    var rows by remember { mutableStateOf(checkPreview) }
    val log = remember { mutableStateListOf<String>() }
    val summary = remember { mutableStateListOf<String>() }
    // Letzten Lauf wiederherstellen (übersteht Minimieren, Neustart, Absturz)
    LaunchedEffect(Unit) {
        if (log.isEmpty()) TestLogFile.load(ctx).let { (sum, lines) -> summary += sum; log += lines }
    }
    fun addLog(line: String) { log += line; TestLogFile.add(ctx, line) }
    var job by remember { mutableStateOf<Job?>(null) }
    var prog by remember { mutableStateOf(0f) }

    /** Adapter für einen Lauf verbinden; [block] liefert die Zusammenfassung. */
    fun start(block: suspend (Elm327) -> List<String>) {
        val dev = devices.firstOrNull { it.address == address } ?: return
        log.clear(); summary.clear(); rows = emptyList(); prog = 0f
        TestLogFile.start(ctx)
        job = scope.launch {
            addLog("Fuel & Wrench ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}")
            addLog("Fahrzeug: ${vehicle?.vehicleType ?: "?"} · Adapter: ${runCatching { dev.name }.getOrNull()} · Typ ${dev.type}")
            var elm: Elm327? = null
            // Der Adapter erlaubt nur eine Verbindung: laufende Fahrterkennung (z. B. Festeinbau) solange anhalten
            val paused = ObdDriveService.pause()
            try {
                if (paused) { addLog("Fahrterkennung solange angehalten."); delay(1500) }
                elm = Elm327.connect(dev)
                addLog("Verbunden.")
                summary += block(elm)
                prog = 1f
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) { addLog("Abgebrochen."); throw e }
                addLog("Fehler: ${e.javaClass.simpleName}: ${e.message}")
                summary += str(R.string.obd_connect_failed)
            } finally {
                TestLogFile.summary(ctx, summary)
                elm?.close()
                if (paused) ObdDriveService.resume()
            }
        }
    }

    Text(str(R.string.vehicle_check_info), style = MaterialTheme.typography.bodyMedium)
    if (!permission) {
        Text(str(R.string.obd_permission_info), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(str(R.string.obd_permission)) }
        return
    }
    if (active.isNotEmpty()) {
        ChoiceField(str(R.string.obd_vehicle), vehicle?.name ?: "", active.map { it.name }) { n ->
            active.firstOrNull { it.name == n }?.let { vehicleId = it.id }
        }
    }
    if (devices.isEmpty()) {
        Text(str(R.string.obd_no_devices), style = MaterialTheme.typography.bodySmall)
    } else {
        val labels = devices.map { it.label() }
        val current = devices.firstOrNull { it.address == address }?.label() ?: ""
        ChoiceField(str(R.string.obd_adapter), current, labels) { l ->
            devices.getOrNull(labels.indexOf(l))?.let {
                address = it.address
                if (vehicleId.isNotEmpty()) ObdPrefs.setAdapter(ctx, vehicleId, it.address)
            }
        }
        Text(str(R.string.obd_pair_hint), style = MaterialTheme.typography.bodySmall)
    }
    val running = job?.isActive == true
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (running) OutlinedButton(onClick = { job?.cancel() }) { Text(str(R.string.cancel)) }
        else Button(enabled = address.isNotEmpty() && vehicle != null, onClick = {
            val v = vehicle ?: return@Button
            start { elm ->
                val r = VehicleCheck(elm, ::addLog) { prog = it }.run(v, VehicleCheck.maybeBmw(ctx, v))
                if (r == null) listOf(str(R.string.vehicle_check_silent))
                else {
                    VehicleCheck.remember(ctx, v.id, r)
                    rows = r.rows
                    r.rows.map { "${str(it.name)}: ${it.text ?: str(R.string.vehicle_check_none)}" }
                }
            }
        }) { Text(str(R.string.vehicle_check_run)) }
        if (log.isNotEmpty() && !running) TextButton(onClick = { shareLog(ctx, summary + listOf("") + log) }) { Text(str(R.string.share)) }
    }
    if (running) LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
    if (rows.isNotEmpty()) CheckResult(rows)
    else if (summary.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            summary.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }

    var advanced by remember { mutableStateOf(false) }
    TextButton(onClick = { advanced = !advanced }) {
        Text(str(R.string.trip_gps_advanced))
        Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
    }
    if (!advanced) return
    val bike = vehicle?.vehicleType == "Motorrad"
    var km by remember { mutableStateOf("") }
    LaunchedEffect(vehicleId) { if (vehicleId.isNotEmpty()) km = ctx.repo.currentOdometer(vehicleId).takeIf { it > 0 }?.toString() ?: "" }
    Text(str(if (bike) R.string.obd_bike_search_info else R.string.obd_bmw_info), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        km, { km = it.filter(Char::isDigit) }, label = { Text(str(R.string.obd_km_now)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(enabled = address.isNotEmpty() && !running, onClick = {
        start { elm ->
            val probe = ObdProbe(elm, ::addLog) { prog = it }
            // Die Suche am Motorrad wartet selbst auf „Zündung an“
            try {
                if (bike) probe.bike(km.toIntOrNull() ?: 0, ObdPrefs.searchMemory(ctx, vehicleId)) else probe.bmw(km.toIntOrNull() ?: 0)
            } catch (e: kotlinx.coroutines.CancellationException) {
                summary += probe.summary
                throw e
            }
            probe.summary
        }
    }) { Text(str(if (bike) R.string.obd_bike_search else R.string.obd_bmw)) }
    if (log.isNotEmpty()) {
        Text(
            log.takeLast(60).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
    }
}

/** Beispielergebnis fürs Handbuch; sonst leer. */
@Volatile internal var checkPreview: List<VehicleCheck.Row> = emptyList()

/** Gelesene Werte mit dem Weg, auf dem sie kamen. */
@Composable
private fun CheckResult(rows: List<VehicleCheck.Row>) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (r in rows) Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (r.text != null) Icons.Default.CheckCircle else Icons.Default.RemoveCircleOutline, contentDescription = null,
                    tint = if (r.text != null) MaterialTheme.colorScheme.primary else muted,
                )
                Column(Modifier.weight(1f)) {
                    Text(str(r.name), style = MaterialTheme.typography.bodyLarge)
                    val way = when {
                        r.text == null -> R.string.vehicle_check_none
                        r.way == VehicleCheck.Way.BMW -> R.string.vehicle_check_bmw
                        else -> R.string.vehicle_check_standard
                    }
                    Text(str(way), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                r.text?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            }
            Text(str(R.string.vehicle_check_saved), style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

/** Protokoll des letzten Tests als Datei – wird laufend geschrieben, damit nichts verloren geht. */
internal object TestLogFile {
    private fun dir(ctx: Context) = java.io.File(ctx.filesDir, "obd").apply { mkdirs() }
    private fun logFile(ctx: Context) = java.io.File(dir(ctx), "last_test.txt")
    private fun sumFile(ctx: Context) = java.io.File(dir(ctx), "last_test_summary.txt")
    fun start(ctx: Context) { runCatching { logFile(ctx).writeText(""); sumFile(ctx).delete() } }
    fun add(ctx: Context, line: String) { runCatching { logFile(ctx).appendText(line.replace("\n", " ") + "\n") } }
    fun summary(ctx: Context, lines: List<String>) { runCatching { sumFile(ctx).writeText(lines.joinToString("\n")) } }
    fun load(ctx: Context): Pair<List<String>, List<String>> = runCatching {
        val sum = sumFile(ctx).takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() } ?: emptyList()
        val lines = logFile(ctx).takeIf { it.exists() }?.readLines()?.filter { it.isNotEmpty() } ?: emptyList()
        // Lauf ohne Abschluss (App beendet): Hinweis statt Zusammenfassung
        (if (lines.isNotEmpty() && sum.isEmpty()) listOf("Lauf wurde unterbrochen – Protokoll bis dahin:") else sum) to lines
    }.getOrDefault(emptyList<String>() to emptyList())
}

private fun shareLog(ctx: Context, lines: List<String>) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Fuel & Wrench – OBD-Test")
        .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
