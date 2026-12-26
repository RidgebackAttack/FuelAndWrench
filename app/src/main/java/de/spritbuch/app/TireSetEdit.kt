package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Eingaben eines Radsatzes; [same] = vorne und hinten die gleichen Reifen, dann zählen nur die Angaben für vorn. */
@Stable
class TireSetForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var season by saved("")
    var same by saved(true)
    var brandFront by saved("")
    var modelFront by saved("")
    var sizeFront by saved("")
    var dotFront by saved("")
    var brandRear by saved("")
    var modelRear by saved("")
    var sizeRear by saved("")
    var dotRear by saved("")
    var note by saved("")

    fun fill(t: TireSet, axlesDiffer: Boolean) {
        loaded = true
        season = t.season
        same = !axlesDiffer
        brandFront = t.brandFront
        modelFront = t.modelFront
        sizeFront = t.sizeFront
        dotFront = t.dotFront
        brandRear = t.brandRear
        modelRear = t.modelRear
        sizeRear = t.sizeRear
        dotRear = t.dotRear
        note = t.note
    }

    fun toTireSet(base: TireSet) = base.copy(
        season = season, note = note.trim(),
        brandFront = brandFront.trim(), modelFront = modelFront.trim(), sizeFront = sizeFront.trim(), dotFront = dotFront.filter { it.isDigit() },
        brandRear = (if (same) brandFront else brandRear).trim(), modelRear = (if (same) modelFront else modelRear).trim(),
        sizeRear = (if (same) sizeFront else sizeRear).trim(), dotRear = dotRear.filter { it.isDigit() },
    )
}

/** Name der Achse bzw. des Rads beim Motorrad. */
fun axleName(front: Boolean, moto: Boolean) = str(
    if (front) (if (moto) R.string.front_wheel else R.string.front_axle) else (if (moto) R.string.rear_wheel else R.string.rear_axle),
)

/** Radsatz anlegen und bearbeiten, mit Laufleistung je Saison. */
@Composable
fun TireSetEditScreen(nav: NavController, vehicleId: String, setId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val isNew = setId == "new"
    val form = rememberForm(::TireSetForm)
    var base by remember { mutableStateOf<TireSet?>(null) }
    var vehicle by remember { mutableStateOf<Vehicle?>(null) }
    var odometer by remember { mutableIntStateOf(0) }
    val moto = vehicle?.vehicleType == "Motorrad"

    LaunchedEffect(setId) {
        odometer = repo.currentOdometer(vehicleId)
        val v = repo.getVehicle(vehicleId)
        vehicle = v
        val t = if (isNew) TireSet(vehicleId = vehicleId) else repo.getTireSet(setId) ?: return@LaunchedEffect
        base = t
        // Motorrad: Vorder- und Hinterreifen sind praktisch immer verschieden
        if (!form.loaded) form.fill(t, axlesDiffer = if (isNew) v?.vehicleType == "Motorrad" else !t.sameAxles)
    }

    EditScaffold(
        nav, str(if (isNew) R.string.tire_set_new else R.string.tire_set), base,
        if (isNew) null else Deletion(R.string.tire_set_delete_q, R.string.tire_set_delete_info) { repo.deleteTireSet(setId); nav.popBackStack() },
        onSave = { t -> scope.launch { repo.saveTireSet(form.toTireSet(t)); nav.popBackStack() } },
    ) { t ->
        // Neue Reifen auf einer Achse: eigener Ablauf mit Service-Eintrag
        if (!isNew) {
            FilledTonalButton(onClick = { nav.navigate("tireRenew/$vehicleId/$setId") }, modifier = Modifier.fillMaxWidth()) { Text(str(R.string.tire_renew_button)) }
            if (!moto) SwapAxles(odometer, vehicle) { km -> scope.launch { repo.swapAxles(t, km); nav.popBackStack() } }
        }
        SectionTitle(str(R.string.tire_kind))
        SingleChips(Options.tireTypes, form.season) { form.season = it }
        AxleFields(form, moto)
        OutlinedTextField(form.note, { form.note = it }, label = { Text(str(R.string.tire_note_hint)) }, minLines = 2, modifier = Modifier.fillMaxWidth())
        vehicle?.let { if (!isNew) MileageSection(it, setId, form.season, odometer) }
    }
}

/** Räder zwischen den Achsen tauschen; das Formular hält danach noch die alten Achsen, deshalb geht es ohne Speichern zurück. */
@Composable
private fun SwapAxles(odometer: Int, v: Vehicle?, onSwap: (Int) -> Unit) {
    var ask by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { ask = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.SwapVert, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(str(R.string.tire_swap))
    }
    Text(str(R.string.tire_swap_info), style = MaterialTheme.typography.bodySmall)
    if (!ask) return
    var km by remember { mutableStateOf(odometer.takeIf { it > 0 }?.toString() ?: "") }
    AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(str(R.string.tire_swap_q)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(str(R.string.tire_swap_q_info))
                NumberField(str(R.string.odometer), km, { km = it }, suffix = Units.dist(v), decimal = false)
            }
        },
        confirmButton = { TextButton(onClick = { ask = false; onSwap(km.toIntKm() ?: 0) }) { Text(str(R.string.tire_swap)) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(str(R.string.cancel)) } },
    )
}

/** Hersteller, Name und Größe je Achse; das Reifenalter (DOT) immer getrennt, denn auch gleiche Reifen können verschieden alt sein. */
@Composable
private fun AxleFields(form: TireSetForm, moto: Boolean) {
    LabeledSwitch(str(R.string.different_axles), !form.same) { form.same = !it }
    Text(str(if (form.same) R.string.same_tires_info else R.string.axle_tires_info), style = MaterialTheme.typography.bodySmall)
    SectionTitle(if (form.same) str(R.string.tires) else axleName(front = true, moto))
    SuggestField(str(R.string.manufacturer), form.brandFront, Options.tireBrands) { form.brandFront = it }
    OutlinedTextField(form.modelFront, { form.modelFront = it }, label = { Text(str(R.string.tire_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(form.sizeFront, { form.sizeFront = it }, label = { Text(str(R.string.tire_size_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    if (!form.same) {
        SectionTitle(axleName(front = false, moto))
        SuggestField(str(R.string.manufacturer), form.brandRear, Options.tireBrands) { form.brandRear = it }
        OutlinedTextField(form.modelRear, { form.modelRear = it }, label = { Text(str(R.string.tire_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(form.sizeRear, { form.sizeRear = it }, label = { Text(str(R.string.tire_size_hint_rear)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    SectionTitle(str(R.string.tire_dot_title))
    Text(str(R.string.tire_dot_info), style = MaterialTheme.typography.bodySmall)
    DotField(axleName(front = true, moto), form.dotFront) { form.dotFront = it }
    DotField(axleName(front = false, moto), form.dotRear) { form.dotRear = it }
}

/** Laufleistung insgesamt und je Saison, erneuerte Achsen mit Datum. */
@Composable
private fun MileageSection(v: Vehicle, setId: String, season: String, odometer: Int) {
    val history by LocalContext.current.repo.services(v.id).collectAsStateWithLifecycle(emptyList())
    val m = remember(history, odometer) {
        TireMileage.compute(setId, history.filter { it.category == ServiceForm.TIRES }, maxOf(odometer, history.maxOfOrNull { it.odometer } ?: 0))
    }
    if (m.stints.isEmpty() && !m.renewed) return
    val moto = v.vehicleType == "Motorrad"
    SectionTitle(str(R.string.tire_stints))
    MileageLines(v, m, season)
    listOf(true to m.front.renewedTs, false to m.rear.renewedTs).forEach { (front, ts) ->
        if (ts != null) Text(str(R.string.tire_renewed_on, axleName(front, moto), ts.date()), style = MaterialTheme.typography.bodySmall)
    }
    m.stints.asReversed().forEach { s ->
        Row(Modifier.fillMaxWidth()) {
            Text(
                s.toTs?.let { "${s.fromTs.date()} – ${it.date()}" } ?: str(R.string.tire_stint_since, s.fromTs.date()),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
            )
            Text(s.km.dist(v.distanceUnit), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Text(str(R.string.tire_stints_info), style = MaterialTheme.typography.bodySmall)
}
