package de.spritbuch.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * GPX-Import ins Fahrtenbuch (z. B. eine Fahrt, die nur Dawarich kennt): Trackpunkte mit Uhrzeit lesen,
 * an längeren Lücken in einzelne Fahrten teilen, Kilometerstände aus den Nachbarfahrten vorschlagen.
 */
object GpxImport {
    /** Teilstück der Datei, das als eine Fahrt angeboten wird. */
    class Draft(val points: List<GeoPt>) {
        val start get() = points.first().t
        val end get() = points.last().t
        val km: Double by lazy { points.zipWithNext().sumOf { (a, b) -> Route.meters(a, b) } / 1000.0 }
    }

    /** Trackpunkte mit Uhrzeit (trkpt, sonst rtept); Punkte ohne Zeit werden übersprungen. */
    fun parse(text: String): List<GeoPt> {
        val out = ArrayList<GeoPt>()
        val p = android.util.Xml.newPullParser()
        p.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(java.io.StringReader(text))
        var lat = Double.NaN
        var lon = Double.NaN
        var inPt = false
        var inTime = false
        var time = 0L
        while (true) {
            when (p.next()) {
                org.xmlpull.v1.XmlPullParser.END_DOCUMENT -> break
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (local(p.name)) {
                    "trkpt", "rtept" -> {
                        inPt = true; time = 0L
                        lat = p.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: Double.NaN
                        lon = p.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: Double.NaN
                    }
                    "time" -> inTime = inPt
                }
                org.xmlpull.v1.XmlPullParser.TEXT -> if (inTime) time = parseTime(p.text.trim()) ?: 0L
                org.xmlpull.v1.XmlPullParser.END_TAG -> when (local(p.name)) {
                    "time" -> inTime = false
                    "trkpt", "rtept" -> {
                        if (inPt && !lat.isNaN() && !lon.isNaN() && time > 0) out += GeoPt(lat, lon, time)
                        inPt = false
                    }
                }
            }
        }
        return out.sortedBy { it.t }
    }

    private fun local(n: String) = n.substringAfter(':')

    /** ISO 8601 mit „Z“ oder Zeitzonen-Versatz, mit oder ohne Sekundenbruchteile. */
    fun parseTime(s: String): Long? = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()

    /** An Lücken ab [gapMs] teilen; Stücke unter [minKm] (Fußwege, Ausreißer) fallen weg. */
    fun split(points: List<GeoPt>, gapMs: Long, minKm: Double = 1.0): List<Draft> {
        if (points.size < 2) return emptyList()
        val parts = ArrayList<MutableList<GeoPt>>()
        var cur = mutableListOf(points.first())
        for ((a, b) in points.zipWithNext()) {
            if (b.t - a.t >= gapMs) { parts += cur; cur = mutableListOf() }
            cur += b
        }
        parts += cur
        return parts.filter { it.size >= 2 }.map { Draft(it) }.filter { it.km >= minKm }
    }

    /**
     * Kilometerstände vorschlagen: Start = Ende der Fahrt davor, Ende = Beginn der Fahrt danach (wenn das zur
     * GPX-Länge passt), sonst Start + Länge. [dist] in der Einheit des Fahrzeugs.
     */
    /**
     * Vorschlag für Abfahrt/Ankunft. Ohne vorherige Fahrt wird vom nächsten bekannten km-Stand (nächste Fahrt oder
     * aktueller Stand) zurückgerechnet – um [rest] = diese und alle noch folgenden Fahrten der Datei bis dorthin.
     */
    fun suggestKm(trips: List<Trip>, start: Long, end: Long, dist: Int, odometer: Int, rest: Int = dist): Pair<Int, Int> {
        val live = trips.filter { !it.deleted }
        val prev = live.filter { it.endTime <= start }.maxByOrNull { it.endTime }
        val next = live.filter { it.startTime >= end }.minByOrNull { it.startTime }
        val a = prev?.endKm ?: ((next?.startKm ?: odometer) - maxOf(rest, dist))
        val fromNext = next?.startKm?.takeIf { it > a && abs(it - (a + dist)) <= maxOf(3, (dist * 0.15).roundToInt()) }
        return a to (fromNext ?: (a + dist))
    }
}

/** Startet den GPX-Import für das Fahrtenbuch und zeigt je Fahrt einen Bestätigungsdialog. */
@Composable
fun rememberGpxImporter(vehicle: Vehicle?, trips: List<Trip>, currentOdo: Int, snackbar: SnackbarHostState): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var drafts by remember { mutableStateOf<List<GpxImport.Draft>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }
    var saved by remember { mutableIntStateOf(0) }
    // in diesem Import schon gespeicherte Fahrten – die Datenbank-Liste kommt erst verzögert an
    var done by remember { mutableStateOf<List<Trip>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null || vehicle == null) return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: ""
                    // Lücken ab der Pausengrenze trennen Fahrten – mindestens 10 min, damit spärliche Ortung nicht zerteilt
                    val gap = maxOf(Prefs(ctx).tripMergeMin, 10) * 60_000L
                    GpxImport.split(GpxImport.parse(text), gap)
                }
            }
            res.onSuccess {
                if (it.isEmpty()) snackbar.showSnackbar(str(R.string.trip_import_none))
                else { drafts = it; index = 0; saved = 0 }
            }.onFailure { snackbar.showSnackbar(str(R.string.import_failed, it.message ?: "")) }
        }
    }
    val v = vehicle
    val d = drafts.getOrNull(index)
    if (v != null && d != null) {
        fun next() {
            if (index + 1 < drafts.size) index++ else {
                val n = saved
                drafts = emptyList()
                if (n > 0) scope.launch { snackbar.showSnackbar(str(R.string.trip_import_done, plural(R.plurals.pl_trips, n))) }
            }
        }
        val known = remember(trips, done) { trips + done.filter { t -> trips.none { it.id == t.id } } }
        // Strecke dieser und aller folgenden Fahrten der Datei bis zur nächsten bekannten Fahrt
        val rest = remember(known, index, drafts) {
            val nextStart = known.filter { !it.deleted && it.startTime >= d.end }.minOfOrNull { it.startTime } ?: Long.MAX_VALUE
            drafts.drop(index).filter { it.start < nextStart }.sumOf { it.km.roundToInt().toUnitOf(v) }
        }
        GpxTripDialog(v, known, currentOdo, rest, d, index, drafts.size, onSkip = { next() }, onCancel = { drafts = emptyList(); done = emptyList() }) { t ->
            done = done + t
            scope.launch {
                withContext(Dispatchers.IO) {
                    Route.save(ctx, t.id, d.points)
                    ctx.repo.saveTrip(t.copy(route = true))
                }
                saved++
                next()
            }
        }
    }
    return { launcher.launch(arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")) }
}

@Composable
private fun GpxTripDialog(
    v: Vehicle, trips: List<Trip>, currentOdo: Int, rest: Int, d: GpxImport.Draft, index: Int, count: Int,
    onSkip: () -> Unit, onCancel: () -> Unit, onSave: (Trip) -> Unit,
) {
    val ctx = LocalContext.current
    val dist = remember(d) { d.km.roundToInt().toUnitOf(v) }
    val (sa, sb) = remember(d, trips, rest) { GpxImport.suggestKm(trips, d.start, d.end, dist, maxOf(currentOdo, v.manualOdometer), rest) }
    var startKm by remember(d) { mutableStateOf(sa.toString()) }
    var endKm by remember(d) { mutableStateOf(sb.toString()) }
    // Ankunft rechnet mit, solange sie nicht von Hand geändert wurde
    var startTouched by remember(d) { mutableStateOf(false) }
    var endTouched by remember(d) { mutableStateOf(false) }
    // Vorschlag ändert sich (z. B. vorige Fahrt gerade gespeichert) → nicht von Hand geänderte Felder nachziehen
    LaunchedEffect(sa, sb) {
        if (!startTouched) startKm = sa.toString()
        if (!endTouched) endKm = if (startTouched) ((startKm.toIntOrNull() ?: sa) + maxOf(dist, 1)).toString() else sb.toString()
    }
    var from by remember(d) { mutableStateOf("") }
    var to by remember(d) { mutableStateOf("") }
    var driver by remember(d) { mutableStateOf(Prefs(ctx).tripDriver) }
    // Orte aus Anfang und Ende der Strecke (wie bei aufgezeichneten Fahrten)
    LaunchedEffect(d) {
        if (!TripLog.placesOn(ctx)) return@LaunchedEffect
        fun loc(p: GeoPt) = android.location.Location("gpx").apply { latitude = p.lat; longitude = p.lon }
        if (from.isEmpty()) from = TripLog.place(ctx, loc(d.points.first()))
        if (to.isEmpty()) to = TripLog.place(ctx, loc(d.points.last()))
    }
    val a = startKm.toIntOrNull()
    val b = endKm.toIntOrNull()
    val valid = a != null && b != null && b > a
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (count > 1) str(R.string.trip_import_n, index + 1, count) else str(R.string.trip_import)) },
        text = {
            // scrollbar, damit bei offener Tastatur (Tablet quer) nichts unerreichbar wird
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${d.start.dayDate()}, ${d.start.time()} – ${d.end.time()}", style = MaterialTheme.typography.titleSmall)
                Text(str(R.string.trip_import_gpx, dist.dist(Units.dist(v))), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                NumberField(str(R.string.trip_import_start_km), startKm, {
                    startKm = it
                    startTouched = true
                    if (!endTouched) it.toIntOrNull()?.let { s -> endKm = (s + maxOf(dist, 1)).toString() }
                }, suffix = Units.dist(v), decimal = false)
                NumberField(str(R.string.trip_import_end_km), endKm, { endKm = it; endTouched = true }, suffix = Units.dist(v), decimal = false)
                if (a != null && b != null && b <= a) Text(str(R.string.trip_import_km_order), color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(from, { from = it }, label = { Text(str(R.string.trip_from)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(to, { to = it }, label = { Text(str(R.string.trip_to)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(driver, { driver = it }, label = { Text(str(R.string.trip_driver)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(str(R.string.trip_import_info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(
                    Trip(
                        vehicleId = v.id, startTime = d.start, endTime = d.end, startKm = a ?: 0, endKm = b ?: 0,
                        startPlace = from.trim(), endPlace = to.trim(), driver = driver.trim(),
                    ),
                )
            }) { Text(str(R.string.trip_import_take)) }
        },
        dismissButton = {
            TextButton(onClick = if (count > 1) onSkip else onCancel) {
                Text(str(if (count > 1) R.string.trip_import_skip else R.string.cancel))
            }
        },
    )
}
