package de.spritbuch.app

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController

/** Zahl, die beim Erscheinen von 0 hochzählt und bei Änderungen weich nachzieht. */
@Composable
fun countUp(target: Double): Double {
    val anim = remember { Animatable(0f) }
    LaunchedEffect(target) { anim.animateTo(target.toFloat(), tween(900, easing = FastOutSlowInEasing)) }
    return anim.value.toDouble()
}

private val ScrimBrush = Brush.verticalGradient(
    0f to Color.Transparent, 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f),
)

/** Großes Fahrzeugbild mit Farbverlauf; ohne Foto ein farbiger Verlauf mit Symbol. */
@Composable
fun VehicleHero(v: Vehicle, modifier: Modifier = Modifier, aspect: Float = LARGE_PHOTO_ASPECT, overlay: @Composable () -> Unit = {}) {
    Box(modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(16.dp))) {
        if (v.photoVersion > 0) {
            VehiclePhoto(v, Modifier.fillMaxSize(), large = true)
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(
                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer),
                    )
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (v.vehicleType == "Motorrad") Icons.Default.TwoWheeler else Icons.Default.DirectionsCar,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.5f),
                    modifier = Modifier.size(72.dp),
                )
            }
        }
        Box(Modifier.fillMaxSize().background(ScrimBrush))
        Box(Modifier.align(Alignment.BottomStart).padding(14.dp)) { overlay() }
    }
}

@Composable
fun StatChip(icon: ImageVector, text: String, warn: Boolean = false, tone: Color? = null) {
    // tone: eigene Farbe (grün/gelb/rot), sonst neutral bzw. Fehlerfarbe bei warn
    val bg = when {
        tone != null -> tone.copy(alpha = 0.16f)
        warn -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when {
        tone != null -> tone
        warn -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(50), color = bg, contentColor = fg) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

/**
 * Fahrzeugkarte für die Startliste. Im Querformat ist das Bild flacher ([aspect], mehrere nebeneinander) oder steht links
 * neben den Werten ([horizontal], nur ein Fahrzeug).
 */
@Composable
fun VehicleHeroCard(
    nav: NavController, v: Vehicle, refuels: List<Refuel>, reminders: List<Reminder>,
    aspect: Float = LARGE_PHOTO_ASPECT, horizontal: Boolean = false,
) {
    val mine = remember(refuels, v.id) { refuels.filter { it.vehicleId == v.id } }
    val own = remember(reminders, v.id) { reminders.filter { it.vehicleId == v.id } }
    Card(
        onClick = { nav.navigate("vehicle/${v.id}") },
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = if (v.archived) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant) else CardDefaults.elevatedCardColors(),
    ) {
        if (horizontal) Row(verticalAlignment = Alignment.CenterVertically) {
            NamedHero(v, aspect, Modifier.weight(1.2f))
            Column(Modifier.weight(1f)) {
                HeroChips(v, mine, own, perRow = 1)
                CheapestStation(nav, v)
            }
        } else {
            NamedHero(v, aspect)
            HeroChips(v, mine, own, perRow = Int.MAX_VALUE)
            CheapestStation(nav, v)
        }
    }
}

/** Fahrzeugbild mit Name und Kennzeichen. */
@Composable
private fun NamedHero(v: Vehicle, aspect: Float, modifier: Modifier = Modifier) = VehicleHero(v, modifier, aspect) {
    Column {
        Text(
            v.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val sub = listOf(v.plate, if (v.archived) str(R.string.archived_lower) else "").filter { it.isNotBlank() }.joinToString(" · ")
        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
    }
}

/** Verbrauch, Kilometerstand und nächste Erinnerung. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroChips(v: Vehicle, refuels: List<Refuel>, reminders: List<Reminder>, perRow: Int) {
    val stats = remember(refuels, v.batteryCapacity) { StatsCache.get(v.id, refuels, v.batteryCapacity) }
    val odo = v.odometer(refuels.maxOfOrNull { it.odometer } ?: 0, obdOdometer(LocalContext.current, v))
    // Verbrauch farbig nach Trend: letzte drei Werte gegen den Gesamtschnitt
    val trend = remember(refuels, stats) {
        val avg = stats.avg ?: return@remember null
        val recent = refuels.sortedByDescending { it.timestamp }.mapNotNull { stats.perRefuel[it.id] }.take(3)
        if (recent.isEmpty() || avg <= 0) null else recent.average() / avg
    }
    FlowRow(
        Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = perRow,
    ) {
        StatChip(
            Icons.Default.LocalGasStation, stats.avg?.let { "Ø " + Units.consumption(v, v.defaultFuelType, it) } ?: "Ø –",
            tone = trend?.let { if (it <= 1.03) Color(0xFF2E7D32) else WARN },
        )
        if (odo > 0) StatChip(Icons.Default.Speed, odo.dist(v.distanceUnit))
        if (!v.archived) reminders.minByOrNull { it.state(odo).urgency }?.let { ReminderChip(v, it, it.state(odo)) }
    }
}

private val WARN = Color(0xFFEF6C00)

@Composable
private fun ReminderChip(v: Vehicle, r: Reminder, state: ReminderState) {
    // Was zuerst eintritt: km oder Tage
    val km = state.kmFirst
    StatChip(
        if (state.overdue || state.warn) Icons.Default.WarningAmber else Icons.Default.Build,
        when {
            state.overdue -> str(R.string.chip_due, r.title)
            km != null -> str(R.string.chip_due_in, r.title, km.dist(v.distanceUnit))
            else -> str(R.string.chip_due_in, r.title, plural(R.plurals.pl_days_in, state.remainingDays ?: 0))
        },
        tone = when {
            state.overdue -> Color(0xFFC62828)
            state.warn -> WARN
            else -> Color(0xFF1E88E5)
        },
    )
}

/** Günstigste Tankstelle in der Nähe (nur mit Tankerkönig-Schlüssel und bekanntem Standort). */
@Composable
private fun CheapestStation(nav: NavController, v: Vehicle) {
    val ctx = LocalContext.current
    var cheapest by remember(v.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(v.id, v.defaultFuelType) {
        if (v.archived || !FuelPrices.enabled(ctx)) return@LaunchedEffect
        val type = FuelPrices.typeFor(v.defaultFuelType) ?: return@LaunchedEffect
        val (lat, lon) = FuelPrices.position(ctx, v.id) ?: return@LaunchedEffect
        cheapest = runCatching { FuelPrices.nearby(ctx, lat, lon, type) }.getOrNull()
            ?.firstOrNull { it.isOpen && it.price != null }?.let { FuelPrices.summary(v.defaultFuelType, it) }
    }
    cheapest?.let {
        Text(
            "⛽ $it", style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clickable { nav.navigate("prices/${v.id}") }.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        )
    }
}

/** Kennzahl-Kachel mit Symbol. */
@Composable
fun KpiTile(icon: ImageVector, label: String, value: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Card(
        modifier = modifier.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 2×2-Kacheln mit animierten Werten und aufklappbarer Gesamtstatistik. */
@Composable
fun KpiSection(
    v: Vehicle,
    stats: Stats,
    serviceCost: Double,
    currentOdo: Int,
    onEditOdometer: () -> Unit,
    details: @Composable () -> Unit,
) {
    val fuel = v.defaultFuelType
    val cur = v.currency
    val avg = countUp(stats.avg ?: 0.0)
    val per100 = countUp(stats.costPer100 ?: 0.0)
    val odo = countUp(currentOdo.toDouble())
    val total = countUp(stats.totalCost + serviceCost)
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiTile(Icons.Default.LocalGasStation, str(R.string.stat_avg),
                if (stats.avg != null) Units.consumption(v, fuel, avg) else "–", Modifier.weight(1f))
            KpiTile(Icons.Default.Payments, str(R.string.stat_cost_per100, v.distanceUnit),
                if (stats.costPer100 != null) "${per100.fmt()} $cur" else "–", Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiTile(Icons.Default.Speed, str(R.string.kpi_odometer_tap), odo.toInt().dist(v.distanceUnit), Modifier.weight(1f), onEditOdometer)
            KpiTile(Icons.Default.Payments, str(R.string.kpi_total_cost), "${total.fmt(0)} $cur", Modifier.weight(1f))
        }
        Card(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(str(R.string.all_figures), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { details() }
            }
        }
    }
}

/** Verbrauchs-Plakette: grün unter, rot über dem eigenen Durchschnitt. */
@Composable
fun ConsumptionBadge(text: String, value: Double, avg: Double?) {
    val good = Color(0xFF2E7D32)
    val bad = Color(0xFFC62828)
    val color = when {
        avg == null || avg <= 0 -> MaterialTheme.colorScheme.primary
        value <= avg * 0.97 -> good
        value >= avg * 1.03 -> bad
        else -> MaterialTheme.colorScheme.primary
    }
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.15f), contentColor = color) {
        Text(
            text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Neutraler Info-Chip im Stil des Verbrauchs-Badges (z. B. Strecke, Literpreis). */
@Composable
fun InfoChip(text: String, color: Color? = null, small: Boolean = false) {
    val c = color ?: MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = RoundedCornerShape(50), color = c.copy(alpha = if (color == null) 0.10f else 0.18f), contentColor = color ?: MaterialTheme.colorScheme.onSurface) {
        Text(
            text, style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = if (small) 8.dp else 10.dp, vertical = if (small) 2.dp else 4.dp),
        )
    }
}

/** Farbe für den Fahrstil: sparsam grün, normal gelb, zügig orange, sportlich rot. */
fun drivingStyleColor(style: String): Color? = when (style) {
    "Sparsam" -> Color(0xFF2E7D32)
    "Normal" -> Color(0xFFB8860B)
    "Zügig" -> Color(0xFFE65100)
    "Sportlich" -> Color(0xFFC62828)
    else -> null
}

/** Leerer Zustand mit großem Symbol. */
@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, action: Pair<String, () -> Unit>? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier.size(84.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(4.dp))
            Button(onClick = onClick) { Text(label) }
        }
    }
}

/**
 * Segmentierte Auswahl (eine Leiste, gleich breite Felder) statt umbrechender Chips. Nochmal tippen hebt die
 * Auswahl auf. Lange Begriffe dürfen zweizeilig werden, damit auch „Landstraße“ oder „Ganzjahresreifen“ passen.
 */
@Composable
fun SegmentedChoice(options: List<String>, selected: String, onSelect: (String) -> Unit) {
    val outline = MaterialTheme.colorScheme.outline
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(50))
            .border(1.dp, outline, RoundedCornerShape(50)),
    ) {
        options.forEachIndexed { i, o ->
            val sel = o == selected
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(outline))
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(if (sel) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                    .clickable { onSelect(if (sel) "" else o) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    lbl(o), style = MaterialTheme.typography.labelMedium, maxLines = 2,
                    textAlign = TextAlign.Center,
                    color = if (sel) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}
