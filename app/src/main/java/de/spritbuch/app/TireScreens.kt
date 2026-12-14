package de.spritbuch.app

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/** Woher ein Profilwert stammt. */
enum class TreadKind { MOUNTED, STORED, MEASURED, NEW, MOVED }

/** Quelle eines Profilwerts: Zeitpunkt und Art des Eintrags. */
data class TreadSource(val ts: Long, val kind: TreadKind)

data class SetTread(
    val entry: ServiceEntry,
    val values: Map<String, Double>,
    val stored: Boolean,
    val sources: Map<String, TreadSource> = emptyMap(),
)

/** Letzte bekannte Profiltiefe eines Radsatzes (beim Einlagern gemessen oder beim Montieren). */
fun lastTreadOf(set: TireSet, tireHistory: List<ServiceEntry>): SetTread? {
    // War der Satz vor dem Eintrag schon montiert? Dann ist ein Eintrag mit Profil eine Messung, kein Montieren.
    val wasMounted = mutableMapOf<String, Boolean>()
    var on: String? = null
    for (e in tireHistory.sortedBy { it.timestamp }) {
        wasMounted[e.id] = on == set.id
        if (e.tireSetId.isNotBlank() || e.removedTireSetId.isNotBlank()) on = e.tireSetId.ifBlank { null }
    }
    // Je Position der jüngste Wert – so bleibt nach dem Erneuern einer Achse das Profil der anderen erhalten
    val merged = mutableMapOf<String, Double>()
    val sources = mutableMapOf<String, TreadSource>()
    var first: Pair<ServiceEntry, Boolean>? = null
    for (s in tireHistory.sortedByDescending { it.timestamp }) {
        val t = TreadCodec.parse(s.treadDepth)
        val parts = buildList {
            if (s.removedTireSetId == set.id) add(true to t.mapNotNull { (k, v) -> v.old?.let { k to it } }.toMap())
            if (s.tireSetId == set.id || s.renewedSetId == set.id) add(false to t.mapNotNull { (k, v) -> v.new?.let { k to it } }.toMap())
        }
        for ((stored, m) in parts) {
            if (m.isEmpty()) continue
            if (first == null) first = s to stored
            val renewedHere = s.renewedAxleList()
            fun kindOf(pos: String) = when {
                stored -> TreadKind.STORED
                s.renewedSetId == set.id && TireMileage.axleOf(pos) !in renewedHere &&
                    renewedHere.any { it == AXLE_SWAP || it.contains(">") } -> TreadKind.MOVED
                s.renewedSetId == set.id -> TreadKind.NEW
                wasMounted[s.id] == true -> TreadKind.MEASURED
                else -> TreadKind.MOUNTED
            }
            m.forEach { (k, mm) -> if (merged.putIfAbsent(k, mm) == null) sources[k] = TreadSource(s.timestamp, kindOf(k)) }
        }
    }
    val (entry, stored) = first ?: return null
    val order = listOf("VL", "VR", "HL", "HR", "V", "H")
    return SetTread(entry, merged.toSortedMap(compareBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }), stored, sources)
}

/** Seit wann der Satz montiert ist (letzter Wechsel auf diesen Satz), sonst null. */
fun mountedSinceOf(set: TireSet, tireHistory: List<ServiceEntry>): Long? {
    var on: String? = null
    var since: Long? = null
    for (e in tireHistory.sortedBy { it.timestamp }) {
        if (e.tireSetId.isBlank() && e.removedTireSetId.isBlank()) continue
        val next = e.tireSetId.ifBlank { null }
        if (next == set.id && on != set.id) since = e.timestamp
        on = next
    }
    return if (on == set.id) since else null
}

/** Gemeinsamer Anfang zweier Angaben (wortweise) und die abweichenden Reste, z. B. „245/40 R19“ + „98Y“/„98V“. */
fun splitCommon(a: String, b: String): Triple<String, String, String> {
    if (a == b) return Triple(a, "", "")
    val ta = a.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val tb = b.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var n = 0
    while (n < ta.size && n < tb.size && ta[n] == tb[n]) n++
    return Triple(ta.take(n).joinToString(" "), ta.drop(n).joinToString(" "), tb.drop(n).joinToString(" "))
}

/** Vorne mindestens 0,5 mm mehr Profil als hinten? Dann gehören die besseren Reifen nach hinten (nur Autos). */
fun betterTiresFront(tread: SetTread?): Boolean {
    val v = tread?.values ?: return false
    val front = listOfNotNull(v["VL"], v["VR"])
    val rear = listOfNotNull(v["HL"], v["HR"])
    return front.isNotEmpty() && rear.isNotEmpty() && front.average() - rear.average() >= 0.5
}

/** Eine Achse in der Radsatz-Karte. */
data class AxleRow(
    val label: String,
    val sub: String,
    val age: Double?,
    val km: String?,
    val tread: String?,
    val source: TreadSource?,
)

/** Radsatz in Kurzform: was beide Achsen gemeinsam haben, und je Achse die Unterschiede. */
data class TireSummary(val title: String, val rows: List<AxleRow>) {
    /** Unterscheiden sich die Achsen in irgendetwas? Sonst reicht eine Zeile. */
    val differs: Boolean
        get() = rows.size == 2 && (rows[0].sub != rows[1].sub || rows[0].km != rows[1].km ||
            rows[0].source != rows[1].source ||
            (rows[0].age != null && rows[1].age != null && kotlin.math.abs(rows[0].age!! - rows[1].age!!) >= 0.05) ||
            ((rows[0].age == null) != (rows[1].age == null)))
}

fun tireSummary(v: Vehicle, set: TireSet, tread: SetTread?, m: TireMileage.Result?, now: Long = now()): TireSummary {
    val (tire, tf, tr) = splitCommon(set.frontTire, set.rearTire)
    val (size, sf, sr) = splitCommon(set.sizeFront, set.sizeRear)
    // Weicht schon das Modell ab, gehört die ganze Größe zur Achse (sonst liest sich der Kopf falsch)
    val title = if (tf.isEmpty() && tr.isEmpty()) listOf(tire, size).filter { it.isNotBlank() }.joinToString(" · ")
    else size
    // Achs-Zusatz: nur was abweicht – bei anderem Modell das Modell, bei anderer Größe der abweichende Teil
    fun sub(full: String, sz: String) =
        if (tf.isEmpty() && tr.isEmpty()) sz else listOf(full, sz).filter { it.isNotBlank() }.joinToString(" · ")
    fun km(a: TireMileage.Axle?): String? {
        val mm = m ?: return null
        if (mm.stints.isEmpty() && !mm.renewed) return null
        val (k, inc) = if (mm.renewed && a != null) a.km to a.incomplete else mm.totalKm to mm.incomplete
        return k.dist(v.distanceUnit).let { if (inc) str(R.string.tire_km_min, it) else it }
    }
    fun treadOf(pos: List<String>): Pair<String?, TreadSource?> {
        val vals = pos.mapNotNull { p -> tread?.values?.get(p)?.let { p to it } }
        if (vals.isEmpty()) return null to null
        val src = vals.mapNotNull { tread?.sources?.get(it.first) }.maxByOrNull { it.ts }
        return vals.joinToString(" · ") { it.second.fmt(1) } + " mm" to src
    }
    val (ft, fs) = treadOf(listOf("VL", "VR", "V"))
    val (rt, rs) = treadOf(listOf("HL", "HR", "H"))
    val rows = listOf(
        AxleRow(str(R.string.axle_front), sub(set.frontTire, sf), TireAge.years(set.dotFront, now), km(m?.front), ft, fs),
        AxleRow(str(R.string.axle_rear), sub(set.rearTire, sr), TireAge.years(set.dotRear, now), km(m?.rear), rt, rs),
    )
    return TireSummary(title, rows)
}

/** „gemessen 03.12.2026“ */
fun TreadSource.text(): String = str(
    when (kind) {
        TreadKind.MOUNTED -> R.string.mounted_lower
        TreadKind.STORED -> R.string.stored_lower
        TreadKind.MEASURED -> R.string.measured_lower
        TreadKind.NEW -> R.string.new_lower
        TreadKind.MOVED -> R.string.moved_lower
    },
) + " " + ts.date()

/** Radsatz-Karte für den Service-Reiter. */
@Composable
fun TireSetCard(
    v: Vehicle, set: TireSet, mounted: Boolean, tread: SetTread?, mileage: TireMileage.Result? = null,
    mountedSince: Long? = null, onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        // Normale Kartenfarbe für beide: Eine blaue Karte mit festen Schriftfarben war in manchen Paletten kaum lesbar.
        // „montiert“ steht stattdessen als gefülltes Abzeichen.
        colors = CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lbl(set.season).ifBlank { str(R.string.tire_set) }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (mounted) {
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text(
                            str(R.string.mounted_lower), style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                } else {
                    Text(str(R.string.stored_lower), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            // Profil „montiert am …“ ist bei einem montierten Satz schon durch „Montiert seit …“ gesagt
            val sum = tireSummary(v, set, tread, mileage).let { s0 ->
                if (!mounted || mountedSince == null) s0
                else s0.copy(rows = s0.rows.map { r ->
                    if (r.source?.kind == TreadKind.MOUNTED && r.source.ts.date() == mountedSince.date()) r.copy(source = null) else r
                })
            }
            if (sum.title.isNotBlank()) Text(sum.title)
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            if (sum.differs) {
                AxleTable(sum)
            } else {
                // Beide Achsen gleich: eine Zeile genügt
                val r = sum.rows.first()
                val all = tread?.values?.values?.joinToString(" · ") { it.fmt(1) }
                val line = listOfNotNull(
                    r.age?.let { str(R.string.tire_age_years, it.fmt(1)) },
                    r.km,
                    all?.let { str(R.string.tread_short, it) + (r.source?.let { s -> " (" + s.text() + ")" } ?: "") },
                ).joinToString(" · ")
                if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall)
            }
            TireAge.max(set)?.let { TireAge.level(it) }?.takeIf { it > 0 }?.let { lv ->
                Text(
                    str(if (lv == 2) R.string.tire_age_old_hint else R.string.tire_age_warn_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lv == 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                )
            }
            if (mounted && mountedSince != null) {
                val since = str(R.string.mounted_since, mountedSince.date()) +
                    (mileage?.currentKm?.takeIf { mileage.stints.size > 1 }?.let { " · " + str(R.string.tire_km_current, it.dist(v.distanceUnit)) } ?: "")
                Text(since, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            mileage?.let { MileageLines(v, it, set.season, kmLines = false) }
            if (tread == null) Text(str(R.string.no_tread_yet), style = MaterialTheme.typography.bodySmall)
            if (betterTiresFront(tread)) {
                Text(str(R.string.tire_better_rear), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
        }
    }
}

/** Kleine Tabelle: je Achse Alter, Laufleistung, Profil mit Herkunft. */
@Composable
private fun AxleTable(sum: TireSummary) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall
    Column(Modifier.padding(top = 6.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(0.9f))
            Text(str(R.string.col_age), style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(0.7f))
            Text(str(R.string.col_driven), style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
            Text(str(R.string.col_tread), style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(2f))
        }
        sum.rows.forEach { r ->
            Row {
                Column(Modifier.weight(0.9f)) {
                    Text(r.label, style = MaterialTheme.typography.labelLarge)
                    if (r.sub.isNotBlank()) Text(r.sub, style = small, color = muted)
                }
                Text(
                    r.age?.let { str(R.string.tire_age_years, it.fmt(1)) } ?: "–", style = small, modifier = Modifier.weight(0.7f),
                    color = when (r.age?.let { TireAge.level(it) }) {
                        2 -> MaterialTheme.colorScheme.error
                        1 -> MaterialTheme.colorScheme.tertiary
                        else -> androidx.compose.material3.LocalContentColor.current
                    },
                )
                Text(r.km ?: "–", style = small, modifier = Modifier.weight(1f))
                Column(Modifier.weight(2f)) {
                    Text(r.tread ?: "–", style = small)
                    r.source?.let { Text(it.text(), style = small, color = muted) }
                }
            }
        }
    }
}

/** Laufleistung (gesamt, aktueller Einsatz) und Abrieb als kurze Zeilen. */
@Composable
fun MileageLines(v: Vehicle, m: TireMileage.Result, season: String = "", kmLines: Boolean = true) {
    if (m.stints.isEmpty() && !m.renewed) return
    val per = if (v.distanceUnit == "mi") 3000 else 5000
    RemainingLine(v, m, season)
    if (m.renewed) {
        // Nach dem Erneuern einer Achse: Kilometer und Abrieb je Achse
        fun km(a: TireMileage.Axle) = a.km.dist(v.distanceUnit).let { if (a.incomplete) str(R.string.tire_km_min, it) else it }
        if (kmLines) Text(str(R.string.tire_km_axles, km(m.front), km(m.rear)), style = MaterialTheme.typography.bodySmall)
        val wear = listOfNotNull(
            m.front.wearPer1000?.let { str(R.string.tire_wear_front, (it * per / 1000).fmt(1)) },
            m.rear.wearPer1000?.let { str(R.string.tire_wear_rear, (it * per / 1000).fmt(1)) },
        )
        if (wear.isNotEmpty()) {
            Text(str(R.string.tire_wear_axles, per.dist(v.distanceUnit), wear.joinToString(" · ")), style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    if (kmLines) {
        val total = m.totalKm.dist(v.distanceUnit)
        Text(
            str(if (m.incomplete) R.string.tire_km_at_least else R.string.tire_km_total, total) +
                (m.currentKm?.takeIf { m.stints.size > 1 }?.let { " · " + str(R.string.tire_km_current, it.dist(v.distanceUnit)) } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    m.wearPer1000?.let { w ->
        Text(str(R.string.tire_wear, (w * per / 1000).fmt(1), per.dist(v.distanceUnit)), style = MaterialTheme.typography.bodySmall)
    }
}

/** „Bis 4 mm: noch ca. 14.000 km“ – je Achse, sobald eine erneuert wurde oder sich die Achsen unterscheiden. */
@Composable
private fun RemainingLine(v: Vehicle, m: TireMileage.Result, season: String) {
    val moto = v.vehicleType == "Motorrad"
    val limit = TireMileage.limitMm(season, moto)
    val limitTxt = limit.fmt(if (limit % 1.0 == 0.0) 0 else 1) + " mm"
    fun fmtKm(km: Int) = if (km <= 0) str(R.string.tire_limit_reached) else str(R.string.tire_remaining_approx, ((km + 250) / 500 * 500).coerceAtLeast(500).dist(v.distanceUnit))
    val front = m.remainingKm(AXLE_FRONT, limit)
    val rear = m.remainingKm(AXLE_REAR, limit)
    val text = when {
        front != null && rear != null && (m.renewed || kotlin.math.abs(front - rear) >= 3000) ->
            str(R.string.tire_remaining_axles, limitTxt,
                str(R.string.axle_front_short) + " " + fmtKm(front),
                str(R.string.axle_rear_short) + " " + fmtKm(rear))
        else -> m.remainingKm(null, limit)?.let { str(R.string.tire_remaining, limitTxt, fmtKm(it)) }
    } ?: return
    val reached = listOfNotNull(front, rear, m.remainingKm(null, limit)).any { it <= 0 }
    Text(
        text, style = MaterialTheme.typography.bodySmall,
        color = if (reached) MaterialTheme.colorScheme.error else androidx.compose.material3.LocalContentColor.current,
    )
}

private fun posShort(code: String) = when (code) {
    "VL" -> str(R.string.pos_s_fl); "VR" -> str(R.string.pos_s_fr); "HL" -> str(R.string.pos_s_rl); "HR" -> str(R.string.pos_s_rr)
    "V" -> str(R.string.pos_s_f); "H" -> str(R.string.pos_s_r); else -> code
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TireSetEditScreen(nav: NavController, vehicleId: String, setId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    val isNew = setId == "new"
    // Eingaben überstehen das Neuerstellen der Activity (z. B. während Kamera/Dateiauswahl)
    var loaded by rememberSaveable { mutableStateOf(false) }
    var base by remember { mutableStateOf<TireSet?>(null) }
    var veh by remember { mutableStateOf<Vehicle?>(null) }
    var season by rememberSaveable { mutableStateOf("") }
    var brandF by rememberSaveable { mutableStateOf("") }
    var modelF by rememberSaveable { mutableStateOf("") }
    var sizeF by rememberSaveable { mutableStateOf("") }
    var brandR by rememberSaveable { mutableStateOf("") }
    var modelR by rememberSaveable { mutableStateOf("") }
    var sizeR by rememberSaveable { mutableStateOf("") }
    var same by rememberSaveable { mutableStateOf(true) }
    var note by rememberSaveable { mutableStateOf("") }
    var dotF by rememberSaveable { mutableStateOf("") }
    var dotR by rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmSwap by remember { mutableStateOf(false) }
    // Für die Laufleistung je Saison
    val history by repo.services(vehicleId).collectAsStateWithLifecycle(emptyList())
    var odoNow by remember { mutableStateOf(0) }

    LaunchedEffect(setId) {
        odoNow = repo.currentOdometer(vehicleId)
        val v = repo.getVehicle(vehicleId)
        veh = v
        val t = if (isNew) TireSet(vehicleId = vehicleId) else repo.getTireSet(setId) ?: return@LaunchedEffect
        base = t
        if (loaded) return@LaunchedEffect
        loaded = true
        season = t.season
        brandF = t.brandFront; modelF = t.modelFront; sizeF = t.sizeFront
        brandR = t.brandRear; modelR = t.modelRear; sizeR = t.sizeRear
        note = t.note
        dotF = t.dotFront; dotR = t.dotRear
        // Motorrad: Vorder- und Hinterreifen sind praktisch immer verschieden
        same = if (isNew) v?.vehicleType != "Motorrad" else t.sameAxles
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(if (isNew) R.string.tire_set_new else R.string.tire_set)) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    if (!isNew) IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = str(R.string.delete))
                    }
                    IconButton(onClick = {
                        val b = base ?: return@IconButton
                        scope.launch {
                            repo.saveTireSet(
                                b.copy(
                                    season = season,
                                    brandFront = brandF.trim(), modelFront = modelF.trim(), sizeFront = sizeF.trim(),
                                    brandRear = if (same) brandF.trim() else brandR.trim(),
                                    modelRear = if (same) modelF.trim() else modelR.trim(),
                                    sizeRear = if (same) sizeF.trim() else sizeR.trim(),
                                    note = note.trim(),
                                    dotFront = dotF.filter { it.isDigit() }, dotRear = dotR.filter { it.isDigit() },
                                )
                            )
                            nav.popBackStack()
                        }
                    }) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        if (base == null) return@Scaffold
        val moto = veh?.vehicleType == "Motorrad"
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Neue Reifen auf einer Achse: eigener Ablauf mit Service-Eintrag
            if (!isNew) {
                androidx.compose.material3.FilledTonalButton(
                    onClick = { nav.navigate("tireRenew/$vehicleId/$setId") }, modifier = Modifier.fillMaxWidth(),
                ) { Text(str(R.string.tire_renew_button)) }
                if (!moto) {
                    androidx.compose.material3.OutlinedButton(onClick = { confirmSwap = true }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.SwapVert, contentDescription = null)
                        androidx.compose.foundation.layout.Spacer(Modifier.width(8.dp))
                        Text(str(R.string.tire_swap))
                    }
                    Text(str(R.string.tire_swap_info), style = MaterialTheme.typography.bodySmall)
                }
            }
            SectionTitle(str(R.string.tire_kind))
            SingleChips(Options.tireTypes, season) { season = it }
            LabeledSwitch(str(R.string.different_axles), !same) { same = !it }
            Text(
                str(if (same) R.string.same_tires_info else R.string.axle_tires_info),
                style = MaterialTheme.typography.bodySmall,
            )
            SectionTitle(str(if (same) R.string.tires else if (moto) R.string.front_wheel else R.string.front_axle))
            SuggestField(str(R.string.manufacturer), brandF, Options.tireBrands) { brandF = it }
            OutlinedTextField(modelF, { modelF = it }, label = { Text(str(R.string.tire_name_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(sizeF, { sizeF = it }, label = { Text(str(R.string.tire_size_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (!same) {
                SectionTitle(str(if (moto) R.string.rear_wheel else R.string.rear_axle))
                SuggestField(str(R.string.manufacturer), brandR, Options.tireBrands) { brandR = it }
                OutlinedTextField(modelR, { modelR = it }, label = { Text(str(R.string.tire_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(sizeR, { sizeR = it }, label = { Text(str(R.string.tire_size_hint_rear)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            // Reifenalter: DOT je Achse bzw. Rad – auch bei gleichen Reifen können sie unterschiedlich alt sein
            SectionTitle(str(R.string.tire_dot_title))
            Text(str(R.string.tire_dot_info), style = MaterialTheme.typography.bodySmall)
            DotField(str(if (moto) R.string.front_wheel else R.string.front_axle), dotF) { dotF = it }
            DotField(str(if (moto) R.string.rear_wheel else R.string.rear_axle), dotR) { dotR = it }
            OutlinedTextField(
                note, { note = it }, label = { Text(str(R.string.tire_note_hint)) }, minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            val v = veh
            if (!isNew && v != null) {
                val tireHistory = history.filter { it.category == "Reifen" }
                val m = remember(tireHistory, odoNow) {
                    TireMileage.compute(setId, tireHistory, maxOf(odoNow, history.maxOfOrNull { it.odometer } ?: 0))
                }
                if (m.stints.isNotEmpty() || m.renewed) {
                    SectionTitle(str(R.string.tire_stints))
                    MileageLines(v, m, season)
                    // Erneuerte Achsen mit Datum
                    listOfNotNull(
                        m.front.renewedTs?.let { str(if (moto) R.string.front_wheel else R.string.front_axle) to it },
                        m.rear.renewedTs?.let { str(if (moto) R.string.rear_wheel else R.string.rear_axle) to it },
                    ).forEach { (axle, ts) ->
                        Text(str(R.string.tire_renewed_on, axle, ts.date()), style = MaterialTheme.typography.bodySmall)
                    }
                    m.stints.asReversed().forEach { s ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                if (s.toTs == null) str(R.string.tire_stint_since, s.fromTs.date()) else "${s.fromTs.date()} – ${s.toTs.date()}",
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                            )
                            Text(s.km.dist(v.distanceUnit), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(str(R.string.tire_stints_info), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (confirmSwap) {
        var km by remember { mutableStateOf(odoNow.takeIf { it > 0 }?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { confirmSwap = false },
            title = { Text(str(R.string.tire_swap_q)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(str(R.string.tire_swap_q_info))
                    NumberField(str(R.string.odometer), km, { km = it }, suffix = Units.dist(veh), decimal = false)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSwap = false
                    val b = base ?: return@TextButton
                    // Das Formular hält noch die alten Achsen – ohne zu speichern zurück
                    scope.launch { repo.swapAxles(b, km.toIntKm() ?: 0); nav.popBackStack() }
                }) { Text(str(R.string.tire_swap)) }
            },
            dismissButton = { TextButton(onClick = { confirmSwap = false }) { Text(str(R.string.cancel)) } },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(str(R.string.tire_set_delete_q)) },
            text = { Text(str(R.string.tire_set_delete_info)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch { repo.deleteTireSet(setId); nav.popBackStack() }
                }) { Text(str(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(str(R.string.cancel)) } },
        )
    }
}

/** Reifenalter aus der DOT-Nummer: ab 6 Jahren Hinweis, ab 8 Jahren Warnung. */
object TireAge {
    const val WARN_YEARS = 6.0
    const val OLD_YEARS = 8.0

    /** „WWJJ“ (die letzten 4 Ziffern der DOT-Nummer) → Montag der Herstellungswoche, sonst null. */
    fun produced(dot: String, now: Long = now()): Long? {
        val d = dot.filter { it.isDigit() }
        if (d.length != 4) return null
        val week = d.take(2).toInt()
        val year = 2000 + d.drop(2).toInt()
        if (week !in 1..53) return null
        val cal = java.util.Calendar.getInstance().apply {
            clear()
            firstDayOfWeek = java.util.Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            set(java.util.Calendar.YEAR, year)
            set(java.util.Calendar.WEEK_OF_YEAR, week)
            set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY)
        }
        return cal.timeInMillis.takeIf { it <= now }
    }

    fun years(dot: String, now: Long = now()): Double? =
        produced(dot, now)?.let { (now - it) / (365.25 * 24 * 3600 * 1000) }

    fun level(years: Double): Int = when {
        years >= OLD_YEARS -> 2
        years >= WARN_YEARS -> 1
        else -> 0
    }

    /** Höchstes Alter eines Satzes (vorne/hinten) oder null ohne gültige DOT. */
    fun max(set: TireSet, now: Long = now()): Double? = listOfNotNull(years(set.dotFront, now), years(set.dotRear, now)).maxOrNull()

    private fun fmt(y: Double) = str(R.string.tire_age_years, y.fmt(1))

    /** Zeile für die Reifensatz-Karte, z. B. „Alter: vorne 3,1 J. · hinten 6,4 J. – Austausch erwägen“, und die Stufe. */
    fun cardLine(set: TireSet, now: Long = now()): Pair<String, Int>? {
        val f = years(set.dotFront, now)
        val r = years(set.dotRear, now)
        if (f == null && r == null) return null
        val parts = if (f != null && r != null && kotlin.math.abs(f - r) < 0.05) listOf(fmt(f))
        else listOfNotNull(f?.let { str(R.string.front_prefix) + fmt(it) }, r?.let { str(R.string.rear_prefix) + fmt(it) })
        val lv = level(listOfNotNull(f, r).max())
        val suffix = when (lv) {
            2 -> " – " + str(R.string.tire_age_old)
            1 -> " – " + str(R.string.tire_age_warn)
            else -> ""
        }
        return str(R.string.tire_age, parts.joinToString(" · ")) + suffix to lv
    }
}

/** DOT-Eingabe mit sofortiger Anzeige von Herstellungswoche und Alter. */
@Composable
internal fun DotField(label: String, value: String, onChange: (String) -> Unit) {
    val digits = value.filter { it.isDigit() }
    val years = TireAge.years(digits)
    OutlinedTextField(
        value, { onChange(it.filter { c -> c.isDigit() }.take(4)) },
        label = { Text(label) },
        placeholder = { Text("2321") },
        singleLine = true,
        isError = digits.isNotEmpty() && years == null && digits.length == 4,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
        supportingText = when {
            years != null -> { { Text(str(R.string.tire_dot_parsed, digits.take(2), "20" + digits.drop(2), years.fmt(1))) } }
            digits.length == 4 -> { { Text(str(R.string.tire_dot_invalid)) } }
            else -> null
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Warnung in der Übersicht, wenn ein Reifensatz 6 Jahre oder älter ist. */
@Composable
fun TireAgeWarning(v: Vehicle) {
    val sets by LocalContext.current.repo.tireSets(v.id).collectAsStateWithLifecycle(emptyList())
    val old = sets.filter { !it.deleted }.mapNotNull { s -> TireAge.max(s)?.takeIf { it >= TireAge.WARN_YEARS }?.let { s to it } }
    if (old.isEmpty()) return
    val worst = old.maxOf { it.second }
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (TireAge.level(worst) == 2) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            old.forEach { (s, y) ->
                Text(str(R.string.tire_age_overview, s.label(), y.fmt(1)), style = MaterialTheme.typography.bodyMedium)
            }
            Text(str(if (TireAge.level(worst) == 2) R.string.tire_age_old else R.string.tire_age_warn), style = MaterialTheme.typography.bodySmall)
        }
    }
}
