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
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Abfrage dessen, was nicht auf dem Bon steht: vor dem Foto oder nach dem digitalen Bon. */
private enum class OdoPrompt { NONE, BEFORE_PHOTO, AFTER_RECEIPT }

/**
 * Betankung oder Ladevorgang eintragen und bearbeiten. Die Eingaben hält [RefuelForm], den Bon liest [ReceiptScan],
 * die Tankstelle sucht [StationFinder]; die Abschnitte des Formulars stehen darunter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefuelEditScreen(nav: NavController, vehicleId: String, refuelId: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val scope = rememberCoroutineScope()
    val isNew = refuelId == "new"
    val form = rememberSaveable(saver = RefuelForm.Saver) { RefuelForm() }
    var data by remember { mutableStateOf<RefuelData?>(null) }
    val v = data?.vehicle
    val scan = remember { ReceiptScan(ctx, scope, form) { data?.vehicle } }
    val sources = rememberReceiptSources(scan)
    val finder = remember { StationFinder(ctx, scope, form) }
    val locate = rememberLocate(finder)
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var askOdo by rememberSaveable { mutableStateOf(OdoPrompt.NONE) }

    LaunchedEffect(refuelId) {
        val d = RefuelData.load(ctx, vehicleId, refuelId.takeIf { !isNew }) ?: return@LaunchedEffect
        data = d
        if (form.loaded) return@LaunchedEffect
        form.fill(d)
        if (isNew && LocationHelper.hasPermission(ctx)) finder.locate()
    }
    SharedReceipt(scan, form.loaded)

    suspend fun leave() = withContext(Dispatchers.Main) { nav.popBackStack() }

    fun save() {
        val d = data ?: return
        form.missing?.let { error = str(it); return }
        scope.launch {
            repo.saveRefuel(form.toRefuel(d))
            leave()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(str(if (isNew) (if (form.charging) R.string.charge_new else R.string.refuel_new) else (if (form.charging) R.string.charge else R.string.refuel)))
                },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (!isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
                    IconButton(onClick = ::save) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        val d = data ?: return@Scaffold
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (d.vehicles.size > 1) VehicleSwitch(nav, d)
            // Erst den Kilometerstand abfragen (steht nicht auf dem Bon), dann fotografieren
            ReceiptButtons(scan, onPhoto = { askOdo = OdoPrompt.BEFORE_PHOTO }, onQr = sources.qr)
            DateButton(form)
            ObdOdometerField(v, isNew, form.loaded, form.odometer) { form.odometer = it }
            PreviousOdometer(d)
            AmountFields(form, v)
            CurrencyFields(form, v)
            if (isNew) PriceCheck(form)
            FillFields(form, v)
            HorizontalDivider()
            StationFields(form, d.brands, finder, locate)
            HorizontalDivider()
            SectionTitle(str(R.string.extras))
            MultiChips(Options.extras, form.extras) { form.extras = it }
            SectionTitle(str(R.string.driving_style))
            SegmentedChoice(Options.drivingStyles, form.style) { form.style = it }
            SectionTitle(str(R.string.route))
            SegmentedChoice(Options.routeTypes, form.route) { form.route = it }
            SectionTitle(str(R.string.tires))
            SegmentedChoice(Options.tireTypes, form.tires) { form.tires = it }
            OutlinedTextField(form.note, { form.note = it }, label = { Text(str(R.string.note)) }, modifier = Modifier.fillMaxWidth())
            AttachmentSection(form.attachments) { form.attachments = it }
        }
    }

    ReceiptDialogs(scan, form, v) {
        // Nachfragen, wenn der Stand fehlt oder schon älter ist
        scope.launch {
            val known = repo.knownOdometer(vehicleId)
            if (form.odometer.isBlank() || (known != null && known.old && form.odometer == known.km.toString())) askOdo = OdoPrompt.AFTER_RECEIPT
        }
    }
    if (askOdo != OdoPrompt.NONE) {
        val before = askOdo == OdoPrompt.BEFORE_PHOTO
        OdometerPrompt(form, data, before, onCancel = { askOdo = OdoPrompt.NONE }) {
            askOdo = OdoPrompt.NONE
            if (before) sources.photo()
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(str(R.string.refuel_delete_q)) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                scope.launch { repo.deleteRefuel(refuelId); leave() }
            }) { Text(str(R.string.delete)) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(str(R.string.cancel)) } },
    )
}

/** Falsches Fahrzeug gewählt? Hier wechseln, ohne neu anzufangen. */
@Composable
private fun VehicleSwitch(nav: NavController, d: RefuelData) {
    ChoiceField(str(R.string.vehicle), d.vehicle?.name ?: "", d.vehicles.map { it.name }) { sel ->
        val target = d.vehicles.firstOrNull { it.name == sel } ?: return@ChoiceField
        if (target.id != d.base.vehicleId) {
            nav.navigate("refuelEdit/${target.id}/new") { popUpTo("refuelEdit/{vehicleId}/{id}") { inclusive = true } }
        }
    }
}

@Composable
private fun ReceiptButtons(scan: ReceiptScan, onPhoto: () -> Unit, onQr: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onPhoto, enabled = !scan.running, modifier = Modifier.weight(1f)) {
            Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(str(R.string.scan_receipt))
        }
        // Am Terminal muss es schnell gehen: gleich scannen, der Kilometerstand kommt danach
        OutlinedButton(onClick = onQr, enabled = !scan.running, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.QrCodeScanner, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(str(R.string.scan_qr))
        }
    }
    if (scan.running) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(str(R.string.scan_running), style = MaterialTheme.typography.bodySmall)
    }
    scan.info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateButton(form: RefuelForm) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.CalendarToday, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(form.timestamp.dateTime())
    }
    if (!open) return
    val state = rememberDatePickerState(initialSelectedDateMillis = toUtcDate(form.timestamp))
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { form.timestamp = combineDate(it, form.timestamp) }
                open = false
            }) { Text(str(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(str(R.string.cancel)) } },
    ) { DatePicker(state = state) }
}

/** „Bisher: 12.345 km“ bei neuen Betankungen. */
@Composable
private fun PreviousOdometer(d: RefuelData?) {
    val km = d?.lastOdometer?.takeIf { it > 0 } ?: return
    Text(str(R.string.previously, km.dist(Units.dist(d.vehicle))), style = MaterialTheme.typography.bodySmall)
}

/** Sorte, Menge und Preis; beim Plug-in-Hybrid dazu die Wahl zwischen Tanken und Laden. */
@Composable
private fun AmountFields(form: RefuelForm, v: Vehicle?) {
    val unit = Units.amount(v, form.fuelType)
    val cur = form.payCur.ifBlank { Units.cur(v) }
    if (v?.isPlugInHybrid == true) {
        SingleChips(listOf(str(R.string.refuel), str(R.string.charge)), str(if (form.charging) R.string.charge else R.string.refuel)) { sel ->
            if (sel.isNotEmpty()) form.fuelType = if (sel == str(R.string.charge)) ELECTRIC else form.fuelOnlyType.ifBlank { "Super E10" }
        }
    }
    if (!form.charging) {
        ChoiceField(str(R.string.fuel_type), form.fuelType, Options.fuelsFor(v, form.fuelType)) { form.fuelType = it }
    } else if (v?.charges != true) {
        // Fahrzeug ohne Elektro-Antrieb: Rückweg zum Kraftstoff ermöglichen
        ChoiceField(str(R.string.fuel_type), form.fuelType, Options.fuelsFor(v, form.fuelType) + ELECTRIC) { form.fuelType = it }
    }
    NumberField(str(if (form.charging) R.string.energy else R.string.amount), form.amount, { form.amount = it; form.computeTotal() }, suffix = unit)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(str(R.string.price_per_unit, unit), form.ppu, { form.ppu = it; form.computeTotal() }, suffix = cur, modifier = Modifier.weight(1f))
        NumberField(str(R.string.total), form.total, { form.total = it; form.computePrice() }, suffix = cur, modifier = Modifier.weight(1f))
    }
}

/** Währung: im Ausland in der Landeswährung eintragen, umgerechnet wird mit dem EZB-Kurs. */
@Composable
private fun CurrencyFields(form: RefuelForm, v: Vehicle?) {
    val ctx = LocalContext.current
    val cur = Units.cur(v)
    val own = EcbRates.code(cur)
    var info by remember { mutableStateOf<String?>(null) }
    ChoiceField(str(R.string.fx_currency), form.payCur.ifBlank { own }, Fx.choices(v)) { form.payCur = if (it == own) "" else it }
    if (form.payCur.isBlank()) return
    LaunchedEffect(form.payCur, form.day) {
        val key = form.rateKey()
        if (key == form.fxKey && form.fxRate.isNotBlank()) return@LaunchedEffect
        info = str(R.string.fx_loading)
        val r = runCatching { Fx.rate(ctx, form.payCur, cur, form.timestamp) }.getOrNull()
        if (r != null) {
            form.fxRate = r.first.fmt(4)
            form.fxKey = key
            info = str(R.string.fx_source, r.second)
        } else info = str(R.string.fx_failed)
    }
    NumberField(str(R.string.fx_rate, form.payCur, cur), form.fxRate, { form.fxRate = it; info = str(R.string.fx_manual) }, decimal = true)
    form.converted()?.let {
        Text(str(R.string.fx_converted, it.fmt(2) + " " + cur), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
    info?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/** Plausibilitätsprüfung (z. B. Lesefehler beim Bon): aktueller Preis dieser Tankstelle laut Tankerkönig. */
@Composable
private fun PriceCheck(form: RefuelForm) {
    val ctx = LocalContext.current
    var reported by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(form.lat, form.lon, form.fuelType) {
        reported = null
        val lat = form.lat ?: return@LaunchedEffect
        val lon = form.lon ?: return@LaunchedEffect
        if (!FuelPrices.enabled(ctx)) return@LaunchedEffect
        val type = FuelPrices.typeFor(form.fuelType) ?: return@LaunchedEffect
        reported = runCatching { FuelPrices.nearby(ctx, lat, lon, type, radiusKm = 2) }.getOrNull()?.let { FuelPrices.at(it, lat, lon) }?.price
    }
    val entered = form.ppu.toDoubleDe() ?: return
    val price = reported ?: return
    if (form.payCur.isBlank() && entered > 0 && FuelPrices.deviates(entered, price)) {
        Text(str(R.string.prices_check_hint, FuelPrices.price(price)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** Vollgetankt bzw. bis zum Ladeziel, beim Laden dazu Ort und Akkustand, und der Verbrauch laut Bordcomputer. */
@Composable
private fun FillFields(form: RefuelForm, v: Vehicle?) {
    val small = MaterialTheme.typography.bodySmall
    LabeledSwitch(str(if (form.charging) R.string.charged_to_target else R.string.full_tank), form.fullTank) { form.fullTank = it }
    if (form.charging) Text(str(R.string.charged_to_target_info), style = small)
    LabeledSwitch(str(if (form.charging) R.string.missed_previous_charge else R.string.missed_previous), form.missed) { form.missed = it }
    if (form.charging) {
        SectionTitle(str(R.string.charge_location))
        SingleChips(Options.chargeLocations, form.chargeLoc) { form.chargeLoc = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField(str(R.string.soc_before), form.socStart, { form.socStart = it }, suffix = "%", decimal = false, modifier = Modifier.weight(1f))
            NumberField(str(R.string.soc_after), form.socEnd, { form.socEnd = it }, suffix = "%", decimal = false, modifier = Modifier.weight(1f))
        }
        if (v?.batteryCapacity == null) Text(str(R.string.soc_info_capacity), style = small)
    }
    val unit = Units.amount(v, form.fuelType)
    val dist = Units.dist(v)
    NumberField(str(R.string.obc_field), form.obc, { form.obc = it }, suffix = if (v?.consumptionFormat == "perUnit") "$dist/$unit" else "$unit/100 $dist")
}

/** Was nicht auf dem Bon steht: Kilometerstand und die Bedingungen der Fahrt. [before]: gleich danach wird fotografiert. */
@Composable
private fun OdometerPrompt(form: RefuelForm, d: RefuelData?, before: Boolean, onCancel: () -> Unit, onNext: () -> Unit) {
    var odometer by rememberSaveable { mutableStateOf(form.odometer) }
    // Kommt der Stand per OBD oder Abgleich erst jetzt an, erscheint er auch hier
    LaunchedEffect(form.odometer) { if (odometer.isBlank()) odometer = form.odometer }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(str(if (before) R.string.scan_prompt_title else R.string.scan_after_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(str(if (before) R.string.scan_odo_info else R.string.scan_after_info), style = MaterialTheme.typography.bodySmall)
                NumberField(str(R.string.odometer), odometer, { odometer = it }, suffix = Units.dist(d?.vehicle), decimal = false)
                PreviousOdometer(d)
                Text(str(R.string.driving_style), style = MaterialTheme.typography.labelLarge)
                SegmentedChoice(Options.drivingStyles, form.style) { form.style = it }
                Text(str(R.string.route), style = MaterialTheme.typography.labelLarge)
                SegmentedChoice(Options.routeTypes, form.route) { form.route = it }
                Text(str(R.string.extras), style = MaterialTheme.typography.labelLarge)
                MultiChips(Options.extras, form.extras) { form.extras = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (odometer.isNotBlank()) form.odometer = odometer
                onNext()
            }) { Text(str(if (before) R.string.scan_odo_continue else R.string.scan_apply)) }
        },
        dismissButton = { TextButton(onClick = onNext) { Text(str(R.string.scan_odo_skip)) } },
    )
}
