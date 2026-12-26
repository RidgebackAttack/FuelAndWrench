package de.spritbuch.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import java.util.Calendar

// Inhalt der Reiter Betankungen und Service, siehe VehicleDetail

private fun yearOfTs(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)

/** Ein Jahr in der Betankungsliste mit fertigen Kennzahlen (einmal berechnet, nicht bei jedem Neuzeichnen). */
class RefuelYear(val year: Int, val list: List<Refuel>, val figures: List<String>)

fun groupRefuelsByYear(v: Vehicle, refuels: List<Refuel>, stats: Stats, distances: Map<String, Int>): List<RefuelYear> =
    refuels.groupBy { yearOfTs(it.timestamp) }.toSortedMap(compareByDescending { it }).map { (year, list) ->
        val per = list.mapNotNull { stats.perRefuel[it.id] }
        RefuelYear(
            year, list,
            listOfNotNull(
                plural(R.plurals.pl_refuels, list.size),
                list.sumOf { distances[it.id] ?: 0 }.takeIf { it > 0 }?.dist(v.distanceUnit),
                "${list.sumOf { it.amount }.fmt(1)}\u00A0${Units.amount(v, v.defaultFuelType)}",
                "${list.sumOf { it.totalPrice }.fmt()}\u00A0${v.currency}",
                "Ø " + if (per.isNotEmpty()) Units.consumption(v, v.defaultFuelType, per.average()) else "–",
            ),
        )
    }

/** Kennzahlen eines Jahres als Chips (brechen sauber zwischen den Werten um). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YearChips(chips: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) { chips.forEach { InfoChip(it, small = true) } }
}

/** Betankungen, nach Jahren zusammengefasst. */
fun Rows.refuelItems(nav: NavController, d: DetailData) {
    val v = d.v
    val stats = d.stats
    if (d.refuels.isEmpty()) {
        item {
            EmptyState(
                Icons.Default.LocalGasStation, str(R.string.empty_refuels_title),
                str(R.string.empty_refuels_text),
                action = str(R.string.empty_add_refuel) to { nav.navigate("refuelEdit/${v.id}/new") },
            )
        }
        return
    }
    d.refuelYears.forEach { y ->
        item(key = "y-${y.year}", contentType = "year") {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(y.year.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                YearChips(y.figures)
            }
        }
        // Nur die sichtbaren Karten werden gezeichnet; gleiche Art (contentType) wird beim Scrollen wiederverwendet
        items(y.list, key = { it.id }, contentType = { "refuel" }) { r ->
            RefuelCard(v, r, stats.perRefuel[r.id], if (r.isCharge && stats.avgElectric != null) stats.avgElectric else stats.avg, d.distances[r.id]) {
                nav.navigate("refuelEdit/${v.id}/${r.id}")
            }
        }
    }
}

/** Radsätze mit Status (montiert/eingelagert) und letzter Profiltiefe. */
fun Rows.tireSetItems(nav: NavController, d: DetailData) {
    val v = d.v
    val sets = d.tireSets
    val tireHistory = d.services.filter { it.category == "Reifen" }
    // Radwechsel können nach der letzten Betankung liegen – dann zählt deren Kilometerstand
    val odoNow = maxOf(d.odometer, d.services.maxOfOrNull { it.odometer } ?: 0)
    val mountedId = mountedSetId(tireHistory)
    item(key = "tires-head") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(str(R.string.tire_sets)) }
            if (sets.isNotEmpty()) TextButton(onClick = { nav.navigate("serviceEdit/${v.id}/new-wheel") }) { Text(str(R.string.wheel_change)) }
            TextButton(onClick = { nav.navigate("tireSetEdit/${v.id}/new") }) { Text(str(R.string.plus_new)) }
        }
    }
    if (sets.isEmpty()) item(key = "tires-empty") { Text(str(R.string.tire_sets_empty), style = MaterialTheme.typography.bodySmall) }
    items(sets, key = { "set-" + it.id }) { set ->
        TireSetCard(
            v, set, mounted = set.id == mountedId, tread = lastTreadOf(set, tireHistory),
            mileage = TireMileage.compute(set.id, tireHistory, odoNow),
            mountedSince = mountedSinceOf(set, tireHistory),
        ) {
            nav.navigate("tireSetEdit/${v.id}/${set.id}")
        }
    }
}

/** Service-Einträge als Zeitstrahl, gefiltert und durchsucht. */
fun Rows.serviceItems(nav: NavController, d: DetailData, state: DetailState) {
    val v = d.v
    if (d.services.isEmpty()) {
        item {
            EmptyState(
                Icons.Default.Build, str(R.string.empty_services_title),
                str(R.string.empty_services_text),
                action = str(R.string.empty_add_service) to { nav.navigate("serviceEdit/${v.id}/new") },
            )
        }
        return
    }
    item(key = "svc-filter") {
        val ctx = LocalContext.current
        ServiceFilterChips(d.services, state.serviceFilter) {
            state.serviceFilter = it
            ServiceFilter.save(ctx, v.id, it)
        }
    }
    val query = state.query(Tabs.SERVICE)
    val services = ServiceFilter.apply(d.services, state.serviceFilter).filter { Search.service(it, query, v.currency) }
    if (services.isEmpty()) {
        item(key = "svc-none") {
            Text(str(if (query.isBlank()) R.string.filter_none else R.string.search_none), style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    item {
        Text(
            str(R.string.services_summary, plural(R.plurals.pl_entries, services.size), services.sumOf { it.cost }.fmt() + " " + v.currency),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    services.forEachIndexed { i, s ->
        val year = yearOfTs(s.timestamp)
        if (i == 0 || yearOfTs(services[i - 1].timestamp) != year) {
            item(key = "sy-$year-$i") {
                Text(
                    year.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp),
                )
            }
        }
        item(key = "s-" + s.id) {
            TimelineEntry(v, s, first = i == 0, last = i == services.lastIndex) { nav.navigate("serviceEdit/${v.id}/${s.id}") }
        }
    }
}

/** Eintrag am Zeitstrahl: Punkt in der Farbe der Kategorie, verbunden mit dem Eintrag davor und danach. */
@Composable
private fun TimelineEntry(v: Vehicle, s: ServiceEntry, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val dot = categoryColor(s.category) ?: MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Canvas(Modifier.width(28.dp).fillMaxHeight()) {
            val center = Offset(size.width / 2f, 26.dp.toPx())
            if (!first) drawLine(line, center.copy(y = -12.dp.toPx()), center, strokeWidth = 2.dp.toPx())
            if (!last) drawLine(line, center, center.copy(y = size.height + 12.dp.toPx()), strokeWidth = 2.dp.toPx())
            drawCircle(dot, radius = 6.dp.toPx(), center = center)
        }
        Spacer(Modifier.width(4.dp))
        ServiceCard(v, s, Modifier.weight(1f), onClick)
    }
}
