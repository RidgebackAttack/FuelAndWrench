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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Button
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import de.spritbuch.app.BuildConfig
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun hasBtPermission(ctx: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

/** Bitte um die Bluetooth-Freigabe. Es gibt sie erst ab Android 12, vorher ist [hasBtPermission] immer wahr. */
@SuppressLint("InlinedApi")
@Composable
internal fun BluetoothPermission(onResult: (Boolean) -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
    Text(str(R.string.obd_permission_info), style = MaterialTheme.typography.bodySmall)
    Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(str(R.string.obd_permission)) }
}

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

/**
 * Ein Lauf am Adapter: Fahrzeugprüfung oder Suche. Protokoll und Zusammenfassung landen laufend in [TestLogFile] und
 * überstehen so Minimieren, Neustart und Absturz.
 */
@Stable
private class CheckRun(private val ctx: Context, private val scope: CoroutineScope) {
    val log = mutableStateListOf<String>()
    val summary = mutableStateListOf<String>()
    var rows by mutableStateOf(checkPreview)
    var progress by mutableFloatStateOf(0f)
    private var job by mutableStateOf<Job?>(null)
    val running get() = job?.isActive == true

    /** Letzten Lauf wiederherstellen. */
    fun load() {
        if (log.isNotEmpty()) return
        val (sum, lines) = TestLogFile.load(ctx)
        summary += sum
        log += lines
    }

    fun add(line: String) {
        log += line
        TestLogFile.add(ctx, line)
    }

    fun cancel() { job?.cancel() }

    /** Adapter für einen Lauf verbinden; [block] liefert die Zusammenfassung. */
    @SuppressLint("MissingPermission") // ohne Berechtigung zeigt die Seite keine Knöpfe
    private fun start(vehicle: Vehicle?, dev: BluetoothDevice, block: suspend (Elm327) -> List<String>) {
        log.clear()
        summary.clear()
        rows = emptyList()
        progress = 0f
        TestLogFile.start(ctx)
        job = scope.launch {
            add("Fuel & Wrench ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}")
            add("Fahrzeug: ${vehicle?.vehicleType ?: "?"} · Adapter: ${runCatching { dev.name }.getOrNull()} · Typ ${dev.type}")
            var elm: Elm327? = null
            // Der Adapter erlaubt nur eine Verbindung: laufende Fahrterkennung (z. B. Festeinbau) solange anhalten
            val paused = ObdDriveService.pause()
            try {
                if (paused) { add("Fahrterkennung solange angehalten."); delay(1500) }
                elm = Elm327.connect(dev)
                add("Verbunden.")
                summary += block(elm)
                progress = 1f
            } catch (e: Exception) {
                if (e is CancellationException) { add("Abgebrochen."); throw e }
                add("Fehler: ${e.javaClass.simpleName}: ${e.message}")
                summary += str(R.string.obd_connect_failed)
            } finally {
                TestLogFile.summary(ctx, summary)
                elm?.close()
                if (paused) ObdDriveService.resume()
            }
        }
    }

    /** Alle Werte lesen, die die App im Alltag braucht. */
    fun check(v: Vehicle, dev: BluetoothDevice) = start(v, dev) { elm ->
        val r = VehicleCheck(elm, ::add) { progress = it }.run(v, VehicleCheck.maybeBmw(ctx, v), ObdPrefs.ways(ctx, v.id)) ?: return@start listOf(str(R.string.vehicle_check_silent))
        VehicleCheck.remember(ctx, v.id, r)
        rows = r.rows
        r.rows.map { "${str(it.name)}: ${it.text ?: str(R.string.vehicle_check_none)}" }
    }

    /** Kilometerstand [km] im Fahrzeug suchen. */
    fun search(v: Vehicle?, dev: BluetoothDevice, km: Int) = start(v, dev) { elm ->
        val probe = ObdProbe(elm, ::add) { progress = it }
        // Die Suche am Motorrad wartet selbst auf „Zündung an“
        try {
            if (v?.vehicleType == "Motorrad") probe.bike(km, ObdPrefs.searchMemory(ctx, v.id)) else probe.bmw(km)
        } catch (e: CancellationException) {
            summary += probe.summary
            throw e
        }
        probe.summary
    }

    fun share() = shareLog(ctx, summary + listOf("") + log)
}

/** Seite „Fahrzeug prüfen“: welche Werte das Fahrzeug liefert; darunter die Suche in den Steuergeräten für Unbekanntes. */
@Composable
fun VehicleCheckSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val run = remember { CheckRun(ctx, scope) }
    LaunchedEffect(Unit) { run.load() }
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val active = vehicles.filter { !it.archived }
    var vehicleId by remember { mutableStateOf("") }
    LaunchedEffect(active) { if (vehicleId.isEmpty()) vehicleId = FixedInstall.vehicle(ctx) ?: active.firstOrNull()?.id ?: "" }
    val vehicle = active.firstOrNull { it.id == vehicleId }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }
    var address by remember { mutableStateOf("") }
    LaunchedEffect(vehicleId) { if (vehicleId.isNotEmpty()) address = ObdPrefs.adapter(ctx, vehicleId) }
    val device = devices.firstOrNull { it.address == address }

    Text(str(R.string.vehicle_check_info), style = MaterialTheme.typography.bodyMedium)
    if (!permission) { BluetoothPermission { permission = it }; return }
    if (active.isNotEmpty()) ChoiceField(str(R.string.obd_vehicle), vehicle?.name ?: "", active.map { it.name }) { n ->
        active.firstOrNull { it.name == n }?.let { vehicleId = it.id }
    }
    AdapterChoice(devices, device) {
        address = it.address
        if (vehicleId.isNotEmpty()) ObdPrefs.setAdapter(ctx, vehicleId, it.address)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (run.running) OutlinedButton(onClick = run::cancel) { Text(str(R.string.cancel)) }
        else Button(enabled = address.isNotEmpty() && vehicle != null, onClick = { if (vehicle != null && device != null) run.check(vehicle, device) }) {
            Text(str(R.string.vehicle_check_run))
        }
        if (run.log.isNotEmpty() && !run.running) TextButton(onClick = run::share) { Text(str(R.string.share)) }
    }
    if (run.running) LinearProgressIndicator(progress = { run.progress }, modifier = Modifier.fillMaxWidth())
    if (run.rows.isNotEmpty()) CheckResult(run.rows)
    else if (run.summary.isNotEmpty()) Summary(run.summary)

    var advanced by remember { mutableStateOf(false) }
    TextButton(onClick = { advanced = !advanced }) {
        Text(str(R.string.trip_gps_advanced))
        Icon(if (advanced) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
    }
    if (advanced) AdvancedSearch(run, vehicle, enabled = address.isNotEmpty() && !run.running) { km -> device?.let { run.search(vehicle, it, km) } }
}

@Composable
private fun AdapterChoice(devices: List<BluetoothDevice>, selected: BluetoothDevice?, onPick: (BluetoothDevice) -> Unit) {
    if (devices.isEmpty()) return Text(str(R.string.obd_no_devices), style = MaterialTheme.typography.bodySmall)
    val labels = devices.map { it.label() }
    ChoiceField(str(R.string.obd_adapter), selected?.label() ?: "", labels) { l -> devices.getOrNull(labels.indexOf(l))?.let(onPick) }
    Text(str(R.string.obd_pair_hint), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Summary(lines: List<String>) = Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** Kilometerstand im Fahrzeug suchen und das Protokoll dazu ansehen. */
@Composable
private fun AdvancedSearch(run: CheckRun, vehicle: Vehicle?, enabled: Boolean, onSearch: (Int) -> Unit) {
    val repo = LocalContext.current.repo
    val bike = vehicle?.vehicleType == "Motorrad"
    var km by remember { mutableStateOf("") }
    LaunchedEffect(vehicle?.id) { if (vehicle != null) km = repo.currentOdometer(vehicle.id).takeIf { it > 0 }?.toString() ?: "" }
    Text(str(if (bike) R.string.obd_bike_search_info else R.string.obd_bmw_info), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        km, { km = it.filter(Char::isDigit) }, label = { Text(str(R.string.obd_km_now)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(enabled = enabled, onClick = { onSearch(km.toIntOrNull() ?: 0) }) {
        Text(str(if (bike) R.string.obd_bike_search else R.string.obd_bmw))
    }
    if (run.log.isNotEmpty()) Text(
        run.log.takeLast(60).joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
    )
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
                        r.hint != null -> r.hint
                        r.text == null -> R.string.vehicle_check_none
                        r.way == ReadWay.STANDARD -> R.string.vehicle_check_standard
                        else -> R.string.vehicle_check_bmw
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
    private fun dir(ctx: Context) = File(ctx.filesDir, "obd").apply { mkdirs() }
    private fun logFile(ctx: Context) = File(dir(ctx), "last_test.txt")
    private fun sumFile(ctx: Context) = File(dir(ctx), "last_test_summary.txt")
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
