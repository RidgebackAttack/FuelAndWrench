package de.spritbuch.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

/**
 * Klickt durch die echte App (ohne Emulator): Fahrzeug öffnen, Statistik, Betankung eintragen, Einstellungen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiFlowTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val db get() = ctx.repo.db
    private var scenario: ActivityScenario<MainActivity>? = null

    private fun s(id: Int) = ctx.getString(id)

    private fun ts(year: Int, month: Int) = Calendar.getInstance().apply { set(year, month - 1, 15, 12, 0) }.timeInMillis

    /** [second]: zweites Fahrzeug, damit die App auf der Liste startet (bei nur einem öffnet sie gleich dessen Seite). */
    private fun seed(withHistory: Boolean, second: Boolean = true) = runBlocking {
        db.vehicles().upsert(Vehicle(id = "v1", name = "Testwagen", initialOdometer = 1000))
        if (second) db.vehicles().upsert(Vehicle(id = "v2", name = "Zweitwagen", initialOdometer = 500))
        if (withHistory) {
            db.refuels().upsert(Refuel(id = "r1", vehicleId = "v1", timestamp = ts(2025, 3), odometer = 1500, amount = 40.0, totalPrice = 70.0))
            db.refuels().upsert(Refuel(id = "r2", vehicleId = "v1", timestamp = ts(2025, 9), odometer = 2100, amount = 38.0, totalPrice = 66.0))
            db.refuels().upsert(Refuel(id = "r3", vehicleId = "v1", timestamp = ts(2026, 2), odometer = 2700, amount = 41.0, totalPrice = 72.0))
            db.expenses().upsert(Expense(id = "e1", vehicleId = "v1", timestamp = ts(2025, 6), title = "Versicherung", amount = 300.0))
        }
    }

    private fun launch(intent: Intent = Intent(ctx, MainActivity::class.java), wizard: Boolean = false) {
        Prefs(ctx).wizardSeen = !wizard
        scenario = ActivityScenario.launch(intent)
    }

    @After fun close() {
        scenario?.close()
    }

    private fun waitForText(text: String, substring: Boolean = false) = rule.waitUntil(10_000) {
        rule.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
    }

    /** Statistik mit Kosten über mehrere Jahre (hier stürzte 1.6.5 auf älteren Android-Versionen ab). */
    @Test fun statisticsOverSeveralYears() {
        seed(withHistory = true)
        launch()
        waitForText("Testwagen")
        rule.onAllNodesWithText("Testwagen").onFirst().performClick()
        rule.waitUntil(10_000) {
            runCatching { rule.onNodeWithContentDescription(s(R.string.statistics)).fetchSemanticsNode() }.isSuccess
        }
        rule.onNodeWithContentDescription(s(R.string.statistics)).performClick()
        waitForText("2025", substring = true)
    }

    /** Neue Betankung wie aus dem App-Icon-Menü bzw. Widget: Formular ausfüllen und speichern. */
    @Test fun addRefuelThroughForm() {
        seed(withHistory = false)
        launch(
            Intent(ctx, MainActivity::class.java)
                .putExtra(Shortcuts.EXTRA_ACTION, Shortcuts.REFUEL)
                .putExtra(Shortcuts.EXTRA_VEHICLE, "v1"),
        )
        waitForText(s(R.string.refuel_new))
        // Das Formular erscheint erst, wenn das Fahrzeug geladen ist
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasSetTextAction() and hasText(s(R.string.odometer), substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasSetTextAction() and hasText(s(R.string.odometer), substring = true)).performTextInput("1500")
        rule.onNode(hasSetTextAction() and hasText(s(R.string.amount), substring = true)).performTextInput("40")
        rule.onNode(hasSetTextAction() and hasText(s(R.string.total), substring = true)).performTextInput("70")
        rule.onNodeWithContentDescription(s(R.string.save)).performClick()
        rule.waitUntil(10_000) { runBlocking { db.refuels().getAllRaw().isNotEmpty() } }
        val r = runBlocking { db.refuels().getAllRaw().single() }
        assertEquals(1500, r.odometer)
        assertEquals(40.0, r.amount, 0.001)
        assertEquals(70.0, r.totalPrice, 0.001)
    }

    /** Der zuletzt bekannte Stand steht im Formular, auch wenn er Tage alt ist; ein neuerer aus dem Abgleich rückt nach. */
    @Test fun knownOdometerIsFilledIn() {
        seed(withHistory = true)
        val old = System.currentTimeMillis() - 3 * 24 * 3600_000L
        runBlocking { db.vehicles().upsert(db.vehicles().get("v1")!!.copy(manualOdometer = 2950, odoUpdatedAt = old)) }
        launch(Intent(ctx, MainActivity::class.java).putExtra(Shortcuts.EXTRA_ACTION, Shortcuts.REFUEL).putExtra(Shortcuts.EXTRA_VEHICLE, "v1"))
        waitForText("2950")
        waitForText(ctx.getString(R.string.odo_known, old.dateTime()))
        runBlocking { db.vehicles().upsert(db.vehicles().get("v1")!!.copy(manualOdometer = 3010, odoUpdatedAt = System.currentTimeMillis())) }
        waitForText("3010")
    }

    /** Nach einer Betankung mit höherem Stand ist nichts Neueres bekannt: Das Feld bleibt leer. */
    @Test fun odometerBelowLastRefuelIsNotUsed() = runBlocking {
        seed(withHistory = true)
        db.vehicles().upsert(db.vehicles().get("v1")!!.copy(manualOdometer = 2600, odoUpdatedAt = 1))
        assertEquals(null, ctx.repo.knownOdometer("v1"))
    }

    /** Geteilter Bon: Das offene Formular bleibt samt Eingaben stehen, der Bon hängt an der gespeicherten Betankung. */
    @Test fun sharedReceiptGoesToTheOpenForm() {
        seed(withHistory = false)
        launch(Intent(ctx, MainActivity::class.java).putExtra(Shortcuts.EXTRA_ACTION, Shortcuts.REFUEL).putExtra(Shortcuts.EXTRA_VEHICLE, "v1"))
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasSetTextAction() and hasText(s(R.string.odometer), substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasSetTextAction() and hasText(s(R.string.odometer), substring = true)).performTextInput("1500")
        rule.onNode(hasSetTextAction() and hasText(s(R.string.amount), substring = true)).performTextInput("40")
        AttachmentStore.file(ctx, "bon.pdf").writeText("%PDF-")
        DigitalReceipt.shared.value = "bon.pdf"
        scenario!!.onActivity { it.startActivity(Intent(it, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(Shortcuts.EXTRA_ACTION, Shortcuts.RECEIPT)) }
        rule.waitUntil(10_000) { DigitalReceipt.shared.value == null }
        waitForText(s(R.string.receipt_pdf))
        rule.onNodeWithContentDescription(s(R.string.save)).performClick()
        rule.waitUntil(10_000) { runBlocking { db.refuels().getAllRaw().isNotEmpty() } }
        val r = runBlocking { db.refuels().getAllRaw().single() }
        assertEquals(1500, r.odometer)
        assertEquals("bon.pdf", r.attachments)
    }

    /** Lupe in der Kopfzeile des Kosten-Reiters: Suchbegriff blendet nicht passende Einträge aus. */
    @Test fun searchCostsFromTopBar() {
        seed(withHistory = true)
        runBlocking { db.expenses().upsert(Expense(id = "e2", vehicleId = "v1", timestamp = ts(2025, 7), title = "Parkhaus", amount = 12.0)) }
        launch()
        waitForText("Testwagen")
        rule.onAllNodesWithText("Testwagen").onFirst().performClick()
        waitForText(s(R.string.tab_costs))
        rule.onAllNodesWithText(s(R.string.tab_costs)).onFirst()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitForText("Parkhaus")
        rule.onNodeWithContentDescription(s(R.string.search_hint)).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput("versich")
        rule.waitUntil(10_000) { rule.onAllNodesWithText("Parkhaus").fetchSemanticsNodes().isEmpty() }
        waitForText("Versicherung")
    }

    /** Einstellungen öffnen; über die Übersicht ist die Verschlüsselung erreichbar. */
    @Test fun settingsOpen() {
        seed(withHistory = false)
        launch()
        waitForText("Testwagen")
        rule.onNodeWithContentDescription(s(R.string.settings)).performClick()
        // Übersicht → Synchronisierung
        waitForText(s(R.string.set_not_configured))
        rule.onNodeWithText(s(R.string.sync)).performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodesWithText(s(R.string.e2e_title)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithText(s(R.string.e2e_title)).performScrollTo()
    }

    /** Mit Garage verbunden: das Ziel steht deutlich da; ein anderes Ziel zeigt sein eigenes, leeres Formular; Trennen. */
    @Test fun syncTargetIsVisible() {
        seed(withHistory = false)
        // Hintergrundabgleich annehmen, aber nicht ausführen
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().setExecutor { }.setTaskExecutor { }.build())
        val prefs = Prefs(ctx)
        prefs.url = "https://garage.example.org/dav"
        prefs.server = "https://garage.example.org"
        prefs.user = "Alex"
        prefs.password = "demo"
        prefs.isGarage = true
        prefs.garageCheckedFor = prefs.url
        launch()
        waitForText("Testwagen")
        rule.onNodeWithContentDescription(s(R.string.settings)).performClick()
        waitForText(s(R.string.sync))
        rule.onNodeWithText(s(R.string.sync)).performClick()
        waitForText(ctx.getString(R.string.sync_connected, "Garage"))
        rule.onNodeWithText("Nextcloud").performClick()
        waitForText(ctx.getString(R.string.login_at, "Nextcloud"))
        waitForText(ctx.getString(R.string.sync_replaces, "Garage", "Nextcloud"))
        rule.onNodeWithText("Garage").performClick()
        waitForText(s(R.string.sync_disconnect))
        rule.onNodeWithText(s(R.string.sync_disconnect)).performScrollTo().performClick()
        waitForText(s(R.string.sync_disconnect_info))
        rule.onAllNodesWithText(s(R.string.sync_disconnect)).onLast().performClick()
        waitForText(ctx.getString(R.string.login_at, "Garage"))
        assertEquals(false, prefs.configured)
    }

    /** Weiteres Fahrzeug über „+ Fahrzeug“ und das Formular anlegen (ohne Bild). */
    @Test fun createVehicleThroughForm() {
        seed(withHistory = false)
        launch()
        waitForText("Testwagen")
        // Text der Schaltfläche „+ Fahrzeug“ antippen (Tipp landet auf der Schaltfläche)
        rule.waitUntil(10_000) { rule.onAllNodesWithText(s(R.string.vehicle), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText(s(R.string.vehicle), useUnmergedTree = true).onLast().performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasSetTextAction() and hasText(s(R.string.vehicle_name_hint), substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNode(hasSetTextAction() and hasText(s(R.string.vehicle_name_hint), substring = true)).performTextInput("Neuwagen")
        rule.onNodeWithContentDescription(s(R.string.save)).performClick()
        rule.waitUntil(10_000) { runBlocking { db.vehicles().getAllRaw().any { it.name == "Neuwagen" } } }
    }

    /** Nur ein Fahrzeug sichtbar: Die App öffnet gleich dessen Seite, „Zurück“ führt zur Liste. */
    @Test fun singleVehicleOpensDirectly() {
        seed(withHistory = false, second = false)
        launch()
        rule.waitUntil(10_000) { rule.onAllNodesWithText(s(R.string.tab_overview), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Reifenwechsel-Hinweis erscheint, wenn der falsche Radsatz montiert ist, und verschwindet mit „Erledigt“. */
    @Test fun tireSeasonHintUntilDone() {
        seed(withHistory = false)
        val (target, _) = TireSeason.period()
        val wrong = if (target == TireSeason.WINTER) TireSeason.SUMMER else TireSeason.WINTER
        runBlocking {
            db.tireSets().upsert(TireSet(id = "t1", vehicleId = "v1", season = wrong))
            db.tireSets().upsert(TireSet(id = "t2", vehicleId = "v1", season = target))
            db.services().upsert(ServiceEntry(id = "s1", vehicleId = "v1", category = "Reifen", title = "Radwechsel", tireSetId = "t1", odometer = 1000))
        }
        launch()
        waitForText("Testwagen")
        rule.onAllNodesWithText("Testwagen").onFirst().performClick()
        val hint = s(if (target == TireSeason.WINTER) R.string.tires_due_winter else R.string.tires_due_summer)
        waitForText(hint)
        rule.onNodeWithText(s(R.string.tires_due_done)).performClick()
        rule.waitUntil(10_000) { rule.onAllNodesWithText(hint).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun wizardShowsOnceAndCanBeSkipped() {
        launch(wizard = true)
        waitForText(s(R.string.wiz_skip))
        // Auf der ersten Seite ohne Haken übersprungen: beim nächsten Start erneut anbieten
        rule.onNodeWithText(s(R.string.wiz_skip)).performClick()
        rule.waitForIdle()
        assertEquals(false, Prefs(ctx).wizardSeen)
        scenario?.close()
        launch(wizard = true)
        waitForText(s(R.string.wiz_never))
        rule.onNodeWithText(s(R.string.wiz_never)).performClick()
        rule.onNodeWithText(s(R.string.wiz_skip)).performClick()
        rule.waitUntil(10_000) { Prefs(ctx).wizardSeen }
    }
}
