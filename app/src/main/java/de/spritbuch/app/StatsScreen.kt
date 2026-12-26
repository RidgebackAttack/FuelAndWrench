package de.spritbuch.app

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import java.text.SimpleDateFormat
import java.util.Calendar
import kotlinx.coroutines.launch

/** Auswertung eines Fahrzeugs: Kosten, Verbrauch, Preise und Vergleiche. */
@Composable
fun StatsScreen(nav: NavController, vehicleId: String) {
    val repo = LocalContext.current.repo
    val vehicle by repo.vehicle(vehicleId).collectAsStateWithLifecycle(null)
    val refuels by repo.refuels(vehicleId).collectAsStateWithLifecycle(null)
    val services by repo.services(vehicleId).collectAsStateWithLifecycle(null)
    val expenses by repo.expenses(vehicleId).collectAsStateWithLifecycle(null)
    val range by ChartRange.state.collectAsStateWithLifecycle()
    // Erst rechnen, wenn alles geladen ist – sonst stünden kurz falsche Summen da
    val data = remember(vehicle, refuels, services, expenses) {
        StatsData(vehicle ?: return@remember null, refuels ?: return@remember null, services ?: return@remember null, expenses ?: return@remember null)
    }

    Scaffold(topBar = { StatsTopBar(nav, vehicle) }) { pad ->
        if (data == null) return@Scaffold
        LazyColumn(
            modifier = Modifier.padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            costs(data)
            // Zeitraum für Verbrauchs- und Preisverläufe (derselbe wie in der Übersicht)
            item { ChartRangeChips() }
            trends(data, range)
            comparisons(data)
            oil(data)
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatsTopBar(nav: NavController, vehicle: Vehicle?) = TopAppBar(
    title = { Text(str(R.string.stats_title, vehicle?.name ?: "")) },
    navigationIcon = { BackButton(nav) },
    actions = { vehicle?.let { ShareMenu(it) } },
)

/** Teilen: Fahrzeugakte als PDF oder Rohdaten als CSV. */
@Composable
private fun ShareMenu(v: Vehicle) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.Share, contentDescription = str(R.string.share)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(str(R.string.dossier_menu)) },
                onClick = { open = false; scope.launch { runCatching { Dossier.share(ctx, v) } } },
            )
            DropdownMenuItem(
                text = { Text(str(R.string.csv_export)) },
                onClick = { open = false; scope.launch { runCatching { CsvShare.vehicle(ctx, v) } } },
            )
        }
    }
}

// ---- Abschnitte der Liste ----
private fun LazyListScope.costs(d: StatsData) {
    item { MonthsCard(d) }
    item { YearsCard(d) }
    // Hochrechnung fürs laufende Jahr mit Vergleich zum Vorjahr
    item {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        fun row(y: Int) = d.years.find { it.year == y }?.forecast()
        ForecastCard(d.vehicle, row(year) ?: CostForecast.Year(0.0, 0.0, 0.0, 0), row(year - 1), year)
    }
    // Was kostet das Fahrzeug insgesamt – pro km und pro Monat seit dem ersten Eintrag
    item {
        TotalCostCard(d.vehicle, d.years.sumOf { it.fuel }, d.years.sumOf { it.service }, d.years.sumOf { it.other }, d.years.sumOf { it.distance }, d.firstEntry)
    }
}

/** Verläufe von Verbrauch und Preis; bei Plug-in-Hybriden getrennt für Kraftstoff und Strom. */
private fun LazyListScope.trends(d: StatsData, range: ChartRange) {
    val v = d.vehicle
    val fuel = v.defaultFuelType.takeIf { it != ELECTRIC } ?: "Super E10"
    val consumption = listOf(fuel to d.consumption(false, range), ELECTRIC to d.consumption(true, range))
    val prices = listOf(Units.amount(v, fuel) to d.fuelPrices(range), "kWh" to d.chargePrices(range))
    consumption.filter { it.second.size >= 2 }.forEach { (type, values) ->
        item {
            ConsumptionChart(values, str(R.string.chart_title, plural(R.plurals.pl_full_refuels, values.size)) + " · " + range.label()) { Units.consumption(v, type, it) }
        }
    }
    prices.filter { it.second.size >= 2 }.forEach { (unit, values) ->
        item { ConsumptionChart(values, str(R.string.stats_price_trend, unit)) { "${it.fmt(3)} ${v.currency}" } }
    }
    if ((consumption + prices).all { it.second.size < 2 }) item {
        Text(str(R.string.range_too_few), style = MaterialTheme.typography.bodySmall)
    }
}

/** Ladeorte sowie Verbrauch nach Reifen, Strecke und Fahrweise. */
private fun LazyListScope.comparisons(d: StatsData) {
    if (d.chargeShares.size >= 2) item {
        StatsCard(R.string.stats_charge_share) {
            d.chargeShares.forEach {
                DetailRow(lbl(it.location).ifBlank { str(R.string.not_specified) }, "${(it.share * 100).fmt(0)} % · ${it.price.fmt(2)} ${d.vehicle.currency}/kWh")
            }
        }
    }
    listOf(
        R.string.stats_by_tires to d.byTires, R.string.stats_by_route to d.byRoute, R.string.stats_by_style to d.byStyle,
    ).filter { it.second.size >= 2 }.forEach { (title, groups) -> item { GroupCard(d.vehicle, title, groups) } }
}

private fun LazyListScope.oil(d: StatsData) {
    val v = d.vehicle
    if (d.oilYears.isNotEmpty()) item {
        StatsCard(R.string.oil_stats_title) {
            d.oilYears.forEach { y ->
                DetailRow("${y.year} · ${y.amount.fmt(2)} ${OilStats.unit(v)} (${y.count}×)", y.per1000?.let { OilStats.rateText(v, it) } ?: "–")
            }
        }
    }
    val rates = d.oilYears.reversed().mapNotNull { it.per1000 }
    if (rates.size >= 2) item { ConsumptionChart(rates, str(R.string.oil_chart_title)) { OilStats.rateText(v, it) } }
}

// ---- Karten ----
@Composable
private fun StatsCard(@StringRes title: Int, spacing: Dp = 6.dp, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(spacing)) {
            Text(str(title), style = MaterialTheme.typography.titleSmall)
            content()
        }
    }
}

/** Eine Zeile „Bezeichnung … Wert“ in einer Karte. */
@Composable
private fun DetailRow(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

/** Kosten der letzten zwölf Monate als gestapelte Balken. */
@Composable
private fun MonthsCard(d: StatsData) = StatsCard(R.string.stats_months, spacing = 8.dp) {
    val months = d.months
    // Feste, klar unterscheidbare Farben (die Theme-Farben liegen je nach Farbschema zu dicht beieinander)
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val fuelColor = if (dark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val serviceColor = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val otherColor = if (dark) Color(0xFF34D399) else Color(0xFF059669)
    val max = months.maxOf { it.total }.takeIf { it > 0 } ?: 1.0
    Canvas(Modifier.fillMaxWidth().height(140.dp)) {
        val slot = size.width / months.size
        val bw = slot * 0.62f
        months.forEachIndexed { i, m ->
            var top = size.height
            val x = i * slot + (slot - bw) / 2
            for ((value, color) in listOf(m.fuel to fuelColor, m.service to serviceColor, m.other to otherColor)) {
                if (value <= 0) continue
                val h = (value / max * size.height).toFloat()
                top -= h
                // kleiner Abstand zwischen den Segmenten
                val gap = if (h > 4f) 1.5f else 0f
                drawRect(color, Offset(x, top + gap), Size(bw, h - gap))
            }
        }
    }
    Row(Modifier.fillMaxWidth()) {
        months.forEach { Text(it.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f), maxLines = 1) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Legend(fuelColor, str(R.string.legend_fuel) + " " + months.sumOf { it.fuel }.fmt(0))
        Legend(serviceColor, str(R.string.tab_service) + " " + months.sumOf { it.service }.fmt(0))
        Legend(otherColor, str(R.string.legend_other) + " " + months.sumOf { it.other }.fmt(0))
    }
    Text(str(R.string.stats_12m_total, "${months.sumOf { it.total }.fmt(0)} ${d.vehicle.currency}"), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelSmall)
    }
}

/** Kosten je Jahr; antippen klappt die Einzelheiten auf. */
@Composable
private fun YearsCard(d: StatsData) = StatsCard(R.string.stats_years) {
    var openYears by remember { mutableStateOf(setOf<Int>()) }
    if (d.years.isEmpty()) Text("–") else Text(str(R.string.stats_tap_details), style = MaterialTheme.typography.bodySmall)
    d.years.forEachIndexed { i, y ->
        if (i > 0) HorizontalDivider()
        val open = y.year in openYears
        YearSummary(d.vehicle, y, open) { openYears = if (open) openYears - y.year else openYears + y.year }
        AnimatedVisibility(open) { YearDetails(d, y) }
    }
}

@Composable
private fun YearSummary(v: Vehicle, y: YearRow, open: Boolean, onClick: () -> Unit) {
    val cur = v.currency
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(y.year.toString(), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("${y.total.fmt(0)} $cur", fontWeight = FontWeight.SemiBold)
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
        val parts = listOfNotNull(
            str(R.string.legend_fuel) + " " + y.fuel.fmt(0),
            str(R.string.tab_service) + " " + y.service.fmt(0),
            if (y.other > 0) str(R.string.legend_other) + " " + y.other.fmt(0) else null,
        )
        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
        if (y.distance > 0) {
            val du = v.distanceUnit
            val per100 = str(R.string.stat_total_per100, du) + ": " + (y.total / y.distance * 100).fmt() + " " + cur
            Text(y.distance.dist(du) + " · " + per100, style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Verbrauch je Gruppe mit Abstand zur sparsamsten. */
@Composable
private fun GroupCard(v: Vehicle, @StringRes title: Int, groups: List<GroupAverage>) = StatsCard(title) {
    groups.forEach { g ->
        DetailRow("${lbl(g.key)} (${g.count}×)", Units.consumption(v, v.defaultFuelType, g.average))
        val diff = (g.average / groups.first().average - 1) * 100
        if (diff > 0.5) Text("+${diff.fmt(1)} %", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

// ---- Aufgeklapptes Jahr ----
/** Eine Zeile „Bezeichnung … Wert“ in den Jahresdetails. */
@Composable
private fun DetailLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Kennzahlen, Monate, Service-Einträge und sonstige Kosten nach Kategorie. */
@Composable
private fun YearDetails(d: StatsData, y: YearRow) {
    val cur = d.vehicle.currency
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        YearFigures(d, y)
        YearMonths(d, y)
        if (y.services.isNotEmpty()) {
            YearHeading(R.string.tab_service)
            y.services.sortedBy { it.timestamp }.forEach { DetailLine("${it.timestamp.date()} · ${it.title}", "${it.cost.fmt(2)} $cur") }
        }
        if (y.expenses.isNotEmpty()) {
            YearHeading(R.string.stats_other_by_category)
            y.expenses.groupBy { it.category }.map { (k, l) -> k to l.sumOf { it.amount } }.sortedByDescending { it.second }
                .forEach { (k, sum) -> DetailLine(lbl(k).ifBlank { str(R.string.legend_other) }, "${sum.fmt(2)} $cur") }
        }
    }
}

@Composable
private fun YearHeading(@StringRes title: Int) {
    Spacer(Modifier.height(6.dp))
    Text(str(title), style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun YearFigures(d: StatsData, y: YearRow) {
    val v = d.vehicle
    val cur = v.currency
    val ev = v.defaultFuelType == ELECTRIC
    val unit = Units.amount(v, v.defaultFuelType)
    val main = y.refuels.filter { it.isCharge == ev }
    val priced = main.filter { it.amount > 0 && it.totalPrice > 0 }
    val per = main.mapNotNull { d.stats.perRefuel[it.id] }
    val today = Calendar.getInstance()
    val months = if (y.year == today.get(Calendar.YEAR)) today.get(Calendar.MONTH) + 1 else 12

    if (y.distance > 0) DetailLine(str(R.string.stat_year_distance), y.distance.dist(v.distanceUnit))
    DetailLine(str(R.string.stat_refuel_count), y.refuels.size.toString())
    if (main.isNotEmpty()) DetailLine(str(if (ev) R.string.stat_total_charged else R.string.stat_total_amount), "${main.sumOf { it.amount }.fmt(1)} $unit")
    if (per.isNotEmpty()) DetailLine(str(R.string.stat_avg), Units.consumption(v, v.defaultFuelType, per.average()))
    if (priced.isNotEmpty()) {
        fun price(r: Refuel) = "${r.pricePerUnit.fmt(3)} $cur · ${r.timestamp.date()}"
        DetailLine(str(R.string.stat_price_avg, unit), "${(priced.sumOf { it.totalPrice } / priced.sumOf { it.amount }).fmt(3)} $cur")
        DetailLine(str(R.string.stat_price_min), price(priced.minBy { it.pricePerUnit }))
        DetailLine(str(R.string.stat_price_max), price(priced.maxBy { it.pricePerUnit }))
    }
    DetailLine(str(R.string.stat_cost_month), "${(y.total / months).fmt(0)} $cur")
}

/** Monate mit Einträgen als Tabelle: Strecke, Menge, Kosten und Verbrauch. */
@Composable
private fun YearMonths(d: StatsData, y: YearRow) {
    val v = d.vehicle
    val ev = v.defaultFuelType == ELECTRIC
    val format = SimpleDateFormat("MMMM", appLocale())
    val rows = (0..11).mapNotNull { m ->
        fun inMonth(ts: Long) = StatsData.calendar(ts).get(Calendar.MONTH) == m
        val r = y.refuels.filter { inMonth(it.timestamp) }
        val cost = r.sumOf { it.totalPrice } + y.services.filter { inMonth(it.timestamp) }.sumOf { it.cost } +
            y.expenses.filter { inMonth(it.timestamp) }.sumOf { it.amount }
        if (r.isEmpty() && cost == 0.0) return@mapNotNull null
        val main = r.filter { it.isCharge == ev }
        val per = main.mapNotNull { d.stats.perRefuel[it.id] }
        listOf(
            format.format(StatsData.startOfMonth(y.year, m)),
            r.sumOf { d.distances[it.id] ?: 0 }.takeIf { it > 0 }?.toString() ?: "–",
            main.sumOf { it.amount }.takeIf { it > 0 }?.fmt(0) ?: "–",
            cost.fmt(0),
            if (per.isNotEmpty()) Units.consumption(v, v.defaultFuelType, per.average()).substringBefore(' ') else "–",
        )
    }
    if (rows.isEmpty()) return
    YearHeading(R.string.stats_by_month)
    val header = listOf(
        str(R.string.col_month), "${str(R.string.col_distance)} (${v.distanceUnit})", "${str(R.string.col_amount)} (${Units.amount(v, v.defaultFuelType)})",
        "${str(R.string.col_cost)} (${v.currency})", str(R.string.col_consumption),
    )
    TableRow(header, MaterialTheme.typography.labelSmall, maxLines = 2)
    rows.forEach { TableRow(it, MaterialTheme.typography.bodySmall, maxLines = 1) }
}

@Composable
private fun TableRow(cells: List<String>, style: TextStyle, maxLines: Int) {
    val weights = listOf(1.6f, 1f, 1f, 1f, 0.9f)
    Row(Modifier.fillMaxWidth()) {
        cells.forEachIndexed { i, c -> Text(c, style = style, modifier = Modifier.weight(weights[i]), maxLines = maxLines) }
    }
}
