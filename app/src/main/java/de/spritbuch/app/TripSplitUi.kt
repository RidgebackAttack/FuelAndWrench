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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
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

/** Gewählte Trennstelle: eine Pause, die dabei herausfällt, oder eine andere Stelle der Strecke; dazu der Ort dort. */
@Stable
internal class SplitChoice(val split: TripSplit) {
    /** null = andere Stelle, siehe [spot] */
    var pause by mutableStateOf(split.longestPause)
    var spot by mutableLongStateOf((split.range.first + split.range.last) / 2)
    /** Gefundene Adresse; gilt, solange nichts eingetippt ist. */
    var found by mutableStateOf("")
    private var typed by mutableStateOf<String?>(null)
    var place: String
        get() = typed ?: found
        set(v) { typed = v }
    val parts by derivedStateOf { split.at(pause?.from?.t ?: spot, place.trim()) }
}

/** Fahrt in zwei aufteilen. */
@Composable
internal fun TripSplitDialog(v: Vehicle, split: TripSplit, onCancel: () -> Unit, onSplit: (TripSplit.Parts) -> Unit) {
    val choice = remember(split) { SplitChoice(split) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(str(R.string.trip_split)) },
        text = { SplitFields(v, choice) },
        confirmButton = { TextButton(onClick = { onSplit(choice.parts) }) { Text(str(R.string.trip_split_do)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(str(R.string.cancel)) } },
    )
}

/** Karte, Auswahl der Stelle und die beiden Fahrten, die dabei entstehen. */
@Composable
internal fun SplitFields(v: Vehicle, c: SplitChoice) {
    val ctx = LocalContext.current
    val (first, second, rest) = c.parts
    val stop = first.track.last()
    LaunchedEffect(stop.t) {
        c.found = ""
        delay(LOOKUP_DELAY_MS)
        c.found = LocationHelper.address(ctx, stop.lat, stop.lon).orEmpty()
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SplitMap(first.track, second.track, Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(8.dp)))
        if (c.split.pauses.isNotEmpty()) PauseChips(c.split.pauses, c.pause) { c.pause = it }
        if (c.pause == null) SpotSlider(c.split.range, c.spot) { c.spot = it }
        PartLines(v, first, SPLIT_COLORS[0])
        if (rest != null) Note(str(R.string.trip_split_out, rest.length()))
        PartLines(v, second, SPLIT_COLORS[1])
        OutlinedTextField(c.place, { c.place = it }, label = { Text(str(R.string.trip_split_place)) }, modifier = Modifier.fillMaxWidth())
    }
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
