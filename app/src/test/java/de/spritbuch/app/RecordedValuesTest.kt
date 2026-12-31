package de.spritbuch.app

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

/** Einstellungen: welche Motorwerte die App aus einem Fahrzeug liest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w411dp-h891dp")
class RecordedValuesTest : AppUiTest() {
    override suspend fun seed() {
        db.vehicles().upsert(Vehicle(id = CAR, name = "Kombi", updatedAt = 1))
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        ShadowSettings.setCanDrawOverlays(true)
        ObdPrefs.setAdapter(ctx, CAR, "00:1D:A5:00:00:09")
        ObdPrefs.setWays(ctx, CAR, DriveSimulation.WAYS)
        // Beim Mitzählen gibt es auch die Live-Kachel
        ObdPrefs.setKmMode(ctx, CAR, ObdPrefs.KM_COUNT)
    }

    /** Oben die Auswahl beim Fahrzeug, darunter die der Live-Kachel. */
    private fun chips(value: EngineValue) = rule.onAllNodesWithText(s(value.label))

    @Test fun deselectedValueLeavesTheTileToo() {
        open("settings/obd", s(R.string.obd_values))
        assertEquals(2, chips(EngineValue.BOOST).fetchSemanticsNodes().size)
        chips(EngineValue.BOOST)[0].performScrollTo().assertIsSelected().performClick()
        chips(EngineValue.BOOST)[0].assertIsNotSelected()
        assertEquals(setOf(EngineValue.BOOST), ObdPrefs.unwanted(ctx, CAR))
        assertEquals("nicht mehr für die Kachel", 1, chips(EngineValue.BOOST).fetchSemanticsNodes().size)
        chips(EngineValue.BOOST)[0].performClick().assertIsSelected()
        assertEquals(emptySet<EngineValue>(), ObdPrefs.unwanted(ctx, CAR))
        assertEquals(2, chips(EngineValue.BOOST).fetchSemanticsNodes().size)
    }

    private companion object { const val CAR = "auto" }
}
