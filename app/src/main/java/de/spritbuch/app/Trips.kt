package de.spritbuch.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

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
private fun dayKey(t: Long): Int = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
private fun Long.monthLong(): String =
    SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(appLocale(), "LLLLyyyy"), appLocale()).format(Date(this))

/** Reiter „Fahrten“: nach Monat und Tag, neueste zuerst; Antippen öffnet Fahrer/Orte zum Bearbeiten. */
fun LazyListScope.tripItems(v: Vehicle, trips: List<Trip>) {
    if (trips.isEmpty()) {
        item(key = "trips-empty") { EmptyState(Icons.Default.Route, str(R.string.trips_empty_title), str(R.string.trips_empty_text)) }
        return
    }
    val du = Units.dist(v)
    trips.groupBy { monthKey(it.startTime) }.forEach { (month, list) ->
        item(key = "tm-$month") {
            Row(Modifier.padding(start = 4.dp, top = 8.dp)) {
                Text(
                    list.first().startTime.monthLong(), style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f),
                )
                Text(str(R.string.trips_month_sum, plural(R.plurals.pl_trips, list.size), list.sumOf { it.distance }.dist(du)),
                    style = MaterialTheme.typography.titleSmall)
            }
        }
        list.groupBy { dayKey(it.startTime) }.forEach { (day, dayTrips) ->
            item(key = "td-$day") {
                Text(dayTrips.first().startTime.dayDate(), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp))
            }
            dayTrips.forEach { t -> item(key = "t-" + t.id) { TripCard(v, t) } }
        }
    }
}

@Composable
private fun TripCard(v: Vehicle, t: Trip) {
    var edit by remember { mutableStateOf(false) }
    val du = Units.dist(v)
    Card(onClick = { edit = true }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row {
                Text("${t.startTime.time()} – ${t.endTime.time()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(t.distance.dist(du), fontWeight = FontWeight.SemiBold)
            }
            if (t.startPlace.isNotBlank() || t.endPlace.isNotBlank()) {
                Text("${t.startPlace.ifBlank { "?" }} → ${t.endPlace.ifBlank { "?" }}", style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                listOfNotNull(
                    "${String.format(appLocale(), "%,d", t.startKm)} → ${t.endKm.dist(du)}",
                    t.driver.takeIf { it.isNotBlank() }?.let { str(R.string.trip_driver_is, it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (edit) TripEditDialog(t) { edit = false }
}

/** Fahrer und Orte nachtragen oder korrigieren; Fahrt löschen. */
@Composable
private fun TripEditDialog(t: Trip, onClose: () -> Unit) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var driver by remember { mutableStateOf(t.driver) }
    var from by remember { mutableStateOf(t.startPlace) }
    var to by remember { mutableStateOf(t.endPlace) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${t.startTime.dayDate()}, ${t.startTime.time()} – ${t.endTime.time()}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, modifier = Modifier.fillMaxWidth())
                if (confirmDelete) Text(str(R.string.trip_delete_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { repo.saveTrip(t.copy(driver = driver.trim(), startPlace = from.trim(), endPlace = to.trim())) }
                onClose()
            }) { Text(str(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = {
                if (!confirmDelete) confirmDelete = true
                else { scope.launch { repo.deleteTrip(t.id) }; onClose() }
            }) { Text(str(R.string.delete), color = MaterialTheme.colorScheme.error) }
        },
    )
}
