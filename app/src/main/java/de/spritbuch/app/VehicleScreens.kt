package de.spritbuch.app

import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlin.math.abs

/**
 * Ist auf diesem Gerät nur ein Fahrzeug sichtbar, öffnet die App gleich dessen Seite: beim Start und jedes Mal,
 * wenn sie bei angezeigter Liste wieder in den Vordergrund kommt. „Zurück“ zur Liste und Drehen lösen nichts aus.
 */
@Composable
private fun OpenSingleVehicle(nav: NavController, loaded: Boolean, single: String?) {
    var startDecided by rememberSaveable { mutableStateOf(false) }
    var reopened by remember { mutableStateOf(false) }
    val activity = LocalActivity.current as? ComponentActivity
    DisposableEffect(activity) {
        val lifecycle = activity?.lifecycle ?: return@DisposableEffect onDispose { }
        // Beim Anmelden meldet der Lebenszyklus den aktuellen Zustand nach – das ist keine Rückkehr in die App
        var registering = true
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START && !registering) reopened = true
        }
        lifecycle.addObserver(observer)
        registering = false
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(loaded, reopened) {
        if (!loaded || (startDecided && !reopened)) return@LaunchedEffect
        startDecided = true
        reopened = false
        single?.let { nav.navigate("vehicle/$it") }
    }
}

@Composable
fun VehicleListScreen(nav: NavController) {
    val ctx = LocalContext.current
    val stored by ctx.repo.vehicles.collectAsStateWithLifecycle(null)
    val allVehicles = stored.orEmpty()
    val refuels by ctx.repo.allRefuels.collectAsStateWithLifecycle(null)
    val reminders by ctx.repo.allReminders.collectAsStateWithLifecycle(null)
    // Auf diesem Gerät ausgeblendete Fahrzeuge (z. B. Navi) nicht zeigen
    val prefs = remember { Prefs(ctx) }
    val vehicles = allVehicles.filter { prefs.shows(it.id) }
    OpenSingleVehicle(nav, loaded = allVehicles.isNotEmpty(), single = vehicles.filter { !it.archived }.singleOrNull()?.id)
    // Jede (Rückkehr zur) Liste: Fahrzeuge mit „bei Rückkehr zur Liste“ bekommen ein neues Bild
    remember(allVehicles.isNotEmpty()) { if (allVehicles.isNotEmpty()) PhotoRotation.listShown(allVehicles); 0 }
    LaunchedEffect(Unit) { UpdateChecker.check(ctx) }
    val snackbar = remember { SnackbarHostState() }
    // Meldet Android, ab wann die App wirklich bereit ist: Danach richtet es sich beim Beschleunigen des Starts
    ReportDrawnWhen { stored != null && refuels != null && reminders != null }

    Scaffold(
        topBar = { VehicleListBar(nav, snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { nav.navigate("vehicleEdit/new") },
                // Nur diesen Text liest die Sprachausgabe vor, den daneben nicht
                icon = { Icon(Icons.Default.Add, contentDescription = str(R.string.vehicle)) },
                text = { Text(str(R.string.vehicle)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        // Bis die Datenbank geantwortet hat, nichts zeigen – sonst blitzen beim Start „Willkommen“ oder leere Werte auf
        val allRefuels = refuels ?: return@Scaffold
        val allReminders = reminders ?: return@Scaffold
        if (stored == null) return@Scaffold
        if (vehicles.isNotEmpty()) VehicleGrid(nav, vehicles, allRefuels, allReminders, Modifier.padding(pad))
        else Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyState(
                Icons.Default.DirectionsCar, str(R.string.welcome_title), str(R.string.welcome_text),
                action = str(R.string.empty_add_vehicle) to { nav.navigate("vehicleEdit/new") },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VehicleListBar(nav: NavController, snackbar: SnackbarHostState) {
    Column {
        TopAppBar(
            title = { Text("Fuel & Wrench") },
            actions = {
                SyncAction(snackbar)
                IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Default.Settings, contentDescription = str(R.string.settings)) }
            },
        )
        SyncStatusLine()
    }
}

/** Kacheln der Fahrzeuge, darunter das Archiv; oben der Hinweis auf eine neue Version. */
@Composable
private fun VehicleGrid(nav: NavController, vehicles: List<Vehicle>, refuels: List<Refuel>, reminders: List<Reminder>, modifier: Modifier) {
    val ctx = LocalContext.current
    val update by UpdateChecker.available.collectAsStateWithLifecycle()
    val installState by UpdateInstaller.state.collectAsStateWithLifecycle()
    var dismissedUpdate by remember { mutableStateOf(Prefs(ctx).dismissedUpdate) }
    var showArchived by remember { mutableStateOf(false) }
    val (archived, active) = vehicles.partition { it.archived }
    // Nebeneinander nur quer (Telefon, Navi, Tablet); hochkant bleiben die Fahrzeuge untereinander
    val wide = isWide() && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Querformat: mehrere Fahrzeuge nebeneinander; nur eins: Bild links, Werte rechts
    val single = wide && active.size == 1
    // Spalten: so viele, wie Platz ist (je mind. 320 dp), aber nicht mehr als Fahrzeuge – sonst bleiben
    // auf dem Tablet leere Spalten und die Kacheln wirken verloren
    val fitting = ((windowWidth() - 20.dp) / 332.dp).toInt().coerceAtLeast(1)
    val columns = if (!wide || single) 1 else minOf(fitting, active.size.coerceAtLeast(1))
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val grid = rememberLazyGridState()
    val drag = rememberVehicleDrag(active, grid, padding = 16.dp)
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.vehicleDrag(drag),
        state = grid,
        contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        update?.takeIf { it.version != dismissedUpdate || installState !is UpdateInstaller.State.Idle }?.let { u ->
            item(key = "update", span = full) {
                UpdateCard(u, installState, onLater = { Prefs(ctx).dismissedUpdate = u.version; dismissedUpdate = u.version })
            }
        }
        if (active.isEmpty()) item(span = full) { Text(str(R.string.all_archived)) }
        gridItems(drag.arrange(active), key = { it.id }) { v ->
            MovableCard(drag, v.id, sideways = columns > 1) {
                VehicleHeroCard(nav, v, refuels, reminders, aspect = if (wide && !single) 2.4f else LARGE_PHOTO_ASPECT, horizontal = single)
            }
        }
        if (archived.isNotEmpty()) item(key = "archive-header", span = full) { ArchiveHeader(archived.size, showArchived) { showArchived = !showArchived } }
        if (showArchived) gridItems(archived, key = { it.id }) { v ->
            VehicleHeroCard(nav, v, refuels, reminders, aspect = if (wide) 2.4f else LARGE_PHOTO_ASPECT)
        } else gridItems(archived, key = { it.id }, span = { GridItemSpan(maxLineSpan) }) { v -> ArchivedVehicleRow(nav, v, refuels) }
    }
}

@Composable
private fun ArchiveHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            str(R.string.archive_title, count), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onToggle) { Text(str(if (open) R.string.archive_compact else R.string.archive_expand)) }
    }
}

/** Update-Hinweis: verfügbar → wird geladen (mit Fortschritt) → bereit zum Installieren. */
@Composable
private fun UpdateCard(u: UpdateInfo, st: UpdateInstaller.State, onLater: () -> Unit) {
    val ctx = LocalContext.current
    fun mb(b: Long) = str(R.string.update_mb, (b / 1_048_576.0).fmt(1))
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
            when (st) {
                is UpdateInstaller.State.Loading -> {
                    Text(str(R.string.update_loading, st.info.version), style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    if (st.total > 0) LinearProgressIndicator(progress = { (st.done.toFloat() / st.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (st.total > 0) str(R.string.update_progress, mb(st.done), mb(st.total)) else mb(st.done),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { UpdateInstaller.cancel() }) { Text(str(R.string.cancel)) }
                    }
                }
                is UpdateInstaller.State.Ready -> {
                    Text(str(R.string.update_ready, st.info.version), style = MaterialTheme.typography.titleSmall)
                    Text(str(R.string.update_ready_hint), style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { UpdateInstaller.install(ctx) }) {
                            Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(str(R.string.update_install))
                        }
                        TextButton(onClick = onLater) { Text(str(R.string.later)) }
                    }
                }
                else -> {
                    Text(str(R.string.update_available, u.version), style = MaterialTheme.typography.titleSmall)
                    val failed = (st as? UpdateInstaller.State.Failed)?.message
                    if (failed != null) Text(failed, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    else if (u.size > 0) Text(mb(u.size), style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = { UpdateChecker.open(ctx, u) }) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(str(R.string.update_download))
                        }
                        TextButton(onClick = onLater) { Text(str(R.string.later)) }
                    }
                }
            }
        }
    }
}

/** Archivierte Fahrzeuge zugeklappt: klein und ausgegraut, antippen öffnet das Fahrzeug. */
@Composable
private fun ArchivedVehicleRow(nav: NavController, v: Vehicle, refuels: List<Refuel>) {
    val last = remember(refuels, v.id) { refuels.filter { it.vehicleId == v.id }.maxByOrNull { it.timestamp } }
    Card(
        onClick = { nav.navigate("vehicle/${v.id}") },
        modifier = Modifier.fillMaxWidth().alpha(0.6f),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            VehiclePhoto(
                v,
                Modifier.size(36.dp)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        // Foto in Graustufen
                        drawRect(Color.Gray, blendMode = BlendMode.Saturation)
                    },
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(v.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                last?.let {
                    Text(str(R.string.archived_last, it.timestamp.date()), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
            Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
fun RefuelCard(v: Vehicle, r: Refuel, consumption: Double?, avg: Double? = null, distance: Int? = null, onClick: () -> Unit) {
    val unit = Units.amount(v, r.fuelType)
    val cur = Units.cur(v)
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            // Links die Angaben, rechts untereinander die Chips: Verbrauch, gefahrene Strecke, Literpreis
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    // Wochentag + Datum, daneben die Uhrzeit; wird es eng, rutscht die Uhrzeit als Ganzes in die nächste Zeile
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(r.timestamp.dayDate(), style = MaterialTheme.typography.titleSmall)
                        Text(r.timestamp.time(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    // kurze Zeilen, damit rechts Platz für zwei Chip-Spalten bleibt
                    Text(r.odometer.dist(v.distanceUnit))
                    // geschützte Leerzeichen: Zahl und Einheit bleiben zusammen
                    Text("${r.amount.fmt(2)}\u00A0$unit · ${r.totalPrice.fmt(2)}\u00A0$cur")
                    r.obcConsumption?.let { o ->
                        val diff = consumption?.takeIf { it > 0 }?.let { c ->
                            val d = (o / c - 1.0) * 100
                            " (" + (if (d >= 0) "+" else "−") + abs(d).fmt(1) + " %)"
                        } ?: ""
                        Text(str(R.string.obc_value, Units.consumption(v, r.fuelType, o) + diff), style = MaterialTheme.typography.bodySmall)
                    }
                    val station = (if (r.isCharge) listOf("⚡ " + str(R.string.charge), r.stationBrand, r.chargeLocation) else listOf(r.stationBrand, r.fuelType))
                        .filter { it.isNotBlank() }.joinToString(" · ") { lbl(it) }
                    if (r.socStart != null || r.socEnd != null) {
                        Text(str(R.string.soc_range, r.socStart?.toString() ?: "?", r.socEnd?.toString() ?: "?"), style = MaterialTheme.typography.bodySmall)
                    }
                    if (station.isNotBlank()) Text(station, style = MaterialTheme.typography.bodyMedium)
                    if (r.stationAddress.isNotBlank()) Text(r.stationAddress, style = MaterialTheme.typography.bodySmall)
                    ReceiptCount(r.attachmentList())
                }
                // Rechts zwei Spalten Chips: zuerst die Bedingungen (Fahrstil farbig), dann Verbrauch, Strecke, Literpreis
                val cond = (listOf(r.drivingStyle, r.routeType, r.tireType) + r.extrasList()).filter { it.isNotBlank() }
                if (cond.isNotEmpty() || !r.fullTank || r.missedPrevious) {
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        cond.forEach { InfoChip(lbl(it), drivingStyleColor(it), small = true) }
                        if (!r.fullTank) InfoChip(str(if (r.isCharge) R.string.partial_charge else R.string.partial_refuel), MaterialTheme.colorScheme.tertiary, small = true)
                        if (r.missedPrevious) InfoChip(str(R.string.previous_missing), MaterialTheme.colorScheme.tertiary, small = true)
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    if (consumption != null) ConsumptionBadge(Units.consumption(v, r.fuelType, consumption), consumption, avg)
                    distance?.let { InfoChip("+" + it.dist(v.distanceUnit)) }
                    if (r.amount > 0 && r.totalPrice > 0) InfoChip("${r.pricePerUnit.fmt(3)} $cur/$unit")
                }
            }
        }
    }
}
