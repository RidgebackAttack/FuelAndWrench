package de.spritbuch.app

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Nur zum Vergleich: Inhalt und Lage aller Elemente der Bildschirme als Text. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManualScreenshotsDump {
    @get:Rule val rule = createEmptyComposeRule()
    private val ctx: android.content.Context = ApplicationProvider.getApplicationContext()
    private val db get() = ctx.repo.db
    private lateinit var dir: File
    private fun s(id: Int) = ctx.getString(id)

    @Test @Config(sdk = [34], qualifiers = "de-w411dp-h6000dp-mdpi") fun hoch() = dump("hoch")
    @Test @Config(sdk = [34], qualifiers = "de-w1280dp-h800dp-land-mdpi") fun quer() = dump("quer")

    private fun settle() = repeat(6) { Thread.sleep(60); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); runCatching { rule.waitForIdle() }; rule.mainClock.advanceTimeBy(200) }

    private fun shot(name: String, block: () -> Unit) {
        val text = runCatching {
            block()
            settle()
            val roots = rule.onAllNodes(isRoot(), useUnmergedTree = true)
            (0 until roots.fetchSemanticsNodes().size).joinToString("\n=====\n") { roots[it].printToString(Int.MAX_VALUE) }
        }.getOrElse { "FEHLER $it" }
        File(dir, "$name.txt").writeText(text.replace(Regex("Node #\\d+"), "Node").replace(Regex("androidx\\.compose\\.ui\\.\\S+@[0-9a-f]+"), "X").replace(Regex("[\\w.$]+@[0-9a-f]{4,}"), "X"))
    }

    private fun go(route: String) = rule.runOnUiThread { NavHook.get()!!.navigate(route) }
    private fun click(t: String) = rule.onAllNodes(hasText(t) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)

    private fun dump(sub: String) {
        org.junit.Assume.assumeTrue(System.getProperty("fw.manual") == "true")
        dir = File(System.getProperty("fw.manualDir") ?: "build/manual", "de/$sub").apply { mkdirs() }
        DemoData.seed(db)
        DemoData.seedDocuments(ctx, db)
        val car = DemoData.CAR
        val bike = DemoData.BIKE
        runBlocking {
            db.services().upsert(ServiceEntry(id = "x-oel", vehicleId = car, timestamp = 1_780_000_000_000, odometer = 150_000, title = "Nachgefüllt", category = OIL_TOPUP, oilAmount = 0.5))
            db.services().upsert(ServiceEntry(id = "x-reifen", vehicleId = bike, timestamp = 1_780_000_000_000, odometer = 15_000, title = "Reifen", category = "Reifen", treadDepth = "V:1.5:6.0"))
            db.refuels().upsert(Refuel(id = "x-code", vehicleId = car, timestamp = 1_700_000_000_000, odometer = 100, amount = 10.0, totalPrice = 15.0, fuelType = "17"))
            db.vehicles().upsert(Vehicle(id = "x-ev", name = "Stromer", vehicleType = "Auto", driveType = "Elektro", defaultFuelType = ELECTRIC, batteryCapacity = 60.0))
            for (i in 0..8) db.refuels().upsert(Refuel(id = "x-l$i", vehicleId = "x-ev", timestamp = 1_780_000_000_000 + i * 86_400_000L * 9, odometer = 1000 + i * 300, amount = 50.0 + i, totalPrice = 15.0 + i, fuelType = ELECTRIC, chargeLocation = listOf("Zuhause", "AC", "DC")[i % 3], tireType = "Sommerreifen", routeType = listOf("Stadt", "Autobahn")[i % 2], drivingStyle = listOf("Sparsam", "Normal")[i % 2]))
        }
        Prefs(ctx).run { wizardSeen = true; tripDayView = true; setTabShown(Tabs.TRIPS, true) }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(ctx, MainActivity::class.java))
        rule.waitUntil(10_000) { rule.onAllNodesWithText(DemoData.CAR_NAME).fetchSemanticsNodes().isNotEmpty() }
        shot("fahrzeuge") { }
        for (v in listOf(car, bike, "x-ev")) {
            shot("fahrzeug-$v") { go("vehicle/$v") }
            for ((n, t) in listOf("tanken" to R.string.tab_refuels_short, "service" to R.string.tab_service, "kosten" to R.string.tab_costs, "fahrten" to R.string.tab_trips)) shot("fahrzeug-$v-$n") { click(s(t)) }
            shot("bearbeiten-$v") { go("vehicleEdit/$v") }
            shot("statistik-$v") { go("stats/$v") }
            shot("steckbrief-$v") { go("specs/$v") }
            shot("tanken-neu-$v") { go("refuelEdit/$v/new") }
            for (k in listOf("new", "new-wheel", "new-hu")) shot("service-$k-$v") { go("serviceEdit/$v/$k") }
            shot("erinnerung-neu-$v") { go("reminderEdit/$v/new") }
            shot("erinnerung-ablauf-$v") { click(s(R.string.rem_kind_expiry)) }
            shot("radsatz-neu-$v") { go("tireSetEdit/$v/new") }
            shot("kosten-neu-$v") { go("expenseEdit/$v/new") }
            shot("dokument-neu-$v") { go("docEdit/$v/new") }
        }
        val (sv, rem, sets, ex) = runBlocking { listOf(db.services().forVehicle(car) + db.services().forVehicle(bike), db.reminders().forVehicle(car) + db.reminders().forVehicle(bike), db.tireSets().forVehicle(car) + db.tireSets().forVehicle(bike), db.expenses().forVehicle(car)) }
        sv.filterIsInstance<ServiceEntry>().distinctBy { it.category + it.oilChange + it.vehicleId }.sortedBy { it.id }.forEach { shot("service-${it.id}") { go("serviceEdit/${it.vehicleId}/${it.id}") } }
        rem.filterIsInstance<Reminder>().sortedBy { it.title + it.vehicleId }.forEachIndexed { i, r -> shot("erinnerung-$i") { go("reminderEdit/${r.vehicleId}/${r.id}") } }
        sets.filterIsInstance<TireSet>().sortedBy { it.id }.forEach { t ->
            shot("radsatz-${t.id}") { go("tireSetEdit/${t.vehicleId}/${t.id}") }
            shot("erneuern-${t.id}") { go("tireRenew/${t.vehicleId}/${t.id}") }
        }
        ex.filterIsInstance<Expense>().sortedBy { it.id }.take(1).forEach { shot("kosten-${it.id}") { go("expenseEdit/$car/${it.id}") } }
        shot("tanken-dk") { go("refuelEdit/$car/${DemoData.DK_REFUEL}") }
        shot("einstellungen") { go("settings") }
        for (x in SettingsSections.all) if (x.key != "obd") shot("einstellungen-${x.key}") { go("settings/${x.key}") }
        shot("assistent-0") { go("wizard") }
        shot("assistent-1") { click(s(R.string.wiz_start)) }
        for (i in 2..7) shot("assistent-$i") { click(s(R.string.wiz_next)) }
        scenario.close()
    }
}
