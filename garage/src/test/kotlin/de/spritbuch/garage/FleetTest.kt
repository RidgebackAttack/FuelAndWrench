package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.Reminder
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SpecField
import de.spritbuch.app.Specs
import de.spritbuch.app.SyncData
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import de.spritbuch.app.VehicleDoc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FleetTest {
    private val now = System.currentTimeMillis()
    private val car = Vehicle(id = "v", name = "Kombi", specs = Specs.encode(listOf(SpecField("vin", "X"))), manualOdometer = 1000, updatedAt = 1)
    private val base = SyncData(
        vehicles = listOf(car), refuels = listOf(Refuel(id = "r", vehicleId = "v", odometer = 1609, amount = 50.0, fuelType = "3", updatedAt = 1)),
        services = listOf(ServiceEntry(id = "s", vehicleId = "v", odometer = 1609)), trips = listOf(Trip(id = "t", vehicleId = "v", startKm = 0, endKm = 1609)),
    )

    @Test
    fun newVehicleGetsOilReminderOnceOdometerIsKnown() {
        val fresh = Fleet(SyncData()).save(VehicleForm(Vehicle(id = "n", name = " Neu ", initialOdometer = 500)), now)
        assertEquals("Neu", fresh.vehicles.single().name)
        assertEquals("Ölwechsel" to 500, fresh.reminders.single().let { it.title to it.lastDoneKm })
        assertTrue(Fleet(SyncData()).save(VehicleForm(Vehicle(id = "n", name = "Neu")), now).reminders.isEmpty())
        assertTrue(Fleet(SyncData()).save(VehicleForm(Vehicle(id = "n", name = "E", driveType = "Elektro", defaultFuelType = "Strom", initialOdometer = 5)), now).reminders.isEmpty())
        assertFailsWith<IllegalArgumentException> { Fleet(SyncData()).save(VehicleForm(Vehicle(id = "n", name = " ")), now) }
    }

    @Test
    fun editingKeepsSpecsAndConvertsUnits() {
        val x = Fleet(base).save(VehicleForm(car.copy(name = "Wagen", specs = "", distanceUnit = "mi"), huDue = now, fuels = mapOf("3" to "Diesel")), now)
        val v = x.vehicles.single()
        assertEquals("X", Specs.value(v, "vin"))
        assertEquals(621, v.manualOdometer)
        assertEquals("Diesel" to 1000, x.refuels.single().let { it.fuelType to it.odometer })
        assertEquals(1000, x.services.single().odometer)
        assertEquals(1000, x.trips.single().endKm)
        assertTrue(x.reminders.any { it.id == "v-hu" && kotlin.math.abs(it.dueDate!! - now) < 4 * 86_400_000L })
    }

    @Test
    fun unchangedEntriesStayUntouched() {
        val d = base.copy(reminders = listOf(Reminder(id = "o", vehicleId = "v", title = "Ölwechsel")))
        val x = Fleet(d).save(VehicleForm(car.copy(plate = "AB-C 1")), now)
        assertTrue(x.refuels.isEmpty() && x.services.isEmpty() && x.trips.isEmpty() && x.reminders.isEmpty())
    }

    @Test
    fun arrangingLeavesTheRestAlone() {
        val d = base.copy(vehicles = listOf(car, Vehicle(id = "w", name = "Anhänger", updatedAt = 1)))
        val x = Fleet(d).arrange(listOf("v", "w"), now).vehicles
        assertEquals(listOf("v" to 1, "w" to 2), x.map { it.id to it.position })
        assertEquals(car, x.first().copy(position = 0, positionUpdatedAt = 0))
    }

    @Test
    fun specsDocumentsAndDelete() {
        val s = Fleet(base).specs("v", listOf(SpecField(Specs.SECTION, "Motor"), SpecField("oil_spec", "5W-30"), SpecField("vin", " ")), now).vehicles.single()
        assertEquals(listOf(Specs.SECTION, "oil_spec"), Specs.of(s).map { it.k })
        assertEquals(now, s.specsUpdatedAt)
        val doc = VehicleDoc(id = "d", files = listOf("a.jpg"))
        val with = Fleet(base).document("v", doc, now).vehicles.single()
        assertEquals("d", VehicleDoc.parseList(with.documents).single().id)
        assertEquals("", Fleet(base.copy(vehicles = listOf(with))).deleteDocument("v", "d", now).vehicles.single().documents)
        assertFailsWith<IllegalArgumentException> { Fleet(base).document("v", doc.copy(files = emptyList()), now) }
        val gone = Fleet(base).delete("v", now)
        assertTrue(gone.vehicles.single().deleted && gone.refuels.single().deleted && gone.trips.single().deleted && gone.services.single().deleted)
    }
}
