package de.spritbuch.garage

import de.spritbuch.app.DeltaState
import de.spritbuch.app.Expense
import de.spritbuch.app.Refuel
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertTrue

/** Bestand vieler Jahre: Die Grenzen sind großzügig und schlagen nur an, wenn etwas grundsätzlich langsam wird. */
class LoadTest {
    private val g = Garage(testConfig(), testDb())
    private val u = g.users.create("anna")
    private val data = (1..4).map { "v$it" }.let { cars ->
        val t = 1_700_000_000_000L
        fun car(i: Int) = cars[i % cars.size]
        SyncData(
            vehicles = cars.map { Vehicle(id = it, name = it, updatedAt = 5) },
            refuels = (0 until 1500).map { Refuel(id = "r$it", vehicleId = car(it), timestamp = t + it * 86_400_000L / 2, odometer = 1000 + it * 120, amount = 45.0, totalPrice = 80.0, fullTank = true, updatedAt = 5) },
            services = (0 until 400).map { ServiceEntry(id = "s$it", vehicleId = car(it), timestamp = t + it * 86_400_000L, title = "Wartung", updatedAt = 5) },
            expenses = (0 until 600).map { Expense(id = "e$it", vehicleId = car(it), timestamp = t + it * 86_400_000L, amount = 12.0, updatedAt = 5) },
            trips = (0 until 6000).map { Trip(id = "t$it", vehicleId = car(it), startTime = t + it * 3_600_000L, endTime = t + it * 3_600_000L + 1_800_000, startKm = it * 5, endKm = it * 5 + 18, startPlace = "Musterstadt", endPlace = "Beispielort", updatedAt = 5) },
        )
    }

    private fun timed(name: String, limitMs: Long, run: () -> Unit) {
        repeat(4) { run() }
        val ms = (1..5).map { measureNanoTime(run) / 1e6 }.sorted()[2]
        println("Dauer: %-34s %6.1f ms".format(name, ms))
        assertTrue(ms < limitMs, "$name: $ms ms")
    }

    @Test
    fun staysFastWithManyEntries() {
        g.records.save(u.id, data)
        val seq = g.records.seq(u.id)
        timed("Seite öffnen (Bestand)", 3_000) { state(g, u) }
        timed("Seite öffnen (JSON)", 5_000) { Records.json.encodeToString(WebState.serializer(), state(g, u)) }
        timed("Abgleich ohne Änderungen", 1_000) { g.records.sync(u.id, SyncRequest(seq)) }
        var n = 0
        timed("Abgleich mit einer Fahrt", 3_000) { n++; g.records.sync(u.id, SyncRequest(g.records.seq(u.id), SyncData(trips = listOf(data.trips[0].copy(driver = "$n", updatedAt = 100L + n))))) }
        timed("Gerät sucht seine Änderungen", 1_000) { DeltaState().changes(data) }
    }
}
