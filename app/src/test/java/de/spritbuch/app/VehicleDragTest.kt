package de.spritbuch.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fahrzeuge in der echten Liste anordnen: gedrückt halten, ziehen, loslassen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VehicleDragTest : AppUiTest() {
    override suspend fun seed() {
        SHOWN.forEach { db.vehicles().upsert(Vehicle(id = it, name = it, updatedAt = 1)) }
        db.vehicles().upsert(Vehicle(id = HIDDEN, name = HIDDEN, updatedAt = 1))
        db.vehicles().upsert(Vehicle(id = "Alt", name = "Alt", archived = true, updatedAt = 1))
        Prefs(ctx).visibleVehicles = SHOWN.toSet() + "Alt"
    }

    private fun card(name: String): SemanticsNodeInteraction = rule.onNodeWithText(name)
    private fun node(name: String): SemanticsNode = card(name).fetchSemanticsNode()
    private fun handles() = rule.onAllNodesWithContentDescription(s(R.string.specs_move)).fetchSemanticsNodes().size
    private fun order() = runBlocking { db.vehicles().getAll().filter { !it.archived }.inOrder().map { it.id } }
    private fun waitForOrder(vararg ids: String) {
        waitUntil { order() == ids.toList() }
        rule.waitUntil(10_000) { handles() == 0 }
    }

    private fun TouchInjectionScope.hold() {
        down(center)
        advanceEventTime(1_000)
    }

    private fun TouchInjectionScope.drag(by: Offset) {
        repeat(STEPS) { moveBy(by / STEPS.toFloat()) }
    }

    @Test fun draggedVehicleTakesItsNewPlace() {
        val up = node("Anton").positionInRoot - node("Berta").positionInRoot
        card("Berta").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1_000)
        assertTrue("Alle sichtbaren Karten zeigen den Griff", handles() >= 2)
        card("Berta").performTouchInput { drag(up); up() }
        waitForOrder("Berta", "Anton", HIDDEN, "Cäsar", "Dora", "Emil")
        rule.waitForIdle()
        assertTrue(node("Berta").positionInRoot.y < node("Anton").positionInRoot.y)
        assertTrue("Nur der Platz ist neu", runBlocking { db.vehicles().getAll() }.all { it.updatedAt == 1L })
    }

    /** Loslassen ohne Ziehen ändert nichts und öffnet das Fahrzeug nicht; kurzes Antippen öffnet es wie immer. */
    @Test fun holdingAloneChangesNothing() {
        card("Berta").performTouchInput { hold(); up() }
        rule.waitUntil(10_000) { handles() == 0 }
        assertTrue(runBlocking { db.vehicles().getAllRaw() }.all { it.position == 0 })
        card("Berta").performClick()
        waitFor(s(R.string.kpi_odometer_tap))
    }

    /** Am unteren Rand scrollt die Liste mit, bis das Fahrzeug hinter dem letzten ist. */
    @Test fun listScrollsAlong() {
        card("Anton").performTouchInput {
            hold()
            drag(Offset(0f, 660.dp.toPx()))
            repeat(400) { moveBy(Offset(0f, if (it % 2 == 0) 1f else -1f)) }
            up()
        }
        waitForOrder("Berta", "Cäsar", HIDDEN, "Dora", "Emil", "Anton")
    }

    /** Quer liegen die Karten nebeneinander: Ziehen zur Seite tauscht sie. */
    @Test @Config(qualifiers = "de-w900dp-h411dp-land") fun sideways() {
        val right = node("Berta").positionInRoot - node("Anton").positionInRoot
        assertTrue("nebeneinander", right.x > 0 && right.y == 0f)
        card("Anton").performTouchInput { hold(); drag(right); up() }
        waitForOrder("Berta", "Anton", HIDDEN, "Cäsar", "Dora", "Emil")
    }

    /** Eine Reihenfolge vom Server zeigt sich auch nach eigenem Ordnen sofort. */
    @Test fun laterOrderFromOtherDeviceIsShown() {
        val down = node("Berta").positionInRoot - node("Anton").positionInRoot
        card("Anton").performTouchInput { hold(); drag(down); up() }
        waitForOrder("Berta", "Anton", HIDDEN, "Cäsar", "Dora", "Emil")
        runBlocking { db.vehicles().getAll().arranged(listOf("Anton", "Berta"), now() + 1).forEach { db.vehicles().upsert(it) } }
        rule.waitUntil(10_000) { node("Anton").positionInRoot.y < node("Berta").positionInRoot.y }
        assertEquals("Anton", order().first())
    }

    private companion object {
        val SHOWN = listOf("Anton", "Berta", "Cäsar", "Dora", "Emil")
        const val HIDDEN = "Boxer"
        const val STEPS = 20
    }
}
