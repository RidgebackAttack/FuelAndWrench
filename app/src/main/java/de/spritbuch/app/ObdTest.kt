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
import androidx.compose.material3.Card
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

/** Testseite: Testlauf mit Protokoll. */
@SuppressLint("MissingPermission")
@Composable
fun ObdTestSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val active = vehicles.filter { !it.archived }
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var vehicleId by remember { mutableStateOf("") }
    LaunchedEffect(active) { if (vehicleId.isEmpty()) vehicleId = active.firstOrNull()?.id ?: "" }
    val vehicle = active.firstOrNull { it.id == vehicleId }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }
    var address by remember { mutableStateOf("") }
    var km by remember { mutableStateOf("") }
    LaunchedEffect(vehicleId) {
        if (vehicleId.isNotEmpty()) {
            address = ObdPrefs.adapter(ctx, vehicleId)
            km = ctx.repo.currentOdometer(vehicleId).takeIf { it > 0 }?.toString() ?: ""
        }
    }
    var bmw by remember { mutableStateOf(false) }
    var oil by remember { mutableStateOf(false) }
    val log = remember { mutableStateListOf<String>() }
    val summary = remember { mutableStateListOf<String>() }
    // Letzten Lauf wiederherstellen (übersteht Minimieren, Neustart, Absturz)
    LaunchedEffect(Unit) {
        if (log.isEmpty()) TestLogFile.load(ctx).let { (sum, lines) -> summary += sum; log += lines }
    }
    fun addLog(line: String) { log += line; TestLogFile.add(ctx, line) }
    var job by remember { mutableStateOf<Job?>(null) }
    var prog by remember { mutableStateOf(0f) }

    Text(str(R.string.obd_test_info), style = MaterialTheme.typography.bodyMedium)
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
    OutlinedTextField(
        km, { km = it.filter(Char::isDigit) }, label = { Text(str(R.string.obd_km_now)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    val isBike = vehicle?.vehicleType == "Motorrad"
    LabeledSwitch(str(if (isBike) R.string.obd_bike_search else R.string.obd_bmw), bmw) { bmw = it }
    Text(str(if (isBike) R.string.obd_bike_search_info else R.string.obd_bmw_info), style = MaterialTheme.typography.bodySmall)
    if (!isBike) {
        LabeledSwitch(str(R.string.obd_oil), oil) { oil = it }
        Text(str(R.string.obd_oil_info), style = MaterialTheme.typography.bodySmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (job?.isActive == true) {
            OutlinedButton(onClick = { job?.cancel() }) { Text(str(R.string.cancel)) }
        } else {
            Button(enabled = address.isNotEmpty(), onClick = {
                log.clear(); summary.clear(); prog = 0f
                TestLogFile.start(ctx)
                val dev = devices.firstOrNull { it.address == address } ?: return@Button
                job = scope.launch {
                    addLog("Fuel & Wrench ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}")
                    addLog("Fahrzeug: ${vehicle?.vehicleType ?: "?"} · Adapter: ${runCatching { dev.name }.getOrNull()} · Typ ${dev.type}")
                    var elm: Elm327? = null
                    var probe: ObdProbe? = null
                    // Der Adapter erlaubt nur eine Verbindung: laufende Fahrterkennung (z. B. Festeinbau) solange anhalten
                    val paused = ObdDriveService.pause()
                    try {
                        if (paused) { addLog("Fahrterkennung für den Test angehalten."); delay(1500) }
                        elm = Elm327.connect(dev)
                        addLog("Verbunden.")
                        val p = ObdProbe(elm, { addLog(it) }, { prog = it }).also { probe = it }
                        if (bmw && isBike) {
                            // Wartet selbst auf „Zündung an“ – Test bei ausgeschalteter Zündung starten
                            p.bike(km.toIntOrNull() ?: 0, ObdPrefs.searchMemory(ctx, vehicleId))
                        } else {
                            p.standard()
                            val answers = p.summary.none { it.startsWith("Fahrzeug antwortet nicht") }
                            if (bmw && answers) p.bmw(km.toIntOrNull() ?: 0)
                            if (oil && answers && !isBike) p.oil()
                        }
                        summary += p.summary
                        TestLogFile.summary(ctx, summary)
                        prog = 1f
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) {
                            addLog("Abgebrochen."); probe?.let { summary += it.summary }; TestLogFile.summary(ctx, summary); throw e
                        }
                        addLog("Fehler: ${e.javaClass.simpleName}: ${e.message}")
                        summary += str(R.string.obd_connect_failed)
                        TestLogFile.summary(ctx, summary)
                    } finally {
                        elm?.close()
                        if (paused) ObdDriveService.resume()
                    }
                }
            }) { Text(str(R.string.obd_run)) }
        }
        if (log.isNotEmpty() && job?.isActive != true) {
            TextButton(onClick = { shareLog(ctx, summary + listOf("") + log) }) { Text(str(R.string.share)) }
        }
    }
    if (job?.isActive == true) LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
    if (summary.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            summary.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    if (log.isNotEmpty()) {
        Text(
            log.takeLast(60).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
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
