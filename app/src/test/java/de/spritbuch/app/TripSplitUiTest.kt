package de.spritbuch.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Dialog zum Aufteilen einer Fahrt: die längste Pause ist vorausgewählt, der Regler nimmt jede andere Stelle. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TripSplitUiTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    @get:Rule(order = 0) val activity = EmptyActivity()
    @get:Rule(order = 1) val rule = createComposeRule()
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L

    private fun track(km: Int, from: Int = 0, at: Int = 0) = (0..km).map { GeoPt(54.0 + (from + it) / 111.195, 9.0, t0 + (at + it) * min, 60) }

    /** Öffnet den Dialog; die Liste nimmt auf, was er zum Aufteilen übergibt. */
    private fun show(minutes: Int, points: List<GeoPt>): List<TripSplit.Parts> {
        Prefs(ctx).useOverpass = false // keine Adresssuche im Test
        val done = mutableListOf<TripSplit.Parts>()
        val trip = Trip(vehicleId = "v", startTime = t0, endTime = t0 + minutes * min, startKm = 1000, endKm = 1030, startPlace = "A", endPlace = "C", route = true)
        val split = TripSplit.of(trip, points)!!
        rule.setContent { TripSplitDialog(Vehicle(id = "v", name = "Kombi"), split, onCancel = {}, onSplit = { done += it }) }
        return done
    }

    private fun text(id: Int, vararg args: Any) = rule.onNodeWithText(ctx.getString(id, *args))

    @Test fun thePauseIsPreselected() {
        // Pausen von 10 und 35 Minuten
        val done = show(75, track(10) + track(10, from = 10, at = 20) + track(10, from = 20, at = 65))
        val (short, long) = listOf(10 to 20, 30 to 65).map { (a, b) -> text(R.string.trip_split_pause, (t0 + a * min).time(), (t0 + b * min).time()) }
        long.performScrollTo().assertIsSelected()
        text(R.string.trip_split_out, ctx.getString(R.string.trip_pause, "35 min")).assertExists()
        text(R.string.trip_split_kept, ctx.getString(R.string.trip_pause, "10 min")).assertExists()
        text(R.string.trip_split_spot).assertDoesNotExist()
        short.performClick()
        rule.onNode(hasSetTextAction()).performScrollTo().performTextInput("B")
        text(R.string.trip_split_do).performClick()
        val (first, second) = done.single().run { first.trip to second.trip }
        assertEquals(listOf(t0 + 10 * min, t0 + 20 * min), listOf(first.endTime, second.startTime))
        assertEquals(listOf("A → B", "B → C"), listOf(first, second).map { "${it.startPlace} → ${it.endPlace}" })
    }

    @Test fun anySpotWithTheSlider() {
        val done = show(30, track(30))
        text(R.string.trip_split_where).assertDoesNotExist()
        text(R.string.trip_split_spot).assertExists()
        rule.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(9f * 60) }
        text(R.string.trip_split_do).performClick()
        // Der Regler beginnt eine Minute nach dem Start: So lang ist jede Fahrt mindestens
        assertEquals(listOf(t0 + 10 * min, 1010), done.single().second.trip.run { listOf(startTime, startKm) })
    }
}
