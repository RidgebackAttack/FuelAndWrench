package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReviewFixesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test fun namesFromOutsideStayInsideAppFolder() {
        assertTrue(SafeName.ok(newId() + ".jpg"))
        assertTrue(SafeName.ok("v1_1734000000000.jpg"))
        for (bad in listOf("../databases/x.db", "a/b.jpg", "..", ".hidden", "", "x\\y")) assertFalse(bad, SafeName.ok(bad))
        val dir = AttachmentStore.dir(ctx).canonicalPath
        for (bad in listOf("../databases/x.db", "..", "../../shared_prefs/spritbuch.xml")) {
            assertEquals(dir, AttachmentStore.file(ctx, bad).canonicalFile.parent)
        }
        val photos = java.io.File(ctx.filesDir, "photos").canonicalPath
        assertEquals(photos, PhotoStore.file(ctx, "../../evil", 1).canonicalFile.parent)
    }

    @Test fun deletingVehicleAlsoDeletesCosts() = runBlocking {
        val repo = ctx.repo
        repo.db.vehicles().upsert(Vehicle(id = "d1", name = "Weg"))
        repo.db.expenses().upsert(Expense(id = "e1", vehicleId = "d1", title = "Versicherung", amount = 300.0))
        repo.deleteVehicle("d1")
        assertTrue(repo.db.expenses().get("e1")!!.deleted)
    }

    @Test fun odometerSameEverywhereAndServiceRaisesIt() = runBlocking {
        val repo = ctx.repo
        val v = Vehicle(id = "o1", name = "Test", initialOdometer = 1000, manualOdometer = 1200)
        assertEquals(1500, v.odometer(1500))
        assertEquals(1600, v.odometer(1500, 1600))
        repo.db.vehicles().upsert(v)
        repo.db.refuels().upsert(Refuel(vehicleId = "o1", odometer = 1500, amount = 40.0, totalPrice = 70.0))
        // Werkstatt mit höherem Stand als beim letzten Tanken: Stand zieht nach
        repo.saveService(ServiceEntry(vehicleId = "o1", odometer = 1800, title = "Inspektion", category = "Wartung"))
        assertEquals(1800, repo.currentOdometer("o1"))
        // Älterer Eintrag senkt nichts
        repo.saveService(ServiceEntry(vehicleId = "o1", odometer = 900, title = "Alt", category = "Wartung"))
        assertEquals(1800, repo.currentOdometer("o1"))
    }
}
