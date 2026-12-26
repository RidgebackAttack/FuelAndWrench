package de.spritbuch.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Betankungsformular in der echten App: laden, vorbelegen, rechnen, prüfen, speichern, löschen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h2000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefuelFormUiTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val db get() = ctx.repo.db
    private lateinit var scenario: ActivityScenario<MainActivity>

    @Before fun seed() {
        runBlocking {
            db.vehicles().upsert(Vehicle(id = "v1", name = "Kombi", initialOdometer = 1000, defaultFuelType = "Diesel"))
            db.vehicles().upsert(Vehicle(id = "v2", name = "Hybrid", initialOdometer = 500, driveType = "Plug-in-Hybrid", defaultFuelType = "Super E10", consumptionFormat = "perUnit"))
            db.refuels().upsert(FULL)
            db.refuels().upsert(FOREIGN)
            db.refuels().upsert(CHARGE)
        }
        Prefs(ctx).wizardSeen = true
        scenario = ActivityScenario.launch(Intent(ctx, MainActivity::class.java))
        waitFor("Kombi")
    }

    @After fun close() = scenario.close()

    private fun s(id: Int, vararg args: Any) = ctx.getString(id, *args)
    private fun waitFor(text: String) = rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun field(label: String) = rule.onNode(hasSetTextAction() and hasText(label))
    private fun value(label: String) = field(label).fetchSemanticsNode().config[SemanticsProperties.EditableText].text
    private fun tap(text: String) = rule.onAllNodes(hasText(text) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)

    private fun open(vehicle: String, id: String) {
        rule.runOnUiThread { NavHook.get()!!.navigate("refuelEdit/$vehicle/$id") }
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction() and hasText(s(R.string.note))).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
    }

    private fun save() = rule.onNodeWithContentDescription(s(R.string.save)).performClick()

    private fun unchangedAfterSaving(r: Refuel) {
        open(r.vehicleId, r.id)
        save()
        rule.waitUntil(10_000) { runBlocking { db.refuels().get(r.id)!!.updatedAt != r.updatedAt } }
        assertEquals(r, runBlocking { db.refuels().get(r.id)!! }.copy(updatedAt = r.updatedAt))
    }

    private fun added(): Refuel {
        val old = setOf(FULL.id, FOREIGN.id, CHARGE.id)
        rule.waitUntil(10_000) { runBlocking { db.refuels().getAllRaw().any { it.id !in old } } }
        return runBlocking { db.refuels().getAllRaw().single { it.id !in old } }
    }

    @Test fun savingWithoutChangesKeepsEverything() = unchangedAfterSaving(FULL)
    @Test fun foreignCurrencyStaysExact() = unchangedAfterSaving(FOREIGN)
    @Test fun chargeKeepsItsFields() = unchangedAfterSaving(CHARGE)

    @Test fun newRefuelStartsWithTheLastChoices() {
        open("v1", "new")
        field(s(R.string.odometer)).performTextReplacement("3500")
        field(s(R.string.amount)).performTextInput("40")
        field(s(R.string.price_per_unit, "l")).performTextInput("1,5")
        assertEquals("60,00", value(s(R.string.total)))
        field(s(R.string.total)).performTextReplacement("70")
        assertEquals("1,750", value(s(R.string.price_per_unit, "l")))
        save()
        val r = added()
        assertEquals(listOf(3500, 40.0, 70.0), listOf(r.odometer, r.amount, r.totalPrice))
        assertEquals(listOf("Diesel", "Nordoel", "Sparsam", "Autobahn", "Winterreifen"), listOf(r.fuelType, r.stationBrand, r.drivingStyle, r.routeType, r.tireType))
        assertEquals("nur gewählte Angaben, nichts vom Bon", listOf("", "", "", null), listOf(r.extras, r.note, r.stationAddress, r.latitude))
        assertTrue(r.fullTank && !r.missedPrevious)
    }

    @Test fun newChargeKnowsTheUsualPlace() {
        open("v2", "new")
        if (rule.onAllNodesWithText(s(R.string.charge_new)).fetchSemanticsNodes().isEmpty()) tap(s(R.string.charge))
        waitFor(s(R.string.charge_location))
        field(s(R.string.odometer)).performTextReplacement("950")
        field(s(R.string.energy)).performTextInput("8,2")
        field(s(R.string.total)).performTextInput("2,46")
        field(s(R.string.soc_before)).performTextInput("20")
        field(s(R.string.soc_after)).performTextInput("130")
        save()
        val r = added()
        assertEquals(listOf(ELECTRIC, "Zuhause", 20, 100), listOf(r.fuelType, r.chargeLocation, r.socStart, r.socEnd))
        assertEquals(8.2, r.amount, 0.001)
    }

    @Test fun missingValuesAreReported() {
        open("v1", "new")
        field(s(R.string.odometer)).performTextReplacement("")
        save()
        waitFor(s(R.string.err_enter_odometer))
        field(s(R.string.odometer)).performTextReplacement("3500")
        save()
        waitFor(s(R.string.err_enter_amount))
    }

    @Test fun inputSurvivesRecreation() {
        open("v1", "new")
        field(s(R.string.odometer)).performTextReplacement("3500")
        field(s(R.string.amount)).performTextInput("41,5")
        field(s(R.string.note)).performTextInput("Autohof")
        tap("Anhänger")
        tap("Zügig")
        scenario.recreate()
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction() and hasText(s(R.string.note))).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf("3500", "41,5", "Autohof"), listOf(s(R.string.odometer), s(R.string.amount), s(R.string.note)).map(::value))
        field(s(R.string.total)).performTextInput("60")
        save()
        val r = added()
        assertEquals(listOf("Anhänger", "Zügig", "Autohof"), listOf(r.extras, r.drivingStyle, r.note))
    }

    @Test fun deleting() {
        open("v1", FULL.id)
        rule.onNodeWithContentDescription(s(R.string.delete)).performClick()
        waitFor(s(R.string.refuel_delete_q))
        rule.onAllNodes(hasText(s(R.string.delete)) and hasClickAction()).onLast().performClick()
        rule.waitUntil(10_000) { runBlocking { db.refuels().get(FULL.id)!!.deleted } }
    }

    private companion object {
        const val T = 1_780_000_000_000L
        const val DAY = 86_400_000L
        /** Alle Angaben, die eine Betankung haben kann. */
        val FULL = Refuel(
            id = "full", vehicleId = "v1", timestamp = T, odometer = 3000, amount = 50.0, totalPrice = 80.0, fullTank = false, missedPrevious = true,
            fuelType = "Diesel", stationBrand = "Nordoel", stationAddress = "Hafenstraße 1, Musterstadt", latitude = 50.1, longitude = 8.2,
            extras = "Anhänger|Klimaanlage", drivingStyle = "Sparsam", routeType = "Autobahn", tireType = "Winterreifen", note = "Notiz",
            obcConsumption = 6.4, updatedAt = 1, checkOk = "PRICE", attachments = "bon.pdf",
        )
        val FOREIGN = Refuel(
            id = "foreign", vehicleId = "v1", timestamp = T - DAY, odometer = 2500, amount = 20.0, totalPrice = 298.4 / 7.46, fuelType = "Diesel",
            drivingStyle = "Normal", routeType = "Stadt", updatedAt = 1, payCurrency = "DKK", payTotal = 298.4, fxRate = 7.46,
        )
        val CHARGE = Refuel(
            id = "charge", vehicleId = "v2", timestamp = T, odometer = 900, amount = 9.5, totalPrice = 2.85, fuelType = ELECTRIC, updatedAt = 1,
            chargeLocation = "Zuhause", socStart = 15, socEnd = 90, obcConsumption = 5.0,
        )
    }
}
