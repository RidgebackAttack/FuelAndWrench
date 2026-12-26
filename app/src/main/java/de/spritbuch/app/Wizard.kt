package de.spritbuch.app

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.launch

/**
 * Einrichtungsassistent: führt durch Fahrzeug, Steckbrief, Erinnerungen und Zusatzfunktionen.
 * Startet einmalig von selbst (auch für bestehende Installationen) und jederzeit über die Einstellungen.
 * „Überspringen“ beendet ihn sofort; Eingaben bis dahin bleiben gespeichert.
 */
object Wizard {
    const val PAGES = 8

    /** Soll der Assistent beim Start von selbst erscheinen? */
    fun shouldAutoStart(ctx: Context) = !Prefs(ctx).wizardSeen

    /** Vorschläge für Standard-Erinnerungen (Titel, km, Monate). */
    fun suggestions(): List<ReminderTemplate> = listOf(
        ReminderTemplate(OIL_TEMPLATE, 15_000, 12),
        ReminderTemplate(str(R.string.wiz_tpl_brake_fluid), 0, 24),
        ReminderTemplate(str(R.string.wiz_tpl_inspection), 30_000, 24),
    )

    /** Kurzfelder für den Steckbrief im Assistenten (nur solche, die es für die Fahrzeugart gibt). */
    fun specKeys(vehicleType: String): List<String> =
        listOf("vin", "hsn", "tsn", "oil_spec", "oil_capacity", "tire_size_front", "tire_size_rear").filter { it in Specs.keys(vehicleType) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WizardScreen(nav: NavController) {
    val ctx = LocalContext.current
    val repo = ctx.repo
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()
    val form = rememberForm { WizardForm(prefs, it) }
    // Beobachtet: kommen Fahrzeuge per Sync oder Sicherung dazu, erscheinen sie sofort
    val all by repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val vehicles = all.filter { !it.archived }
    val vehicle = form.vehicle(vehicles)
    LaunchedEffect(vehicle?.id, vehicle?.specsUpdatedAt) { vehicle?.let(form::loadSpecs) }

    fun close(done: Boolean) {
        // Erst auf der ersten Seite übersprungen und „Nicht mehr anzeigen“ nicht gesetzt: beim nächsten Start erneut anbieten
        if (done || form.never || form.page > 0) prefs.wizardSeen = true
        nav.popBackStack()
    }
    BackHandler { if (form.page > 0) form.page-- else close(false) }

    fun next() {
        scope.launch {
            form.savePage(repo, vehicles)
            if (form.page < Wizard.PAGES - 1) form.page++ else close(true)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(str(R.string.wiz_step, form.page + 1, Wizard.PAGES), style = MaterialTheme.typography.titleSmall) },
                actions = { if (form.page < Wizard.PAGES - 1) TextButton(onClick = { close(false) }) { Text(str(R.string.wiz_skip)) } },
            )
        },
        bottomBar = { WizardBar(form.page, onBack = { form.page-- }, onNext = ::next) },
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (form.page) {
                0 -> WelcomePage(form)
                1 -> DataPage(nav, onNew = ::next)
                2 -> VehiclePage(form, vehicles)
                3 -> SpecsPage(form, vehicle) { v ->
                    // Erst speichern: Der große Steckbrief soll zeigen, was hier schon eingetragen ist
                    scope.launch { form.saveSpecs(repo, v); nav.navigate("specs/${v.id}") }
                }
                4 -> RemindersPage()
                5 -> ReminderSetupPage(form, vehicle)
                6 -> ExtrasPage(form, nav)
                else -> DonePage()
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Fortschritt als Punkte, darunter Zurück und Weiter. */
@Composable
private fun WizardBar(page: Int, onBack: () -> Unit, onNext: () -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
            repeat(Wizard.PAGES) { i ->
                val color = if (i == page) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                Box(Modifier.size(7.dp).background(color, CircleShape))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page > 0) OutlinedButton(onClick = onBack, modifier = Modifier.weight(1f)) { Text(str(R.string.wiz_back)) }
            val label = when (page) {
                0 -> R.string.wiz_start
                Wizard.PAGES - 1 -> R.string.wiz_finish
                else -> R.string.wiz_next
            }
            Button(onClick = onNext, modifier = Modifier.weight(1f)) { Text(str(label)) }
        }
    }
}
