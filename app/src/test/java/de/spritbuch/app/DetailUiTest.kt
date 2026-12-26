package de.spritbuch.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fahrzeugseite in der echten App: Suche, Auswahl von Fahrten, Kilometerstand, Erinnerungen und Importe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailUiTest : AppUiTest() {
    override suspend fun seed() {
        listOf(CAR, Vehicle(id = "zwei", name = "Zweitwagen", defaultFuelType = "Diesel")).forEach { db.vehicles().upsert(it) }
        listOf("Parkhaus", "Versicherung").forEach { db.expenses().upsert(Expense(id = it, vehicleId = CAR.id, timestamp = T, title = it, amount = 12.0)) }
        listOf("Bremsen", "Zahnriemen").forEach { db.services().upsert(ServiceEntry(id = it, vehicleId = CAR.id, timestamp = T, odometer = 5000, title = it, category = "Wartung")) }
        (1..3).forEach { db.trips().upsert(Trip(id = "fahrt$it", vehicleId = CAR.id, startTime = T + it * 3_600_000L, endTime = T + it * 3_600_000L + 900_000, startKm = 5000 + it * 10, endKm = 5010 + it * 10)) }
        db.reminders().upsert(Reminder(id = "oel", vehicleId = CAR.id, title = "Ölwechsel", intervalKm = 15_000, lastDoneKm = 1000, warnBeforeKm = 700, lastDoneDate = T))
    }

    private fun openVehicle() = open("vehicle/${CAR.id}", s(R.string.kpi_odometer_tap))
    private fun button(id: Int) = rule.onNodeWithContentDescription(s(id)).performClick()
    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size
    private fun waitGone(text: String) = rule.waitUntil(10_000) { count(text) == 0 }
    private fun search() = rule.onNode(hasSetTextAction())

    @Test fun eachTabKeepsItsOwnSearch() {
        openVehicle()
        tap(s(R.string.tab_service)); waitFor("Zahnriemen")
        button(R.string.search_hint)
        rule.waitUntil(10_000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        search().performTextInput("bremse")
        waitGone("Zahnriemen")
        tap(s(R.string.tab_costs)); waitFor("Parkhaus")
        rule.waitForIdle()
        assertEquals("Suche gilt nur für ihren Reiter", 1, count("Versicherung"))
        search().performTextInput("park")
        waitGone("Versicherung")
        tap(s(R.string.tab_service)); waitFor("Bremsen")
        rule.waitForIdle()
        assertEquals(0, count("Zahnriemen"))
        // Ein Reiter ohne Suche beendet sie
        tap(s(R.string.tab_overview)); waitFor(s(R.string.kpi_odometer_tap))
        tap(s(R.string.tab_service)); waitFor("Zahnriemen")
    }

    @Test fun deleteSelectedTrips() {
        openVehicle()
        tap(s(R.string.tab_trips))
        rule.waitUntil(10_000) { rule.onAllNodes(hasContentDescription(s(R.string.trips_select_start))).fetchSemanticsNodes().isNotEmpty() }
        button(R.string.trips_select_start); waitFor(s(R.string.trips_selected, 0))
        button(R.string.trips_delete_selected); waitFor(s(R.string.trips_select_empty))
        button(R.string.trips_select_all); waitFor(s(R.string.trips_selected, 3))
        button(R.string.trips_select_none); waitFor(s(R.string.trips_selected, 0))
        button(R.string.trips_select_all); waitFor(s(R.string.trips_selected, 3))
        button(R.string.trips_delete_selected)
        val three = plural(R.plurals.pl_trips, 3)
        waitFor(s(R.string.trips_delete_title, three))
        rule.onAllNodes(hasText(s(R.string.delete)) and hasClickAction()).onLast().performClick()
        waitUntil { db.trips().forVehicle(CAR.id).isEmpty() }
        waitFor(s(R.string.trips_deleted, three))
        rule.onNodeWithContentDescription(s(R.string.vehicle_edit)).assertExists()
    }

    @Test fun enterOdometer() {
        openVehicle()
        tap(s(R.string.kpi_odometer_tap)); waitFor(s(R.string.current_reading))
        field(s(R.string.current_reading)).performTextReplacement("9876")
        tap(s(R.string.save))
        waitUntil { db.vehicles().get(CAR.id)!!.manualOdometer == 9876 }
    }

    @Test fun completeReminder() {
        openVehicle()
        tap("Ölwechsel"); waitFor(s(R.string.done))
        tap(s(R.string.done))
        waitFor(s(R.string.done_service_created))
        assertTrue(runBlocking { db.services().forVehicle(CAR.id) }.any { it.title == "Ölwechsel" })
    }

    // ---- Import ----
    /** Import über [button] im Reiter [tab] starten und dem Dateiauswähler [csv] unterschieben. */
    private fun pick(tab: Int, button: Int, csv: String) {
        openVehicle()
        tap(s(tab)); rule.waitForIdle()
        button(button)
        rule.waitForIdle()
        val uri = Uri.parse("content://test/import.csv")
        scenario.onActivity {
            shadowOf(it.contentResolver).registerInputStream(uri, csv.byteInputStream())
            val shadow = shadowOf(it)
            shadow.receiveResult(shadow.nextStartedActivityForResult.intent, Activity.RESULT_OK, Intent().setData(uri))
        }
    }

    @Test fun importRefuels() {
        pick(
            R.string.tab_refuels_short, R.string.cd_spritmonitor_import,
            "Datum;Km-Stand;Spritmenge;Kosten;Währung;Tankart;Reifen;Strecken;Fahrweise;Kraftstoff;Bemerkung\n" +
                "01.10.2026;100000,00;50,00;85,00;EUR;1;1;1;1;1;\n15.10.2026;100700,00;50,00;745,00;DKK;1;1;1;1;1;Test",
        )
        rule.waitForIdle()
        println("BAUM-IMPORT " + rule.onAllNodes(androidx.compose.ui.test.isRoot()).printToString(Int.MAX_VALUE).lines().filter { "Text = " in it }.joinToString("\nBAUM "))
        rule.onAllNodes(hasSetTextAction() and hasText("DKK", substring = true)).onLast().performTextReplacement("7,45")
        rule.waitForIdle()
        tap("Anhänger")
        tap(s(R.string.do_import))
        waitFor(s(R.string.imported_n, 2))
        val refuels = runBlocking { db.refuels().forVehicle(CAR.id) }.sortedBy { it.odometer }
        assertEquals(listOf(85.0, 100.0), refuels.map { it.totalPrice })
        assertTrue(refuels.all { it.extras == "Anhänger" && it.tireType.isNotEmpty() })
    }

    @Test fun importCosts() {
        pick(R.string.tab_costs, R.string.cd_cost_import, "Datum;Kostenart;Kosten;Km-Stand\n01.10.2026;Versicherung;300,00;\n02.10.2026;Wartung;120,00;6000")
        waitFor(s(R.string.cost_import))
        tap(s(R.string.do_import))
        waitFor(s(R.string.imported_n, 2))
        assertTrue(runBlocking { db.expenses().forVehicle(CAR.id) }.any { it.amount == 300.0 })
        assertTrue(runBlocking { db.services().forVehicle(CAR.id) }.any { it.cost == 120.0 && it.odometer == 6000 })
    }

    @Test fun importServices() {
        pick(R.string.tab_service, R.string.cd_service_import, "Datum;Titel;Kosten;Km-Stand\n01.10.2026;Klimaservice;89,00;6000")
        waitFor(s(R.string.service_import))
        tap(s(R.string.do_import))
        waitFor(s(R.string.imported_n, 1))
        assertTrue(runBlocking { db.services().forVehicle(CAR.id) }.any { it.title == "Klimaservice" && it.cost == 89.0 })
    }

    private companion object {
        const val T = 1_780_000_000_000L
        val CAR = Vehicle(id = "auto", name = "Kombi", defaultFuelType = "Diesel", initialOdometer = 1000, manualOdometer = 6000)
    }
}
