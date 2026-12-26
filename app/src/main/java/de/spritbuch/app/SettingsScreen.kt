package de.spritbuch.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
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
import androidx.compose.material.icons.filled.Euro
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import de.spritbuch.app.BuildConfig

/** Einstellungen: ohne [section] die Übersicht, sonst der einzelne Bereich. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavController, section: String? = null) {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val status by SyncManager.status.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        if (SyncManager.status.value.isBlank()) SyncManager.status.value = prefs.lastSync
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(SettingsSections.title(section)) }, navigationIcon = { BackButton(nav) }) },
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (section) {
                null -> SettingsOverview(nav, prefs, status)
                "sync" -> SyncSettings(prefs, status)
                "device" -> DeviceSection(prefs)
                "appearance" -> AppearanceSection(prefs)
                "reminders" -> ReminderTemplatesSection(prefs)
                "prices" -> PricesSection(prefs)
                "location" -> LocationSection(prefs)
                "backup" -> BackupSection()
                "maintenance" -> MaintenanceSection(nav)
                "obd" -> ObdSection(nav)
                "obdtest" -> VehicleCheckSection()
                "updates" -> UpdatesSection(prefs)
            }
        }
    }
}

/** Bereiche der Einstellungen; die Übersicht führt in die einzelnen Seiten. */
object SettingsSections {
    class Section(val key: String, val icon: ImageVector, val title: Int, val summary: Int)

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
