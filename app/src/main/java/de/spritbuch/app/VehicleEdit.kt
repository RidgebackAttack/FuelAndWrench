package de.spritbuch.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** Fahrzeug anlegen und bearbeiten. Die Eingaben hält [VehicleForm]; die Abschnitte des Formulars stehen darunter. */
@Composable
fun VehicleEditScreen(nav: NavController, vehicleId: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val isNew = vehicleId == "new"
    val form = rememberForm(::VehicleForm)
    var base by remember { mutableStateOf<Vehicle?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(vehicleId) {
        val v = (if (isNew) null else repo.getVehicle(vehicleId)) ?: Vehicle(id = form.newId)
        base = v
        if (!form.loaded) form.fill(v)
    }

    fun save(b: Vehicle) {
        if (form.name.isBlank()) { error = str(R.string.err_enter_name); return }
        scope.launch {
            repo.saveVehicle(form.toVehicle(b))
            if (isNew) nav.navigate("vehicle/${b.id}") { popUpTo("vehicles") } else nav.popBackStack()
        }
    }

    EditScaffold(
        nav, str(if (isNew) R.string.vehicle_new else R.string.vehicle_edit), base,
        if (isNew) null else Deletion(R.string.vehicle_delete_q, R.string.vehicle_delete_info) {
            repo.deleteVehicle(vehicleId)
            nav.popBackStack("vehicles", false)
        },
        ::save,
    ) { b ->
        PhotoFields(form, b) { error = it }
        OutlinedTextField(form.name, { form.name = it }, label = { Text(str(R.string.vehicle_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(form.plate, { form.plate = it }, label = { Text(str(R.string.plate)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        ChoiceField(str(R.string.vehicle_type), form.type, Options.vehicleTypes) { form.type = it }
        SeasonFields(form)
        SectionTitle(str(R.string.drive_type))
        SingleChips(Options.driveTypes, form.drive) { if (it.isNotEmpty()) form.chooseDrive(it) }
        if (!form.electric) ChoiceField(str(R.string.default_fuel), form.fuel, Options.fuelTypes.filter { it != ELECTRIC }) { form.fuel = it }
        if (!isNew) InspectionDate(b.id)
        UnknownFuels(form, b, isNew)
        CapacityFields(form, b)
        NumberField(str(R.string.initial_odometer), form.odometer, { form.odometer = it }, suffix = form.distanceUnit, decimal = false)
        UnitFields(form, b, isNew)
        if (!isNew) {
            LabeledSwitch(str(R.string.archived_switch), form.archived) { form.archived = it }
            Text(str(R.string.archived_info), style = MaterialTheme.typography.bodySmall)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
}

/** Bilder: Ausschnitte festlegen, hinzufügen, Hauptbild wählen, entfernen und den Wechsel einstellen. */
@Composable
private fun ColumnScope.PhotoFields(form: VehicleForm, b: Vehicle, onError: (String?) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { runCatching { PhotoStore.import(ctx, uri, b.id) }.onSuccess(form::addImage).onFailure { onError(it.message) } }
    }
    val images = form.images
    val current = images.getOrNull(form.selected)
    val file = current?.let { PhotoStore.file(ctx, b.id, it.version) }
    if (file != null && file.exists()) {
        // Ausschnitte werden je Bild festgelegt und immer so angezeigt
        PhotoPositionEditor(
            file, PhotoPos.parse(current.thumbPos), PhotoPos.parse(current.largePos),
            { p -> form.changeImage { copy(thumbPos = p.encode()) } }, { p -> form.changeImage { copy(largePos = p.encode()) } },
        )
    } else {
        // Ohne Foto nur ein kleiner Platzhalter (der Bildeditor bleibt groß)
        VehiclePhoto(b.copy(photoVersion = 0, extraPhotos = ""), Modifier.size(96.dp).align(Alignment.CenterHorizontally))
    }
    if (images.size > 1) PhotoStrip(form, b.id, images)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, modifier = Modifier.weight(1f)) {
            Text(str(if (images.isEmpty()) R.string.photo_choose else R.string.photo_add))
        }
        if (current != null) {
            if (form.selected > 0) OutlinedButton(onClick = form::makeMainImage) { Text(str(R.string.photo_make_main)) }
            OutlinedButton(onClick = form::removeImage) { Text(str(R.string.remove)) }
        }
    }
    if (images.size > 1) PhotoOrderFields(form)
}

/** Alle Bilder als Miniaturen; Tippen wählt das Bild zum Bearbeiten. */
@Composable
private fun PhotoStrip(form: VehicleForm, vehicleId: String, images: List<VehicleImage>) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(10.dp)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        images.forEachIndexed { i, img ->
            val file = PhotoStore.file(ctx, vehicleId, img.version)
            Box(
                Modifier.size(64.dp).clip(shape).border(if (i == form.selected) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, shape)
                    .clickable { form.selected = i },
            ) {
                if (file.exists()) PositionedPhoto(file, PhotoPos.parse(img.thumbPos), Modifier.fillMaxSize())
            }
        }
    }
}

/** Wann und in welcher Reihenfolge die Bilder wechseln. */
@Composable
private fun PhotoOrderFields(form: VehicleForm) {
    val show = PhotoShow.parse(form.photoOrder)
    @Composable fun <T> choice(options: Map<T, String>, value: T, change: (T) -> PhotoShow) = SingleChips(options.values.toList(), options[value] ?: "") { s ->
        options.entries.firstOrNull { it.value == s }?.let { form.photoOrder = change(it.key).encode() }
    }
    Text(str(R.string.photo_order), style = MaterialTheme.typography.labelLarge)
    choice(
        linkedMapOf(
            PhotoShow.OPEN to str(R.string.photo_mode_open),
            PhotoShow.RETURN to str(R.string.photo_mode_return),
            PhotoShow.TIMED to str(R.string.photo_mode_timed),
            PhotoShow.DAILY to str(R.string.photo_mode_daily),
        ), show.mode,
    ) { show.copy(mode = it) }
    if (show.mode == PhotoShow.TIMED) choice(PhotoShow.intervals.associateWith { if (it < 60) "$it s" else "${it / 60} min" }, show.seconds) { show.copy(seconds = it) }
    choice(linkedMapOf("random" to str(R.string.photo_order_random), "sequence" to str(R.string.photo_order_sequence)), show.order) { show.copy(order = it) }
}

/** Zulassung: ganzjährig oder Saisonkennzeichen (Monat von–bis). */
@Composable
private fun SeasonFields(form: VehicleForm) {
    val allYear = str(R.string.reg_all_year)
    val season = str(R.string.reg_season)
    SectionTitle(str(R.string.reg_title))
    SingleChips(listOf(allYear, season), if (form.seasonFrom == 0) allYear else season) { sel ->
        if (sel.isNotEmpty()) form.seasonFrom = if (sel == allYear) 0 else form.seasonFrom.takeIf { it > 0 } ?: 3
    }
    if (form.seasonFrom == 0) return
    val months = (1..12).map { Registration.monthName(it) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { ChoiceField(str(R.string.reg_from), months[form.seasonFrom - 1], months) { form.seasonFrom = months.indexOf(it) + 1 } }
        Box(Modifier.weight(1f)) { ChoiceField(str(R.string.reg_to), months[form.seasonTo - 1], months) { form.seasonTo = months.indexOf(it) + 1 } }
    }
    Text(str(R.string.reg_info), style = MaterialTheme.typography.bodySmall)
}

/** HU/TÜV-Fälligkeit (wie auf der Plakette) – stellt direkt die Datums-Erinnerung ein. */
@Composable
private fun InspectionDate(vehicleId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var due by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(vehicleId) { due = repo.huReminder(vehicleId)?.dueDate }
    val shown = due?.let { SimpleDateFormat("MM/yyyy", appLocale()).format(Date(it)) } ?: str(R.string.hu_due_none)
    DateButton(str(R.string.hu_due) + ": " + shown, due ?: now(), time = now(), icon = false) { day ->
        scope.launch { repo.setHuDue(vehicleId, day); due = repo.huReminder(vehicleId)?.dueDate }
    }
    Text(str(R.string.hu_due_info), style = MaterialTheme.typography.bodySmall)
}

/** Unbekannte Kraftstoffsorten (z. B. Zahlencodes aus dem Spritmonitor-Import) einer echten Sorte zuordnen. */
@Composable
private fun UnknownFuels(form: VehicleForm, b: Vehicle, isNew: Boolean) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var unknown by remember { mutableStateOf<List<NameCount>>(emptyList()) }
    var replaced by remember { mutableIntStateOf(0) }
    LaunchedEffect(b.id, replaced) {
        unknown = if (isNew) emptyList() else repo.db.refuels().fuelTypeCounts(b.id).filter { it.name.isNotBlank() && it.name !in Options.fuelTypes }
    }
    if (form.fuel !in Options.fuelTypes) {
        Text(str(R.string.fuel_unknown_default, form.fuel), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    unknown.forEach { u ->
        var target by remember(u.name) { mutableStateOf(form.fuel.takeIf { it in Options.fuelTypes } ?: "Super E5") }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(str(R.string.fuel_unknown_title, u.name, plural(R.plurals.pl_refuels, u.count)), style = MaterialTheme.typography.bodyMedium)
                ChoiceField(str(R.string.fuel_unknown_replace), target, Options.fuelTypes) { target = it }
                Button(onClick = {
                    scope.launch {
                        repo.replaceFuelType(b.id, u.name, target)
                        if (form.fuel == u.name) form.fuel = target
                        replaced++
                    }
                }) { Text(str(R.string.fuel_unknown_apply)) }
            }
        }
    }
}

/** Tankinhalt und Akku, je nach Antrieb. */
@Composable
private fun CapacityFields(form: VehicleForm, b: Vehicle) {
    if (!form.electric) {
        val unit = Units.amount(b.copy(volumeUnit = form.volumeUnit, distanceUnit = form.distanceUnit), form.fuel)
        NumberField(str(R.string.tank_capacity), form.tank, { form.tank = it }, suffix = unit)
    }
    if (form.hasBattery) {
        NumberField(str(R.string.battery_capacity), form.battery, { form.battery = it }, suffix = "kWh")
        if (!form.electric) Text(str(R.string.phev_info), style = MaterialTheme.typography.bodySmall)
    }
}

/** Einheiten und Währung; Hinweise, was eine Änderung mit vorhandenen Einträgen macht. */
@Composable
private fun UnitFields(form: VehicleForm, b: Vehicle, isNew: Boolean) {
    @Composable fun choice(label: Int, options: Map<String, String>, value: String, onChange: (String) -> Unit) =
        ChoiceField(str(label), options[value] ?: value, options.values.toList()) { l -> onChange(options.entries.first { it.value == l }.key) }
    SectionTitle(str(R.string.units))
    choice(R.string.distance, Units.distanceUnits, form.distanceUnit) { form.distanceUnit = it }
    choice(R.string.volume, Units.volumeUnits, form.volumeUnit) { form.volumeUnit = it }
    choice(R.string.consumption_display, Units.formats, form.consumptionFormat) { form.consumptionFormat = it }
    ChoiceField(str(R.string.currency), form.currency, Units.currencies) { form.currency = it }
    if (isNew) return
    if (form.distanceUnit != b.distanceUnit || form.volumeUnit != b.volumeUnit) {
        Text(str(R.string.units_convert_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
    }
    if (form.currency != b.currency) Text(str(R.string.currency_info), style = MaterialTheme.typography.bodySmall)
}
