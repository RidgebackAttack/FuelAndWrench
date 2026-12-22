package de.spritbuch.garage

import de.spritbuch.app.HU_CATEGORY
import de.spritbuch.app.HU_OK
import de.spritbuch.app.Refuel
import de.spritbuch.app.Reminder
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SyncData
import de.spritbuch.app.TireSet
import de.spritbuch.app.Vehicle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Reifen und Service im Browser: dieselben Folgen wie in der App. */
class WorkshopTest {
    private val now = System.currentTimeMillis()
    private val day = 86_400_000L
    private val car = Vehicle(id = "v", updatedAt = 1)
    private val summer = TireSet(id = "S", vehicleId = "v", season = "Sommerreifen", brandFront = "A", brandRear = "B", sizeFront = "245/40 R19", sizeRear = "275/35 R19", dotFront = "1020", dotRear = "2021")
    private val winter = TireSet(id = "W", vehicleId = "v", season = "Winterreifen", brandFront = "C", brandRear = "C")
    private val onSummer = ServiceEntry(id = "a", vehicleId = "v", timestamp = now - 200 * day, odometer = 10_000, title = "Radwechsel", category = "Reifen", tireSetId = "S", treadDepth = "VL::8.0;VR::8.0;HL::7.0;HR::7.0")
    private val base = SyncData(vehicles = listOf(car), tireSets = listOf(summer, winter), services = listOf(onSummer), refuels = listOf(Refuel(id = "r", vehicleId = "v", odometer = 14_000)))

    private fun SyncData.plus(x: SyncData): SyncData {
        fun <T> join(a: List<T>, b: List<T>, id: (T) -> String) = a.filter { o -> b.none { id(it) == id(o) } } + b
        return copy(
            vehicles = join(vehicles, x.vehicles) { it.id }, services = join(services, x.services) { it.id },
            tireSets = join(tireSets, x.tireSets) { it.id }, reminders = join(reminders, x.reminders) { it.id },
        )
    }
    private fun views(d: SyncData) = tireViews(d.vehicles.single(), d.tireSets, d.services, 14_000, now).associateBy { it.id }

    @Test
    fun wheelChangeMountsAndStores() {
        val change = ServiceEntry(id = "b", vehicleId = "v", timestamp = now, odometer = 15_000, title = "Radwechsel", category = "Reifen", tireSetId = "W", removedTireSetId = "S", treadDepth = "VL:6.0:9.0")
        val x = Workshop(base).services(listOf(change), now)
        assertEquals(15_000, x.vehicles.single().manualOdometer)
        assertEquals("C", x.services.single().tireBrand)
        assertTrue(x.reminders.single().title == "Radschrauben nachziehen")
        val v = views(base.plus(x))
        assertTrue(v.getValue("W").mounted && !v.getValue("S").mounted)
        assertEquals(5_000, v.getValue("S").km)
        assertEquals("eingelagert", v.getValue("S").front.source)
    }

    @Test
    fun storingWithoutReplacementLeavesNoneMounted() {
        val x = Workshop(base).services(listOf(ServiceEntry(id = "b", vehicleId = "v", timestamp = now, odometer = 15_000, category = "Reifen", removedTireSetId = "S")), now)
        assertTrue(views(base.plus(x)).values.none { it.mounted })
    }

    @Test
    fun measuringDoesNotMount() {
        val m = base.plus(Workshop(base).measure(MeasureForm("S", now, 14_000, mapOf("VL" to 6.5)), now))
        val s = views(m).getValue("S")
        assertTrue(s.mounted)
        assertEquals("gemessen", s.front.source)
        assertTrue(m.reminders.isEmpty(), "Räder waren nicht ab")
        val stored = Workshop(base).measure(MeasureForm("W", now, 0, mapOf("HL" to 5.0)), now)
        val w = views(base.plus(stored)).getValue("W")
        assertTrue(!w.mounted && views(base.plus(stored)).getValue("S").mounted)
        assertEquals("gemessen", w.rear.source)
        assertEquals(5.0, w.rear.tread["HL"])
        assertFailsWith<IllegalArgumentException> { Workshop(base).measure(MeasureForm("W", now, 0, mapOf("V" to 5.0)), now) }
    }

    @Test
    fun renewRearMovesOldOnesToTheFront() {
        val x = Workshop(base).renew(RenewForm("S", front = false, rear = true, move = true, timestamp = now, odometer = 14_000, brand = "Neu", size = "275/35 R19", dot = "4026", tread = mapOf("HL" to 8.0, "HR" to 8.0)), now)
        val set = x.tireSets.single()
        assertEquals("B" to "Neu", set.brandFront to set.brandRear)
        assertEquals("2021" to "4026", set.dotFront to set.dotRear)
        val s = views(base.plus(x)).getValue("S")
        assertEquals(4_000 to 0, s.front.km to s.rear.km)
        assertEquals(7.0, s.front.tread["VL"])
        assertEquals("Neue Reifen: Hinterachse", x.services.single().title)
    }

    @Test
    fun swapExchangesAxles() {
        val x = Workshop(base).swap(SwapForm("S", 14_000), now)
        assertEquals("275/35 R19", x.tireSets.single().sizeFront)
        assertEquals(7.0, views(base.plus(x)).getValue("S").front.tread["VL"])
    }

    @Test
    fun serviceCompletesRemindersAndInspection() {
        val d = base.copy(reminders = listOf(Reminder(id = "o", vehicleId = "v", title = "Ölwechsel"), Reminder(id = "v-hu", vehicleId = "v", title = "HU/TÜV", intervalMonths = 24, intervalKm = 0)))
        val w = Workshop(d)
        val x = w.services(listOf(
            ServiceEntry(id = "1", vehicleId = "v", timestamp = now, odometer = 14_500, title = "Ölwechsel"),
            ServiceEntry(id = "2", vehicleId = "v", timestamp = now, odometer = 14_500, title = "HU/TÜV", category = HU_CATEGORY, huResult = HU_OK),
        ), now)
        assertEquals(14_500, x.reminders.first { it.id == "o" }.lastDoneKm)
        assertEquals(now, x.reminders.first { it.id == "v-hu" }.lastDoneDate)
        assertTrue(w.huDue!! > now + 700 * day)
        // Löschen zieht nichts nach sich
        assertTrue(Workshop(d).services(listOf(ServiceEntry(id = "1", vehicleId = "v", title = "Ölwechsel", odometer = 99_000, deleted = true)), now).let { it.reminders.isEmpty() && it.vehicles.isEmpty() })
    }

    @Test
    fun reminderDoneAndSeason() {
        val d = base.copy(reminders = listOf(Reminder(id = "v-retorque-x", vehicleId = "v", title = "Radschrauben nachziehen", intervalKm = 100)))
        val x = Workshop(d).reminderDone(DoneForm("v-retorque-x", 14_100), now)
        assertTrue(x.reminders.single().deleted)
        assertEquals("Radschrauben nachziehen", x.services.single().title)
        val done = base.plus(Workshop(base).seasonDone("v", now))
        assertNull(tiresDue(done.vehicles.single(), done.tireSets, done.services, now))
    }
}
