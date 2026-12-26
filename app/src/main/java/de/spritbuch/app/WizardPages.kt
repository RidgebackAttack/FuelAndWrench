package de.spritbuch.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import kotlinx.coroutines.launch

// Die Seiten des Einrichtungsassistenten, siehe WizardScreen

@Composable
fun WelcomePage(form: WizardForm) {
    Headline(str(R.string.welcome_title))
    Body(str(R.string.wiz_welcome_text))
    Row(
        Modifier.fillMaxWidth().toggleable(form.never, role = Role.Checkbox) { form.never = it },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(form.never, null)
        Text(str(R.string.wiz_never))
    }
    Hint(str(R.string.wiz_reopen_hint))
}

/** Woher die Daten kommen: neu anlegen, Abgleich, Sicherung oder Import. */
@Composable
fun DataPage(nav: NavController, onNew: () -> Unit) {
    Headline(str(R.string.wiz_data_title))
    Body(str(R.string.wiz_data_text))
    WizOption(Icons.AutoMirrored.Filled.NoteAdd, str(R.string.wiz_data_new), str(R.string.wiz_data_new_sub), onNew)
    WizOption(Icons.Default.Cloud, str(R.string.wiz_data_sync), str(R.string.wiz_data_sync_sub)) { nav.navigate("settings/sync") }
    WizOption(Icons.Default.Backup, str(R.string.wiz_data_backup), str(R.string.wiz_data_backup_sub)) { nav.navigate("settings/backup") }
    WizOption(Icons.Default.FileUpload, str(R.string.wiz_data_import), str(R.string.wiz_data_import_sub)) { }
    Hint(str(R.string.wiz_data_hint))
}

/** Fahrzeug auswählen oder anlegen. */
@Composable
fun VehiclePage(form: WizardForm, vehicles: List<Vehicle>) {
    Headline(str(R.string.wiz_vehicle_title))
    if (vehicles.isNotEmpty() && !form.addVehicle) {
        Body(str(R.string.wiz_vehicle_have, vehicles.joinToString(", ") { it.name }))
        if (vehicles.size > 1) ChoiceField(str(R.string.wiz_vehicle_pick), form.vehicle(vehicles)?.name ?: "", vehicles.map { it.name }) { n ->
            vehicles.firstOrNull { it.name == n }?.let(form::pick)
        }
        OutlinedButton(onClick = { form.addVehicle = true }) { Text(str(R.string.wiz_vehicle_add)) }
        return
    }
    Body(str(R.string.wiz_vehicle_text))
    SingleChips(Options.vehicleTypes, form.type) { form.type = it }
    OutlinedTextField(
        form.name, { form.name = it }, label = { Text(str(R.string.vehicle_name_hint)) }, singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    ChoiceField(str(R.string.default_fuel), form.fuel, Options.fuelTypes) { form.fuel = it }
    NumberField(str(R.string.wiz_vehicle_odo), form.odometer, { form.odometer = it }, suffix = "km", decimal = false)
    Hint(str(R.string.wiz_vehicle_hint))
}

/** Die wichtigsten Felder des Steckbriefs; [onOpen] öffnet den ganzen. */
@Composable
fun SpecsPage(form: WizardForm, vehicle: Vehicle?, onOpen: (Vehicle) -> Unit) {
    Headline(str(R.string.wiz_specs_title))
    Body(str(R.string.wiz_specs_text))
    if (vehicle == null) return Hint(str(R.string.wiz_no_vehicle))
    Wizard.specKeys(vehicle.vehicleType).forEach { k ->
        OutlinedTextField(
            form.specs[k].orEmpty(), { form.specs[k] = it }, label = { Text(Specs.name(k)) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    InfoCard(str(R.string.wiz_specs_bundles))
    TextButton(onClick = { onOpen(vehicle) }) { Text(str(R.string.wiz_specs_open)) }
}

/** Wie Erinnerungen funktionieren. */
@Composable
fun RemindersPage() {
    Headline(str(R.string.wiz_rem_title))
    WizExplain(str(R.string.wiz_rem_km_title), str(R.string.wiz_rem_km_text))
    WizExplain(str(R.string.wiz_rem_exp_title), str(R.string.wiz_rem_exp_text))
    WizExplain(str(R.string.wiz_rem_hu_title), str(R.string.wiz_rem_hu_text))
    WizExplain(str(R.string.wiz_rem_auto_title), str(R.string.wiz_rem_auto_text))
    WizExplain(str(R.string.wiz_rem_done_title), str(R.string.wiz_rem_done_text))
    WizExplain(str(R.string.wiz_rem_notif_title), str(R.string.wiz_rem_notif_text))
}

/** Vorlagen, HU und Verbandkasten einrichten, Benachrichtigungen erlauben. */
@Composable
fun ReminderSetupPage(form: WizardForm, vehicle: Vehicle?) {
    Headline(str(R.string.wiz_remset_title))
    Body(str(R.string.wiz_remset_text))
    form.templates.forEach { TemplateCard(it, form::changeTemplate) }
    Hint(str(R.string.wiz_remset_hint))
    if (vehicle != null) {
        WizDate(str(R.string.wiz_hu_due), form.huDue) { form.huDue = it }
        WizDate(str(R.string.wiz_first_aid_until), form.firstAid) { form.firstAid = it }
    }
    NotificationPermission()
}

@Composable
private fun TemplateCard(t: WizardTemplate, onChange: (WizardTemplate) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(t.on, { onChange(t.copy(on = it)) })
                Text(templateTitle(t.title), style = MaterialTheme.typography.titleSmall)
            }
            if (t.on) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(str(R.string.wiz_every_km), t.km, { onChange(t.copy(km = it)) }, suffix = "km", decimal = false, modifier = Modifier.weight(1f))
                NumberField(str(R.string.wiz_every_months), t.months, { onChange(t.copy(months = it)) }, suffix = str(R.string.wiz_months_short), decimal = false, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WizDate(label: String, value: Long, onPick: (Long) -> Unit) =
    DateButton(if (value > 0) "$label: ${value.date()}" else label, value.takeIf { it > 0 }, onPick = onPick)

/** Bis Android 12 dürfen Apps von sich aus benachrichtigen, danach erst nach Zustimmung. */
@Composable
private fun NotificationPermission() {
    val ctx = LocalContext.current
    var granted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    if (granted || Build.VERSION.SDK_INT < 33) return Hint(str(R.string.wiz_notif_ok))
    OutlinedButton(onClick = { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Notifications, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(str(R.string.wiz_allow_notif))
    }
}

/** Zusatzfunktionen ein- und ausschalten. */
@Composable
fun ExtrasPage(form: WizardForm, nav: NavController) {
    Headline(str(R.string.wiz_extras_title))
    Body(str(R.string.wiz_extras_text))
    WizSwitch(str(R.string.wiz_x_tires), str(R.string.wiz_x_tires_sub), form.showTires) { form.showTires = it }
    WizSwitch(str(R.string.wiz_x_prices), str(R.string.wiz_x_prices_sub), form.showPrices) { form.showPrices = it }
    if (form.showPrices) {
        OutlinedTextField(
            form.priceKey, { form.priceKey = it }, label = { Text(str(R.string.wiz_x_prices_key)) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Hint(str(R.string.wiz_x_prices_hint))
    }
    WizSwitch(str(R.string.wiz_x_obd), str(R.string.wiz_x_obd_sub), form.useObd) { form.useObd = it }
    if (form.useObd) TextButton(onClick = { nav.navigate("settings/obd") }) { Text(str(R.string.wiz_x_setup_now)) }
    WizSwitch(str(R.string.wiz_x_sync), str(R.string.wiz_x_sync_sub), form.useSync) { form.useSync = it }
    if (form.useSync) TextButton(onClick = { nav.navigate("settings/sync") }) { Text(str(R.string.wiz_x_setup_now)) }
    if (UpdateChecker.isDirectInstall(LocalContext.current)) {
        WizSwitch(str(R.string.wiz_x_updates), str(R.string.wiz_x_updates_sub), form.updates) { form.updates = it }
    }
}

@Composable
fun DonePage() {
    Headline(str(R.string.wiz_done_title))
    Body(str(R.string.wiz_done_text))
    InfoCard(str(R.string.wiz_done_tip))
    Hint(str(R.string.wiz_reopen_hint))
}

@Composable
private fun Headline(text: String) = Text(text, style = MaterialTheme.typography.headlineSmall)

@Composable
private fun Body(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
private fun InfoCard(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(12.dp),
        )
    }
}
