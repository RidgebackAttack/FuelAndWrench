package de.spritbuch.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

// Die einzelnen Bereiche der Einstellungen, siehe SettingsScreen. Größere haben eine eigene Datei (Sync, OBD, Wartung).

/** Farben, Sprache und Reiter der Fahrzeugseite. */
@Composable
fun AppearanceSection(prefs: Prefs) {
    val ctx = LocalContext.current
    val theme by ThemeSettings.state.collectAsStateWithLifecycle()
    KeyChips(
        linkedMapOf("system" to str(R.string.theme_system), "light" to str(R.string.theme_light), "dark" to str(R.string.theme_dark)),
        theme.mode, fallback = str(R.string.theme_system),
    ) { ThemeSettings.update(ctx, theme.copy(mode = it)) }
    Text(str(R.string.color_scheme), style = MaterialTheme.typography.labelLarge)
    PalettePicker(theme.palette) { ThemeSettings.update(ctx, theme.copy(palette = it)) }
    LabeledSwitch(str(R.string.amoled), theme.amoled) { ThemeSettings.update(ctx, theme.copy(amoled = it)) }
    // Sprache pro App (Android 13+); sonst gilt die Systemsprache
    if (Build.VERSION.SDK_INT >= 33) OutlinedButton(
        onClick = {
            val settings = Intent(Settings.ACTION_APP_LOCALE_SETTINGS).setData(Uri.fromParts("package", ctx.packageName, null))
            runCatching { ctx.startActivity(settings) }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(str(R.string.language_button, appLocale().getDisplayLanguage(appLocale()))) }
    TabChoice(prefs)
}

/** Auswahl aus festen Schlüsseln mit Beschriftung; [fallback] ist gewählt, wenn [selected] unbekannt ist. */
@Composable
private fun KeyChips(labels: Map<String, String>, selected: String, fallback: String = "", onSelect: (String) -> Unit) =
    SingleChips(labels.values.toList(), labels[selected] ?: fallback) { label ->
        labels.entries.firstOrNull { it.value == label }?.let { onSelect(it.key) }
    }

/** Reiter der Fahrzeugseite: nicht genutzte ausblenden (Daten bleiben erhalten). */
@Composable
private fun TabChoice(prefs: Prefs) {
    Text(str(R.string.tabs_title), style = MaterialTheme.typography.labelLarge)
    Text(str(R.string.tabs_info), style = MaterialTheme.typography.bodySmall)
    Tabs.ALL.forEach { key ->
        var shown by remember(key) { mutableStateOf(prefs.showsTab(key)) }
        if (key == Tabs.OVERVIEW) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Tabs.title(key))
                    Text(str(R.string.tabs_always), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else LabeledSwitch(Tabs.title(key), shown) { shown = it; prefs.setTabShown(key, it) }
    }
}

/** Nur auf diesem Gerät: sichtbare Fahrzeuge und App-Verknüpfungen. */
@Composable
fun DeviceSection(prefs: Prefs) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var vehicles by remember { mutableStateOf(listOf<Vehicle>()) }
    LaunchedEffect(Unit) { vehicles = ctx.repo.db.vehicles().getAllRaw().filter { !it.deleted }.sortedBy { it.archived } }
    var visible by remember { mutableStateOf(prefs.visibleVehicles) }
    fun show(ids: Set<String>?) {
        visible = ids
        prefs.visibleVehicles = ids
        scope.launch { Shortcuts.update(ctx) }
        FuelWidget.refresh(ctx)
    }
    SectionTitle(str(R.string.device_vehicles))
    Text(str(R.string.device_vehicles_info), style = MaterialTheme.typography.bodySmall)
    LabeledSwitch(str(R.string.device_all_vehicles), visible == null) { all ->
        show(if (all) null else vehicles.filter { !it.archived }.map { it.id }.toSet())
    }
    visible?.let { ids ->
        vehicles.forEach { v ->
            val name = v.name + if (v.archived) " (" + str(R.string.archived_lower) + ")" else ""
            LabeledSwitch(name, v.id in ids) { on -> show(if (on) ids + v.id else ids - v.id) }
        }
    }

    var shortcuts by remember { mutableStateOf(prefs.shortcutMode) }
    SectionTitle(str(R.string.shortcuts_title))
    Text(str(R.string.shortcuts_info), style = MaterialTheme.typography.bodySmall)
    KeyChips(linkedMapOf("generic" to str(R.string.shortcuts_generic), "perVehicle" to str(R.string.shortcuts_per_vehicle)), shortcuts) {
        shortcuts = it
        prefs.shortcutMode = it
        scope.launch { Shortcuts.update(ctx) }
    }
}

/** Vorlagen für Erinnerungen, die jedes neue Fahrzeug bekommt. */
@Composable
fun ReminderTemplatesSection(prefs: Prefs) {
    var templates by remember { mutableStateOf(prefs.reminderTemplates) }
    fun save(list: List<ReminderTemplate>) {
        templates = list
        prefs.reminderTemplates = list
    }
    Text(str(R.string.default_reminders_info), style = MaterialTheme.typography.bodySmall)
    templates.forEach { t ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(templateTitle(t.title), modifier = Modifier.weight(1f))
            val km = if (t.km > 0) t.km.km() else null
            val months = if (t.months > 0) "${t.months} " + str(R.string.months_short) else null
            Text(listOfNotNull(km, months).joinToString(" / "))
            IconButton(onClick = { save(templates - t) }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.remove)) }
        }
    }
    NewTemplate { save(templates + it) }
}

@Composable
private fun NewTemplate(onAdd: (ReminderTemplate) -> Unit) {
    var title by remember { mutableStateOf("") }
    var km by remember { mutableStateOf("") }
    var months by remember { mutableStateOf("") }
    SuggestField(str(R.string.title), title, Options.reminderSuggestions) { title = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(str(R.string.interval), km, { km = it }, suffix = "km", decimal = false, modifier = Modifier.weight(1f))
        NumberField(str(R.string.interval), months, { months = it }, suffix = str(R.string.months), decimal = false, modifier = Modifier.weight(1f))
    }
    OutlinedButton(
        onClick = {
            val t = ReminderTemplate(title.trim(), km.toIntKm() ?: 0, months.toIntKm() ?: 0)
            if (t.title.isEmpty() || (t.km <= 0 && t.months <= 0)) return@OutlinedButton
            onAdd(t)
            title = ""
            km = ""
            months = ""
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(str(R.string.add_template)) }
}

/** Kraftstoffpreise: Zugangsschlüssel und Umkreis. */
@Composable
fun PricesSection(prefs: Prefs) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(prefs.tankerkoenigKey) }
    var info by remember { mutableStateOf<String?>(null) }
    var radius by remember { mutableIntStateOf(prefs.priceRadius) }
    Text(str(R.string.prices_info), style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(
        key, { key = it.trim(); prefs.tankerkoenigKey = key; info = null },
        label = { Text(str(R.string.prices_key)) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, FuelPrices.REGISTER_URL.toUri())) } }) {
            Text(str(R.string.prices_register))
        }
        OutlinedButton(enabled = key.isNotBlank(), onClick = {
            scope.launch {
                info = str(R.string.connecting)
                // Probeabfrage an einem festen Ort (Berlin-Mitte), nicht am eigenen Standort
                info = runCatching { FuelPrices.nearby(ctx, 52.52, 13.40, "diesel", radiusKm = 1) }
                    .fold({ str(R.string.prices_key_ok) }, { str(R.string.error_prefix, it.message ?: str(R.string.prices_error)) })
            }
        }) { Text(str(R.string.prices_check)) }
    }
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    Text(str(R.string.prices_radius), style = MaterialTheme.typography.labelLarge)
    SingleChips(listOf(2, 5, 10, 25).map { "$it km" }, "$radius km") { sel ->
        radius = sel.removeSuffix(" km").toInt()
        prefs.priceRadius = radius
    }
    Text(str(R.string.prices_attribution), style = MaterialTheme.typography.bodySmall)
}

/** Welche Dienste den Standort bekommen dürfen. */
@Composable
fun LocationSection(prefs: Prefs) {
    var overpass by remember { mutableStateOf(prefs.useOverpass) }
    var geocoder by remember { mutableStateOf(prefs.useGeocoder) }
    var network by remember { mutableStateOf(prefs.useNetworkLocation) }
    Text(str(R.string.privacy_intro), style = MaterialTheme.typography.bodySmall)
    LabeledSwitch(str(R.string.privacy_osm), overpass) { overpass = it; prefs.useOverpass = it }
    Text(str(R.string.privacy_osm_info), style = MaterialTheme.typography.bodySmall)
    LabeledSwitch(str(R.string.privacy_geocoder), geocoder) { geocoder = it; prefs.useGeocoder = it }
    Text(str(R.string.privacy_geocoder_info), style = MaterialTheme.typography.bodySmall)
    LabeledSwitch(str(R.string.privacy_network), network) { network = it; prefs.useNetworkLocation = it }
    Text(str(R.string.privacy_network_info), style = MaterialTheme.typography.bodySmall)
    Text(str(R.string.privacy_tiles_info), style = MaterialTheme.typography.bodySmall)
}

/** Sicherung in eine Datei schreiben und daraus wiederherstellen. */
@Composable
fun BackupSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun run(done: Int, work: suspend () -> Backup.Summary) {
        scope.launch {
            busy = true
            info = runCatching { work() }.fold({ str(done) + " " + summaryText(it) }, { str(R.string.error_prefix, it.message ?: "") })
            busy = false
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) run(R.string.backup_done) { Backup.export(ctx, uri) }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) run(R.string.restore_done) { Backup.restore(ctx, uri) }
    }
    Text(str(R.string.backup_info), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { export.launch(Backup.suggestedName()) }, enabled = !busy, modifier = Modifier.weight(1f)) {
            Text(str(R.string.backup_create))
        }
        OutlinedButton(
            onClick = { restore.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
            enabled = !busy, modifier = Modifier.weight(1f),
        ) { Text(str(R.string.backup_restore)) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

private fun summaryText(s: Backup.Summary) = str(
    R.string.backup_summary, plural(R.plurals.pl_vehicles, s.vehicles), plural(R.plurals.pl_refuels, s.refuels),
    plural(R.plurals.pl_services, s.services), plural(R.plurals.pl_costs, s.expenses), plural(R.plurals.pl_files, s.files),
)

/** Suche nach neuen Versionen (nur bei direkter Installation) und Protokoll für die Fehlersuche. */
@Composable
fun UpdatesSection(prefs: Prefs) {
    if (UpdateChecker.isDirectInstall(LocalContext.current)) UpdateCheck(prefs)
    LogSwitch(prefs)
}

@Composable
private fun UpdateCheck(prefs: Prefs) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(prefs.updateCheck) }
    var info by remember { mutableStateOf<String?>(null) }
    LabeledSwitch(str(R.string.update_check), on) { on = it; prefs.updateCheck = it }
    Text(str(R.string.update_check_info), style = MaterialTheme.typography.bodySmall)
    if (!on) return
    TextButton(onClick = {
        scope.launch {
            val u = UpdateChecker.check(ctx, force = true)
            info = if (u != null) str(R.string.update_available, u.version) else str(R.string.update_none)
            if (u != null) UpdateChecker.open(ctx, u)
        }
    }) { Text(str(R.string.update_check_now)) }
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun LogSwitch(prefs: Prefs) {
    val ctx = LocalContext.current
    var on by remember { mutableStateOf(prefs.debugLog) }
    var info by remember { mutableStateOf<String?>(null) }
    LabeledSwitch(str(R.string.debug_log), on) { on = it; DebugLog.setEnabled(ctx, it); info = null }
    Text(str(R.string.debug_log_info), style = MaterialTheme.typography.bodySmall)
    if (on) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = {
            if (DebugLog.exists(ctx)) runCatching { DebugLog.share(ctx) }.onFailure { info = it.message }
            else info = str(R.string.debug_log_empty)
        }) { Text(str(R.string.debug_log_share)) }
        TextButton(onClick = { DebugLog.clear(ctx); info = str(R.string.debug_log_empty) }) { Text(str(R.string.debug_log_clear)) }
    }
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}
