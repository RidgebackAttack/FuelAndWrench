package de.spritbuch.app

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Einträge im Kontextmenü des App-Icons (lange drücken).
 * Standard: „Neue Betankung“ und „Neue Ausgabe“ mit Fahrzeugauswahl.
 * Optional: je Fahrzeug ein Eintrag (die bis zu drei zuletzt genutzten) plus „Neue Ausgabe“.
 */
object Shortcuts {
    const val EXTRA_ACTION = "fw_action"
    const val EXTRA_VEHICLE = "fw_vehicle"
    const val REFUEL = "refuel"
    const val EXPENSE = "expense"
    /** Neue Betankung mit einem geteilten Bon ([DigitalReceipt.shared]). */
    const val RECEIPT = "receipt"
    /** Fahrzeug öffnen (Tipp auf das Widget). */
    const val VIEW = "view"

    private fun intent(ctx: Context, action: String, vehicleId: String?) =
        Intent(ctx, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(EXTRA_ACTION, action)
            .apply { if (vehicleId != null) putExtra(EXTRA_VEHICLE, vehicleId) }

    suspend fun update(ctx: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val repo = ctx.repo
            val prefs = Prefs(ctx)
            val vehicles = repo.db.vehicles().getAllRaw().filter { !it.deleted && !it.archived && prefs.shows(it.id) }
            if (vehicles.isEmpty()) {
                ShortcutManagerCompat.removeAllDynamicShortcuts(ctx)
                return@runCatching
            }
            val list = mutableListOf<ShortcutInfoCompat>()
            if (Prefs(ctx).shortcutMode == "perVehicle") {
                val lastUse = repo.db.refuels().lastUse().associate { it.vehicleId to it.lastTime }
                vehicles.sortedByDescending { lastUse[it.id] ?: it.updatedAt }.take(3).forEach { v ->
                    val label = str(if (v.isElectric) R.string.charge else R.string.refuel)
                    list += shortcut(ctx, "$REFUEL-${v.id}", v.name.take(12), "${v.name}: $label".take(25), fuelIcon(v.isElectric), REFUEL, v.id, list.size)
                }
            } else {
                val electric = vehicles.all { it.isElectric }
                list += shortcut(
                    ctx, REFUEL, str(if (electric) R.string.charge else R.string.refuel), str(if (electric) R.string.charge_new else R.string.refuel_new),
                    fuelIcon(electric), REFUEL, vehicles.singleOrNull()?.id, list.size,
                )
            }
            list += shortcut(ctx, EXPENSE, str(R.string.expense), str(R.string.expense_new), R.drawable.ic_shortcut_expense, EXPENSE, vehicles.singleOrNull()?.id, list.size)
            ShortcutManagerCompat.setDynamicShortcuts(ctx, list)
        }
    }

    @DrawableRes
    private fun fuelIcon(electric: Boolean) = if (electric) R.drawable.ic_shortcut_charge else R.drawable.ic_shortcut_fuel

    /** Eintrag; ohne Fahrzeug im Namen heißt er wie seine [action]. */
    private fun shortcut(ctx: Context, id: String, short: String, long: String, @DrawableRes icon: Int, action: String, vehicleId: String?, rank: Int) =
        ShortcutInfoCompat.Builder(ctx, id)
            .setShortLabel(short)
            .setLongLabel(long)
            .setIcon(IconCompat.createWithResource(ctx, icon))
            .setIntent(intent(ctx, action, vehicleId))
            .setRank(rank)
            .build()

    /** Der Startbildschirm ordnet die Einträge danach, wie oft sie benutzt werden. */
    private fun reportUsed(ctx: Context, action: String, vehicleId: String?) {
        if (action != REFUEL && action != EXPENSE) return
        val own = action == REFUEL && Prefs(ctx).shortcutMode == "perVehicle"
        ShortcutManagerCompat.reportShortcutUsed(ctx, if (own) "$REFUEL-$vehicleId" else action)
    }

    /** Ziel-Route für einen Kontextmenü-Aufruf. */
    suspend fun route(ctx: Context, action: String, vehicleId: String?): String? {
        if (action != REFUEL && action != RECEIPT && action != EXPENSE && action != VIEW) return null
        reportUsed(ctx, action, vehicleId)
        val prefs = Prefs(ctx)
        val active = ctx.repo.db.vehicles().getAllRaw().filter { !it.deleted && !it.archived && prefs.shows(it.id) }
        val id = vehicleId?.takeIf { v -> active.any { it.id == v } } ?: active.singleOrNull()?.id
        if (action == VIEW) return id?.let { "vehicle/$it" }
        return when {
            id != null && action != EXPENSE -> "refuelEdit/$id/new"
            id != null -> "expenseEdit/$id/new"
            active.isEmpty() -> null
            else -> "pick/$action"
        }
    }
}

/** Fahrzeugauswahl für „Neue Betankung“ bzw. „Neue Ausgabe“ aus dem Kontextmenü. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VehiclePickScreen(nav: NavController, action: String) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    var vehicles by remember { mutableStateOf<List<Vehicle>>(emptyList()) }
    LaunchedEffect(Unit) {
        val lastUse = repo.db.refuels().lastUse().associate { it.vehicleId to it.lastTime }
        val prefs = Prefs(ctx)
        vehicles = repo.db.vehicles().getAllRaw().filter { !it.deleted && !it.archived && prefs.shows(it.id) }
            .sortedByDescending { lastUse[it.id] ?: it.updatedAt }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(if (action == Shortcuts.EXPENSE) R.string.expense_new else R.string.refuel_new)) },
                navigationIcon = { BackButton(nav) },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text(str(R.string.pick_vehicle), style = MaterialTheme.typography.titleMedium) }
            items(vehicles, key = { it.id }) { v ->
                Card(
                    onClick = {
                        val target = if (action == Shortcuts.EXPENSE) "expenseEdit/${v.id}/new" else "refuelEdit/${v.id}/new"
                        nav.navigate(target) { popUpTo("pick/{action}") { inclusive = true } }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        VehiclePhoto(v, Modifier.size(48.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(v.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (v.plate.isNotBlank()) Text(v.plate, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
