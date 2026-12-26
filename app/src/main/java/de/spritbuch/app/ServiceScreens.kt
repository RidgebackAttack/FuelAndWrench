package de.spritbuch.app

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.LocalCarWash
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.OilBarrel
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TireRepair
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import java.util.Calendar

fun serviceIcon(category: String): ImageVector = when (category) {
    "Wartung" -> Icons.Default.OilBarrel
    "Reparatur" -> Icons.Default.Build
    "Reifen" -> Icons.Default.TireRepair
    "HU/AU" -> Icons.Default.Verified
    OIL_TOPUP -> Icons.Default.WaterDrop
    "Pflege" -> Icons.Default.LocalCarWash
    "Zubehör" -> Icons.Default.Extension
    else -> Icons.Default.MoreHoriz
}

private fun yearOf(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)

/** Feste Farbe je Service-Kategorie (Liste, Zeitstrahl, Filter). */
fun categoryColor(category: String): Color? = when (category) {
    "Wartung" -> Color(0xFF1E88E5)
    "Reparatur" -> Color(0xFFE53935)
    "Reifen" -> Color(0xFF546E7A)
    HU_CATEGORY -> Color(0xFF8E24AA)
    OIL_TOPUP -> Color(0xFFF9A825)
    "Pflege" -> Color(0xFF00897B)
    "Zubehör" -> Color(0xFF6D4C41)
    "Sonstiges" -> Color(0xFF757575)
    else -> null
}

/** Farbiges Ergebnis der HU: grün bestanden, gelb geringe Mängel, rot erhebliche Mängel. */
@Composable
fun HuResultBadge(result: String) {
    val (bg, fg) = when (result) {
        HU_OK -> Color(0xFF2E7D32) to Color.White
        HU_MINOR -> Color(0xFFF9A825) to Color.Black
        else -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.onError
    }
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(6.dp)) {
        Text(lbl(result), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
    }
}

/**
 * Filter der Service-Liste je Fahrzeug: Kategorie → true („nur“) oder false („ohne“).
 * Mehrere „nur“ werden zusammengefasst (Ölwechsel ODER Reifen), „ohne“ blendet immer aus.
 */
object ServiceFilter {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("spritbuch", Context.MODE_PRIVATE)

    fun load(ctx: Context, vehicleId: String): Map<String, Boolean> =
        (sp(ctx).getString("svc_filter_$vehicleId", "") ?: "").split("|").filter { it.length > 1 }
            .associate { it.substring(1) to (it[0] == '+') }

    fun save(ctx: Context, vehicleId: String, f: Map<String, Boolean>) {
        sp(ctx).edit().putString("svc_filter_$vehicleId", f.entries.joinToString("|") { (if (it.value) "+" else "-") + it.key }).apply()
    }

    fun apply(list: List<ServiceEntry>, f: Map<String, Boolean>): List<ServiceEntry> {
        if (f.isEmpty()) return list
        val only = f.filterValues { it }.keys
        val without = f.filterValues { !it }.keys
        return list.filter { (only.isEmpty() || it.category in only) && it.category !in without }
    }

    /** Antippen schaltet weiter: aus → nur → ohne → aus. */
    fun next(f: Map<String, Boolean>, category: String): Map<String, Boolean> = when (f[category]) {
        null -> f + (category to true)
        true -> f + (category to false)
        false -> f - category
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServiceFilterChips(services: List<ServiceEntry>, filter: Map<String, Boolean>, onChange: (Map<String, Boolean>) -> Unit) {
    val counts = services.groupingBy { it.category }.eachCount()
    val cats = Options.serviceCategories.filter { it in counts || it in filter } + counts.keys.filter { it !in Options.serviceCategories }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = filter.isEmpty(), onClick = { onChange(emptyMap()) }, label = { Text(str(R.string.filter_all)) })
            cats.forEach { c ->
                val state = filter[c]
                FilterChip(
                    selected = state != null,
                    onClick = { onChange(ServiceFilter.next(filter, c)) },
                    label = {
                        Text(
                            "${lbl(c)} (${counts[c] ?: 0})",
                            textDecoration = if (state == false) TextDecoration.LineThrough else null,
                        )
                    },
                    leadingIcon = when (state) {
                        true -> { { Icon(Icons.Default.Check, contentDescription = str(R.string.filter_only), Modifier.size(18.dp)) } }
                        false -> { { Icon(Icons.Default.Remove, contentDescription = str(R.string.filter_without), Modifier.size(18.dp)) } }
                        // sonst ein Farbpunkt der Kategorie
                        null -> categoryColor(c)?.let { col -> { Box(Modifier.size(10.dp).clip(CircleShape).background(col)) } }
                    },
                    colors = if (state == false) FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) else FilterChipDefaults.filterChipColors(),
                )
            }
        }
        Text(str(R.string.filter_info), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ServiceCard(v: Vehicle, s: ServiceEntry, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    val files = s.attachmentList()
    var viewing by remember { mutableStateOf(false) }
    Card(onClick = onClick, modifier = modifier) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            if (files.isNotEmpty()) {
                // Vorschau des Belegs bzw. Prüfberichts – antippen öffnet ihn direkt
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(6.dp)).clickable { viewing = true }) {
                    PageThumbnail(files.first(), Modifier.fillMaxSize())
                    if (files.size > 1) Surface(
                        color = Color.Black.copy(alpha = 0.6f), contentColor = Color.White,
                        shape = RoundedCornerShape(topStart = 6.dp), modifier = Modifier.align(Alignment.BottomEnd),
                    ) { Text("+${files.size - 1}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 4.dp)) }
                }
            } else {
                // Symbol im Kreis in der Farbe der Kategorie
                val cc = categoryColor(s.category) ?: MaterialTheme.colorScheme.primary
                Box(Modifier.size(40.dp).clip(CircleShape).background(cc.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(serviceIcon(s.category), contentDescription = lbl(s.category), tint = cc, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row {
                    Text(s.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (s.cost > 0) Text("${s.cost.fmt()} ${v.currency}", fontWeight = FontWeight.SemiBold)
                }
                Text(
                    listOf(s.timestamp.date(), if (s.odometer > 0) s.odometer.dist(v.distanceUnit) else "", lbl(s.category))
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (s.category == HU_CATEGORY && s.huResult.isNotBlank()) HuResultBadge(s.huResult)
                s.oilAmount?.takeIf { it > 0 }?.let { a ->
                    Text(
                        (if (s.countsAsOilChange() && s.category != OIL_TOPUP) str(R.string.oil_filled, "${a.fmt(2)} ${OilStats.unit(v)}")
                        else "${a.fmt(2)} ${OilStats.unit(v)}"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (s.workshop.isNotBlank()) Text(s.workshop, style = MaterialTheme.typography.bodySmall)
                if (s.tireSummary().isNotBlank()) {
                    Text(s.tireSummary(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                if (s.treadDepth.isNotBlank()) {
                    val t = TreadCodec.parse(s.treadDepth)
                    if (s.tireSetId.isNotBlank() || s.removedTireSetId.isNotBlank()) {
                        val stored = t.mapNotNull { (k, v) -> v.old?.let { "${lbl(k)} ${it.fmt(1)}" } }
                        val mounted = t.mapNotNull { (k, v) -> v.new?.let { "${lbl(k)} ${it.fmt(1)}" } }
                        if (stored.isNotEmpty()) Text(str(R.string.tread_stored, stored.joinToString(" · ")),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        if (mounted.isNotEmpty()) Text(str(R.string.tread_mounted, mounted.joinToString(" · ")),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Text(str(R.string.tread_summary, TreadCodec.summary(s.treadDepth)), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (viewing) PageViewer(files, 0) { viewing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceTimelineScreen(nav: NavController, vehicleId: String) {
    val repo = LocalContext.current.repo
    val vehicle by repo.vehicle(vehicleId).collectAsStateWithLifecycle(null)
    val services by repo.services(vehicleId).collectAsStateWithLifecycle(emptyList())
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val startImport = rememberServiceImporter(vehicleId, vehicle, snackbar)
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val dotColor = MaterialTheme.colorScheme.primary
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(R.string.service_title, vehicle?.name ?: "")) },
                navigationIcon = { BackButton(nav) },
                actions = {
                    IconButton(onClick = startImport) { Icon(Icons.Default.FileUpload, contentDescription = str(R.string.cd_service_import)) }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { nav.navigate("serviceEdit/$vehicleId/new") },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(str(R.string.entry)) },
            )
        },
    ) { pad ->
        val v = vehicle ?: return@Scaffold
        if (services.isEmpty()) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(str(R.string.empty_services_title))
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.padding(pad),
            contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp),
        ) {
            item {
                Text(
                    str(R.string.services_summary, plural(R.plurals.pl_entries, services.size), services.sumOf { it.cost }.fmt() + " " + v.currency),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            services.forEachIndexed { i, s ->
                val year = yearOf(s.timestamp)
                if (i == 0 || yearOf(services[i - 1].timestamp) != year) {
                    item(key = "year-$year-$i") {
                        Text(
                            year.toString(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 8.dp),
                        )
                    }
                }
                item(key = s.id) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                        Canvas(Modifier.width(28.dp).fillMaxHeight()) {
                            val cx = size.width / 2f
                            val dotY = 26.dp.toPx()
                            if (i > 0) drawLine(lineColor, Offset(cx, 0f), Offset(cx, dotY), strokeWidth = 2.dp.toPx())
                            if (i < services.lastIndex) {
                                drawLine(lineColor, Offset(cx, dotY), Offset(cx, size.height), strokeWidth = 2.dp.toPx())
                            }
                            drawCircle(dotColor, radius = 6.dp.toPx(), center = Offset(cx, dotY))
                        }
                        ServiceCard(v, s, Modifier.weight(1f).padding(bottom = 12.dp)) {
                            nav.navigate("serviceEdit/$vehicleId/${s.id}")
                        }
                    }
                }
            }
        }
    }
}
