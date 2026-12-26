package de.spritbuch.app

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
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

    @Test fun steps() {
        open("vehicle/auto", s(R.string.kpi_odometer_tap))
        rule.mainClock.autoAdvance = false
        tap(s(R.string.kpi_odometer_tap))
        repeat(12) { n ->
            rule.mainClock.advanceTimeByFrame()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val roots = rule.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes()
            println("SCHRITT $n: ${roots.size} Wurzeln, Dialog " + org.robolectric.shadows.ShadowDialog.getLatestDialog()?.let { d -> "${d.isShowing} ${d.window?.decorView?.width}x${d.window?.decorView?.height}" })
            roots.forEach { r -> println("SCHRITT   ${r.boundsInWindow} pending=" + (r.root as androidx.compose.ui.platform.ViewRootForTest).hasPendingMeasureOrLayout) }
        }
        println("SCHRITT " + rule.onAllNodes(androidx.compose.ui.test.isRoot()).printToString(Int.MAX_VALUE).lines().filter { "Text = " in it }.takeLast(12).joinToString("\nSCHRITT "))
    }
}
