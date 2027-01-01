package de.spritbuch.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** „Pause 11:25 – 12:00“ */
internal fun TripSplit.Rest.text() = str(R.string.trip_split_pause, from.t.time(), to.t.time())

/** Fahrt in zwei aufteilen: an einer Pause, die dabei herausfällt, oder an einer anderen Stelle der Strecke. */
@Composable
internal fun TripSplitDialog(v: Vehicle, split: TripSplit, onCancel: () -> Unit, onSplit: (TripSplit.Parts) -> Unit) {
    val ctx = LocalContext.current
    var pause by remember { mutableStateOf(split.longestPause) } // null = andere Stelle
    var spot by remember { mutableLongStateOf((split.range.first + split.range.last) / 2) }
    var found by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf<String?>(null) }
    val place = typed ?: found
    val parts = remember(pause, spot, place) { split.at(pause?.from?.t ?: spot, place.trim()) }
    val stop = parts.first.track.last()
    LaunchedEffect(stop.t) {
        found = ""
        delay(LOOKUP_DELAY_MS)
        found = LocationHelper.address(ctx, stop.lat, stop.lon).orEmpty()
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(str(R.string.trip_split)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SplitMap(parts.first.track, parts.second.track, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp)))
                if (split.pauses.isNotEmpty()) PauseChips(split.pauses, pause) { pause = it }
                if (pause == null) SpotSlider(split.range, spot) { spot = it }
                PartLines(v, parts.first, SPLIT_COLORS[0])
                parts.rest?.let { Note(str(R.string.trip_split_out, it.length())) }
                PartLines(v, parts.second, SPLIT_COLORS[1])
                OutlinedTextField(place, { typed = it }, label = { Text(str(R.string.trip_split_place)) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onSplit(parts) }) { Text(str(R.string.trip_split_do)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(str(R.string.cancel)) } },
    )
}

/** Adresse erst suchen, wenn die Stelle beim Schieben feststeht. */
private const val LOOKUP_DELAY_MS = 500L

private fun TripSplit.Rest.length() =
    if (isPause) str(R.string.trip_pause, durText(ms / 60_000)) else str(R.string.speed_stop, RouteSpeed.duration(ms))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PauseChips(pauses: List<TripSplit.Rest>, selected: TripSplit.Rest?, onSelect: (TripSplit.Rest?) -> Unit) = Column {
    Text(str(R.string.trip_split_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in pauses + null) FilterChip(p == selected, onClick = { onSelect(p) }, label = { Text(p?.text() ?: str(R.string.trip_split_other)) })
    }
}

/** Zeitpunkt [at] innerhalb von [range], in ganzen Sekunden ab dem Anfang. */
@Composable
private fun SpotSlider(range: LongRange, at: Long, onChange: (Long) -> Unit) = Column {
    Row {
        Text(str(R.string.trip_split_spot), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(at.time(), style = MaterialTheme.typography.labelLarge)
    }
    Slider((at - range.first) / 1000f, { onChange(range.first + it.toLong() * 1000) }, valueRange = 0f..(range.last - range.first) / 1000f)
}

@Composable
private fun PartLines(v: Vehicle, part: TripSplit.Part, color: Color) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.padding(top = 5.dp).size(DOT).background(color, CircleShape))
    Column {
        TripLines(part.trip, Units.dist(v))
        if (part.pauseMs > 0) Text(
            str(R.string.trip_split_kept, str(R.string.trip_pause, durText(part.pauseMs / 60_000))),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val DOT = 10.dp

/** Zwischen den beiden Fahrten, bündig mit ihrem Text. */
@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = DOT + 10.dp))
