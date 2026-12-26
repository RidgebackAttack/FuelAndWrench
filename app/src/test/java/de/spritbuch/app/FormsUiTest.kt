package de.spritbuch.app

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bearbeiten-Bildschirme in der echten App: Speichern ohne Änderung lässt alles, wie es war; Eingaben überstehen das Neuerstellen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormsUiTest : AppUiTest() {
    override suspend fun seed() {
        listOf(CAR, BIKE).forEach { db.vehicles().upsert(it) }
        listOf(SUMMER, WINTER).forEach { db.tireSets().upsert(it) }
        listOf(HU, OIL, TOPUP, WHEELS, TIRES).forEach { db.services().upsert(it) }
        listOf(BY_KM, EXPIRY).forEach { db.reminders().upsert(it) }
    }

    /** Öffnen, speichern, vergleichen; [edited] = Zeitpunkt der letzten Änderung. */
    private fun <T> unchanged(route: String, text: String, expected: T, load: suspend () -> T, edited: (T) -> Long, same: (T) -> T) {
        open(route, text)
        save()
        waitUntil { edited(load()) != edited(expected) }
        assertEquals(expected, same(runBlocking { load() }))
    }

    private fun unchanged(v: Vehicle) = unchanged("vehicleEdit/${v.id}", s(R.string.vehicle_name_hint), v, { db.vehicles().get(v.id)!! }, { it.updatedAt }) { it.copy(updatedAt = v.updatedAt) }
    private fun unchanged(e: ServiceEntry, text: String) = unchanged("serviceEdit/${e.vehicleId}/${e.id}", text, e, { db.services().get(e.id)!! }, { it.updatedAt }) { it.copy(updatedAt = e.updatedAt) }
    private fun unchanged(t: TireSet) = unchanged("tireSetEdit/${t.vehicleId}/${t.id}", s(R.string.tire_dot_title), t, { db.tireSets().get(t.id)!! }, { it.updatedAt }) { it.copy(updatedAt = t.updatedAt) }
    private fun unchanged(r: Reminder) = unchanged("reminderEdit/${r.vehicleId}/${r.id}", s(R.string.rem_kind_expiry), r, { db.reminders().get(r.id)!! }, { it.updatedAt }) { it.copy(updatedAt = r.updatedAt) }

    private fun lastField(label: String) = rule.onAllNodes(hasSetTextAction() and hasText(label)).onLast()

    // ---- Fahrzeug ----
    @Test fun carUnchanged() = unchanged(CAR)
    @Test fun bikeUnchanged() = unchanged(BIKE)

    @Test fun newVehicle() {
        open("vehicleEdit/new", s(R.string.vehicle_name_hint))
        save()
        waitFor(s(R.string.err_enter_name))
        field(s(R.string.vehicle_name_hint)).performTextInput(" Roller ")
        tap(lbl("Elektro"))
        field(s(R.string.battery_capacity)).performTextInput("58")
        scenario.recreate()
        waitFor(s(R.string.vehicle_name_hint))
        rule.waitForIdle()
        assertEquals(" Roller ", value(s(R.string.vehicle_name_hint)))
        save()
        waitUntil { db.vehicles().getAllRaw().any { it.name == "Roller" } }
        val v = runBlocking { db.vehicles().getAllRaw().single { it.name == "Roller" } }
        assertEquals(listOf("Elektro", ELECTRIC, 58.0, "", null), listOf(v.driveType, v.defaultFuelType, v.batteryCapacity, v.registration, v.tankCapacity))
        waitFor(s(R.string.tab_overview))
    }

    @Test fun deleteVehicle() {
        open("vehicleEdit/${BIKE.id}", s(R.string.vehicle_name_hint))
        delete(s(R.string.vehicle_delete_q))
        waitUntil { db.vehicles().get(BIKE.id)!!.deleted }
    }

    // ---- Service ----
    @Test fun inspectionUnchanged() = unchanged(HU, s(R.string.hu_result))
    @Test fun oilChangeUnchanged() = unchanged(OIL, s(R.string.oil_filled_amount))
    @Test fun oilTopUpUnchanged() = unchanged(TOPUP, s(R.string.oil_amount))
    @Test fun wheelChangeUnchanged() = unchanged(WHEELS, s(R.string.removed_stored))
    @Test fun tiresWithoutSetsUnchanged() = unchanged(TIRES, s(R.string.tip_tire_sets))

    @Test fun newWheelChange() {
        open("serviceEdit/${CAR.id}/new-wheel", s(R.string.more_details))
        val first = Options.tirePositions("Auto").first().first
        field(s(R.string.stored)).performTextInput("5,5")
        field(s(R.string.mounted)).performTextInput("7")
        scenario.recreate()
        waitFor(s(R.string.more_details))
        rule.waitForIdle()
        assertEquals("5,5", value(s(R.string.stored)))
        save()
        waitUntil { db.services().forVehicle(CAR.id).any { it.title == s(R.string.wheel_change) } }
        val e = runBlocking { db.services().forVehicle(CAR.id).single { it.title == s(R.string.wheel_change) } }
        assertEquals("Reifen", e.category)
        assertEquals(setOf(SUMMER.id, WINTER.id), setOf(e.tireSetId, e.removedTireSetId))
        assertEquals(5.5, TreadCodec.parse(e.treadDepth).getValue(first).old)
    }

    @Test fun titleFollowsTheCategory() {
        open("serviceEdit/${CAR.id}/new", s(R.string.what_done))
        save()
        waitFor(s(R.string.err_enter_title))
        field(s(R.string.what_done)).performTextInput("Bremsen")
        field(s(R.string.cost)).performTextInput("310,50")
        save()
        waitUntil { db.services().forVehicle(CAR.id).any { it.title == "Bremsen" } }
        val e = runBlocking { db.services().forVehicle(CAR.id).single { it.title == "Bremsen" } }
        assertEquals(listOf("Wartung", 310.5, false, ""), listOf(e.category, e.cost, e.oilChange, e.tireSetId))
    }

    @Test fun deleteService() {
        open("serviceEdit/${CAR.id}/${HU.id}", s(R.string.hu_result))
        delete(s(R.string.service_delete_q))
        waitUntil { db.services().get(HU.id)!!.deleted }
    }

    // ---- Steckbrief ----
    @Test fun specsUnchanged() = unchanged("specs/${CAR.id}", s(R.string.specs_order), CAR, { db.vehicles().get(CAR.id)!! }, { it.updatedAt }) { it.copy(updatedAt = CAR.updatedAt, specsUpdatedAt = CAR.specsUpdatedAt) }

    @Test fun specsEdited() {
        open("specs/${CAR.id}", s(R.string.specs_order))
        field(Specs.name("battery")).performTextReplacement("95 Ah")
        tap(s(R.string.specs_custom_add))
        rule.waitForIdle()
        lastField(s(R.string.specs_custom_label)).performTextInput("Lack")
        lastField(s(R.string.specs_value)).performTextInput("Blau")
        tap(s(R.string.specs_add_bundle))
        scenario.recreate()
        waitFor(s(R.string.specs_order))
        rule.waitForIdle()
        assertEquals("95 Ah", value(Specs.name("battery")))
        save()
        waitUntil { db.vehicles().get(CAR.id)!!.updatedAt != CAR.updatedAt }
        val after = Specs.of(runBlocking { db.vehicles().get(CAR.id)!! })
        val new = listOf(SpecField("battery", "95 Ah"), SpecField(Specs.CUSTOM, "Blau", "Lack"))
        assertEquals("Neue Felder bleiben außerhalb des Bündels, das leere fällt weg", Specs.of(CAR).toMutableList().apply { addAll(3, new) }, after)
    }

    // ---- Radsatz ----
    @Test fun sameTiresUnchanged() = unchanged(SUMMER)
    @Test fun differentTiresUnchanged() = unchanged(WINTER)

    @Test fun swapAxles() {
        open("tireSetEdit/${CAR.id}/${WINTER.id}", s(R.string.tire_dot_title))
        tap(s(R.string.tire_swap))
        waitFor(s(R.string.tire_swap_q))
        rule.waitForIdle()
        rule.onAllNodes(hasText(s(R.string.tire_swap)) and hasClickAction()).onLast().performClick()
        waitUntil { db.tireSets().get(WINTER.id)!!.brandFront == WINTER.brandRear }
    }

    @Test fun renewRearTires() {
        open("tireRenew/${CAR.id}/${WINTER.id}", s(R.string.tire_renew_which))
        tap(s(R.string.front_axle))
        rule.waitForIdle()
        tap(s(R.string.rear_axle))
        rule.waitForIdle()
        assertEquals("Reifen der gewählten Achse", WINTER.modelRear, value(s(R.string.tire_name_hint)))
        field(s(R.string.tire_name_hint)).performTextReplacement("Neu 5")
        field(s(R.string.cost)).performTextInput("280")
        save()
        waitUntil { db.tireSets().get(WINTER.id)!!.modelRear == "Neu 5" }
        val t = runBlocking { db.tireSets().get(WINTER.id)!! }
        assertEquals("bisherige Hinterreifen nach vorn", WINTER.modelRear, t.modelFront)
        val e = runBlocking { db.services().forVehicle(CAR.id).single { it.renewedSetId == WINTER.id } }
        assertEquals(listOf(280.0, "Reifen"), listOf(e.cost, e.category))
    }

    // ---- Erinnerung ----
    @Test fun intervalUnchanged() = unchanged(BY_KM)

    @Test fun expiryUnchanged() {
        open("reminderEdit/${CAR.id}/${EXPIRY.id}", s(R.string.expiry_info))
        save()
        waitUntil { db.reminders().get(EXPIRY.id)!!.updatedAt != EXPIRY.updatedAt }
        assertEquals(EXPIRY, runBlocking { db.reminders().get(EXPIRY.id)!! }.copy(updatedAt = EXPIRY.updatedAt, lastDoneDate = EXPIRY.lastDoneDate))
    }

    @Test fun newInspectionReminder() {
        open("reminderEdit/${CAR.id}/new", s(R.string.hu_preset))
        save()
        waitFor(s(R.string.err_enter_title))
        tap(s(R.string.hu_preset))
        field(s(R.string.last_done_at)).performTextReplacement("4000")
        scenario.recreate()
        waitFor(s(R.string.hu_preset))
        rule.waitForIdle()
        save()
        waitUntil { db.reminders().forVehicle(CAR.id).any { it.title == s(R.string.hu_title) && it.intervalMonths == 24 && it.lastDoneKm == 4000 && it.intervalKm == 0 } }
    }

    @Test fun deleteReminder() {
        open("reminderEdit/${CAR.id}/${BY_KM.id}", s(R.string.by_distance))
        delete(s(R.string.reminder_delete_q))
        waitUntil { db.reminders().get(BY_KM.id)!!.deleted }
    }

    // ---- Assistent ----
    @Test fun wizard() {
        open("wizard", s(R.string.welcome_title))
        tap(s(R.string.wiz_start)); waitFor(s(R.string.wiz_data_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_vehicle_title))
        tap(s(R.string.wiz_vehicle_add)); waitFor(s(R.string.wiz_vehicle_hint))
        field(s(R.string.vehicle_name_hint)).performTextInput("Oldtimer")
        field(s(R.string.wiz_vehicle_odo)).performTextInput("88000")
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_specs_title))
        waitUntil { db.vehicles().getAllRaw().any { it.name == "Oldtimer" } }
        rule.waitForIdle()
        field(Specs.name("oil_spec")).performTextReplacement("20W-50")
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_rem_km_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_remset_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_extras_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_done_title))
        tap(s(R.string.wiz_back)); waitFor(s(R.string.wiz_extras_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_done_title))
        tap(s(R.string.wiz_finish))
        rule.waitUntil(10_000) { NavHook.get()!!.currentDestination?.route != "wizard" }
        val v = runBlocking { db.vehicles().getAllRaw().single { it.name == "Oldtimer" } }
        assertEquals(88_000, v.initialOdometer)
        assertEquals("20W-50", Specs.value(v, "oil_spec"))
    }

    /** Im großen Steckbrief Eingetragenes zeigt der Assistent danach auch – und löscht es mit „Weiter“ nicht wieder. */
    @Test fun wizardAfterTheFullSpecs() {
        open("wizard", s(R.string.welcome_title))
        tap(s(R.string.wiz_start)); waitFor(s(R.string.wiz_data_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_vehicle_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_specs_title))
        rule.waitForIdle()
        field(Specs.name("hsn")).performTextInput("0005")
        tap(s(R.string.wiz_specs_open)); waitFor(s(R.string.specs_order))
        rule.waitForIdle()
        assertEquals("0005", value(Specs.name("hsn")))
        field(Specs.name("tsn")).performTextInput("ABC")
        save()
        waitFor(s(R.string.wiz_specs_text))
        rule.waitForIdle()
        assertEquals("ABC", value(Specs.name("tsn")))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_rem_km_title))
        val v = runBlocking { db.vehicles().get(CAR.id)!! }
        assertEquals(listOf("0005", "ABC", "5W-30"), listOf("hsn", "tsn", "oil_spec").map { Specs.value(v, it) })
    }

    @Test fun wizardKeepsTemplatesOnRecreation() {
        open("wizard", s(R.string.welcome_title))
        tap(s(R.string.wiz_start)); waitFor(s(R.string.wiz_data_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_vehicle_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_specs_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_rem_km_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_remset_title))
        val before = Prefs(ctx).reminderTemplates
        scenario.recreate()
        waitFor(s(R.string.wiz_remset_title))
        tap(s(R.string.wiz_next)); waitFor(s(R.string.wiz_extras_title))
        assertEquals(before, Prefs(ctx).reminderTemplates)
    }

    private companion object {
        const val T = 1_780_000_000_000L
        val CAR = Vehicle(
            id = "auto", name = "Kombi", plate = "XX-YY 1", defaultFuelType = "Diesel", tankCapacity = 70.0, initialOdometer = 1000, manualOdometer = 9000, updatedAt = 1,
            driveType = "Hybrid", photoOrder = "sequence", specsUpdatedAt = 1,
            specs = Specs.encode(
                listOf(
                    SpecField("oil_spec", "5W-30"), SpecField(Specs.LINE, "—"), SpecField(Specs.CUSTOM, "Rot", "Farbe"),
                    SpecField(Specs.SECTION, "Bremsen"), SpecField(Specs.CUSTOM, "12345", "Beläge"), SpecField(Specs.SUB, "hinten"), SpecField(Specs.CUSTOM, "67890", "Scheiben"),
                ),
            ),
        )
        val BIKE = Vehicle(
            id = "rad", name = "Naked Bike", defaultFuelType = "Super E10", tankCapacity = 17.4, vehicleType = "Motorrad", registration = "03-10", updatedAt = 1,
            driveType = "Plug-in-Hybrid", batteryCapacity = 12.5, distanceUnit = "mi", volumeUnit = "gal_uk", consumptionFormat = "perUnit", currency = "DKK", archived = true,
        )
        val SUMMER = TireSet(id = "sommer", vehicleId = CAR.id, season = "Sommerreifen", brandFront = "Conti", modelFront = "S7", sizeFront = "225/50 R17", brandRear = "Conti", modelRear = "S7", sizeRear = "225/50 R17", note = "Keller", updatedAt = 1, dotFront = "2321", dotRear = "2321")
        val WINTER = TireSet(id = "winter", vehicleId = CAR.id, season = "Winterreifen", brandFront = "Nokian", modelFront = "W1", sizeFront = "225/50 R17", brandRear = "Nokian", modelRear = "W2", sizeRear = "245/45 R17", updatedAt = 1, dotFront = "4019")
        private fun entry(id: String, vehicle: String, title: String, category: String) = ServiceEntry(id = id, vehicleId = vehicle, timestamp = T, odometer = 5000, title = title, category = category, cost = 99.9, workshop = "Meister", note = "Notiz", updatedAt = 1, attachments = "a.pdf")
        val HU = entry("hu", CAR.id, "HU", HU_CATEGORY).copy(huResult = HU_MINOR)
        val OIL = entry("oel", CAR.id, "Ölwechsel", "Wartung").copy(oilChange = true, oilAmount = 5.2)
        val TOPUP = entry("nach", CAR.id, "Öl nachgefüllt", OIL_TOPUP).copy(oilAmount = 0.5)
        val WHEELS = entry("rad", CAR.id, "Räder", "Reifen").copy(tireSetId = SUMMER.id, removedTireSetId = WINTER.id, treadDepth = "VL:5.5:7.0;HR:4.0:").wearing(SUMMER, SUMMER.sizes())
        val TIRES = entry("reifen", BIKE.id, "Reifen neu", "Reifen").copy(tireSeason = "Sommerreifen", tireBrand = "Michelin", tireModel = "Road 6", tireSize = "120/70", treadDepth = "V:1.5:6.0")
        val BY_KM = Reminder(id = "km", vehicleId = CAR.id, title = "Ölwechsel", intervalKm = 15_000, lastDoneKm = 5000, warnBeforeKm = 700, updatedAt = 1, intervalMonths = 12, lastDoneDate = T)
        val EXPIRY = Reminder(id = "ablauf", vehicleId = CAR.id, title = "Verbandskasten", intervalKm = 0, warnBeforeKm = 0, updatedAt = 1, expiresAt = T + 400 * 86_400_000L)
    }
}
