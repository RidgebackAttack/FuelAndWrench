package de.spritbuch.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Steckbrief, Dokumente und der Platz in der Liste werden beim Sync getrennt vom übrigen Fahrzeug zusammengeführt. */
class VehicleMergeTest {
    private val specs = """[{"k":"oil_spec","v":"5W-30"}]"""

    @Test fun specsFromOlderVehicleSurvive() = runBlocking {
        // Tablet: Steckbrief eingetragen (älter); Telefon: Fahrzeug danach anderweitig gespeichert (neuer, ohne Steckbrief)
        val tablet = Vehicle(id = "v", name = "Auto", specs = specs, specsUpdatedAt = 100, updatedAt = 100)
        val phone = Vehicle(id = "v", name = "Auto neu", docsUpdatedAt = 150, documents = "[]", updatedAt = 200)

        val written = mutableListOf<Vehicle>()
        val onPhone = mergeVehicles(listOf(phone), listOf(tablet)) { written += it }.single()
        assertEquals("Auto neu", onPhone.name)
        assertEquals(specs, onPhone.specs)
        assertEquals(1, written.size)

        val onTablet = mergeVehicles(listOf(tablet), listOf(onPhone)) { }.single()
        assertEquals(onPhone, onTablet)
        // danach stabil: nichts mehr zu schreiben
        val again = mutableListOf<Vehicle>()
        mergeVehicles(listOf(onTablet), listOf(onPhone)) { again += it }
        assertEquals(0, again.size)
    }

    @Test fun newerSpecsWin() = runBlocking {
        val a = Vehicle(id = "v", specs = specs, specsUpdatedAt = 300, updatedAt = 300)
        val b = Vehicle(id = "v", specs = "", specsUpdatedAt = 400, updatedAt = 100)
        assertEquals("", mergeVehicles(listOf(a), listOf(b)) { }.single().specs)
    }

    private val cars = listOf("a", "b", "c").map { Vehicle(id = it, name = it, updatedAt = 1) }
    private fun List<Vehicle>.ids() = inOrder().map { it.id }

    /** Tablet ordnet, Telefon benennt um: beides bleibt erhalten, danach ist nichts mehr zu schreiben. */
    @Test fun orderAndNewNameBothSurvive() = runBlocking {
        val tablet = cars.arranged(listOf("c", "b", "a"), 100)
        val phone = cars.map { if (it.id == "a") it.copy(name = "Neuer Name", updatedAt = 50) else it }
        val merged = mergeVehicles(phone, tablet) { }
        assertEquals(listOf("c", "b", "a"), merged.ids())
        assertEquals("Neuer Name", merged.first { it.id == "a" }.name)
        assertEquals(merged.toSet(), mergeVehicles(tablet, merged) { }.toSet())
    }

    @Test fun laterOrderWinsAsAWhole() = runBlocking {
        val early = cars.arranged(listOf("c", "b", "a"), 100)
        val late = cars.arranged(listOf("b", "a", "c"), 200)
        assertEquals(listOf("b", "a", "c"), mergeVehicles(early, late) { }.ids())
        assertEquals(listOf("b", "a", "c"), mergeVehicles(late, early) { }.ids())
    }

    /** Eine ältere App kennt den Platz nicht und schickt das Fahrzeug ohne ihn. */
    @Test fun olderAppKeepsTheOrder() = runBlocking {
        val server = cars.arranged(listOf("c", "b", "a"), 100)
        val old = cars.map { it.copy(manualOdometer = 500, updatedAt = 200) }
        assertEquals(listOf("c", "b", "a"), mergeVehicles(server, old) { }.ids())
    }
}
