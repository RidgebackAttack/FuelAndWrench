package de.spritbuch.app

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** Service-Eintrag anlegen und bearbeiten. Die Eingaben hält [ServiceForm]; die Abschnitte des Formulars stehen darunter. */
@Composable
fun ServiceEditScreen(nav: NavController, vehicleId: String, serviceId: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val isNew = serviceId.startsWith(ServiceData.NEW)
    // Radwechsel kompakt: nur Datum, km, Radsätze und Profiltiefe; der Rest ist eingeklappt
    val compact = serviceId == ServiceData.NEW_WHEEL
    val form = rememberForm(::ServiceForm)
    var data by remember { mutableStateOf<ServiceData?>(null) }
    val sets by repo.tireSets(vehicleId).collectAsStateWithLifecycle(emptyList())
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(serviceId) {
        val d = ServiceData.load(repo, vehicleId, serviceId) ?: return@LaunchedEffect
        data = d
        if (!form.loaded) form.fill(d)
    }

    fun save(d: ServiceData) {
        if (form.title.isBlank()) { error = str(R.string.err_enter_title); return }
        scope.launch {
            repo.saveService(form.toService(d, sets.firstOrNull { it.id == form.mountedSetId }))?.let { due ->
                Toast.makeText(ctx, str(R.string.hu_next_set, SimpleDateFormat("MM/yyyy", appLocale()).format(Date(due))), Toast.LENGTH_LONG).show()
            }
            nav.popBackStack()
        }
    }

    EditScaffold(
        nav, str(if (isNew) R.string.service_new else R.string.service_entry), data,
        if (isNew) null else Deletion(R.string.service_delete_q) { repo.deleteService(serviceId); nav.popBackStack() }, ::save,
    ) { d ->
        val v = d.vehicle
        var all by rememberSaveable { mutableStateOf(!compact) }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        DateButton(form.timestamp.date(), form.timestamp) { form.timestamp = it }
        if (!compact) {
            SuggestField(str(R.string.what_done), form.title, Options.serviceSuggestions) { form.title = it }
            ChoiceField(str(R.string.category), form.category, Options.serviceCategories, form::choose)
        }
        CategoryFields(form, v)
        ObdOdometerField(v, isNew, form.loaded, form.odometer) { form.odometer = it }
        if (all) NumberField(str(R.string.cost), form.cost, { form.cost = it }, suffix = Units.cur(v))
        if (form.tires) {
            val addSet = { nav.navigate("tireSetEdit/$vehicleId/new") }
            if (sets.isNotEmpty()) WheelChangeFields(form, d, sets, compact, addSet) else TireFields(form, d, addSet)
        }
        if (all) DetailFields(form) else TextButton(onClick = { all = true }) { Text(str(R.string.more_details)) }
    }
}

/** Angaben, die nur zu einer Kategorie gehören: Ergebnis der HU und Ölmenge. */
@Composable
private fun CategoryFields(form: ServiceForm, v: Vehicle?) {
    when (form.category) {
        HU_CATEGORY -> {
            SectionTitle(str(R.string.hu_result))
            SingleChips(Options.huResults, form.huResult) { form.huResult = it }
            Text(str(if (form.huResult == HU_MAJOR) R.string.hu_major_info else R.string.hu_result_info), style = MaterialTheme.typography.bodySmall)
        }
        OIL_TOPUP -> NumberField(str(R.string.oil_amount), form.oilAmount, { form.oilAmount = it }, suffix = OilStats.unit(v))
        ServiceForm.TIRES -> Unit
        else -> {
            LabeledSwitch(str(R.string.oil_change_flag), form.oilChange) { form.oilChange = it }
            if (form.oilChange) NumberField(str(R.string.oil_filled_amount), form.oilAmount, { form.oilAmount = it }, suffix = OilStats.unit(v))
        }
    }
}

/** Radwechsel zwischen angelegten Radsätzen mit Profiltiefe. */
@Composable
private fun WheelChangeFields(form: ServiceForm, d: ServiceData, sets: List<TireSet>, compact: Boolean, onAddSet: () -> Unit) {
    val none = str(R.string.none_dash)
    @Composable fun choice(label: Int, id: String, onChange: (String) -> Unit) =
        ChoiceField(str(label), sets.firstOrNull { it.id == id }?.label() ?: none, listOf(none) + sets.map { it.label() }) { sel ->
            onChange(sets.firstOrNull { it.label() == sel }?.id ?: "")
        }
    SectionTitle(str(R.string.wheel_change))
    choice(R.string.removed_stored, form.removedSetId) { form.removedSetId = it }
    choice(R.string.mounted, form.mountedSetId) { form.mountedSetId = it }
    TextButton(onClick = onAddSet) { Text(str(R.string.add_another_set)) }
    TreadFields(form, d, str(R.string.tread_set_info) + if (compact) " " + str(R.string.tread_skip_info) else "", R.string.stored, R.string.mounted)
}

/** Reifen ohne angelegte Radsätze: Angaben von Hand, dazu der Hinweis auf die Radsätze. */
@Composable
private fun TireFields(form: ServiceForm, d: ServiceData, onAddSet: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(str(R.string.tip_tire_sets), style = MaterialTheme.typography.titleSmall)
            Text(str(R.string.tip_tire_sets_text), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onAddSet) { Text(str(R.string.create_tire_set)) }
        }
    }
    SectionTitle(str(R.string.tires))
    SingleChips(Options.tireTypes, form.tireSeason) { form.tireSeason = it }
    SuggestField(str(R.string.manufacturer), form.tireBrand, Options.tireBrands) { form.tireBrand = it }
    OutlinedTextField(form.tireModel, { form.tireModel = it }, label = { Text(str(R.string.tire_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(form.tireSize, { form.tireSize = it }, label = { Text(str(R.string.tire_size_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    TreadFields(form, d, str(R.string.tread_oldnew_info), R.string.old, R.string.new_)
}

/** Profiltiefe je Position: links die alten bzw. eingelagerten, rechts die neuen bzw. montierten Reifen. */
@Composable
private fun TreadFields(form: ServiceForm, d: ServiceData, info: String, old: Int, new: Int) {
    SectionTitle(str(R.string.tread_depth))
    Text(info, style = MaterialTheme.typography.bodySmall)
    d.positions.forEach { (key, label) ->
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(str(old), form.treadOld[key] ?: "", { form.treadOld[key] = it }, suffix = "mm", modifier = Modifier.weight(1f))
            NumberField(str(new), form.treadNew[key] ?: "", { form.treadNew[key] = it }, suffix = "mm", modifier = Modifier.weight(1f))
        }
    }
}

/** Werkstatt, Notiz und Belege. */
@Composable
private fun DetailFields(form: ServiceForm) {
    OutlinedTextField(form.workshop, { form.workshop = it }, label = { Text(str(R.string.workshop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(form.note, { form.note = it }, label = { Text(str(R.string.service_note_hint)) }, minLines = 3, modifier = Modifier.fillMaxWidth())
    AttachmentSection(form.attachments, str(if (form.category == HU_CATEGORY) R.string.hu_report else R.string.receipts)) { form.attachments = it }
    Text(str(R.string.service_reminder_info), style = MaterialTheme.typography.bodySmall)
}
