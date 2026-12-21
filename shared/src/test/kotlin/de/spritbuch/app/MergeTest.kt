package de.spritbuch.app

import kotlin.test.Test
import kotlin.test.assertEquals

/** Läuft ohne Android: sichert, dass das gemeinsame Modul für sich allein funktioniert. */
class MergeTest {
    @Test
    fun newerRecordWins() {
        val a = Refuel(id = "r", odometer = 100, updatedAt = 1)
        val b = a.copy(odometer = 200, updatedAt = 2)
        val (merged, changed) = mergeRecords(listOf(a), listOf(b), { it.id }, { it.updatedAt })
        assertEquals(200, merged.single().odometer)
        assertEquals(listOf(b), changed)
    }

    @Test
    fun olderRemoteIsIgnored() {
        val a = Refuel(id = "r", odometer = 100, updatedAt = 5)
        val (merged, changed) = mergeRecords(listOf(a), listOf(a.copy(odometer = 50, updatedAt = 4)), { it.id }, { it.updatedAt })
        assertEquals(100, merged.single().odometer)
        assertEquals(emptyList(), changed)
    }

    @Test
    fun vehiclePartsMergeSeparately() {
        val base = Vehicle(id = "v", name = "A", specs = "alt", specsUpdatedAt = 1, updatedAt = 10)
        val other = base.copy(name = "B", specs = "neu", specsUpdatedAt = 2, updatedAt = 5)
        val m = mergeVehicleParts(base, other)
        assertEquals("A", m.name)
        assertEquals("neu", m.specs)
    }

    @Test
    fun syncFileRoundTrip() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val d = SyncData(vehicles = listOf(Vehicle(id = "v", name = "Kombi")), refuels = listOf(Refuel(id = "r", vehicleId = "v")))
        assertEquals(d, json.decodeFromString(SyncData.serializer(), json.encodeToString(SyncData.serializer(), d)))
    }
}
