package de.spritbuch.app

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.TireRepair
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Ein Feld im Fahrzeug-Steckbrief: vordefinierter Schlüssel ([Specs.keys]) oder eigenes Feld mit [label]. */
@Serializable
data class SpecField(val k: String, val v: String, val label: String = "") {
    /** Abschnitts-Überschrift ([v] = Titel) oder einfache Trennlinie. */
    val isSection get() = k == Specs.SECTION
    val isLine get() = k == Specs.LINE
    val isSeparator get() = isSection || isLine
    /** Zwischenüberschrift innerhalb eines Abschnitts (Unterbündel, z. B. „Öl“ im „Hinterachsdifferential“). */
    val isSub get() = k == Specs.SUB
}

/** Fahrzeug-Steckbrief: Ölsorte, Reifendruck, Teilenummern, FIN … – griffbereit und per Antippen kopierbar. */
object Specs {
    const val CUSTOM = "custom"
    /** Abschnitt mit Überschrift: alle folgenden Einträge bis zur nächsten Linie bzw. zum nächsten Abschnitt gehören dazu. */
    const val SECTION = "#section"
    /** Trennlinie ohne Überschrift (Wert ist ein Platzhalter, weil leere Felder nicht gespeichert werden). */
    const val LINE = "#line"
    /** Unterbündel: Zwischenüberschrift innerhalb eines Abschnitts; trennt keine Karten. */
    const val SUB = "#sub"
    private val json = Json { ignoreUnknownKeys = true }

    private val names: Map<String, Int> = mapOf(
        "vin" to R.string.spec_vin,
        "hsn" to R.string.spec_hsn,
        "tsn" to R.string.spec_tsn,
        "engine_code" to R.string.spec_engine_code,
        "oil_spec" to R.string.spec_oil_spec,
        "oil_capacity" to R.string.spec_oil_capacity,
        "oil_filter" to R.string.spec_oil_filter,
        "air_filter" to R.string.spec_air_filter,
        "cabin_filter" to R.string.spec_cabin_filter,
        "spark_plugs" to R.string.spec_spark_plugs,
        "tire_size_front" to R.string.spec_tire_size_front,
        "tire_size_rear" to R.string.spec_tire_size_rear,
        "tire_pressure_front" to R.string.spec_tire_pressure_front,
        "tire_pressure_rear" to R.string.spec_tire_pressure_rear,
        "brake_fluid" to R.string.spec_brake_fluid,
        "coolant" to R.string.spec_coolant,
        "battery" to R.string.spec_battery,
        "wipers" to R.string.spec_wipers,
        "chain" to R.string.spec_chain,
        "sprockets" to R.string.spec_sprockets,
        "chain_slack" to R.string.spec_chain_slack,
        "brake_pads_front" to R.string.spec_brake_pads_front,
        "brake_pads_rear" to R.string.spec_brake_pads_rear,
        "fork_oil" to R.string.spec_fork_oil,
    )
    private val common = listOf(
        "vin", "hsn", "tsn", "engine_code", "oil_spec", "oil_capacity", "oil_filter", "air_filter", "spark_plugs",
        "tire_size_front", "tire_size_rear", "tire_pressure_front", "tire_pressure_rear",
    )
    private val car = common + listOf("cabin_filter", "brake_fluid", "coolant", "battery", "wipers")
    private val motorcycle = common + listOf(
        "chain", "sprockets", "chain_slack", "brake_pads_front", "brake_pads_rear", "fork_oil", "brake_fluid", "coolant", "battery",
    )

    /** Vordefinierte Felder passend zur Fahrzeugart (Motorrad mit Kette, Ritzel, Gabelöl …). */
    fun keys(vehicleType: String): List<String> = if (vehicleType == "Motorrad") motorcycle else car

    fun name(f: SpecField): String = if (f.k == CUSTOM) f.label else names[f.k]?.let { str(it) } ?: f.k
    fun name(key: String): String = names[key]?.let { str(it) } ?: key

    fun hint(key: String): String? = when (key) {
        "oil_spec" -> str(R.string.specs_hint_oil)
        "tire_pressure_front", "tire_pressure_rear" -> str(R.string.specs_hint_pressure)
        else -> null
    }

    fun parse(s: String): List<SpecField> =
        if (s.isBlank()) emptyList() else runCatching { json.decodeFromString<List<SpecField>>(s) }.getOrDefault(emptyList())

    /** Markiert eine selbst festgelegte Reihenfolge (ältere Stände werden nach der Standardreihenfolge sortiert). */
    private const val ORDERED = "#order"

    /** Speichert in der Reihenfolge der Liste – so erscheinen die Felder auch in der Übersicht. */
    fun encode(l: List<SpecField>): String = l.filter { it.v.isNotBlank() && it.k != ORDERED }
        .let { if (it.isEmpty()) "" else json.encodeToString(listOf(SpecField(ORDERED, "1")) + it) }

    /** Standardreihenfolge: vordefinierte Felder der Fahrzeugart, dann die übrigen, dann eigene. */
    fun defaultOrder(v: Vehicle, fields: List<SpecField>): List<SpecField> {
        val order = keys(v.vehicleType) + (car + motorcycle).distinct()
        return fields.filter { it.k != CUSTOM }.sortedBy { order.indexOf(it.k).let { i -> if (i < 0) Int.MAX_VALUE else i } } +
            fields.filter { it.k == CUSTOM }
    }

    /** Ausgefüllte Felder in der gespeicherten Reihenfolge (frei verschiebbar). */
    fun of(v: Vehicle): List<SpecField> {
        val raw = parse(v.specs)
        val all = raw.filter { it.v.isNotBlank() && it.k != ORDERED }
        return if (raw.any { it.k == ORDERED }) all else defaultOrder(v, all)
    }

    fun value(v: Vehicle, key: String): String? = parse(v.specs).firstOrNull { it.k == key }?.v?.takeIf { it.isNotBlank() }
}

/** Text in die Zwischenablage; ab Android 13 zeigt das System selbst einen Hinweis. */
fun copyToClipboard(ctx: android.content.Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(ctx, str(R.string.copied, label), Toast.LENGTH_SHORT).show()
}

private const val SPECS_PREVIEW = 6

/** Steckbrief in der Fahrzeugübersicht. */
fun LazyListScope.specItems(nav: NavController, v: Vehicle) {
    val fields = Specs.of(v)
    item(key = "specs-head") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { SectionTitle(str(R.string.specs)) }
            TextButton(onClick = { nav.navigate("specs/${v.id}") }) { Text(str(if (fields.isEmpty()) R.string.plus_new else R.string.edit)) }
        }
    }
    if (fields.isEmpty()) {
        item(key = "specs-empty") { Text(str(R.string.specs_empty), style = MaterialTheme.typography.bodySmall) }
        return
    }
    item(key = "specs") {
        val ctx = LocalContext.current
        var all by rememberSaveable(v.id) { mutableStateOf(false) }
        val entries = fields.count { !it.isSeparator && !it.isSub }
        // Vorschau: die ersten Einträge samt der Abschnitte dazwischen
        val shown = if (all) fields else run {
            var n = 0
            fields.takeWhile { f -> (f.isSeparator || f.isSub || n++ < SPECS_PREVIEW) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SpecGroups.of(shown).forEach { g ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        if (g.title != null) SectionHeader(g.title)
                        g.fields.forEachIndexed { i, f ->
                            if (f.isSub) {
                                SubHeader(f.v)
                                return@forEachIndexed
                            }
                            if (i > 0 && !g.fields[i - 1].isSub) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                            val name = Specs.name(f)
                            Row(
                                Modifier.fillMaxWidth().clickable { copyToClipboard(ctx, name, f.v) }.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(f.v, style = MaterialTheme.typography.bodyLarge)
                                }
                                Icon(
                                    Icons.Default.ContentCopy, contentDescription = str(R.string.copy),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (entries > SPECS_PREVIEW) {
                TextButton(onClick = { all = !all }, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(if (all) str(R.string.specs_show_less) else str(R.string.specs_show_all, entries))
                }
            }
        }
    }
}

/** Kopf eines Steckbrief-Abschnitts: Farbbalken, Symbol, fette Überschrift. */
@Composable
private fun SectionHeader(title: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 4.dp, height = 22.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)),
        )
        Icon(
            sectionIcon(title), contentDescription = null, tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 10.dp, end = 8.dp).size(20.dp),
        )
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

/** Zwischenüberschrift eines Unterbündels innerhalb einer Abschnittskarte. */
@Composable
private fun SubHeader(title: String) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            sectionIcon(title), contentDescription = null, tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 6.dp).size(16.dp),
        )
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

/** Ein Abschnitt des Steckbriefs: Überschrift (oder keine, nach einer Linie) und seine Einträge. */
data class SpecGroup(val title: String?, val fields: List<SpecField>)

object SpecGroups {
    /** Teilt an Überschriften und Linien; leere Gruppen ohne Überschrift entfallen. */
    fun of(fields: List<SpecField>): List<SpecGroup> {
        val out = mutableListOf<SpecGroup>()
        var title: String? = null
        var cur = mutableListOf<SpecField>()
        fun flush() { if (title != null || cur.isNotEmpty()) out += SpecGroup(title, cur); cur = mutableListOf() }
        for (f in fields) when {
            f.isSection -> { flush(); title = f.v.ifBlank { null } }
            f.isLine -> { flush(); title = null }
            else -> cur += f
        }
        flush()
        return out
    }

    /** Art des Abschnitts anhand der Überschrift (de/en/da), für das Symbol. */
    fun kind(title: String): String {
        val t = title.lowercase()
        fun has(vararg w: String) = w.any { it in t }
        return when {
            has("reifen", "rad", "räder", "felge", "tire", "tyre", "wheel", "rim", "dæk", "hjul", "fælg") -> "tire"
            has("öl", "oel", "oil", "olie", "flüssig", "fluid", "væske", "kühl", "cool", "køle") -> "fluid"
            has("brems", "brake") -> "brake"
            has("batter", "akku", "elektr", "electr", "strom", "strøm", "lade", "charg") -> "electric"
            has("licht", "lampe", "leucht", "light", "lamp", "bulb", "lys", "pære") -> "light"
            has("filter", "luft", "klima", "air", "klima", "kabine", "cabin") -> "air"
            has("maß", "mass", "abmess", "gewicht", "dimension", "weight", "size", "mål", "vægt") -> "measure"
            has("papier", "dokument", "zulassung", "schein", "versicher", "document", "paper", "registr", "insur", "papir", "forsikr") -> "doc"
            has(
                "motor", "engine", "getriebe", "gear", "antrieb", "drive", "gearkasse", "kupplung", "clutch", "kobling",
                "differential", "achsgetriebe", "verteiler", "transfer",
            ) -> "engine"
            has("werkzeug", "tool", "ersatz", "spare", "værktøj", "reserve") -> "tool"
            else -> "other"
        }
    }
}

private fun sectionIcon(title: String): ImageVector = when (SpecGroups.kind(title)) {
    "tire" -> Icons.Default.TireRepair
    "fluid" -> Icons.Default.WaterDrop
    "brake" -> Icons.Default.Album
    "electric" -> Icons.Default.ElectricBolt
    "light" -> Icons.Default.Lightbulb
    "air" -> Icons.Default.Air
    "measure" -> Icons.Default.Straighten
    "doc" -> Icons.Default.Description
    "engine" -> Icons.Default.Settings
    "tool" -> Icons.Default.Build
    else -> Icons.Default.Bookmark
}

private const val SEP = "\u001F"

/**
 * Steckbrief bearbeiten: vordefinierte Felder der Fahrzeugart plus beliebig viele eigene.
 * Oben lassen sich die ausgefüllten Einträge per Ziehen am Griff frei anordnen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpecsEditScreen(nav: NavController, vehicleId: String) {
    val repo = LocalContext.current.repo
    val scope = rememberCoroutineScope()
    var vehicle by remember { mutableStateOf<Vehicle?>(null) }
    var loaded by rememberSaveable { mutableStateOf(false) }
    val values = rememberSaveable(saver = StringMapSaver) { mutableStateMapOf<String, String>() }
    // eigene Felder als „Kennung␟Bezeichnung␟Wert“, damit sie den Neuaufbau der Activity überstehen
    var custom by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Reihenfolge als Kennungen: Schlüssel der vordefinierten Felder, „c:…“ für eigene, „s:…“ für Abschnitte/Linien
    var order by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Abschnitte und Linien als „s:Kennung␟Überschrift“ (leere Überschrift = Linie)
    var seps by rememberSaveable { mutableStateOf(listOf<String>()) }
    var editSep by remember { mutableStateOf<String?>(null) }
    // In dieser Sitzung angelegte Bündel (dürfen noch ohne Namen sein, sind aber keine Linie)
    var bundleIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    // Unterbündel als „u:Kennung␟Name“
    var subs by rememberSaveable { mutableStateOf(listOf<String>()) }
    LaunchedEffect(vehicleId) {
        val v = repo.getVehicle(vehicleId) ?: return@LaunchedEffect
        vehicle = v
        if (loaded) return@LaunchedEffect
        loaded = true
        val ids = mutableListOf<String>()
        val cs = mutableListOf<String>()
        val ss = mutableListOf<String>()
        val us = mutableListOf<String>()
        Specs.of(v).forEach { f ->
            if (f.isSub) {
                val id = "u:" + java.util.UUID.randomUUID().toString().take(8)
                us += id + SEP + f.v
                ids += id
            } else if (f.isSeparator) {
                val id = "s:" + java.util.UUID.randomUUID().toString().take(8)
                ss += id + SEP + (if (f.isSection) f.v else "")
                ids += id
            } else if (f.k == Specs.CUSTOM) {
                val id = "c:" + java.util.UUID.randomUUID().toString().take(8)
                cs += id + SEP + f.label + SEP + f.v
                ids += id
            } else {
                values[f.k] = f.v
                ids += f.k
            }
        }
        custom = cs
        seps = ss
        subs = us
        order = ids
    }
    fun customParts(e: String) = e.split(SEP, limit = 3).let { Triple(it[0], it.getOrElse(1) { "" }, it.getOrElse(2) { "" }) }
    fun sepTitle(id: String) = seps.firstOrNull { it.startsWith(id + SEP) }?.substringAfter(SEP) ?: ""
    val sepIds = seps.map { it.substringBefore(SEP) }
    val subIds = subs.map { it.substringBefore(SEP) }
    fun subTitle(id: String) = subs.firstOrNull { it.startsWith(id + SEP) }?.substringAfter(SEP) ?: ""
    val v = vehicle
    // Ausgefüllte Einträge in Anzeigereihenfolge: bekannte Reihenfolge, neu ausgefüllte hinten an
    val filled: List<String> = run {
        val keys = (if (v != null) Specs.keys(v.vehicleType) else emptyList()) + values.keys.sorted()
        val all = keys.distinct().filter { (values[it] ?: "").isNotBlank() } +
            custom.map { customParts(it) }.filter { it.third.isNotBlank() }.map { it.first }
        order.filter { it in all || it in sepIds || it in subIds } + all.filter { it !in order } +
            (sepIds + subIds).filter { it !in order }
    }
    fun labelOf(id: String): String =
        if (id.startsWith("c:")) custom.map { customParts(it) }.firstOrNull { it.first == id }?.second?.ifBlank { str(R.string.specs_custom) } ?: ""
        else Specs.name(id)
    fun valueOf(id: String): String =
        if (id.startsWith("c:")) custom.map { customParts(it) }.firstOrNull { it.first == id }?.third ?: "" else values[id] ?: ""
    fun isBundle(id: String) = id.startsWith("s:") && (sepTitle(id).isNotBlank() || id in bundleIds)
    // Vollständige Folge inkl. noch leerer Felder – daraus ergibt sich, welches Feld zu welchem Bündel gehört
    val seq: List<String> = order + (filled + custom.map { customParts(it).first } + sepIds + subIds).filter { it !in order }.distinct()
    fun membersOf(sid: String): List<String> {
        val i = seq.indexOf(sid)
        if (i < 0) return emptyList()
        return seq.drop(i + 1).takeWhile { !it.startsWith("s:") }
    }
    val inBundle: Set<String> = seq.filter { isBundle(it) }.flatMap { membersOf(it) }.toSet()
    /** Felder direkt unter einem Bündel bzw. Unterbündel (bis zum nächsten Unterbündel). */
    fun directOf(target: String): List<String> {
        val i = seq.indexOf(target)
        if (i < 0) return emptyList()
        return seq.drop(i + 1).takeWhile { !it.startsWith("s:") && !it.startsWith("u:") }
    }
    fun addField(target: String, label: String) {
        val id = "c:" + java.util.UUID.randomUUID().toString().take(8)
        custom = custom + (id + SEP + label + SEP)
        val at = seq.indexOf(directOf(target).lastOrNull() ?: target) + 1
        order = seq.toMutableList().also { it.add(at, id) }
    }
    fun addSub(sid: String) {
        val id = "u:" + java.util.UUID.randomUUID().toString().take(8)
        subs = subs + (id + SEP)
        val at = seq.indexOf(membersOf(sid).lastOrNull() ?: sid) + 1
        order = seq.toMutableList().also { it.add(at, id) }
    }
    fun bundleField(id: String): BundleField? =
        if (id.startsWith("c:")) custom.map { customParts(it) }.firstOrNull { it.first == id }?.let { BundleField(id, it.second, it.third, true) }
        else if (id.startsWith("u:") || id.startsWith("s:")) null
        else BundleField(id, Specs.name(id), values[id] ?: "", false)
    fun setCustom(id: String, label: String? = null, value: String? = null) {
        custom = custom.map { e ->
            val (cid, l, v0) = customParts(e)
            if (cid == id) cid + SEP + (label ?: l).replace(SEP, "") + SEP + (value ?: v0) else e
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(R.string.specs)) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    IconButton(onClick = {
                        val cur0 = vehicle ?: return@IconButton
                        val list = filled.mapNotNull { id ->
                            if (id.startsWith("u:")) {
                                // Unterbündel nur mit Namen und mindestens einem ausgefüllten Feld
                                val t = subTitle(id).trim()
                                if (t.isNotBlank() && directOf(id).any { valueOf(it).isNotBlank() }) SpecField(Specs.SUB, t) else null
                            } else if (id.startsWith("s:")) {
                                val t = sepTitle(id).trim()
                                when {
                                    t.isNotBlank() -> SpecField(Specs.SECTION, t)
                                    id in bundleIds -> if (membersOf(id).any { valueOf(it).isNotBlank() }) SpecField(Specs.SECTION, str(R.string.specs_bundle_unnamed)) else null
                                    else -> SpecField(Specs.LINE, "—")
                                }
                            } else if (id.startsWith("c:")) {
                                val (_, label, value) = customParts(custom.first { customParts(it).first == id })
                                SpecField(Specs.CUSTOM, value.trim(), label.trim().ifBlank { str(R.string.specs_custom) })
                            } else SpecField(id, (values[id] ?: "").trim())
                        }
                        scope.launch {
                            // aktuellen Stand holen, damit parallel synchronisierte Änderungen am Fahrzeug erhalten bleiben
                            val cur = repo.getVehicle(vehicleId) ?: cur0
                            repo.saveVehicle(cur.copy(specs = Specs.encode(list), specsUpdatedAt = now()))
                            nav.popBackStack()
                        }
                    }) { Icon(Icons.Default.Check, contentDescription = str(R.string.save)) }
                },
            )
        },
    ) { pad ->
        if (v == null) return@Scaffold
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(str(R.string.specs_info), style = MaterialTheme.typography.bodySmall)
            SectionTitle(str(R.string.specs_order))
            Text(str(R.string.specs_order_info), style = MaterialTheme.typography.bodySmall)
            if (filled.isNotEmpty()) {
                ReorderList(
                    filled, { labelOf(it) }, { valueOf(it) },
                    sepTitle = { if (it.startsWith("s:")) sepTitle(it).ifBlank { if (it in bundleIds) str(R.string.specs_bundle_unnamed) else "" } else null },
                    subTitle = { if (it.startsWith("u:")) subTitle(it).ifBlank { str(R.string.specs_sub_unnamed) } else null },
                    onEditSep = { editSep = it },
                    onMove = { order = it },
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val id = "s:" + java.util.UUID.randomUUID().toString().take(8)
                    seps = seps + (id + SEP); bundleIds = bundleIds + id; order = seq + id
                }) { Text(str(R.string.specs_add_bundle)) }
                OutlinedButton(onClick = {
                    val id = "s:" + java.util.UUID.randomUUID().toString().take(8)
                    seps = seps + (id + SEP); order = filled + id
                }) { Text(str(R.string.specs_add_line)) }
            }
            HorizontalDivider()
            // Bündel: Name und frei benannte Felder in einem Rutsch
            val bundles = seq.filter { isBundle(it) }
            if (bundles.isNotEmpty()) SectionTitle(str(R.string.specs_bundles))
            bundles.forEach { sid ->
                key(sid) {
                    BundleCard(
                        title = sepTitle(sid),
                        onTitle = { t -> seps = seps.map { if (it.startsWith(sid + SEP)) sid + SEP + t.replace(SEP, "") else it } },
                        fields = directOf(sid).mapNotNull { bundleField(it) },
                        subs = membersOf(sid).filter { it.startsWith("u:") }.map { u ->
                            SubBundle(u, subTitle(u), directOf(u).mapNotNull { bundleField(it) })
                        },
                        onSubTitle = { u, t -> subs = subs.map { if (it.startsWith(u + SEP)) u + SEP + t.replace(SEP, "") else it } },
                        onAddSub = { addSub(sid) },
                        onAddToSub = { u, l -> addField(u, l) },
                        onDeleteSub = { u ->
                            val m = directOf(u).filter { it.startsWith("c:") }.toSet()
                            custom = custom.filterNot { customParts(it).first in m }
                            subs = subs.filterNot { it.startsWith(u + SEP) }
                            order = seq - m - u
                        },
                        onLabel = { id, l -> setCustom(id, label = l) },
                        onValue = { id, v -> if (id.startsWith("c:")) setCustom(id, value = v) else values[id] = v },
                        onRemoveField = { id ->
                            if (id.startsWith("c:")) custom = custom.filterNot { customParts(it).first == id } else values[id] = ""
                            order = seq - id
                        },
                        onAdd = { l -> addField(sid, l) },
                        onDelete = {
                            val m = membersOf(sid).filter { it.startsWith("c:") || it.startsWith("u:") }.toSet()
                            custom = custom.filterNot { customParts(it).first in m }
                            subs = subs.filterNot { it.substringBefore(SEP) in m }
                            seps = seps.filterNot { it.startsWith(sid + SEP) }
                            order = seq - m - sid
                        },
                    )
                }
            }
            if (bundles.isNotEmpty()) HorizontalDivider()
            // vordefinierte Felder; Werte der anderen Fahrzeugart (z. B. nach Umstellung) bleiben sichtbar
            val keys = Specs.keys(v.vehicleType) + values.keys.filter { it !in Specs.keys(v.vehicleType) }.sorted()
            keys.filter { it !in inBundle }.forEach { k ->
                val hint = Specs.hint(k)
                OutlinedTextField(
                    values[k] ?: "", { values[k] = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(Specs.name(k)) },
                    placeholder = if (hint != null) { { Text(hint) } } else null,
                )
            }
            SectionTitle(str(R.string.specs_custom))
            custom.forEachIndexed { i, entry ->
                val (id, label, value) = customParts(entry)
                if (id in inBundle) return@forEachIndexed
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            label, { n -> custom = custom.toMutableList().also { it[i] = id + SEP + n.replace(SEP, "") + SEP + value } },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text(str(R.string.specs_custom_label)) },
                        )
                        OutlinedTextField(
                            value, { n -> custom = custom.toMutableList().also { it[i] = id + SEP + label + SEP + n } },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            label = { Text(str(R.string.specs_value)) },
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    IconButton(onClick = { custom = custom.toMutableList().also { it.removeAt(i) } }) {
                        Icon(Icons.Default.Delete, contentDescription = str(R.string.delete))
                    }
                }
            }
            TextButton(onClick = { custom = custom + ("c:" + java.util.UUID.randomUUID().toString().take(8) + SEP + SEP) }) {
                Text(str(R.string.specs_custom_add))
            }
        }
    }

    // Abschnitt umbenennen, zur Linie machen (Überschrift leeren) oder löschen
    editSep?.let { id ->
        var title by remember(id) { mutableStateOf(sepTitle(id)) }
        AlertDialog(
            onDismissRequest = { editSep = null },
            title = { Text(str(R.string.specs_section)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.replace(SEP, "") }, singleLine = true, label = { Text(str(R.string.specs_section_title)) }, modifier = Modifier.fillMaxWidth())
                    Text(str(R.string.specs_section_info), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { seps = seps.map { if (it.startsWith(id + SEP)) id + SEP + title.trim() else it }; editSep = null }) { Text(str(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { seps = seps.filterNot { it.startsWith(id + SEP) }; order = order - id; editSep = null }) {
                    Text(str(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@Composable
private fun FieldRow(
    f: BundleField, onLabel: (String, String) -> Unit, onValue: (String, String) -> Unit, onRemoveField: (String) -> Unit,
) {
    val (id, label, value, own) = f
    key(id) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (own) {
                // etwas kleinere Schrift, damit „Teilenummer“ und lange Nummern nebeneinander passen
                OutlinedTextField(
                    label, { onLabel(id, it) }, singleLine = true, modifier = Modifier.weight(1f),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    label = { Text(str(R.string.specs_field)) },
                )
                OutlinedTextField(
                    value, { onValue(id, it) }, singleLine = true, modifier = Modifier.weight(1.15f),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    label = { Text(str(R.string.specs_value)) },
                )
            } else {
                // vordefiniertes Feld: Name fest, nur der Wert
                OutlinedTextField(
                    value, { onValue(id, it) }, singleLine = true, modifier = Modifier.weight(2.3f),
                    label = { Text(label) },
                )
            }
            IconButton(onClick = { onRemoveField(id) }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Default.Close, contentDescription = str(R.string.delete), modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Unterbündel: Name und Felder. */
data class SubBundle(val id: String, val title: String, val fields: List<BundleField>)

/** Feld in einem Bündel: eigenes (Name frei) oder vordefiniertes (Name fest). */
data class BundleField(val id: String, val label: String, val value: String, val own: Boolean)

/** Ein Bündel bearbeiten: Name, Felder mit eigenem Namen und Wert, Vorschläge für häufige Feldnamen. */
@Composable
private fun BundleCard(
    title: String, onTitle: (String) -> Unit,
    fields: List<BundleField>,
    subs: List<SubBundle>,
    onSubTitle: (String, String) -> Unit, onAddSub: () -> Unit, onAddToSub: (String, String) -> Unit, onDeleteSub: (String) -> Unit,
    onLabel: (String, String) -> Unit, onValue: (String, String) -> Unit, onRemoveField: (String) -> Unit,
    onAdd: (String) -> Unit, onDelete: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    title, onTitle, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text(str(R.string.specs_bundle_name)) },
                    placeholder = { Text(str(R.string.specs_bundle_example)) },
                )
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
            }
            fields.forEach { FieldRow(it, onLabel, onValue, onRemoveField) }
            subs.forEach { sb ->
                key(sb.id) {
                    // Unterbündel: eingerückt mit Akzentstrich, eigener Name und eigene Felder
                    Row(Modifier.fillMaxWidth().height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)))
                        Column(Modifier.padding(start = 10.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    sb.title, { onSubTitle(sb.id, it) }, singleLine = true, modifier = Modifier.weight(1f),
                                    label = { Text(str(R.string.specs_sub_name)) },
                                    placeholder = { Text(str(R.string.specs_sub_example)) },
                                )
                                IconButton(onClick = { onDeleteSub(sb.id) }) { Icon(Icons.Default.Delete, contentDescription = str(R.string.delete)) }
                            }
                            sb.fields.forEach { FieldRow(it, onLabel, onValue, onRemoveField) }
                            TextButton(onClick = { onAddToSub(sb.id, "") }) { Text(str(R.string.specs_field_add)) }
                        }
                    }
                }
            }
            Row {
                TextButton(onClick = { onAdd("") }) { Text(str(R.string.specs_field_add)) }
                TextButton(onClick = onAddSub) { Text(str(R.string.specs_sub_add)) }
            }
            // Vorschläge: legen ein Feld mit diesem Namen an; jeder andere Name geht genauso
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    R.string.spec_sug_designation, R.string.spec_sug_part, R.string.spec_sug_qty,
                    R.string.spec_sug_spec, R.string.spec_sug_maker,
                ).forEach { r ->
                    val n = str(r)
                    androidx.compose.material3.SuggestionChip(onClick = { onAdd(n) }, label = { Text(n) })
                }
            }
        }
    }
}

/**
 * Einträge stufenlos am Griff ziehen (ohne langes Drücken). Abschnitts-Überschriften nehmen ihre Einträge mit;
 * Linien und einzelne Einträge wandern allein. Keine Lazy-Liste, weil sie in einer scrollbaren Spalte steckt.
 */
@Composable
private fun ReorderList(
    ids: List<String>, label: (String) -> String, value: (String) -> String,
    sepTitle: (String) -> String?, onEditSep: (String) -> Unit, onMove: (List<String>) -> Unit,
    subTitle: (String) -> String? = { null },
) {
    var dragging by remember { mutableStateOf<Set<String>>(emptySet()) }
    var offset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val current by rememberUpdatedState(ids)
    fun isHeader(id: String) = sepTitle(id)?.isNotBlank() == true
    fun isSep(id: String) = sepTitle(id) != null
    // Unterbündel wandern mit ihren Feldern (bis zum nächsten Unterbündel, Abschnitt oder zur Linie)
    fun subBlock(list: List<String>, id: String): List<String>? {
        if (subTitle(id) == null) return null
        val i = list.indexOf(id)
        if (i < 0) return null
        var j = i + 1
        while (j < list.size && !isSep(list[j]) && subTitle(list[j]) == null) j++
        return list.subList(i, j)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 4.dp)) {
            ids.forEach { id -> key(id) {
                val dragged = id in dragging
                val sep = sepTitle(id)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (dragged) 1f else 0f)
                        .graphicsLayer { translationY = if (dragged) offset else 0f }
                        .background(if (dragged) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .onGloballyPositioned { heights[id] = it.size.height }
                        .padding(end = 4.dp, top = if (sep != null) 4.dp else 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.DragIndicator, contentDescription = str(R.string.specs_move),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .size(40.dp)
                            .pointerInput(id) {
                                detectDragGestures(
                                    onDragStart = {
                                        offset = 0f
                                        dragging = (subBlock(current, id) ?: SpecOrder.block(current, id, ::isSep, ::isHeader)).toSet()
                                    },
                                    onDragEnd = { dragging = emptySet(); offset = 0f },
                                    onDragCancel = { dragging = emptySet(); offset = 0f },
                                ) { change, drag ->
                                    change.consume()
                                    offset += drag.y
                                    val h = { l: List<String> -> l.sumOf { heights[it] ?: 0 } }
                                    SpecOrder.step(current, id, offset, h, ::isSep, ::isHeader, subBlock(current, id))?.let { (list, shift) ->
                                        offset += shift
                                        onMove(list)
                                    }
                                }
                            }
                            .padding(8.dp),
                    )
                    val sub = subTitle(id)
                    when {
                        sub != null -> Row(Modifier.weight(1f).padding(start = 12.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sectionIcon(sub), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 6.dp).size(16.dp))
                            Text(sub, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        sep == null -> Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                            Text(label(id), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value(id), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        }
                        sep.isBlank() -> HorizontalDivider(Modifier.weight(1f), thickness = 2.dp, color = MaterialTheme.colorScheme.outline)
                        else -> Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                            Icon(sectionIcon(sep), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp).size(20.dp))
                            Text(sep, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    if (sep != null) IconButton(onClick = { onEditSep(id) }) {
                        Icon(Icons.Default.Edit, contentDescription = str(R.string.edit), modifier = Modifier.size(18.dp))
                    }
                }
            } }
        }
    }
}

/** Reine Logik des Verschiebens (testbar): Blöcke bilden und um eine Einheit weiterschieben. */
object SpecOrder {
    /** Was beim Ziehen mitwandert: bei einer Überschrift sie samt Einträgen bis zur nächsten Linie/Überschrift. */
    fun block(list: List<String>, id: String, isSep: (String) -> Boolean, isHeader: (String) -> Boolean): List<String> {
        val i = list.indexOf(id)
        if (i < 0 || !isHeader(id)) return listOf(id)
        var j = i + 1
        while (j < list.size && !isSep(list[j])) j++
        return list.subList(i, j)
    }

    /**
     * Ein Schritt: liegt der gezogene Block weiter als die halbe Höhe der Nachbar-Einheit verschoben, tauschen beide.
     * Einzelne Einträge tauschen mit dem Nachbarn; ein Abschnitt springt über ganze Nachbarabschnitte, damit er
     * keine fremden Einträge übernimmt. Gibt die neue Liste und die Korrektur des Versatzes zurück.
     */
    fun step(
        list: List<String>, id: String, offset: Float, height: (List<String>) -> Int,
        isSep: (String) -> Boolean, isHeader: (String) -> Boolean,
        custom: List<String>? = null,
    ): Pair<List<String>, Float>? {
        // [custom]: eigener Block (Unterbündel), der wie ein Eintrag über Nachbarn springt
        val block = custom ?: block(list, id, isSep, isHeader)
        val start = list.indexOf(id)
        if (start < 0) return null
        val end = start + block.size
        val moveSection = isHeader(id)
        if (offset > 0 && end < list.size) {
            val next = if (moveSection) unitAt(list, end, isSep, isHeader) else listOf(list[end])
            val h = height(next)
            if (offset > h / 2f) return (list.subList(0, start) + next + block + list.subList(end + next.size, list.size)) to -h.toFloat()
        }
        if (offset < 0 && start > 0) {
            val prev = if (moveSection) unitEndingAt(list, start - 1, isSep, isHeader) else listOf(list[start - 1])
            val h = height(prev)
            if (offset < -h / 2f) {
                val ps = start - prev.size
                return (list.subList(0, ps) + block + prev + list.subList(end, list.size)) to h.toFloat()
            }
        }
        return null
    }

    private fun unitAt(list: List<String>, i: Int, isSep: (String) -> Boolean, isHeader: (String) -> Boolean) =
        if (isHeader(list[i])) block(list, list[i], isSep, isHeader) else listOf(list[i])

    /** Einheit, die bei [i] endet: der ganze Abschnitt, falls [i] zu einem gehört, sonst das einzelne Element. */
    private fun unitEndingAt(list: List<String>, i: Int, isSep: (String) -> Boolean, isHeader: (String) -> Boolean): List<String> {
        if (isSep(list[i]) && !isHeader(list[i])) return listOf(list[i])
        var h = i
        while (h >= 0 && !isSep(list[h])) h--
        if (h < 0 || !isHeader(list[h])) return listOf(list[i])
        return list.subList(h, i + 1)
    }
}
