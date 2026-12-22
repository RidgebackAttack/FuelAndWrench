package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import de.spritbuch.app.garage.GarageApi
import de.spritbuch.app.garage.GarageClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Abgleich der App mit Garage: nur Änderungen, keine Datendatei, keine Verschlüsselung. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GarageSyncTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(ctx)
    private val db get() = ctx.repo.db
    private val dav = MemoryDav()
    private val requests = mutableListOf<SyncRequest>()
    private var answer = SyncData()
    private val connectBefore = SyncManager.connect
    private val garageBefore = SyncManager.garage

    @Before fun setUp() {
        SyncManager.connect = { dav }
        SyncManager.garage = { _, _ ->
            object : GarageApi {
                override fun sync(request: SyncRequest): SyncResponse {
                    requests += request
                    return SyncResponse(requests.size.toLong(), answer, "konto").also { answer = SyncData() }
                }
            }
        }
        prefs.url = "https://fuel.example/dav"
        prefs.user = "Martin"
        prefs.password = "KEY"
        runBlocking {
            db.vehicles().upsert(Vehicle(id = "v1", name = "BMW", updatedAt = 5))
            db.refuels().upsert(Refuel(id = "r1", vehicleId = "v1", odometer = 1500, updatedAt = 5))
        }
    }

    @After fun tearDown() {
        SyncManager.connect = connectBefore
        SyncManager.garage = garageBefore
    }

    private fun sync() = runBlocking { SyncManager.sync(ctx) }

    @Test fun sendsEverythingOnceThenOnlyChanges() {
        assertTrue(sync().ok)
        assertEquals(2, requests.last().changes.count())
        assertTrue(sync().ok)
        assertEquals(0, requests.last().changes.count())
        assertEquals(1, requests.last().since)
        runBlocking { db.refuels().upsert(Refuel(id = "r2", vehicleId = "v1", odometer = 2000, updatedAt = 9)) }
        assertTrue(sync().ok)
        assertEquals(listOf("r2"), requests.last().changes.refuels.map { it.id })
        assertFalse("spritbuch.json" in dav.files)
    }

    @Test fun takesChangesFromServer() {
        answer = SyncData(refuels = listOf(Refuel(id = "r1", vehicleId = "v1", odometer = 1600, updatedAt = 8)))
        assertTrue(sync().ok)
        assertEquals(1600, runBlocking { db.refuels().get("r1") }!!.odometer)
        sync()
        assertEquals(0, requests.last().changes.count())
    }

    @Test fun encryptionIsTurnedOffInsteadOfFailing() {
        prefs.syncEncrypt = true
        prefs.syncEncryptChanged = true
        prefs.syncPassphrase = "geheim123"
        assertTrue(sync().ok)
        assertFalse(prefs.syncEncrypt || prefs.syncEncryptChanged)
        assertTrue(dav.files.isEmpty())
    }

    @Test fun serverAddressFromAnyPath() {
        assertEquals("https://fuel.example", GarageClient.serverOf("https://fuel.example/dav"))
        assertEquals("https://fuel.example", GarageClient.serverOf("https://fuel.example/remote.php/dav/files/Martin/FuelAndWrench"))
        assertEquals("https://fuel.example", GarageClient.serverOf("https://fuel.example/"))
    }
}
