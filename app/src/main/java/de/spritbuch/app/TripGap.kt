package de.spritbuch.app

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Calendar
import kotlinx.coroutines.launch

/** Zwischen zwei Fahrten fehlen Kilometer: unauffälliger Hinweis, antippen trägt die Fahrt nach. */
@Composable
fun GapRow(v: Vehicle, gap: TripKm.Gap) {
    var add by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { add = true }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        Text(str(R.string.trip_gap, gap.distance.dist(Units.dist(v))), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f))
        Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(str(R.string.trip_gap_add), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    if (add) GapDialog(v, gap) { add = false }
}

@Composable
private fun GapDialog(v: Vehicle, gap: TripKm.Gap, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var start by remember { mutableLongStateOf(gap.after.endTime) }
    var end by remember { mutableLongStateOf(gap.before.startTime) }
    var from by remember { mutableStateOf(gap.after.endPlace) }
    var to by remember { mutableStateOf(gap.before.startPlace) }
    var driver by remember { mutableStateOf(Prefs(ctx).tripDriver) }
    @Composable fun time(label: String, at: Long, set: (Long) -> Unit) = Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pickDateTime(ctx, at, set) }.padding(vertical = 8.dp),
    ) {
        Text(label, Modifier.weight(1f))
        Text(at.dateTime(), color = MaterialTheme.colorScheme.primary)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(str(R.string.trip_gap_title, gap.distance.dist(Units.dist(v)))) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(str(R.string.trip_gap_info, gap.after.endTime.dateTime(), gap.before.startTime.dateTime()), style = MaterialTheme.typography.bodyMedium)
                time(str(R.string.trip_gap_from), start) { start = it }
                time(str(R.string.trip_gap_to), end) { end = it }
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = end > start, onClick = {
                val t = Trip(
                    vehicleId = v.id, startTime = start, endTime = end, startKm = gap.after.endKm, endKm = gap.before.startKm,
                    startPlace = from.trim(), endPlace = to.trim(), driver = driver.trim(),
                )
                scope.launch { ctx.repo.saveTrip(t); onClose() }
            }) { Text(str(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(str(R.string.cancel)) } },
    )
}

/** Erst den Tag, dann die Uhrzeit wählen. */
private fun pickDateTime(ctx: Context, at: Long, set: (Long) -> Unit) {
    val c = Calendar.getInstance().apply { timeInMillis = at }
    DatePickerDialog(ctx, { _, y, m, d ->
        c.set(y, m, d)
        TimePickerDialog(ctx, { _, h, min -> c.set(Calendar.HOUR_OF_DAY, h); c.set(Calendar.MINUTE, min); set(c.timeInMillis) }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(ctx)).show()
    }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
}
