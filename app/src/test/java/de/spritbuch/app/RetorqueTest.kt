package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Räder waren ab: Erinnerung „Radschrauben nachziehen“ nach 50 km, einmalig. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RetorqueTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private suspend fun retorque(v: String) = ctx.repo.db.reminders().forVehicle(v).filter { it.id.contains("-retorque-") }

    @Test fun brakesCreateOnceAndDoneRemoves() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "r1", name = "Test"))
        repo.saveService(ServiceEntry(id = "s1", vehicleId = "r1", odometer = 10_000, title = "Bremsbeläge vorne", category = "Reparatur"))
        val r = retorque("r1").single()
        assertEquals(10_100, r.dueKm)
        assertEquals(25, r.warnBeforeKm)
        // Erneut speichern legt keine zweite an
        repo.saveService(ServiceEntry(id = "s1", vehicleId = "r1", odometer = 10_000, title = "Bremsbeläge vorne", category = "Reparatur"))
        assertEquals(1, retorque("r1").size)
        // Erledigt → weg, und kommt beim erneuten Speichern des Eintrags nicht wieder
        repo.completeReminder(r, 10_070)
        assertTrue(retorque("r1").isEmpty())
        repo.saveService(ServiceEntry(id = "s1", vehicleId = "r1", odometer = 10_000, title = "Bremsbeläge vorne", category = "Reparatur"))
        assertTrue(retorque("r1").isEmpty())
    }

    @Test fun brakeFluidAndOldEntriesDoNot() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "r2", name = "Test"))
        repo.saveService(ServiceEntry(vehicleId = "r2", odometer = 5_000, title = "Bremsflüssigkeit", category = "Wartung"))
        repo.saveService(ServiceEntry(vehicleId = "r2", odometer = 4_000, title = "Bremsscheiben", timestamp = now() - 30 * 86_400_000L))
        assertTrue(retorque("r2").isEmpty())
    }

    @Test fun wheelChangeButNotMeasurement() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "r3", name = "Test"))
        repo.saveService(ServiceEntry(id = "w1", vehicleId = "r3", odometer = 1_000, title = "Radwechsel", category = "Reifen", tireSetId = "W", removedTireSetId = "S"))
        assertEquals(1, retorque("r3").size)
        // Profil am montierten Satz gemessen: Räder waren nicht ab
        repo.saveService(ServiceEntry(id = "m1", vehicleId = "r3", odometer = 1_500, title = "Profiltiefe gemessen", category = "Reifen", tireSetId = "W"))
        assertEquals(1, retorque("r3").size)
    }

    @Test fun suspensionWorkToo() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "r4", name = "Test"))
        repo.saveService(ServiceEntry(vehicleId = "r4", odometer = 2_000, title = "Radlager hinten links", category = "Reparatur"))
        assertEquals(1, retorque("r4").size)
    }
}
