package de.spritbuch.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/**
 * Einrichtungsassistent: führt durch Fahrzeug, Steckbrief, Erinnerungen und Zusatzfunktionen.
 * Startet einmalig von selbst (auch für bestehende Installationen) und jederzeit über die Einstellungen.
 * „Überspringen“ beendet ihn sofort; Eingaben bis dahin bleiben gespeichert.
 */
object Wizard {
    const val PAGES = 8

    /** Soll der Assistent beim Start von selbst erscheinen? */
    fun shouldAutoStart(ctx: android.content.Context) = !Prefs(ctx).wizardSeen

    /** Vorschläge für Standard-Erinnerungen (Titel, km, Monate). */
    fun suggestions(): List<ReminderTemplate> = listOf(
        ReminderTemplate(OIL_TEMPLATE, 15_000, 12),
        ReminderTemplate(str(R.string.wiz_tpl_brake_fluid), 0, 24),
        ReminderTemplate(str(R.string.wiz_tpl_inspection), 30_000, 24),
    )

    /** Kurzfelder für den Steckbrief im Assistenten (nur solche, die es für die Fahrzeugart gibt). */
    fun specKeys(vehicleType: String): List<String> =
        listOf("vin", "hsn", "tsn", "oil_spec", "oil_capacity", "tire_size_front", "tire_size_rear").filter { it in Specs.keys(vehicleType) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizardScreen(nav: NavController) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableIntStateOf(0) }
    var never by rememberSaveable { mutableStateOf(false) }

    // Fahrzeug, um das es in den Schritten 4 und 6 geht (neu angelegt oder das erste vorhandene)
    var vehicleId by rememberSaveable { mutableStateOf("") }
    // Beobachtet: kommen Fahrzeuge per Sync oder Sicherung dazu, erscheinen sie sofort
    val all by repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val vehicles = all.filter { !it.archived }
    LaunchedEffect(vehicles.map { it.id }) {
        if (vehicleId.isEmpty() || vehicles.none { it.id == vehicleId }) vehicleId = vehicles.firstOrNull()?.id ?: ""
    }
    val vehicle = vehicles.firstOrNull { it.id == vehicleId }

    fun close(done: Boolean) {
        // Erst auf der ersten Seite übersprungen und „Nicht mehr anzeigen“ nicht gesetzt: beim nächsten Start erneut anbieten
        if (done || never || page > 0) prefs.wizardSeen = true
        nav.popBackStack()
    }
    BackHandler { if (page > 0) page-- else close(false) }

    // Eingaben der einzelnen Seiten
    var vType by rememberSaveable { mutableStateOf("Auto") }
    var vName by rememberSaveable { mutableStateOf("") }
    var vFuel by rememberSaveable { mutableStateOf("Super E10") }
    var vOdo by rememberSaveable { mutableStateOf("") }
    var addAnother by rememberSaveable { mutableStateOf(false) }
    val specs = remember { mutableStateMapOf<String, String>() }
    var specsLoadedFor by rememberSaveable { mutableStateOf("") }
    val tplOn = remember { mutableStateMapOf<String, Boolean>() }
    val tplKm = remember { mutableStateMapOf<String, String>() }
    val tplMonths = remember { mutableStateMapOf<String, String>() }
    var tplLoaded by rememberSaveable { mutableStateOf(false) }
    var huDue by rememberSaveable { mutableLongStateOf(0L) }
    var firstAid by rememberSaveable { mutableLongStateOf(0L) }
    var pickDate by remember { mutableStateOf<String?>(null) }
    var showTires by rememberSaveable { mutableStateOf(prefs.showTires) }
    var showPrices by rememberSaveable { mutableStateOf(prefs.showPrices && prefs.tankerkoenigKey.isNotBlank()) }
    var priceKey by rememberSaveable { mutableStateOf(prefs.tankerkoenigKey) }
    var useObd by rememberSaveable { mutableStateOf(false) }
    var useSync by rememberSaveable { mutableStateOf(prefs.url.isNotBlank()) }
    var updates by rememberSaveable { mutableStateOf(prefs.updateCheck) }
    var notifGranted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifGranted = it }

    LaunchedEffect(vehicleId) {
        val v = vehicle ?: return@LaunchedEffect
        if (specsLoadedFor == v.id) return@LaunchedEffect
        specsLoadedFor = v.id
        specs.clear()
        Specs.of(v).filter { !it.isSeparator && !it.isSub }.forEach { specs[it.k] = it.v }
    }
    LaunchedEffect(Unit) {
        if (tplLoaded) return@LaunchedEffect
        tplLoaded = true
        val existing = prefs.reminderTemplates
        (existing + Wizard.suggestions().filter { s -> existing.none { templateIdKey(it.title) == templateIdKey(s.title) } }).forEach { t ->
            tplOn[t.title] = existing.any { templateIdKey(it.title) == templateIdKey(t.title) }
            tplKm[t.title] = t.km.takeIf { it > 0 }?.toString() ?: ""
            tplMonths[t.title] = t.months.takeIf { it > 0 }?.toString() ?: ""
        }
    }

    /** Eingaben der aktuellen Seite speichern, dann weiter. */
    fun next() {
        scope.launch {
            when (page) {
                2 -> if ((vehicles.isEmpty() || addAnother) && vName.isNotBlank()) {
                    val v = Vehicle(
                        name = vName.trim(), vehicleType = vType, defaultFuelType = vFuel,
                        initialOdometer = vOdo.toIntKm() ?: 0,
                    )
                    repo.saveVehicle(v)
                    repo.ensureDefaultReminders(v.id)
                    vehicleId = v.id
                    addAnother = false
                    vName = ""; vOdo = ""
                }
                3 -> vehicle?.let { v ->
                    // Nur die Kurzfelder ändern, alles andere (Reihenfolge, Bündel, eigene Felder) bleibt
                    val keys = Wizard.specKeys(v.vehicleType)
                    val old = Specs.of(v)
                    val kept = old.map { f -> if (f.k in keys) f.copy(v = specs[f.k].orEmpty().trim()) else f }
                    val added = keys.filter { k -> old.none { it.k == k } && !specs[k].isNullOrBlank() }.map { SpecField(it, specs[it]!!.trim()) }
                    val list = kept + added
                    if (Specs.encode(list) != v.specs) repo.saveVehicle(v.copy(specs = Specs.encode(list), specsUpdatedAt = now()))
                }
                5 -> {
                    prefs.reminderTemplates = tplOn.filterValues { it }.keys.mapNotNull { t ->
                        val km = tplKm[t]?.toIntOrNull() ?: 0
                        val m = tplMonths[t]?.toIntOrNull() ?: 0
                        if (km <= 0 && m <= 0) null else ReminderTemplate(t, km, m)
                    }
                    vehicles.forEach { repo.ensureDefaultReminders(it.id) }
                    vehicle?.let { v ->
                        if (huDue > 0) repo.setHuDue(v.id, huDue)
                        if (firstAid > 0) {
                            repo.saveReminder(
                                Reminder(
                                    vehicleId = v.id, title = str(R.string.wiz_first_aid), intervalKm = 0, intervalMonths = 0,
                                    warnBeforeKm = 0, expiresAt = firstAid, lastDoneDate = now(), updatedAt = now(),
                                ),
                            )
                        }
                    }
                    huDue = 0; firstAid = 0
                }
                6 -> {
                    prefs.showTires = showTires
                    prefs.showPrices = showPrices
                    if (showPrices) prefs.tankerkoenigKey = priceKey.trim()
                    prefs.updateCheck = updates
                }
            }
            if (page < Wizard.PAGES - 1) page++ else close(true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(R.string.wiz_step, page + 1, Wizard.PAGES), style = MaterialTheme.typography.titleSmall) },
                actions = { if (page < Wizard.PAGES - 1) TextButton(onClick = { close(false) }) { Text(str(R.string.wiz_skip)) } },
            )
        },
        bottomBar = {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    repeat(Wizard.PAGES) { i ->
                        Box(
                            Modifier.size(7.dp).background(
                                if (i == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape,
                            ),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (page > 0) OutlinedButton(onClick = { page-- }, modifier = Modifier.weight(1f)) { Text(str(R.string.wiz_back)) }
                    Button(onClick = { next() }, modifier = Modifier.weight(1f)) {
                        Text(
                            str(
                                when (page) {
                                    0 -> R.string.wiz_start
                                    Wizard.PAGES - 1 -> R.string.wiz_finish
                                    else -> R.string.wiz_next
                                },
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            @Composable fun H(t: String) = Text(t, style = MaterialTheme.typography.headlineSmall)
            @Composable fun P(t: String) = Text(t, style = MaterialTheme.typography.bodyMedium)
            @Composable fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (page) {
                0 -> {
                    H(str(R.string.welcome_title))
                    P(str(R.string.wiz_welcome_text))
                    Row(
                        Modifier.fillMaxWidth().toggleable(never, role = androidx.compose.ui.semantics.Role.Checkbox) { never = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(never, null)
                        Text(str(R.string.wiz_never))
                    }
                    Hint(str(R.string.wiz_reopen_hint))
                }
                1 -> {
                    H(str(R.string.wiz_data_title))
                    P(str(R.string.wiz_data_text))
                    WizOption(Icons.AutoMirrored.Filled.NoteAdd, str(R.string.wiz_data_new), str(R.string.wiz_data_new_sub)) { next() }
                    WizOption(Icons.Default.Cloud, str(R.string.wiz_data_sync), str(R.string.wiz_data_sync_sub)) { nav.navigate("settings/sync") }
                    WizOption(Icons.Default.Backup, str(R.string.wiz_data_backup), str(R.string.wiz_data_backup_sub)) { nav.navigate("settings/backup") }
                    WizOption(Icons.Default.FileUpload, str(R.string.wiz_data_import), str(R.string.wiz_data_import_sub)) { }
                    Hint(str(R.string.wiz_data_hint))
                }
                2 -> {
                    H(str(R.string.wiz_vehicle_title))
                    if (vehicles.isNotEmpty() && !addAnother) {
                        P(str(R.string.wiz_vehicle_have, vehicles.joinToString(", ") { it.name }))
                        if (vehicles.size > 1) ChoiceField(str(R.string.wiz_vehicle_pick), vehicle?.name ?: "", vehicles.map { it.name }) { n ->
                            vehicles.firstOrNull { it.name == n }?.let { vehicleId = it.id; specsLoadedFor = "" }
                        }
                        OutlinedButton(onClick = { addAnother = true }) { Text(str(R.string.wiz_vehicle_add)) }
                    } else {
                        P(str(R.string.wiz_vehicle_text))
                        SingleChips(Options.vehicleTypes, vType) { vType = it }
                        OutlinedTextField(
                            vName, { vName = it }, label = { Text(str(R.string.vehicle_name_hint)) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ChoiceField(str(R.string.default_fuel), vFuel, Options.fuelTypes) { vFuel = it }
                        NumberField(str(R.string.wiz_vehicle_odo), vOdo, { vOdo = it }, suffix = "km", decimal = false)
                        Hint(str(R.string.wiz_vehicle_hint))
                    }
                }
                3 -> {
                    H(str(R.string.wiz_specs_title))
                    P(str(R.string.wiz_specs_text))
                    val v = vehicle
                    if (v == null) Hint(str(R.string.wiz_no_vehicle)) else {
                        Wizard.specKeys(v.vehicleType).forEach { k ->
                            OutlinedTextField(
                                specs[k] ?: "", { specs[k] = it }, label = { Text(Specs.name(k)) }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        InfoCard(str(R.string.wiz_specs_bundles))
                        TextButton(onClick = { nav.navigate("specs/${v.id}") }) { Text(str(R.string.wiz_specs_open)) }
                    }
                }
                4 -> {
                    H(str(R.string.wiz_rem_title))
                    WizExplain(str(R.string.wiz_rem_km_title), str(R.string.wiz_rem_km_text))
                    WizExplain(str(R.string.wiz_rem_exp_title), str(R.string.wiz_rem_exp_text))
                    WizExplain(str(R.string.wiz_rem_hu_title), str(R.string.wiz_rem_hu_text))
                    WizExplain(str(R.string.wiz_rem_auto_title), str(R.string.wiz_rem_auto_text))
                    WizExplain(str(R.string.wiz_rem_done_title), str(R.string.wiz_rem_done_text))
                    WizExplain(str(R.string.wiz_rem_notif_title), str(R.string.wiz_rem_notif_text))
                }
                5 -> {
                    H(str(R.string.wiz_remset_title))
                    P(str(R.string.wiz_remset_text))
                    tplOn.keys.sorted().sortedBy { if (it == OIL_TEMPLATE) 0 else 1 }.forEach { t ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(tplOn[t] == true, { tplOn[t] = it })
                                    Text(templateTitle(t), style = MaterialTheme.typography.titleSmall)
                                }
                                if (tplOn[t] == true) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    NumberField(str(R.string.wiz_every_km), tplKm[t] ?: "", { tplKm[t] = it }, suffix = "km", decimal = false, modifier = Modifier.weight(1f))
                                    NumberField(str(R.string.wiz_every_months), tplMonths[t] ?: "", { tplMonths[t] = it }, suffix = str(R.string.wiz_months_short), decimal = false, modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Hint(str(R.string.wiz_remset_hint))
                    if (vehicle != null) {
                        WizDate(str(R.string.wiz_hu_due), huDue) { pickDate = "hu" }
                        WizDate(str(R.string.wiz_first_aid_until), firstAid) { pickDate = "aid" }
                    }
                    if (!notifGranted && Build.VERSION.SDK_INT >= 33) {
                        OutlinedButton(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Notifications, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(str(R.string.wiz_allow_notif))
                        }
                    } else Hint(str(R.string.wiz_notif_ok))
                }
                6 -> {
                    H(str(R.string.wiz_extras_title))
                    P(str(R.string.wiz_extras_text))
                    WizSwitch(str(R.string.wiz_x_tires), str(R.string.wiz_x_tires_sub), showTires) { showTires = it }
                    WizSwitch(str(R.string.wiz_x_prices), str(R.string.wiz_x_prices_sub), showPrices) { showPrices = it }
                    if (showPrices) {
                        OutlinedTextField(
                            priceKey, { priceKey = it }, label = { Text(str(R.string.wiz_x_prices_key)) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Hint(str(R.string.wiz_x_prices_hint))
                    }
                    WizSwitch(str(R.string.wiz_x_obd), str(R.string.wiz_x_obd_sub), useObd) { useObd = it }
                    if (useObd) TextButton(onClick = { nav.navigate("settings/obd") }) { Text(str(R.string.wiz_x_setup_now)) }
                    WizSwitch(str(R.string.wiz_x_sync), str(R.string.wiz_x_sync_sub), useSync) { useSync = it }
                    if (useSync) TextButton(onClick = { nav.navigate("settings/sync") }) { Text(str(R.string.wiz_x_setup_now)) }
                    if (UpdateChecker.isDirectInstall(ctx)) {
                        WizSwitch(str(R.string.wiz_x_updates), str(R.string.wiz_x_updates_sub), updates) { updates = it }
                    }
                }
                else -> {
                    H(str(R.string.wiz_done_title))
                    P(str(R.string.wiz_done_text))
                    InfoCard(str(R.string.wiz_done_tip))
                    Hint(str(R.string.wiz_reopen_hint))
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    pickDate?.let { which ->
        val state = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickDate = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms -> if (which == "hu") huDue = combineDate(ms, now()) else firstAid = combineDate(ms, now()) }
                    pickDate = null
                }) { Text(str(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickDate = null }) { Text(str(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
}

@Composable
private fun WizOption(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WizExplain(title: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun WizSwitch(title: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Column {
        LabeledSwitch(title, on, onChange)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WizDate(label: String, value: Long, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.CalendarToday, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(if (value > 0) "$label: ${value.date()}" else label)
    }
}

@Composable
private fun InfoCard(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}
