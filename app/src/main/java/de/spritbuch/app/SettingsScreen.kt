package de.spritbuch.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Euro
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)

@Composable
fun SettingsScreen(nav: NavController, section: String? = null) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { Prefs(ctx) }
    var templates by remember { mutableStateOf(prefs.reminderTemplates) }
    var useOverpass by remember { mutableStateOf(prefs.useOverpass) }
    var useGeocoder by remember { mutableStateOf(prefs.useGeocoder) }
    var useNetworkLocation by remember { mutableStateOf(prefs.useNetworkLocation) }
    var newTitle by remember { mutableStateOf("") }
    var newKm by remember { mutableStateOf("") }
    var newMonths by remember { mutableStateOf("") }
    val status by SyncManager.status.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (SyncManager.status.value.isBlank()) SyncManager.status.value = prefs.lastSync
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(SettingsSections.title(section)) },
                navigationIcon = { BackButton(nav) },
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (section == null) SettingsOverview(nav, prefs, status)
            if (section == "appearance") {
                val themeCfg by ThemeSettings.state.collectAsStateWithLifecycle()
                val modeLabels = linkedMapOf("system" to str(R.string.theme_system), "light" to str(R.string.theme_light), "dark" to str(R.string.theme_dark))
                SingleChips(modeLabels.values.toList(), modeLabels[themeCfg.mode] ?: str(R.string.theme_system)) { sel ->
                    val key = modeLabels.entries.firstOrNull { it.value == sel }?.key ?: "system"
                    ThemeSettings.update(ctx, themeCfg.copy(mode = key))
                }
                Text(str(R.string.color_scheme), style = MaterialTheme.typography.labelLarge)
                PalettePicker(themeCfg.palette) { ThemeSettings.update(ctx, themeCfg.copy(palette = it)) }
                LabeledSwitch(str(R.string.amoled), themeCfg.amoled) {
                    ThemeSettings.update(ctx, themeCfg.copy(amoled = it))
                }
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    // Sprache pro App (Android 13+); sonst gilt die Systemsprache
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                ctx.startActivity(
                                    Intent(android.provider.Settings.ACTION_APP_LOCALE_SETTINGS)
                                        .setData(Uri.fromParts("package", ctx.packageName, null))
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(str(R.string.language_button, appLocale().getDisplayLanguage(appLocale()))) }
                }
                // Reiter der Fahrzeugseite: nicht genutzte ausblenden (Daten bleiben erhalten)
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
            if (section == "device") {
                SectionTitle(str(R.string.device_vehicles))
                Text(str(R.string.device_vehicles_info), style = MaterialTheme.typography.bodySmall)
                var allVehicleList by remember { mutableStateOf(listOf<Vehicle>()) }
                var visible by remember { mutableStateOf(prefs.visibleVehicles) }
                LaunchedEffect(Unit) { allVehicleList = ctx.repo.db.vehicles().getAllRaw().filter { !it.deleted }.sortedBy { it.archived } }
                fun saveVisible(v: Set<String>?) {
                    visible = v
                    prefs.visibleVehicles = v
                    scope.launch { Shortcuts.update(ctx) }
                    FuelWidget.refresh(ctx)
                }
                LabeledSwitch(str(R.string.device_all_vehicles), visible == null) { all ->
                    saveVisible(if (all) null else allVehicleList.filter { !it.archived }.map { it.id }.toSet())
                }
                if (visible != null) {
                    allVehicleList.forEach { v ->
                        LabeledSwitch(v.name + if (v.archived) " (" + str(R.string.archived_lower) + ")" else "", v.id in (visible ?: emptySet())) { on ->
                            val cur = visible ?: emptySet()
                            saveVisible(if (on) cur + v.id else cur - v.id)
                        }
                    }
                }

                SectionTitle(str(R.string.shortcuts_title))
                Text(str(R.string.shortcuts_info), style = MaterialTheme.typography.bodySmall)
                var shortcutMode by remember { mutableStateOf(prefs.shortcutMode) }
                val modes = linkedMapOf("generic" to str(R.string.shortcuts_generic), "perVehicle" to str(R.string.shortcuts_per_vehicle))
                SingleChips(modes.values.toList(), modes[shortcutMode] ?: "") { sel ->
                    val key = modes.entries.firstOrNull { it.value == sel }?.key ?: return@SingleChips
                    shortcutMode = key
                    prefs.shortcutMode = key
                    scope.launch { Shortcuts.update(ctx) }
                }
            }
            if (section == "sync") SyncSettings(prefs, status)
            if (section == "reminders") {
                Text(
                    str(R.string.default_reminders_info),
                    style = MaterialTheme.typography.bodySmall,
                )
                templates.forEachIndexed { i, (title, km, mo) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(templateTitle(title), modifier = Modifier.weight(1f))
                        Text(listOfNotNull(if (km > 0) km.km() else null, if (mo > 0) "$mo " + str(R.string.months_short) else null).joinToString(" / "))
                        IconButton(onClick = {
                            templates = templates.toMutableList().also { it.removeAt(i) }
                            prefs.reminderTemplates = templates
                        }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.remove)) }
                    }
                }
                SuggestField(str(R.string.title), newTitle, Options.reminderSuggestions) { newTitle = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(str(R.string.interval), newKm, { newKm = it }, suffix = "km", decimal = false, modifier = Modifier.weight(1f))
                    NumberField(str(R.string.interval), newMonths, { newMonths = it }, suffix = str(R.string.months), decimal = false, modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = {
                        val km = newKm.toIntKm() ?: 0
                        val mo = newMonths.toIntKm() ?: 0
                        if (newTitle.isNotBlank() && (km > 0 || mo > 0)) {
                            templates = templates + ReminderTemplate(newTitle.trim(), km, mo)
                            prefs.reminderTemplates = templates
                            newTitle = ""; newKm = ""; newMonths = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(str(R.string.add_template)) }
            }
            if (section == "prices") {
                Text(str(R.string.prices_info), style = MaterialTheme.typography.bodySmall)
                var tkKey by remember { mutableStateOf(prefs.tankerkoenigKey) }
                var tkInfo by remember { mutableStateOf<String?>(null) }
                var radius by remember { mutableStateOf(prefs.priceRadius) }
                OutlinedTextField(
                    tkKey, { tkKey = it.trim(); prefs.tankerkoenigKey = it.trim(); tkInfo = null },
                    label = { Text(str(R.string.prices_key)) }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FuelPrices.REGISTER_URL))) }
                    }) { Text(str(R.string.prices_register)) }
                    OutlinedButton(enabled = tkKey.isNotBlank(), onClick = {
                        scope.launch {
                            tkInfo = str(R.string.connecting)
                            // Probeabfrage an einem festen Ort (Berlin-Mitte), nicht am eigenen Standort
                            tkInfo = runCatching { FuelPrices.nearby(ctx, 52.52, 13.40, "diesel", radiusKm = 1) }
                                .fold({ str(R.string.prices_key_ok) }, { str(R.string.error_prefix, it.message ?: str(R.string.prices_error)) })
                        }
                    }) { Text(str(R.string.prices_check)) }
                }
                tkInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(str(R.string.prices_radius), style = MaterialTheme.typography.labelLarge)
                val radii = listOf(2, 5, 10, 25)
                SingleChips(radii.map { "$it km" }, "$radius km") { sel ->
                    radius = sel.removeSuffix(" km").toInt()
                    prefs.priceRadius = radius
                }
                Text(str(R.string.prices_attribution), style = MaterialTheme.typography.bodySmall)
            }
            if (section == "location") {
                Text(
                    str(R.string.privacy_intro),
                    style = MaterialTheme.typography.bodySmall,
                )
                LabeledSwitch(str(R.string.privacy_osm), useOverpass) { useOverpass = it; prefs.useOverpass = it }
                Text(str(R.string.privacy_osm_info), style = MaterialTheme.typography.bodySmall)
                LabeledSwitch(str(R.string.privacy_geocoder), useGeocoder) { useGeocoder = it; prefs.useGeocoder = it }
                Text(str(R.string.privacy_geocoder_info), style = MaterialTheme.typography.bodySmall)
                LabeledSwitch(str(R.string.privacy_network), useNetworkLocation) {
                    useNetworkLocation = it; prefs.useNetworkLocation = it
                }
                Text(
                    str(R.string.privacy_network_info),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    str(R.string.privacy_tiles_info),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (section == "backup") {
                var backupInfo by remember { mutableStateOf<String?>(null) }
                var backupBusy by remember { mutableStateOf(false) }
                fun summaryText(s: Backup.Summary) = str(R.string.backup_summary, plural(R.plurals.pl_vehicles, s.vehicles), plural(R.plurals.pl_refuels, s.refuels), plural(R.plurals.pl_services, s.services), plural(R.plurals.pl_costs, s.expenses), plural(R.plurals.pl_files, s.files))
                val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                    if (uri != null) scope.launch {
                        backupBusy = true
                        backupInfo = runCatching { Backup.export(ctx, uri) }
                            .fold({ str(R.string.backup_done) + " " + summaryText(it) }, { str(R.string.error_prefix, it.message ?: "") })
                        backupBusy = false
                    }
                }
                val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) scope.launch {
                        backupBusy = true
                        backupInfo = runCatching { Backup.restore(ctx, uri) }
                            .fold({ str(R.string.restore_done) + " " + summaryText(it) }, { str(R.string.error_prefix, it.message ?: "") })
                        backupBusy = false
                    }
                }
                Text(str(R.string.backup_info), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { exportLauncher.launch(Backup.suggestedName()) }, enabled = !backupBusy, modifier = Modifier.weight(1f)) {
                        Text(str(R.string.backup_create))
                    }
                    OutlinedButton(
                        onClick = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                        enabled = !backupBusy, modifier = Modifier.weight(1f),
                    ) { Text(str(R.string.backup_restore)) }
                }
                if (backupBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                backupInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            if (section == "maintenance") MaintenanceSection(nav)
            if (section == "obd") ObdSection(nav)
            if (section == "obdtest") VehicleCheckSection()
            if (section == "updates") {
                if (UpdateChecker.isDirectInstall(ctx)) {
                    var updateCheck by remember { mutableStateOf(prefs.updateCheck) }
                    var updateInfo by remember { mutableStateOf<String?>(null) }
                    LabeledSwitch(str(R.string.update_check), updateCheck) { updateCheck = it; prefs.updateCheck = it }
                    Text(str(R.string.update_check_info), style = MaterialTheme.typography.bodySmall)
                    if (updateCheck) {
                        TextButton(onClick = {
                            scope.launch {
                                val u = UpdateChecker.check(ctx, force = true)
                                updateInfo = if (u != null) str(R.string.update_available, u.version) else str(R.string.update_none)
                                if (u != null) UpdateChecker.open(ctx, u)
                            }
                        }) { Text(str(R.string.update_check_now)) }
                        updateInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                var debugLog by remember { mutableStateOf(prefs.debugLog) }
                var logInfo by remember { mutableStateOf<String?>(null) }
                LabeledSwitch(str(R.string.debug_log), debugLog) { debugLog = it; DebugLog.setEnabled(ctx, it); logInfo = null }
                Text(str(R.string.debug_log_info), style = MaterialTheme.typography.bodySmall)
                if (debugLog) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        if (DebugLog.exists(ctx)) runCatching { DebugLog.share(ctx) }.onFailure { logInfo = it.message }
                        else logInfo = str(R.string.debug_log_empty)
                    }) { Text(str(R.string.debug_log_share)) }
                    TextButton(onClick = { DebugLog.clear(ctx); logInfo = str(R.string.debug_log_empty) }) { Text(str(R.string.debug_log_clear)) }
                }
                logInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}

/** Bereiche der Einstellungen; die Übersicht führt in die einzelnen Seiten. */
object SettingsSections {
    data class Section(val key: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: Int, val summary: Int)

    val all = listOf(
        Section("sync", Icons.Default.Sync, R.string.sync, R.string.set_sync_sub),
        Section("device", Icons.Default.PhoneAndroid, R.string.set_device, R.string.set_device_sub),
        Section("appearance", Icons.Default.Palette, R.string.appearance, R.string.set_appearance_sub),
        Section("reminders", Icons.Default.Alarm, R.string.default_reminders, R.string.set_reminders_sub),
        Section("prices", Icons.Default.Euro, R.string.prices_section, R.string.set_prices_sub),
        Section("location", Icons.Default.LocationOn, R.string.set_location, R.string.set_location_sub),
        Section("backup", Icons.Default.Backup, R.string.backup, R.string.set_backup_sub),
        Section("maintenance", Icons.Default.CleaningServices, R.string.set_maintenance, R.string.set_maintenance_sub),
        Section("obd", Icons.Default.Bluetooth, R.string.set_obd, R.string.set_obd_sub),
        Section("updates", Icons.Default.SystemUpdate, R.string.set_updates, R.string.set_updates_sub),
    )

    fun title(key: String?) = if (key == "obdtest") str(R.string.obd_test_link)
        else all.firstOrNull { it.key == key }?.let { str(it.title) } ?: str(R.string.settings)
}

@Composable
private fun SettingsOverview(nav: NavController, prefs: Prefs, status: String) {
    SettingsSections.all.forEach { s ->
        // Kurzer Zustand, wo er hilft (eingerichtet? aktiv?)
        val state = when (s.key) {
            "sync" -> if (prefs.url.isBlank()) str(R.string.set_not_configured)
                else listOfNotNull(
                    SyncTarget.of(prefs)?.let { str(it.label) },
                    status.ifBlank { prefs.lastSync }.takeIf { it.isNotBlank() }?.let { str(R.string.last_sync, it) },
                ).joinToString(" · ")
            "prices" -> if (prefs.tankerkoenigKey.isBlank()) str(R.string.set_prices_off) else null
            else -> null
        }
        ListItem(
            headlineContent = { Text(str(s.title)) },
            supportingContent = { Text(state ?: str(s.summary)) },
            leadingContent = { Icon(s.icon, contentDescription = null) },
            modifier = Modifier.clickable { nav.navigate("settings/${s.key}") },
        )
    }
    ListItem(
        headlineContent = { Text(str(R.string.wiz_settings)) },
        supportingContent = { Text(str(R.string.wiz_settings_sub)) },
        leadingContent = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
        modifier = Modifier.clickable { nav.navigate("wizard") },
    )
    ListItem(
        headlineContent = { Text(str(R.string.about_licenses)) },
        supportingContent = { Text("Fuel & Wrench " + BuildConfig.VERSION_NAME) },
        leadingContent = { Icon(Icons.Default.Info, contentDescription = null) },
        modifier = Modifier.clickable { nav.navigate("about") },
    )
}
