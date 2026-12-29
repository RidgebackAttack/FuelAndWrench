package de.spritbuch.app

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Euro
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Alles, was die Reiter der Fahrzeugseite zeigen. */
class DetailData(
    val v: Vehicle, val refuels: List<Refuel>, val services: List<ServiceEntry>, val expenses: List<Expense>, val trips: List<Trip>,
    val reminders: List<Reminder>, val tireSets: List<TireSet>, val stats: Stats, val odometer: Int,
) {
    val distances by lazy { distancesSincePrevious(refuels) }
    val refuelYears by lazy { groupRefuelsByYear(v, refuels, stats, distances) }
    val tripMonths by lazy { tripMonths(trips) }
}

/** Was auf der Fahrzeugseite gerade gesucht, gefiltert, ausgewählt und aufgeklappt ist. */
@Stable
class DetailState(serviceFilter: Map<String, Boolean>) {
    var serviceFilter by mutableStateOf(serviceFilter)
    /** Suchfeld in der Kopfzeile, nur bei Service und Kosten. */
    var searching by mutableStateOf(false)
        private set
    private val queries = mutableStateMapOf<String, String>()
    /** Auswahlmodus im Fahrtenbuch; null = aus. */
    var selectedTrips by mutableStateOf<Set<String>?>(null)
    val openReminders = mutableStateListOf<String>()

    /** Suchbegriff eines Reiters (nur für diese Sitzung, nicht gespeichert). */
    fun query(tab: String) = queries[tab].orEmpty()
    fun search(tab: String, text: String) { queries[tab] = text }

    fun startSearch() { searching = true }
    fun endSearch() {
        searching = false
        queries.clear()
    }
}

private fun searchable(tab: String) = tab == Tabs.SERVICE || tab == Tabs.COSTS

/** Fahrzeugseite mit ihren Reitern. */
@Composable
fun VehicleDetailScreen(nav: NavController, vehicleId: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val vehicle by repo.vehicle(vehicleId).collectAsStateWithLifecycle(null)
    val refuels by repo.refuels(vehicleId).collectAsStateWithLifecycle(emptyList())
    val services by repo.services(vehicleId).collectAsStateWithLifecycle(emptyList())
    val expenses by repo.expenses(vehicleId).collectAsStateWithLifecycle(emptyList())
    val trips by repo.trips(vehicleId).collectAsStateWithLifecycle(emptyList())
    val reminders by repo.reminders(vehicleId).collectAsStateWithLifecycle(emptyList())
    val tireSets by repo.tireSets(vehicleId).collectAsStateWithLifecycle(emptyList())
    LaunchedEffect(vehicleId) { repo.ensureDefaultReminders(vehicleId) }
    val stats = remember(refuels, vehicle?.batteryCapacity) { StatsCache.get(vehicleId, refuels, vehicle?.batteryCapacity) }
    val odometer = vehicle?.let { v -> v.odometer(refuels.maxOfOrNull { it.odometer } ?: 0, repo.obdOdometer(v)) } ?: 0
    val data = remember(vehicle, refuels, services, expenses, trips, reminders, tireSets, stats, odometer) {
        vehicle?.takeIf { !it.deleted }?.let { DetailData(it, refuels, services, expenses, trips, reminders, tireSets, stats, odometer) }
    }

    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Sichtbare Reiter laut Einstellungen; Übersicht immer
    val tabs = remember { Tabs.ALL.filter { Prefs(ctx).showsTab(it) } }
    val pager = rememberPagerState { tabs.size }
    val tab = tabs.getOrElse(pager.currentPage) { Tabs.OVERVIEW }
    val state = remember(vehicleId) { DetailState(ServiceFilter.load(ctx, vehicleId)) }
    LaunchedEffect(tab) {
        if (!searchable(tab)) state.endSearch()
        if (tab != Tabs.TRIPS) state.selectedTrips = null
    }
    BackHandler(enabled = state.selectedTrips != null) { state.selectedTrips = null }
    BackHandler(enabled = state.searching) { state.endSearch() }
    val importers = mapOf(
        Tabs.REFUELS to rememberRefuelImporter(vehicle, snackbar),
        Tabs.SERVICE to rememberServiceImporter(vehicle, snackbar),
        Tabs.COSTS to rememberCostImporter(vehicle, snackbar),
        // Fehlende Fahrt z. B. aus Dawarich als GPX nachtragen
        Tabs.TRIPS to rememberGpxImporter(vehicle, trips, odometer, snackbar),
    )
    var editOdometer by remember { mutableStateOf(false) }
    if (editOdometer) OdometerDialog(odometer, Units.dist(vehicle), onClose = { editOdometer = false }) { scope.launch { repo.setManualOdometer(vehicleId, it) } }

    fun message(text: String) { scope.launch { snackbar.showSnackbar(text) } }
    fun open(page: Int) { scope.launch { pager.animateScrollToPage(page) } }
    val actions = OverviewActions(
        editOdometer = { editOdometer = true },
        complete = { r ->
            scope.launch {
                repo.completeReminder(r, odometer)
                snackbar.showSnackbar(str(R.string.done_service_created))
            }
        },
        openTab = { key -> tabs.indexOf(key).takeIf { it >= 0 }?.let(::open) },
    )
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                when {
                    state.searching && searchable(tab) -> SearchBar(state, tab)
                    state.selectedTrips != null && tab == Tabs.TRIPS -> TripSelectionBar(state, trips, Units.dist(vehicle), ::message) { chosen ->
                        scope.launch {
                            repo.deleteTrips(chosen.map { it.id })
                            state.selectedTrips = null
                            snackbar.showSnackbar(str(R.string.trips_deleted, plural(R.plurals.pl_trips, chosen.size)))
                        }
                    }
                    else -> DetailBar(nav, vehicleId, vehicle, tab, trips, state, snackbar, importers[tab])
                }
                SyncStatusLine()
            }
        },
        floatingActionButton = { AddButton(nav, vehicleId, tab, vehicle?.isElectric == true) },
    ) { pad ->
        if (data == null) return@Scaffold
        Column(Modifier.padding(pad).fillMaxSize()) {
            DetailTabRow(tabs, pager.currentPage, data, ::open)
            HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { page -> DetailPage(nav, data, tabs[page], state, actions) }
        }
    }
}

// ---- Kopfzeilen ----
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(state: DetailState, tab: String) = TopAppBar(
    title = { TopBarSearchField(state.query(tab)) { state.search(tab, it) } },
    navigationIcon = {
        BarButton(Icons.AutoMirrored.Filled.ArrowBack, R.string.search_close, state::endSearch)
    },
    actions = {
        if (state.query(tab).isNotEmpty()) BarButton(Icons.Default.Close, R.string.search_clear) { state.search(tab, "") }
    },
)

/** Auswahlmodus im Fahrtenbuch: alle oder keine auswählen, ausgewählte nach Rückfrage löschen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripSelectionBar(state: DetailState, trips: List<Trip>, unit: String, onMessage: (String) -> Unit, onDelete: (List<Trip>) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val chosen = trips.filter { it.id in state.selectedTrips.orEmpty() }
    val all = trips.isNotEmpty() && chosen.size == trips.size
    TopAppBar(
        title = { Text(str(R.string.trips_selected, chosen.size)) },
        navigationIcon = { BarButton(Icons.Default.Close, R.string.trips_select_end) { state.selectedTrips = null } },
        actions = {
            if (all) BarButton(Icons.Default.RemoveDone, R.string.trips_select_none) { state.selectedTrips = emptySet() }
            else BarButton(Icons.Default.DoneAll, R.string.trips_select_all) { state.selectedTrips = trips.map { it.id }.toSet() }
            IconButton(onClick = { if (chosen.isEmpty()) onMessage(str(R.string.trips_select_empty)) else confirm = true }) {
                Icon(Icons.Default.Delete, contentDescription = str(R.string.trips_delete_selected), tint = MaterialTheme.colorScheme.error)
            }
        },
    )
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(str(R.string.trips_delete_title, plural(R.plurals.pl_trips, chosen.size))) },
        text = { Text(str(R.string.trips_delete_text, chosen.sumOf { it.distance }.dist(unit))) },
        confirmButton = {
            TextButton(onClick = { confirm = false; onDelete(chosen) }) { Text(str(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(str(R.string.cancel)) } },
    )
}

/** Übliche Kopfzeile: Name des Fahrzeugs und die Knöpfe zum angezeigten Reiter. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailBar(
    nav: NavController, vehicleId: String, vehicle: Vehicle?, tab: String, trips: List<Trip>, state: DetailState, snackbar: SnackbarHostState,
    onImport: (() -> Unit)?,
) = TopAppBar(
    title = { Text(vehicle?.name ?: "") },
    navigationIcon = { BackButton(nav) },
    actions = {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        SyncAction(snackbar)
        if (searchable(tab)) BarButton(Icons.Default.Search, R.string.search_hint, state::startSearch)
        if (tab == Tabs.OVERVIEW) {
            if (vehicle != null && FuelPrices.typeFor(vehicle.defaultFuelType) != null && Prefs(ctx).showPrices) {
                BarButton(Icons.Default.Euro, R.string.prices_cd) { nav.navigate("prices/$vehicleId") }
            }
            BarButton(Icons.Default.BarChart, R.string.statistics) { nav.navigate("stats/$vehicleId") }
        }
        if (tab == Tabs.REFUELS) BarButton(Icons.Default.Map, R.string.map) { nav.navigate("map/$vehicleId") }
        if (onImport != null) BarButton(Icons.Default.FileUpload, importLabel(tab), onImport)
        if (tab == Tabs.TRIPS && trips.isNotEmpty()) {
            BarButton(Icons.Default.Checklist, R.string.trips_select_start) { state.selectedTrips = emptySet() }
            BarButton(Icons.Default.FileDownload, R.string.trip_export) { if (vehicle != null) scope.launch { CsvShare.trips(ctx, vehicle) } }
        }
        BarButton(Icons.Default.Edit, R.string.vehicle_edit) { nav.navigate("vehicleEdit/$vehicleId") }
    },
)

@StringRes
private fun importLabel(tab: String) = when (tab) {
    Tabs.REFUELS -> R.string.cd_spritmonitor_import
    Tabs.SERVICE -> R.string.cd_service_import
    Tabs.COSTS -> R.string.cd_cost_import
    else -> R.string.trip_import
}

@Composable
private fun BarButton(icon: ImageVector, @StringRes label: Int, onClick: () -> Unit) =
    IconButton(onClick = onClick) { Icon(icon, contentDescription = str(label)) }

// ---- Reiter ----
/** Neuer Eintrag passend zum Reiter; Fahrten kommen automatisch aus der OBD-Fahrterkennung. */
@Composable
private fun AddButton(nav: NavController, vehicleId: String, tab: String, electric: Boolean) {
    val (icon, label, route) = when (tab) {
        Tabs.TRIPS -> return
        Tabs.SERVICE -> Triple(Icons.Default.Add, R.string.tab_service, "serviceEdit")
        Tabs.COSTS -> Triple(Icons.Default.Payments, R.string.expense, "expenseEdit")
        else -> {
            if (tab != Tabs.REFUELS && !Prefs(LocalContext.current).showsTab(Tabs.REFUELS)) return
            if (electric) Triple(Icons.Default.EvStation, R.string.charge, "refuelEdit") else Triple(Icons.Default.LocalGasStation, R.string.refuel, "refuelEdit")
        }
    }
    ExtendedFloatingActionButton(
        onClick = { nav.navigate("$route/$vehicleId/new") },
        icon = { Icon(icon, contentDescription = str(label)) },
        text = { Text(str(label)) },
    )
}

/** Feste Reiter: Symbol, darunter der Name – alle passen nebeneinander. Ein Punkt an der Übersicht zeigt fällige Erinnerungen. */
@Composable
private fun DetailTabRow(tabs: List<String>, selected: Int, d: DetailData, onOpen: (Int) -> Unit) {
    // rot = überfällig, orange = bald fällig, sonst kein Punkt
    val due = remember(d) {
        val states = if (d.v.archived) emptyList() else d.reminders.map { it.state(d.odometer) }
        when {
            states.any { it.overdue } -> Color(0xFFC62828)
            states.any { it.warn } -> Color(0xFFEF6C00)
            else -> null
        }
    }
    SecondaryTabRow(selected, containerColor = TabRowDefaults.primaryContainerColor, contentColor = TabRowDefaults.primaryContentColor) {
        tabs.forEachIndexed { i, key ->
            // Eigener Inhalt statt text/icon: ohne die festen Seitenränder des Standard-Reiters passt die
            // Beschriftung auch bei fünf Reitern auf schmale Telefone
            Tab(selected = selected == i, onClick = { onOpen(i) }, modifier = Modifier.height(64.dp)) {
                BadgedBox(badge = { if (key == Tabs.OVERVIEW && due != null) Badge(containerColor = due) }) {
                    Icon(Tabs.icon(key), contentDescription = null)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    Tabs.title(key), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    style = if (tabs.size >= 5) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
        }
    }
}

/** Inhalt eines Reiters: im Hochformat eine Spalte, im Querformat und auf dem Tablet zwei. */
@Composable
private fun DetailPage(nav: NavController, d: DetailData, tab: String, state: DetailState, actions: OverviewActions) {
    val prefs = Prefs(LocalContext.current)
    val gap = Arrangement.spacedBy(12.dp)
    val pad = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp)
    val overview = tab == Tabs.OVERVIEW
    when {
        // links Bild und Hinweise, rechts Kennzahlen und Rest
        overview && isWide() -> Row(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(16.dp, 16.dp, 8.dp, 96.dp), verticalArrangement = gap) {
                ListRows(this).overviewHead(nav, d)
            }
            LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(8.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = gap) {
                ListRows(this).overviewRest(nav, d, state, actions)
            }
        }
        overview -> LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
            ListRows(this).overviewHead(nav, d)
            ListRows(this).overviewRest(nav, d, state, actions)
        }
        isWide() -> LazyVerticalStaggeredGrid(
            StaggeredGridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = pad, horizontalArrangement = gap, verticalItemSpacing = 12.dp,
        ) { GridRows(this).tabItems(nav, d, tab, state, prefs) }
        else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
            ListRows(this).tabItems(nav, d, tab, state, prefs)
        }
    }
}

private fun Rows.tabItems(nav: NavController, d: DetailData, tab: String, state: DetailState, prefs: Prefs) = when (tab) {
    Tabs.REFUELS -> refuelItems(nav, d)
    Tabs.SERVICE -> {
        if (prefs.showTires) tireSetItems(nav, d)
        item(key = "svc-head") { SectionTitle(str(R.string.service_history)) }
        serviceItems(nav, d, state)
    }
    Tabs.COSTS -> expenseItems(nav, d.v, d.expenses, state.query(tab))
    else -> tripItems(
        d.v, d.tripMonths, prefs.tripDayView, sel = state.selectedTrips, onSel = { state.selectedTrips = it },
        onOpenDay = { nav.navigate("tripDay/${d.v.id}/$it") },
    ) { nav.navigate("tripMap/$it") }
}

/** Kilometerstand von Hand eintragen. */
@Composable
private fun OdometerDialog(current: Int, unit: String, onClose: () -> Unit, onSave: (Int) -> Unit) {
    var text by remember { mutableStateOf(current.toString()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(str(R.string.odometer)) },
        text = { NumberField(str(R.string.current_reading), text, { text = it }, suffix = unit, decimal = false) },
        confirmButton = { TextButton(onClick = { text.toIntKm()?.let(onSave); onClose() }) { Text(str(R.string.save)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(str(R.string.cancel)) } },
    )
}
