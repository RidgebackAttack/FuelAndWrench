package de.spritbuch.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VehicleOrderTest {
    private fun car(id: String, name: String = id, position: Int = 0, archived: Boolean = false) =
        Vehicle(id = id, name = name, position = position, archived = archived, updatedAt = 1)

    private fun List<Vehicle>.ids() = map { it.id }

    @Test
    fun byNameUntilArranged() {
        assertEquals(listOf("2", "1", "3"), listOf(car("1", "kombi"), car("2", "Bus"), car("3", "Alt", archived = true)).inOrder().ids())
    }

    @Test
    fun newVehiclesFollowAndArchivedStayBelow() {
        val list = listOf(car("neu", "A"), car("zwei", "B", 2), car("eins", "C", 1), car("alt", "D", 1, archived = true), car("uralt", "Alt", 9, archived = true))
        assertEquals(listOf("eins", "zwei", "neu", "uralt", "alt"), list.inOrder().ids())
    }

    @Test
    fun arrangingNumbersAllActiveVehicles() {
        val list = listOf(car("a"), car("b"), car("c"), car("alt", archived = true), car("weg").copy(deleted = true))
        val new = list.arranged(listOf("c", "a", "b"), 50)
        assertEquals(listOf("c" to 1, "a" to 2, "b" to 3), new.map { it.id to it.position })
        assertTrue(new.all { it.positionUpdatedAt == 50L && it.updatedAt == 1L })
    }

    /** Auf dem Gerät ausgeblendete Fahrzeuge behalten ihren Platz zwischen den gezeigten. */
    @Test
    fun hiddenVehiclesKeepTheirPlace() {
        val list = listOf(car("a"), car("b"), car("c"), car("d"))
        assertEquals(listOf("d", "b", "c", "a"), list.arranged(listOf("d", "c", "a", "unbekannt", "d"), 1).ids())
    }
}
