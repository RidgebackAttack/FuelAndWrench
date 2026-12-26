package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Eingaben unter „Reifen erneuern“. */
@Stable
class TireRenewForm(restored: Map<String, Any?> = emptyMap()) : SavedForm(restored) {
    var front by saved(true)
        private set
    var rear by saved(false)
        private set
    /** Bisherige Reifen der erneuerten Achse auf die andere umsetzen (meist: hinten neu, alte Hinterreifen nach vorn). */
    var move by saved(false)
    var timestamp by saved(now())
    var odometer by saved("")
    var cost by saved("")
    var workshop by saved("")
    var brand by saved("")
    var model by saved("")
    var size by saved("")
    var dot by saved("")
    val tread by savedMap()

    /** Vorschlag: bisherige Reifen der Vorderachse (meist werden die gleichen wieder aufgezogen). */
    fun fill(t: TireSet, km: Int) {
        loaded = true
        take(t, front = true)
        if (km > 0) odometer = km.toString()
    }

    private fun take(t: TireSet, front: Boolean) {
        brand = if (front) t.brandFront else t.brandRear
        model = if (front) t.modelFront else t.modelRear
        size = if (front) t.sizeFront else t.sizeRear
    }

    fun toggleFront(t: TireSet) {
        front = !front
        if (front && !rear) take(t, front = true)
        suggestMove()
    }

    fun toggleRear(t: TireSet) {
        rear = !rear
        if (rear && !front) take(t, front = false)
        suggestMove()
    }

    /** Nur hinten neu: Üblich ist, die bisherigen Hinterreifen nach vorn zu setzen. */
    private fun suggestMove() { move = rear && !front }

    /** Umsetzen geht nur am Auto und nur, wenn eine Achse neue Reifen bekommt. */
    fun canMove(v: Vehicle) = v.vehicleType != "Motorrad" && front != rear

    /** Positionen der erneuerten Achsen für die Profiltiefe. */
    fun positions(v: Vehicle): List<Pair<String, String>> {
        val axles = listOfNotNull(AXLE_FRONT.takeIf { front }, AXLE_REAR.takeIf { rear })
        return Options.tirePositions(v.vehicleType).filter { (k, _) -> TireMileage.axleOf(k) in axles }
    }

    fun toRenewal(v: Vehicle) = TireWork.Renewal(
        front, rear, canMove(v) && move, timestamp, odometer.toIntKm() ?: 0, cost.toDoubleDe() ?: 0.0, workshop,
        brand, model, size, dot, positions(v).mapNotNull { (k, _) -> tread[k]?.toDoubleDe()?.let { k to it } }.toMap(),
    )
}

/**
 * „Reifen erneuern“: neue Reifen auf einer (oder beiden) Achsen eines Radsatzes. Legt einen Service-Eintrag
 * (Kategorie Reifen) an und trägt die neuen Reifen samt DOT in den Radsatz ein. Laufleistung und Abrieb zählen
 * für die erneuerte Achse ab diesem Tag neu.
 */
@Composable
fun TireRenewScreen(nav: NavController, vehicleId: String, setId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val form = rememberForm(::TireRenewForm)
    var data by remember { mutableStateOf<Pair<Vehicle, TireSet>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(setId) {
        val v = repo.getVehicle(vehicleId) ?: return@LaunchedEffect
        val t = repo.getTireSet(setId) ?: return@LaunchedEffect
        val km = repo.currentOdometer(vehicleId)
        data = v to t
        if (!form.loaded) form.fill(t, km)
    }

    fun save(v: Vehicle, t: TireSet) {
        if (!form.front && !form.rear) { error = str(R.string.tire_renew_pick_axle); return }
        val moto = v.vehicleType == "Motorrad"
        val axles = if (form.front && form.rear) str(if (moto) R.string.tire_renew_both_moto else R.string.tire_renew_both) else axleName(form.front, moto)
        scope.launch {
            val (entry, renewed) = TireWork.renew(t, form.toRenewal(v), repo.db.services().forVehicle(vehicleId), str(R.string.tire_renew_title, axles))
            repo.saveService(entry)
            repo.saveTireSet(renewed)
            // Zurück bis zur Liste: Das Radsatz-Formular darunter hält noch die alten Reifen und würde sie
            // beim Speichern wieder eintragen
            nav.popBackStack("tireSetEdit/{vehicleId}/{id}", inclusive = true)
        }
    }

    EditScaffold(nav, str(R.string.tire_renew), data, onSave = { (v, t) -> save(v, t) }) { (v, t) ->
        Text(str(R.string.tire_renew_info, lbl(t.season).ifBlank { str(R.string.tire_set) }), style = MaterialTheme.typography.bodyMedium)
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        AxleChoice(form, v, t)
        DateButton(form.timestamp.date(), form.timestamp) { form.timestamp = it }
        ObdOdometerField(v, true, form.loaded, form.odometer) { form.odometer = it }
        NumberField(str(R.string.cost), form.cost, { form.cost = it }, suffix = Units.cur(v))
        OutlinedTextField(form.workshop, { form.workshop = it }, label = { Text(str(R.string.workshop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        SectionTitle(str(R.string.tire_renew_new_tires))
        SuggestField(str(R.string.manufacturer), form.brand, Options.tireBrands) { form.brand = it }
        OutlinedTextField(form.model, { form.model = it }, label = { Text(str(R.string.tire_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(form.size, { form.size = it }, label = { Text(str(R.string.tire_size_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        DotField(str(R.string.tire_dot_title), form.dot) { form.dot = it }
        NewTreadFields(form, form.positions(v))
    }
}

/** Welche Achse neue Reifen bekommt und ob die bisherigen auf die andere wandern. */
@Composable
private fun AxleChoice(form: TireRenewForm, v: Vehicle, t: TireSet) {
    val moto = v.vehicleType == "Motorrad"
    SectionTitle(str(R.string.tire_renew_which))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(form.front, { form.toggleFront(t) }, label = { Text(axleName(front = true, moto)) })
        FilterChip(form.rear, { form.toggleRear(t) }, label = { Text(axleName(front = false, moto)) })
    }
    if (form.canMove(v)) {
        LabeledSwitch(str(if (form.rear) R.string.tire_move_rear_front else R.string.tire_move_front_rear), form.move) { form.move = it }
        Text(str(if (form.rear) R.string.tire_move_rear_front_info else R.string.tire_move_front_rear_info), style = MaterialTheme.typography.bodySmall)
    }
    // Nur eine Achse am Auto: Die neuen Reifen gehören nach hinten
    if (!moto && form.front && !form.rear) Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Text(
            str(R.string.tire_renew_rear_tip), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.padding(12.dp),
        )
    }
}

/** Profiltiefe der neuen Reifen, je Achse eine Zeile. */
@Composable
private fun NewTreadFields(form: TireRenewForm, positions: List<Pair<String, String>>) {
    if (positions.isEmpty()) return
    SectionTitle(str(R.string.tread_depth))
    Text(str(R.string.tire_renew_tread_info), style = MaterialTheme.typography.bodySmall)
    positions.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (k, label) ->
                NumberField(label, form.tread[k] ?: "", { form.tread[k] = it }, suffix = "mm", modifier = Modifier.weight(1f))
            }
        }
    }
}
