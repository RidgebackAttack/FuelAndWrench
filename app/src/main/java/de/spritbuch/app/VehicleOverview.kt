package de.spritbuch.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlin.math.abs
import kotlinx.coroutines.launch

/** Was sich aus der Übersicht heraus auslösen lässt. */
class OverviewActions(val editOdometer: () -> Unit, val complete: (Reminder) -> Unit, val openTab: (String) -> Unit)

/** Bild und Hinweise, im Querformat links. */
fun Rows.overviewHead(nav: NavController, d: DetailData) {
    val v = d.v
    if (v.archived) item {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Text(str(R.string.vehicle_archived_banner), modifier = Modifier.padding(12.dp))
        }
    }
    Registration.describe(v)?.let { text ->
        item(key = "registration") {
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // Auffälligkeiten in den Betankungen (z. B. Tippfehler beim Kilometerstand)
    item(key = "checks") {
        val ctx = LocalContext.current
        val n = remember(v, d.refuels) { DataCheck.open(ctx, v, d.refuels).size }
        if (n > 0) Card(
            onClick = { nav.navigate("checks") },
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        ) {
            Text(plural(R.plurals.pl_check_issues, n), modifier = Modifier.padding(12.dp))
        }
    }
    item(key = "hero") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            VehicleHero(v) {
                Column {
                    if (v.plate.isNotBlank()) Text(v.plate, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.Bold)
                    val parts = listOfNotNull(
                        lbl(v.defaultFuelType).takeIf { it.isNotBlank() },
                        if (d.refuels.isNotEmpty()) plural(R.plurals.pl_refuels, d.refuels.size) else null,
                        if (d.services.isNotEmpty()) plural(R.plurals.pl_services, d.services.size) else null,
                    )
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
                }
            }
            LiveTileButton(v)
        }
    }
    item(key = "tire-season") { TireSeasonBanner(nav, v, d.services) }
    item(key = "tire-age") { TireAgeWarning(v) }
}

/** Kennzahlen, Verlauf, Erinnerungen und letzte Einträge, danach Steckbrief und Dokumente; im Querformat rechts. */
fun Rows.overviewRest(nav: NavController, d: DetailData, state: DetailState, actions: OverviewActions) {
    val v = d.v
    item(key = "kpi") {
        val otherCost = d.services.sumOf { it.cost } + d.expenses.sumOf { it.amount }
        KpiSection(v, d.stats, otherCost, d.odometer, actions.editOdometer) { KpiDetails(d, otherCost) }
    }
    // Verbrauchsverlauf im gewählten Zeitraum, chronologisch
    val measured = d.refuels.filter { it.isCharge == (v.defaultFuelType == ELECTRIC) && d.stats.perRefuel[it.id] != null }
        .sortedWith(compareBy({ it.odometer }, { it.timestamp }))
    if (measured.size >= 2) item { ConsumptionHistory(v, measured, d.stats) }
    reminderItems(nav, d, state.openReminders, actions.complete)
    if (!v.isElectric) item(key = "oil") { OilCard(v, d.services, d.odometer) }
    d.refuels.firstOrNull()?.let { last ->
        item { SectionTitle(str(R.string.last_refuel)) }
        item(key = "last-refuel") { RefuelCard(v, last, d.stats.perRefuel[last.id], d.stats.avg) { actions.openTab(Tabs.REFUELS) } }
    }
    d.services.firstOrNull()?.let { last ->
        item { SectionTitle(str(R.string.last_service)) }
        item(key = "last-service") { ServiceCard(v, last) { actions.openTab(Tabs.SERVICE) } }
    }
    specItems(nav, v)
    // Fahrzeugschein, Versicherungskarte, aktueller TÜV-Bericht
    documentItems(nav, v, d.services)
}

@Composable
private fun StatLine(label: String, value: String) {
    Row {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

/** Alle Kennzahlen, aufgeklappt unter den Kacheln. */
@Composable
private fun KpiDetails(d: DetailData, otherCost: Double) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val v = d.v
    val stats = d.stats
    val fuel = v.defaultFuelType
    val du = v.distanceUnit
    val cur = v.currency
    StatLine(str(R.string.stat_avg), Units.consumption(v, fuel, stats.avg))
    StatLine(str(R.string.stat_last), Units.consumption(v, fuel, stats.last))
    if (stats.avgElectric != null) StatLine(str(R.string.stat_avg_electric), Units.consumption(v, ELECTRIC, stats.avgElectric))
    stats.batteryAvg?.let { b ->
        StatLine(str(R.string.stat_battery), Units.consumption(v, ELECTRIC, b))
        val grid = if (fuel == ELECTRIC) stats.avg else stats.avgElectric
        if (grid != null && grid > b) StatLine(str(R.string.stat_charge_loss), "≈ ${((grid / b - 1) * 100).fmt(0)} %")
    }
    stats.obcDeviation?.let { StatLine(str(R.string.stat_obc, stats.obcCount), (if (it >= 0) "+" else "−") + (abs(it) * 100).fmt(1) + " %") }
    StatLine(str(R.string.stat_cost_per100, du), stats.costPer100?.let { "${it.fmt()} $cur" } ?: "–")
    StatLine(str(if (v.charges) R.string.stat_energy_cost else R.string.stat_fuel_cost), "${stats.totalCost.fmt()} $cur")
    StatLine(str(R.string.stat_service_cost), "${d.services.sumOf { it.cost }.fmt()} $cur")
    if (d.expenses.isNotEmpty()) StatLine(str(R.string.stat_other_cost), "${d.expenses.sumOf { it.amount }.fmt()} $cur")
    if (stats.distance > 0) StatLine(str(R.string.stat_total_per100, du), "${((stats.totalCost + otherCost) / stats.distance * 100).fmt()} $cur")
    StatLine(str(if (fuel == ELECTRIC) R.string.stat_total_charged else R.string.stat_total_amount), "${stats.totalAmount.fmt(1)} ${Units.amount(v, fuel)}")
    if (fuel != ELECTRIC && stats.totalElectric > 0) StatLine(str(R.string.stat_total_charged), "${stats.totalElectric.fmt(1)} kWh")
    StatLine(str(R.string.stat_distance), stats.distance.dist(du))
    StatLine(str(R.string.odometer), d.odometer.dist(du))
}

@Composable
private fun ConsumptionHistory(v: Vehicle, measured: List<Refuel>, stats: Stats) {
    val range by ChartRange.state.collectAsStateWithLifecycle()
    val values = range.apply(measured) { it.timestamp }.mapNotNull { stats.perRefuel[it.id] }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChartRangeChips()
        if (values.size < 2) Text(str(R.string.range_too_few), style = MaterialTheme.typography.bodySmall)
        else ConsumptionChart(values, str(R.string.chart_title, plural(R.plurals.pl_full_refuels, values.size)) + " · " + range.label()) {
            Units.consumption(v, v.defaultFuelType, it)
        }
    }
}

// ---- Erinnerungen ----
/** Alle Erinnerungen als schmale Zeilen; Antippen klappt eine auf (Details, Erledigt, Bearbeiten), „Alle aufklappen“ alle. */
private fun Rows.reminderItems(nav: NavController, d: DetailData, open: SnapshotStateList<String>, onDone: (Reminder) -> Unit) {
    val route = "reminderEdit/${d.v.id}"
    val reminders = d.reminders.sortedBy { it.state(d.odometer).urgency }
    item(key = "rem-head") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(str(R.string.reminders) + if (reminders.isNotEmpty()) " (${reminders.size})" else "") }
            if (reminders.size > 1) {
                val all = reminders.all { it.id in open }
                TextButton(onClick = { open.clear(); if (!all) open.addAll(reminders.map { it.id }) }) {
                    Text(str(if (all) R.string.collapse_all else R.string.expand_all))
                }
            }
            TextButton(onClick = { nav.navigate("$route/new") }) { Text(str(R.string.plus_new)) }
        }
    }
    if (reminders.isEmpty()) return item { Text(str(R.string.no_reminders), style = MaterialTheme.typography.bodySmall) }
    item(key = "rem-list") {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                reminders.forEachIndexed { i, r ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ReminderRow(
                        r, d.odometer, d.v.distanceUnit, open = r.id in open,
                        onToggle = { if (r.id in open) open.remove(r.id) else open.add(r.id) },
                        onEdit = { nav.navigate("$route/${r.id}") },
                        onDone = {
                            when {
                                // HU erledigt: Eintrag mit Ergebnis und Prüfbericht; Ablaufdatum: neues Datum eintragen
                                r.isHu -> nav.navigate("serviceEdit/${d.v.id}/new-hu")
                                r.byExpiry -> nav.navigate("$route/${r.id}")
                                else -> onDone(r)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Wie weit das Intervall verstrichen ist (0…1), nach km oder Zeit – der höhere Wert zählt. */
private fun reminderProgress(r: Reminder, currentOdo: Int): Float {
    val km = if (r.byKm) (currentOdo - r.lastDoneKm).toFloat() / r.intervalKm else 0f
    val date = r.dueDate?.let { d -> (now() - r.lastDoneDate).toFloat() / (d - r.lastDoneDate).coerceAtLeast(1) } ?: 0f
    return maxOf(km, date).coerceIn(0f, 1f)
}

/** Schmale Erinnerung: Titel, Restzeit · Fälligkeit und dünner Balken; aufgeklappt mit Details und Knöpfen. */
@Composable
private fun ReminderRow(
    r: Reminder, currentOdo: Int, du: String, open: Boolean, onToggle: () -> Unit, onEdit: () -> Unit, onDone: () -> Unit,
) {
    val st = r.state(currentOdo)
    val color = when {
        st.overdue -> MaterialTheme.colorScheme.error
        st.warn -> Color(0xFFEF6C00)
        else -> MaterialTheme.colorScheme.primary
    }
    Column(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(
                ReminderChecker.short(r, st, du), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                color = if (st.overdue || st.warn) color else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LinearProgressIndicator(progress = { reminderProgress(r, currentOdo) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp), color = color)
        if (open) {
            Text(
                ReminderChecker.details(r, st, du), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
            )
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDone) { Text(str(if (r.byExpiry) R.string.renewed else R.string.done)) }
                OutlinedButton(onClick = onEdit) { Text(str(R.string.edit)) }
            }
        }
    }
}

/** Hinweis „Winter-/Sommerreifen aufziehen“ – bis der Radwechsel eingetragen oder als erledigt markiert ist. */
@Composable
private fun TireSeasonBanner(nav: NavController, v: Vehicle, services: List<ServiceEntry>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val sets by ctx.repo.tireSets(v.id).collectAsStateWithLifecycle(emptyList())
    var due by remember { mutableStateOf<TireSeason.Due?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(v.id, v.tireSeasonDone, sets, services, refresh) { due = TireSeason.due(ctx, v) }
    val d = due ?: return
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(TireSeason.text(d), style = MaterialTheme.typography.titleSmall)
            Text(str(R.string.tires_due_info), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { nav.navigate("serviceEdit/${v.id}/new-wheel") }) { Text(str(R.string.wheel_change)) }
                TextButton(onClick = { scope.launch { TireSeason.markDone(ctx, v.id, d); refresh++ } }) { Text(str(R.string.tires_due_done)) }
            }
        }
    }
}
