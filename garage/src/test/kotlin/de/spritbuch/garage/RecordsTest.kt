package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.TemplateItem
import de.spritbuch.app.Vehicle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordsTest {
    private val db = testDb()
    private val users = Users(db)
    private val records = Records(db)
    private val uid = users.createLocal("test").user.id

    @Test
    fun secondDeviceGetsChangesOfFirst() {
        val v = Vehicle(id = "v1", name = "Kombi", updatedAt = 10)
        val r = Refuel(id = "r1", vehicleId = "v1", odometer = 1000, updatedAt = 10)
        val a = records.sync(uid, SyncRequest(0, SyncData(vehicles = listOf(v), refuels = listOf(r))))
        assertTrue(a.seq > 0)
        val b = records.sync(uid, SyncRequest(0))
        assertEquals(listOf(v), b.changes.vehicles)
        assertEquals(listOf(r), b.changes.refuels)
        // Danach nichts Neues mehr
        assertTrue(records.sync(uid, SyncRequest(b.seq)).changes.refuels.isEmpty())
    }

    @Test
    fun olderVersionDoesNotOverwrite() {
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "r", odometer = 200, updatedAt = 20)))))
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "r", odometer = 100, updatedAt = 10)))))
        assertEquals(200, records.all(uid).refuels.single().odometer)
    }

    @Test
    fun vehiclePartsAreMergedSeparately() {
        val base = Vehicle(id = "v", name = "Alt", specs = "A", specsUpdatedAt = 5, updatedAt = 5)
        records.sync(uid, SyncRequest(0, SyncData(vehicles = listOf(base))))
        // Gerät 1: neuer Name; Gerät 2: neuer Steckbrief, aber älteres Fahrzeug
        records.sync(uid, SyncRequest(0, SyncData(vehicles = listOf(base.copy(name = "Neu", updatedAt = 9)))))
        records.sync(uid, SyncRequest(0, SyncData(vehicles = listOf(base.copy(specs = "B", specsUpdatedAt = 8, updatedAt = 6)))))
        val v = records.all(uid).vehicles.single()
        assertEquals("Neu", v.name)
        assertEquals("B", v.specs)
    }

    @Test
    fun accountsAreSeparate() {
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "r", updatedAt = 1)))))
        val other = users.createLocal("andere").user.id
        assertTrue(records.all(other).refuels.isEmpty())
    }

    @Test
    fun templatesNewerWins() {
        records.sync(uid, SyncRequest(0, SyncData(reminderTemplates = listOf(TemplateItem("Öl", 15000)), templatesUpdatedAt = 5)))
        records.sync(uid, SyncRequest(0, SyncData(reminderTemplates = listOf(TemplateItem("Alt", 1)), templatesUpdatedAt = 3)))
        val d = records.all(uid)
        assertEquals("Öl", d.reminderTemplates.single().title)
        assertEquals(5, d.templatesUpdatedAt)
    }

    @Test
    fun deviceTokenWorksUntilRemoved() {
        val (d, token) = users.addDevice(uid, "Headunit")
        assertEquals(d.id, users.deviceByToken(token)?.id)
        users.removeDevice(uid, d.id)
        assertNull(users.deviceByToken(token))
    }

    @Test
    fun localLoginNeedsPasswordAndCode() {
        val c = users.createLocal("martin")
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        assertEquals(c.user.id, users.checkLocal("martin", c.password, code)?.id)
        assertNull(users.checkLocal("martin", c.password, "000000".takeIf { it != code } ?: "111111"))
        assertNull(users.checkLocal("martin", "falsch", code))
    }

    @Test
    fun oidcLinksSameNameOnce() {
        val local = users.createLocal("inga").user
        assertEquals(local.id, users.fromOidc("sub-1", "inga", autoCreate = false)?.id)
        assertEquals(local.id, users.fromOidc("sub-1", "anders", autoCreate = false)?.id)
        assertNull(users.fromOidc("sub-2", "fremd", autoCreate = false))
    }

    @Test
    fun longIdsFromTheAppAreKept() {
        val id = "import-" + "x".repeat(200)
        records.sync(uid, SyncRequest(0, SyncData(refuels = listOf(Refuel(id = id, updatedAt = 1)))))
        assertEquals(id, records.all(uid).refuels.single().id)
    }
}
