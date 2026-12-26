package de.spritbuch.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.TireRepair
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController

private val specNames: Map<String, Int> = mapOf(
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

/** Bezeichnung eines Steckbrief-Felds (eigene Felder tragen sie selbst). */
fun Specs.name(f: SpecField): String = if (f.k == Specs.CUSTOM) f.label else name(f.k)
fun Specs.name(key: String): String = specNames[key]?.let { str(it) } ?: key

fun Specs.hint(key: String): String? = when (key) {
    "oil_spec" -> str(R.string.specs_hint_oil)
    "tire_pressure_front", "tire_pressure_rear" -> str(R.string.specs_hint_pressure)
    else -> null
}

/** Text in die Zwischenablage; ab Android 13 zeigt das System selbst einen Hinweis. */
fun copyToClipboard(ctx: Context, label: String, text: String) {
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(ctx, str(R.string.copied, label), Toast.LENGTH_SHORT).show()
}

private const val SPECS_PREVIEW = 6

/** Steckbrief in der Fahrzeugübersicht. */
fun Rows.specItems(nav: NavController, v: Vehicle) {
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
                        g.title?.let { SectionHeader(it) }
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

internal fun sectionIcon(title: String): ImageVector = when (SpecGroups.kind(title)) {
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
