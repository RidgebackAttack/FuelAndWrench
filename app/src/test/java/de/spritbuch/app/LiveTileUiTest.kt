package de.spritbuch.app

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/** Einstellungen der Live-Kachel. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class LiveTileUiTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(ctx)
    @get:Rule(order = 0) val activity = EmptyActivity()
    @get:Rule(order = 1) val rule = createComposeRule()

    @Before fun show() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.fixedVehicle = CAR
        ObdPrefs.setAdapter(ctx, CAR, "00:1D:A5:00:00:09")
        ObdPrefs.setWays(ctx, CAR, DriveSimulation.WAYS)
        rule.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { LiveTileCard(listOf(Vehicle(id = CAR, name = "Kombi"))) } }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performScrollTo().performClick()

    @Test fun tappingTheChosenArrangementKeepsIt() {
        tap("Eine Reihe")
        assertEquals(LiveLayout.ONE_ROW, prefs.liveLayout)
        tap("Eine Spalte")
        tap("Eine Spalte")
        assertEquals(LiveLayout.COLUMN, prefs.liveLayout)
        tap("Zwei Reihen")
        assertEquals(LiveLayout.TWO_ROWS, prefs.liveLayout)
        tap("Mittel")
        assertEquals(LiveSize.MEDIUM, prefs.liveSize)
    }

    @Test fun oneValueAlwaysStays() {
        tap("Öl")
        assertEquals(setOf(LiveValue.COOLANT.name), prefs.liveValues)
        tap("Kühlmittel")
        assertEquals(setOf(LiveValue.COOLANT.name), prefs.liveValues)
        tap("Batterie")
        assertEquals(setOf(LiveValue.COOLANT.name, LiveValue.BATTERY.name), prefs.liveValues)
    }

    /** Ein ungültiger Wert aus 1.39.0 darf die Kachel nicht lahmlegen. */
    @Test fun damagedSettingIsHealed() {
        fun stored(number: Int): LiveLayout {
            ctx.getSharedPreferences("spritbuch", Context.MODE_PRIVATE).edit().putInt("liveRows", number).commit()
            return prefs.liveLayout
        }
        assertEquals(listOf(LiveLayout.ONE_ROW, LiveLayout.ONE_ROW, LiveLayout.TWO_ROWS, LiveLayout.COLUMN, LiveLayout.COLUMN), listOf(0, 1, 2, 3, 9).map(::stored))
    }

    private companion object { const val CAR = "auto" }
}
