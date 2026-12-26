package de.spritbuch.app

import android.content.Context
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** Verlauf einer Fahrt: antippen, mit zwei Fingern vergrößern und schieben, zurück zur ganzen Fahrt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TripCurvesTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    /** Leere Activity für [rule]; im Manifest der App steht sie nicht. */
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val info = ActivityInfo().apply { name = ComponentActivity::class.java.name; packageName = ctx.packageName }
            shadowOf(ctx.packageManager).addOrUpdateActivity(info)
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()
    /** 50 Minuten, alle 10 s ein Punkt. */
    private val speed = RouteSpeed.of((0..300).map { GeoPt(54.0 + it * 0.0014, 9.0, START + it * 10_000L, 50 + it % 20) })!!
    private val focus = TripFocus(speed)

    @Before fun show() = rule.setContent {
        TripCurves(speed, EngineLog(), Trip(startTime = START, endTime = START + 3_000_000), miles = false, focus, maxHeight = 400.dp, Modifier.width(400.dp))
    }

    private val chart get() = rule.onNodeWithContentDescription(ctx.getString(R.string.curve_chart, ctx.getString(R.string.curve_speed)))
    private fun whole() = rule.onNodeWithText(ctx.getString(R.string.curve_whole))
    private fun zoomIn() = chart.performTouchInput { pinch(center - Offset(20f, 0f), center - Offset(80f, 0f), center + Offset(20f, 0f), center + Offset(80f, 0f)) }

    @Test fun twoFingersZoom() {
        whole().assertDoesNotExist()
        zoomIn()
        rule.waitForIdle()
        assertTrue("vierfach: ${focus.window.span}", focus.window.span in 650_000L..900_000L)
        assertNull("Vergrößern wählt keinen Zeitpunkt", focus.point)
        whole().assertIsDisplayed().performClick()
        assertEquals(false, focus.window.zoomed)
        whole().assertDoesNotExist()
    }

    @Test fun selectionSurvivesZooming() {
        chart.performTouchInput { click(center) }
        val chosen = focus.point
        assertNotNull(chosen)
        zoomIn()
        rule.waitForIdle()
        assertEquals(chosen, focus.point)
        // Im Ausschnitt wählt dieselbe Stelle feiner aus
        rule.mainClock.advanceTimeBy(1000)
        chart.performTouchInput { click(center) }
        assertTrue(focus.window.zoomed && abs(focus.point!!.t - chosen!!.t) < 200_000 && focus.point!!.t in focus.window)
    }

    @Test fun twoFingersMoveTheSection() {
        zoomIn()
        rule.waitForIdle()
        val before = focus.window
        chart.performTouchInput { pinch(center, center + Offset(100f, 0f), center + Offset(150f, 0f), center + Offset(250f, 0f)) }
        rule.waitForIdle()
        assertTrue("$before → ${focus.window}", focus.window.from < before.from && abs(focus.window.span - before.span) < before.span / 20)
    }

    @Test fun doubleTapShowsTheWholeTrip() {
        zoomIn()
        rule.mainClock.advanceTimeBy(1000)
        chart.performTouchInput { doubleClick(center) }
        rule.waitForIdle()
        assertEquals(false, focus.window.zoomed)
    }

    private companion object { const val START = 1_780_000_000_000L }
}
