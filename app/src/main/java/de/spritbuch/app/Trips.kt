package de.spritbuch.app

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reiter der Fahrzeugseite; in den Einstellungen einzeln ausblendbar (außer der Übersicht). */
object Tabs {
    const val OVERVIEW = "overview"
    const val REFUELS = "refuels"
    const val SERVICE = "service"
    const val COSTS = "costs"
    const val TRIPS = "trips"
    val ALL = listOf(OVERVIEW, REFUELS, SERVICE, COSTS, TRIPS)

    fun title(key: String): String = when (key) {
        REFUELS -> str(R.string.tab_refuels_short)
        SERVICE -> str(R.string.tab_service)
        COSTS -> str(R.string.tab_costs)
        TRIPS -> str(R.string.tab_trips)
        else -> str(R.string.tab_overview)
    }

    fun icon(key: String): ImageVector = when (key) {
        REFUELS -> Icons.Default.LocalGasStation
        SERVICE -> Icons.Default.Build
        COSTS -> Icons.Default.Payments
        TRIPS -> Icons.Default.Route
        else -> Icons.Default.Dashboard
    }
}

private fun monthKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 100 + it.get(Calendar.MONTH) }
fun dayKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
private fun Long.monthLong(): String =
    SimpleDateFormat(DateFormat.getBestDateTimePattern(appLocale(), "LLLLyyyy"), appLocale()).format(Date(this))

/** Fahrten eines Monats (Jahr · 100 + Monat), neueste zuerst; [previous] = zeitlich vorige Fahrt je Kennung. */
/** [gaps]: nicht aufgezeichnete Kilometer vor einer Fahrt, nach deren Kennung. */
data class TripMonth(val month: Int, val trips: List<Trip>, val days: Map<Int, List<Trip>>, val previous: Map<String, Trip>, val gaps: Map<String, TripKm.Gap>)

/** Einmal je Änderung der Fahrten, nicht bei jedem Neuzeichnen der Liste. */
fun tripMonths(trips: List<Trip>): List<TripMonth> {
    val previous = trips.zipWithNext().associate { (t, before) -> t.id to before }
    val gaps = TripKm.gaps(trips).associateBy { it.before.id }
    return trips.groupBy { monthKey(it.startTime) }.map { (month, list) -> TripMonth(month, list, list.groupBy { dayKey(it.startTime) }, previous, gaps) }
}

/**
 * Reiter „Fahrten“: nach Monat und Tag, neueste zuerst; Antippen öffnet Fahrer/Orte zum Bearbeiten. [sel] = ausgewählte Fahrten im Auswahlmodus (null = kein Auswahlmodus); [onSel] setzt die Auswahl,
 * langes Drücken außerhalb des Auswahlmodus startet ihn mit dieser Fahrt.
 */
fun Rows.tripItems(
    v: Vehicle, months: List<TripMonth>, dayView: Boolean = false, sel: Set<String>? = null, onSel: (Set<String>) -> Unit = {},
    onOpenDay: (Int) -> Unit = {}, onOpenMap: (String) -> Unit,
) {
    if (months.isEmpty()) {
        item(key = "trips-empty") { EmptyState(Icons.Default.Route, str(R.string.trips_empty_title), str(R.string.trips_empty_text)) }
        return
    }
    val du = Units.dist(v)
    // Im Auswahlmodus Jahre als eigene Überschrift (zum Auswählen ganzer Jahre)
    var lastYear = -1
    for (m in months) {
        val (month, list) = m
        val year = month / 100
        if (sel != null && year != lastYear) {
            lastYear = year
            val yt = months.filter { it.month / 100 == year }.flatMap { it.trips }
            item(key = "ty-$year") {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SelectBox(yt, sel, onSel)
                    Text(year.toString(), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, yt.size), yt.sumOf { it.distance }.dist(du)),
                        style = MaterialTheme.typography.titleSmall)
                }
            }
        }
        item(key = "tm-$month") {
            Row(Modifier.padding(start = if (sel != null) 0.dp else 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (sel != null) SelectBox(list, sel, onSel)
                Text(
                    list.first().startTime.monthLong(), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                )
                Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, list.size), list.sumOf { it.distance }.dist(du)),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
        if (dayView && sel == null) {
            for ((day, dayTrips) in m.days) {
                item(key = "tdv-$day") {
                    Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                }
                item(key = "day-$day", cell = true) { DayCard(v, dayTrips, onLong = { onSel(dayTrips.map { it.id }.toSet()) }) { onOpenDay(day) } }
            }
            continue
        }
        for ((day, dayTrips) in m.days) {
            item(key = "td-$day") {
                Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            }
            dayTrips.forEach { t ->
                item(key = "t-" + t.id, cell = true) {
                    TripCard(
                        v, t, m.previous[t.id], onOpenMap,
                        selected = sel?.let { t.id in it },
                        onToggle = { sel?.let { s -> onSel(if (t.id in s) s - t.id else s + t.id) } },
                        onLong = { onSel(setOf(t.id)) },
                    )
                }
                if (sel == null) m.gaps[t.id]?.let { g -> item(key = "gap-" + t.id) { GapRow(v, g) } }
            }
        }
    }
}

/** Häkchen für Jahr bzw. Monat: alle, keine oder ein Teil der Fahrten ausgewählt. */
@Composable
private fun SelectBox(list: List<Trip>, sel: Set<String>, onSel: (Set<String>) -> Unit) {
    val ids = list.map { it.id }
    val n = ids.count { it in sel }
    val state = when (n) { 0 -> ToggleableState.Off; ids.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
    TriStateCheckbox(state, onClick = { onSel(if (n == ids.size) sel - ids.toSet() else sel + ids) })
}

/** „41 min · Ø 56 km/h“ – Dauer der Fahrt und Durchschnitt über die Strecke. */
fun durText(m: Long): String =
    if (m >= 60) str(R.string.trip_dur_h, (m / 60).toInt(), (m % 60).toInt()) else str(R.string.trip_dur_min, m.toInt())

/** Mit Pause: „53 min Fahrt · 16 min Pause · Ø 62 km/h“ – der Durchschnitt zählt nur die Fahrzeit. */
fun tripDuration(v: Vehicle?, t: Trip): String {
    val m = t.driveMinutes
    val dur = if (t.pauseMinutes > 0) str(R.string.trip_drive, durText(m)) + " · " + str(R.string.trip_pause, durText(t.pauseMinutes)) else durText(m)
    if (m <= 0 || t.distance <= 0) return dur
    val speed = (t.distance * 60.0 / m).roundToInt()
    return dur + " · " + str(R.string.trip_avg, speed, if (Units.dist(v) == "mi") "mph" else "km/h")
}

@Composable
internal fun TripCard(
    v: Vehicle, t: Trip, prev: Trip?, onOpenMap: (String) -> Unit,
    selected: Boolean? = null, onToggle: () -> Unit = {}, onLong: () -> Unit = {},
) {
    var edit by remember { mutableStateOf(false) }
    val pts = rememberRoute(t)
    val haptic = LocalHapticFeedback.current
    Card(
        modifier = Modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(
            onClick = { if (selected != null) onToggle() else edit = true },
            onLongClick = { if (selected != null) onToggle() else { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong() } },
        ),
        colors = if (selected == true) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer) else CardDefaults.cardColors(),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (selected != null) Checkbox(selected, onCheckedChange = { onToggle() }, modifier = Modifier.align(Alignment.CenterVertically))
            // Mini-Karte: einmal je Fahrt geladen und zwischengespeichert; bis dahin bzw. offline nur die Streckenform
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                if (pts != null) MiniMap(t.id, pts)
                else Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TripLines(t, Units.dist(v))
                Text(
                    listOfNotNull(tripDuration(v, t), t.driver.takeIf { it.isNotBlank() }, if (t.estimated) str(R.string.trip_estimated) else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (edit) TripEditDialog(v, t, prev, pts, onOpenMap = { edit = false; onOpenMap(t.id) }) { edit = false }
}

/** Uhrzeiten, Entfernung und Orte einer Fahrt. */
@Composable
internal fun TripLines(t: Trip, unit: String) {
    Row {
        Text("${t.startTime.time()} – ${t.endTime.time()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text((if (t.estimated) "≈ " else "") + t.distance.dist(unit), fontWeight = FontWeight.SemiBold)
    }
    if (t.startPlace.isNotBlank() || t.endPlace.isNotBlank()) {
        Text("${t.startPlace.ifBlank { "?" }} → ${t.endPlace.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
    }
}

/** Tageskarte in der Liste (Einstellung „Ganzen Tag als eine Fahrt“). */
@Composable
private fun DayCard(v: Vehicle, dayTrips: List<Trip>, onLong: () -> Unit = {}, onOpen: () -> Unit) {
    val ctx = LocalContext.current
    val du = Units.dist(v)
    val key = remember(dayTrips) { "day-" + dayTrips.joinToString("") { it.id.take(6) + it.updatedAt }.hashCode().toUInt().toString(16) }
    val g by produceState<TripGroup?>(null, dayTrips) {
        value = withContext(Dispatchers.IO) {
            TripGroup(dayTrips, dayTrips.filter { it.route }.mapNotNull { t -> Route.load(ctx, t.id)?.let { t.id to it } }.toMap())
        }
    }
    val haptic = LocalHapticFeedback.current
    Card(modifier = Modifier.fillMaxWidth().clip(CardDefaults.shape).combinedClickable(
        onClick = onOpen,
        onLongClick = { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onLong() },
    )) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center,
            ) {
                val pts = g?.let { gr -> gr.ordered.mapNotNull { gr.routes[it.id] }.flatten() }
                if (pts != null && pts.size >= 2) MiniMap(key, pts)
                else Icon(Icons.Default.Route, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val sorted = dayTrips.sortedBy { it.startTime }
                Row {
                    Text("${sorted.first().startTime.time()} – ${sorted.last().endTime.time()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    Text(dayTrips.sumOf { it.distance }.dist(du), fontWeight = FontWeight.SemiBold)
                }
                g?.let { gr ->
                    val from = gr.ordered.first().startPlace
                    val to = gr.ordered.last().endPlace
                    if (from.isNotBlank() || to.isNotBlank()) Text("${from.ifBlank { "?" }} → ${to.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOfNotNull(
                            plural(R.plurals.pl_trips, dayTrips.size),
                            str(R.string.trip_drive, durText(gr.driveMinutes)),
                            gr.pauseMinutes.takeIf { it > 0 }?.let { str(R.string.trip_pause, durText(it)) },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
