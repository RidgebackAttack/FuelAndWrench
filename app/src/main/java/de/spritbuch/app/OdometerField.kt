package de.spritbuch.app

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputComponent
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** OBD-Wert (km) in der Einheit des Fahrzeugs als Text. */
internal fun Int.toKmOf(v: Vehicle?): String = toUnitOf(v).dist(Units.dist(v))

/** Während der Fahrt per OBD gelesener Stand (nur auf diesem Gerät), in der Einheit des Fahrzeugs; 0 = keiner. */
fun obdOdometer(ctx: Context, v: Vehicle): Int = ObdPrefs.lastKm(ctx, v.id).takeIf { it > 0 }?.toUnitOf(v) ?: 0

/** km in die Entfernungseinheit des Fahrzeugs umrechnen. */
fun Int.toKm(v: Vehicle?): Int = (this * Units.distFactorToKm(v?.distanceUnit ?: "km")).roundToInt()
fun Int.toUnitOf(v: Vehicle?): Int = (this / Units.distFactorToKm(v?.distanceUnit ?: "km")).roundToInt()

/**
 * Kilometerfeld: Bei neuen Einträgen trägt es den zuletzt bekannten Stand und mit OBD den Stand vom Fahrzeug ein,
 * solange man das Feld noch nicht selbst geändert hat. „Neu lesen“ fragt bei eingeschalteter Zündung frisch ab.
 */
@Composable
fun ObdOdometerField(v: Vehicle?, isNew: Boolean, loaded: Boolean, value: String, onChange: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = v?.id ?: ""
    val ready = id.isNotEmpty() && ObdPrefs.ready(ctx, id)
    var touched by rememberSaveable(id) { mutableStateOf(false) }
    var obd by rememberSaveable(id, stateSaver = ReadingSaver) { mutableStateOf(OdoReading()) }
    var known by rememberSaveable(id, stateSaver = ReadingSaver) { mutableStateOf(OdoReading()) }
    var reading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    // Aktueller Feldinhalt auch für die Lese-Coroutine sichtbar (z. B. nach Eingabe im Beleg-Dialog)
    val current by rememberUpdatedState(value)
    fun apply(km: Int, at: Long, force: Boolean, before: String) {
        // Nur eintragen, wenn seit Beginn des Lesens niemand etwas eingegeben hat (der zuletzt bekannte Stand zählt nicht)
        if (!force && (touched || (current != before && current != known.text))) return
        obd = OdoReading(km.toUnitOf(v).toString(), at)
        onChange(obd.text)
    }
    fun readNow(force: Boolean) {
        if (reading) return
        reading = true; failed = false
        val before = current
        scope.launch {
            val km = ObdReader.read(ctx, id)
            reading = false
            if (km != null) apply(km, System.currentTimeMillis(), force, before) else failed = true
        }
    }
    LaunchedEffect(id, ready, loaded) {
        if (!isNew || !ready || !loaded || obd.text.isNotEmpty()) return@LaunchedEffect
        val at = ObdPrefs.lastAt(ctx, id)
        // Frisch gelesen (z. B. während der Fahrt): sofort eintragen, sonst beim Fahrzeug nachfragen
        if (System.currentTimeMillis() - at < FRESH_MS) apply(ObdPrefs.lastKm(ctx, id), at, false, current) else readNow(false)
    }
    // Zuletzt bekannter Stand, auch vom anderen Gerät (Navi am Motorrad, Headunit im Auto – getankt wird mit dem Handy).
    // Kommt während der Eingabe per Abgleich ein neuerer an, rückt er nach, solange niemand das Feld geändert hat.
    LaunchedEffect(id, loaded) {
        if (!isNew || !loaded || id.isEmpty()) return@LaunchedEffect
        ctx.repo.db.vehicles().observe(id).collect {
            val k = ctx.repo.knownOdometer(id) ?: return@collect
            if (touched || (current.isNotBlank() && current != known.text)) return@collect
            known = OdoReading(k.km.toString(), k.at, k.old)
            if (current != known.text) onChange(known.text)
        }
    }

    NumberField(str(R.string.odometer), value, { touched = true; onChange(it) }, suffix = Units.dist(v), decimal = false)
    if (known.isShown(value) && !obd.isShown(value)) Text(
        str(R.string.odo_known, if (known.old) known.at.dateTime() else ago(known.at)), style = MaterialTheme.typography.bodySmall,
        color = if (known.old) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (ready) ObdLine(obd.takeIf { it.isShown(value) }, reading, failed) { readNow(true) }
}

/** Vorgeschlagener Stand mit Zeitpunkt; [old] = schon länger her. */
private data class OdoReading(val text: String = "", val at: Long = 0L, val old: Boolean = false) {
    /** Steht dieser Stand gerade im Feld? */
    fun isShown(value: String) = text.isNotEmpty() && text == value
}

private val ReadingSaver = listSaver<OdoReading, Any>({ listOf(it.text, it.at, it.old) }, { (text, at, old) -> OdoReading(text as String, at as Long, old as Boolean) })

/** Zeile unter dem Feld: Herkunft vom Fahrzeug, Zustand der Lesung, „Neu lesen“. [shown]: gelesener Stand, wenn er im Feld steht. */
@Composable
private fun ObdLine(shown: OdoReading?, reading: Boolean, failed: Boolean, onRead: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shown != null) AssistChip(
            onClick = {}, label = { Text("OBD") },
            leadingIcon = { Icon(Icons.Default.SettingsInputComponent, contentDescription = null, modifier = Modifier.size(16.dp)) },
            colors = AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                leadingIconContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
        )
        val info = when {
            reading -> str(R.string.obd_reading)
            failed -> str(R.string.obd_read_failed)
            shown != null -> str(R.string.obd_read_ago, ago(shown.at))
            else -> ""
        }
        Text(info, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (!reading) Text(
            str(R.string.obd_read_again), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable(onClick = onRead).padding(vertical = 8.dp),
        )
    }
}

private const val FRESH_MS = 30 * 60_000L

private fun ago(at: Long): String {
    val min = ((System.currentTimeMillis() - at) / 60_000L).toInt()
    return if (min < 1) str(R.string.obd_just_now) else str(R.string.obd_minutes, min)
}
