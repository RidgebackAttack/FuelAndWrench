package de.spritbuch.app

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.espresso.IdlingPolicies
import java.util.concurrent.TimeUnit
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Versuch: warum kommt ein Dialog mit Textfeld im Test nicht zur Ruhe? */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h4000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DialogIdleTest : AppUiTest() {
    override suspend fun seed() { db.vehicles().upsert(Vehicle(id = "auto", name = "Kombi", manualOdometer = 6000)) }

    private fun attempt(clock: Boolean) {
        IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)
        open("vehicle/auto", s(R.string.kpi_odometer_tap))
        rule.mainClock.autoAdvance = clock
        tap(s(R.string.kpi_odometer_tap))
        if (!clock) rule.mainClock.advanceTimeBy(500)
        waitFor(s(R.string.current_reading))
        rule.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("9876")
        if (!clock) rule.mainClock.advanceTimeBy(500)
        rule.onAllNodes(hasText(s(R.string.save)) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick)
        if (!clock) { rule.mainClock.advanceTimeBy(500); rule.mainClock.autoAdvance = true }
        waitUntil { db.vehicles().get("auto")!!.manualOdometer == 9876 }
    }

    @Test fun clockRuns() = attempt(true)
    @Test fun clockStops() = attempt(false)
    @Test @Config(sdk = [34], qualifiers = "de-w411dp-h891dp") fun smallScreen() = attempt(true)
    @Test @Config(sdk = [34], qualifiers = "de-w411dp-h891dp") fun smallScreenClockStops() = attempt(false)
    @Test @GraphicsMode(GraphicsMode.Mode.LEGACY) fun legacyGraphics() = attempt(true)
}
