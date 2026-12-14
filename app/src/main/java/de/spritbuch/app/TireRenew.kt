package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/**
 * „Reifen erneuern“: neue Reifen auf einer (oder beiden) Achsen eines Radsatzes. Legt einen Service-Eintrag
 * (Kategorie Reifen) an und trägt die neuen Reifen samt DOT in den Radsatz ein. Laufleistung und Abrieb zählen
 * für die erneuerte Achse ab diesem Tag neu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TireRenewScreen(nav: NavController, vehicleId: String, setId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var veh by remember { mutableStateOf<Vehicle?>(null) }
    var set by remember { mutableStateOf<TireSet?>(null) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    var front by rememberSaveable { mutableStateOf(true) }
    var rear by rememberSaveable { mutableStateOf(false) }
    var timestamp by rememberSaveable { mutableLongStateOf(now()) }
    var odometer by rememberSaveable { mutableStateOf("") }
    var cost by rememberSaveable { mutableStateOf("") }
    var workshop by rememberSaveable { mutableStateOf("") }
    var brand by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf("") }
    var dot by rememberSaveable { mutableStateOf("") }
    val tread = remember { mutableStateMapOf<String, String>() }
    // Bisherige Reifen der erneuerten Achse auf die andere Achse umsetzen (meist: hinten neu, alte Hinterreifen nach vorn)
    var move by rememberSaveable { mutableStateOf(false) }
    var oldTread by remember { mutableStateOf<Map<String, Double>>(emptyMap()) }
    var showDate by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(setId) {
        val v = repo.getVehicle(vehicleId)
        val t = repo.getTireSet(setId) ?: return@LaunchedEffect
        veh = v; set = t
        if (loaded) return@LaunchedEffect
        loaded = true
        // Vorschlag: bisherige Reifen der Vorderachse (meist werden die gleichen wieder aufgezogen)
        brand = t.brandFront; model = t.modelFront; size = t.sizeFront
        repo.currentOdometer(vehicleId).takeIf { it > 0 }?.let { odometer = it.toString() }
        oldTread = lastTreadOf(t, repo.db.services().forVehicle(vehicleId))?.values.orEmpty()
    }

    val moto = veh?.vehicleType == "Motorrad"
    val canMove = veh != null && !moto && front != rear
    val moving = canMove && move
    val moveToken = if (rear) MOVE_REAR_TO_FRONT else MOVE_FRONT_TO_REAR
    val axles = listOfNotNull(AXLE_FRONT.takeIf { front }, AXLE_REAR.takeIf { rear })
    val positions = Options.tirePositions(veh?.vehicleType).filter { (k, _) -> TireMileage.axleOf(k) in axles }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(R.string.tire_renew)) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    IconButton(onClick = {
                        val t = set ?: return@IconButton
                        if (axles.isEmpty()) { error = str(R.string.tire_renew_pick_axle); return@IconButton }
                        val axleName = when {
                            front && rear -> str(if (moto) R.string.tire_renew_both_moto else R.string.tire_renew_both)
                            front -> str(if (moto) R.string.front_wheel else R.string.front_axle)
                            else -> str(if (moto) R.string.rear_wheel else R.string.rear_axle)
                        }
                        val b = brand.trim(); val m = model.trim(); val sz = size.trim(); val d = dot.filter { it.isDigit() }
                        // Umsetzen: Profil der bisherigen Reifen zieht auf die andere Achse (gleiche Seite)
                        val src = if (rear) AXLE_REAR else AXLE_FRONT
                        val movedTread = if (!moving) emptyMap() else oldTread.filterKeys { TireMileage.axleOf(it) == src }
                            .entries.associate { (k, mm) -> TireMileage.otherAxlePos(k) to Tread(null, mm) }
                        scope.launch {
                            repo.saveService(
                                ServiceEntry(
                                    vehicleId = vehicleId, timestamp = timestamp, odometer = odometer.toIntKm() ?: 0,
                                    title = str(R.string.tire_renew_title, axleName), category = "Reifen",
                                    cost = cost.toDoubleDe() ?: 0.0, workshop = workshop.trim(),
                                    tireSeason = t.season, tireBrand = listOf(b, m).filter { it.isNotBlank() }.joinToString(" "), tireSize = sz,
                                    renewedSetId = t.id, renewedAxles = (axles + listOfNotNull(moveToken.takeIf { moving })).joinToString(","),
                                    treadDepth = TreadCodec.encode(movedTread + positions.associate { (k, _) -> k to Tread(null, tread[k]?.toDoubleDe()) }),
                                )
                            )
                            // Umsetzen: die andere Achse bekommt die bisherigen Reifen der erneuerten Achse
                            val base = when {
                                moving && rear -> t.copy(brandFront = t.brandRear, modelFront = t.modelRear, sizeFront = t.sizeRear, dotFront = t.dotRear)
                                moving && front -> t.copy(brandRear = t.brandFront, modelRear = t.modelFront, sizeRear = t.sizeFront, dotRear = t.dotFront)
                                else -> t
                            }
                            repo.saveTireSet(
                                base.copy(
                                    brandFront = if (front) b else base.brandFront, modelFront = if (front) m else base.modelFront,
                                    sizeFront = if (front) sz else base.sizeFront, dotFront = if (front) d else base.dotFront,
                                    brandRear = if (rear) b else base.brandRear, modelRear = if (rear) m else base.modelRear,
                                    sizeRear = if (rear) sz else base.sizeRear, dotRear = if (rear) d else base.dotRear,
                                )
                            )
                            // Zurück bis zur Liste: Das Radsatz-Formular darunter hält noch die alten Reifen und würde sie
                            // beim Speichern wieder eintragen
                            nav.popBackStack("tireSetEdit/{vehicleId}/{id}", inclusive = true)
                        }
                    }) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        val t = set ?: return@Scaffold
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(str(R.string.tire_renew_info, lbl(t.season).ifBlank { str(R.string.tire_set) }), style = MaterialTheme.typography.bodyMedium)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            SectionTitle(str(R.string.tire_renew_which))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(front, {
                    front = !front
                    if (front && !rear) { brand = t.brandFront; model = t.modelFront; size = t.sizeFront }
                    // Nur noch hinten: Umsetzen der Hinterreifen nach vorn vorschlagen; nur vorne: nicht
                    move = !front && rear
                }, label = { Text(str(if (moto) R.string.front_wheel else R.string.front_axle)) })
                FilterChip(rear, {
                    rear = !rear
                    if (rear && !front) { brand = t.brandRear; model = t.modelRear; size = t.sizeRear }
                    // Hinten neu: üblich ist, die bisherigen Hinterreifen nach vorn zu setzen
                    move = rear && !front
                }, label = { Text(str(if (moto) R.string.rear_wheel else R.string.rear_axle)) })
            }
            if (canMove) {
                LabeledSwitch(str(if (rear) R.string.tire_move_rear_front else R.string.tire_move_front_rear), move) { move = it }
                Text(
                    str(if (rear) R.string.tire_move_rear_front_info else R.string.tire_move_front_rear_info),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            // Nur eine Achse am Auto: Die neuen Reifen gehören nach hinten
            if (!moto && front && !rear) {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                    Text(
                        str(R.string.tire_renew_rear_tip), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.padding(12.dp),
                    )
                }
            }
            OutlinedButton(onClick = { showDate = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.CalendarToday, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(timestamp.date())
            }
            ObdOdometerField(veh, true, loaded, odometer) { odometer = it }
            NumberField(str(R.string.cost), cost, { cost = it }, suffix = Units.cur(veh))
            OutlinedTextField(workshop, { workshop = it }, label = { Text(str(R.string.workshop)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SectionTitle(str(R.string.tire_renew_new_tires))
            SuggestField(str(R.string.manufacturer), brand, Options.tireBrands) { brand = it }
            OutlinedTextField(model, { model = it }, label = { Text(str(R.string.tire_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(size, { size = it }, label = { Text(str(R.string.tire_size_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DotField(str(R.string.tire_dot_title), dot) { dot = it }
            if (positions.isNotEmpty()) {
                SectionTitle(str(R.string.tread_depth))
                Text(str(R.string.tire_renew_tread_info), style = MaterialTheme.typography.bodySmall)
                positions.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (k, label) ->
                            NumberField(label, tread[k] ?: "", { tread[k] = it }, suffix = "mm", modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }

    if (showDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = toUtcDate(timestamp))
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { timestamp = combineDate(it, timestamp) }
                    showDate = false
                }) { Text(str(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text(str(R.string.cancel)) } },
        ) { DatePicker(state = state) }
    }
}
