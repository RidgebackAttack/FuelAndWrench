package de.spritbuch.garage

import de.spritbuch.app.DeltaState
import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.Vehicle
import de.spritbuch.app.count
import de.spritbuch.app.mergeRecords
import de.spritbuch.app.mergeVehicles
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/** Geräte, die sich wie die App verhalten, gegen den echten Bestand von Garage. */
class DeltaTest {
    private val db = testDb()
    private val records = Records(db)
    private val uid = Users(db).createLocal("martin").user.id

    private inner class Phone(var data: SyncData = SyncData()) {
        var state = DeltaState()
        var sent = 0
        var received = 0

        fun sync() {
            var out = state.changes(data)
            var r = records.sync(uid, SyncRequest(state.seq, out))
            if (r.reset) { state = DeltaState(); out = data; r = records.sync(uid, SyncRequest(0, out)) }
            sent = out.count()
            received = r.changes.count()
            data = data.copy(
                vehicles = runBlocking { mergeVehicles(data.vehicles, r.changes.vehicles) {} },
                refuels = mergeRecords(data.refuels, r.changes.refuels, { it.id }, { it.updatedAt }, remoteWinsTies = true).first,
            )
            state = state.after(out, r, data)
        }
    }

    private fun many(n: Int) = (1..n).map { Refuel(id = "r$it", vehicleId = "v", odometer = it, updatedAt = 10) }

    @Test
    fun onlyChangesTravel() {
        val a = Phone(SyncData(vehicles = listOf(Vehicle(id = "v", updatedAt = 5)), refuels = many(300)))
        val b = Phone()
        a.sync(); b.sync()
        assertEquals(301, b.received)
        a.data = a.data.copy(refuels = a.data.refuels.map { if (it.id == "r7") it.copy(note = "neu", updatedAt = 20) else it })
        a.sync()
        assertEquals(1 to 0, a.sent to a.received)
        b.sync()
        assertEquals(0 to 1, b.sent to b.received)
        assertEquals("neu", b.data.refuels.first { it.id == "r7" }.note)
        a.sync(); b.sync()
        assertEquals(0, a.sent + a.received + b.sent + b.received)
    }

    @Test
    fun simultaneousEditsConverge() {
        val a = Phone(SyncData(refuels = many(3)))
        val b = Phone()
        a.sync(); b.sync()
        a.data = SyncData(refuels = a.data.refuels.map { if (it.id == "r1") it.copy(note = "A", updatedAt = 30) else it } + Refuel(id = "neuA", updatedAt = 30))
        b.data = SyncData(refuels = b.data.refuels.map { if (it.id == "r1") it.copy(note = "B", updatedAt = 31) else it } + Refuel(id = "neuB", updatedAt = 30))
        a.sync(); b.sync(); a.sync()
        assertEquals(a.data.refuels.toSet(), b.data.refuels.toSet())
        assertEquals("B", a.data.refuels.first { it.id == "r1" }.note)
        assertEquals(5, a.data.refuels.size)
    }

    @Test
    fun oldBackupOnDeviceGetsCurrentVersionBack() {
        val a = Phone(SyncData(refuels = listOf(Refuel(id = "r", note = "neu", updatedAt = 50))))
        a.sync()
        a.data = SyncData(refuels = listOf(Refuel(id = "r", note = "alt", updatedAt = 10)))
        a.sync()
        assertEquals("neu", a.data.refuels.single().note)
        a.sync()
        assertEquals(0, a.sent)
    }

    @Test
    fun sameTimestampDoesNotLoop() {
        val a = Phone(SyncData(refuels = listOf(Refuel(id = "r", note = "A", updatedAt = 50))))
        val b = Phone(SyncData(refuels = listOf(Refuel(id = "r", note = "B", updatedAt = 50))))
        a.sync(); b.sync(); b.sync()
        assertEquals(0, b.sent)
        assertEquals("A", b.data.refuels.single().note)
    }

    @Test
    fun restoredServerIsFilledAgain() {
        val a = Phone(SyncData(refuels = many(5)))
        a.sync()
        // Server aus alter Sicherung: Zähler niedriger, Einträge fehlen
        db.tx { c -> c.update("DELETE FROM records"); c.update("UPDATE users SET seq = 0") }
        a.sync()
        assertEquals(5, records.all(uid).refuels.size)
    }
}
