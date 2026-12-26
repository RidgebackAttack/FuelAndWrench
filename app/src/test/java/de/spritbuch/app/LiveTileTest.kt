package de.spritbuch.app

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl

/** Fenster, die die App gerade über anderen Apps zeigt. */
fun overlays(): List<View> = Shadow.extract<ShadowWindowManagerImpl>(ApplicationProvider.getApplicationContext<Context>().getSystemService(WindowManager::class.java)).views
    .filter { (it.layoutParams as? WindowManager.LayoutParams)?.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de-w800dp-h480dp-land-mdpi")
class LiveTileTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(ctx)
    private lateinit var tile: LiveTile

    @Before fun build() {
        ShadowSettings.setCanDrawOverlays(true)
        prefs.tripMergeMin = 0
        ObdPrefs.setWays(ctx, CAR, DriveSimulation.WAYS)
        tile = LiveTile(ctx)
    }

    @After fun end() = tile.close()

    private fun pass(seconds: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    private fun texts(v: View): List<TextView> = if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull(v as? TextView)
    private fun answer(text: String) = overlays().flatMap { texts(it) }.single { it.text == text }.performClick()
    private val asked get() = overlays().any { it is ViewGroup }

    @Test fun onlyByHand() {
        tile.tripStarted(CAR)
        assertTrue(overlays().isEmpty())
        tile.toggle(CAR)
        assertTrue(tile.visible)
        tile.toggle(CAR)
        assertTrue(overlays().isEmpty())
    }

    @Test fun questionWithoutAnswer() {
        prefs.liveStart = LiveTile.Start.ASK
        tile.tripStarted(CAR)
        assertTrue(asked)
        pass(9)
        assertTrue("fragt noch", asked)
        pass(2)
        assertTrue("Frage weg, Kachel aus", overlays().isEmpty())
        assertFalse(tile.visible)
    }

    @Test fun questionAnswered() {
        prefs.liveStart = LiveTile.Start.ASK
        tile.tripStarted(CAR)
        answer("Nein")
        assertTrue(overlays().isEmpty())
        tile.tripEnded()
        tile.tripStarted(CAR)
        answer("Ja")
        assertFalse(asked)
        assertTrue(tile.visible)
        pass(60)
        assertTrue("bleibt", tile.visible)
    }

    @Test fun shortStopKeepsTheChoice() {
        prefs.liveStart = LiveTile.Start.ASK
        prefs.tripMergeMin = 30
        tile.tripStarted("anderes")
        tile.tripEnded()
        tile.tripStarted(CAR)
        answer("Ja")
        tile.tripEnded()
        // Der Dienst meldet das Ende beim Trennen noch einmal
        tile.tripEnded()
        pass(40)
        assertTrue("Ampel mit Start-Stopp", tile.visible)
        pass(30)
        assertFalse(tile.visible)
        pass(600)
        tile.tripStarted(CAR)
        assertTrue("ohne neue Frage wieder da", tile.visible && !asked)
        tile.tripEnded()
        pass(3600)
        tile.tripStarted(CAR)
        assertTrue("nach langer Pause neue Frage", asked && !tile.visible)
    }

    @Test fun closedStaysClosedAfterAShortStop() {
        prefs.liveStart = LiveTile.Start.AUTO
        prefs.tripMergeMin = 30
        tile.tripStarted(CAR)
        tile.tripEnded()
        pass(10)
        tile.toggle(CAR)
        tile.tripStarted(CAR)
        assertFalse(tile.visible)
        tile.tripEnded()
        pass(3600)
        tile.tripStarted(CAR)
        assertTrue("nächste Fahrt", tile.visible)
        pass(3600)
        assertTrue(tile.visible)
    }

    @Test fun nothingWithoutPermission() {
        ShadowSettings.setCanDrawOverlays(false)
        prefs.liveStart = LiveTile.Start.AUTO
        tile.tripStarted(CAR)
        tile.toggle(CAR)
        assertTrue(overlays().isEmpty())
    }

    @Test fun valuesAgeAndVehiclesWithoutOil() {
        tile.toggle(CAR)
        tile.update(mapOf(EngineValue.RPM to 1500, EngineValue.COOLANT to 62, EngineValue.OIL to 48), null)
        assertEquals("Öl 48°, Kühlmittel 62°", overlays().single().contentDescription)
        tile.update(mapOf(EngineValue.RPM to 1500), null)
        assertEquals("Öl 48°, Kühlmittel 62°", overlays().single().contentDescription)
        pass(40)
        assertEquals("Öl –, Kühlmittel –", overlays().single().contentDescription)
        tile.toggle(CAR)
        tile.toggle("motorrad")
        tile.update(mapOf(EngineValue.RPM to 4200, EngineValue.COOLANT to 85), null)
        assertEquals("Kühlmittel 85°, Drehzahl 4.200", overlays().single().contentDescription)
    }

    /** Auswahl in den Einstellungen: gilt sofort, und nur, was das Fahrzeug liefert. */
    @Test fun chosenValues() {
        tile.toggle(CAR)
        prefs.liveValues = setOf(LiveValue.BOOST, LiveValue.OIL_PRESSURE, LiveValue.BATTERY, LiveValue.SPEED).map { it.name }.toSet()
        fun shown(boost: Int, battery: Int, kmh: Int): String {
            tile.update(mapOf(EngineValue.BOOST to boost, EngineValue.BATTERY to battery), kmh)
            return overlays().single().contentDescription.toString()
        }
        assertEquals("Ladedruck 1,9, Batterie 14,3, Tempo 97", shown(188, 1430, 97))
        assertEquals("Ladedruck 0,4, Batterie 11,8, Tempo 50", shown(41, 1180, 50))
        tile.miles = true
        assertEquals("Ladedruck 0,4, Batterie 11,8, Tempo 31", shown(41, 1180, 50))
    }

    @Test fun boostRemembersItsPeakUntilTheNextStart() {
        val cells = LiveCells(ctx)
        prefs.liveValues = setOf(LiveValue.BOOST.name)
        listOf(20, 192, 60).forEach { cells.put(LiveValue.BOOST, it) }
        assertEquals("max. 1,9 bar", cells.cells(CAR).single().word)
        cells.engineStarted()
        cells.put(LiveValue.BOOST, 30)
        assertEquals("max. 0,3 bar", cells.cells(CAR).single().word)
    }

    @Test fun batteryWarnsBelowTheLimit() {
        val cells = LiveCells(ctx)
        prefs.liveValues = setOf(LiveValue.BATTERY.name)
        fun cell(volts: Int) = cells.run { put(LiveValue.BATTERY, volts); cells(CAR).single() }
        assertEquals(listOf("lädt" to false, "in Ordnung" to false, "niedrig" to true), listOf(1430, 1250, 1190).map { v -> cell(v).let { it.word to it.alarm } })
        ObdPrefs.setBatteryLimit(ctx, CAR, 1150)
        assertFalse(cell(1190).alarm)
    }

    /** Zwei Reihen auf Wunsch; ohne Platz für alle nebeneinander auch von selbst. */
    @Test fun rowsOfTheTile() {
        prefs.liveValues = setOf(LiveValue.OIL, LiveValue.COOLANT, LiveValue.BOOST, LiveValue.BATTERY).map { it.name }.toSet()
        tile.toggle(CAR)
        fun size() = overlays().single().run { measuredWidth to measuredHeight }
        val one = size()
        prefs.liveRows = 2
        tile.update(emptyMap(), null)
        val two = size()
        assertTrue("$one, $two", two.first < one.first * 0.6 && two.second > one.second * 1.8)
        prefs.liveRows = 1
        prefs.liveSize = LiveSize.entries.last()
        prefs.liveValues = LiveValue.entries.map { it.name }.toSet()
        tile.update(emptyMap(), null)
        assertTrue("passt auf den Bildschirm: ${size()}", size().first <= ctx.resources.displayMetrics.widthPixels)
    }

    @Test fun dragAndClose() {
        prefs.liveX = 0f; prefs.liveY = 0f
        tile.toggle(CAR)
        val v = overlays().single() as LiveTileView
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        fun touch(action: Int, x: Float, y: Float) = v.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, y, 0))
        touch(MotionEvent.ACTION_DOWN, 100f, 50f)
        touch(MotionEvent.ACTION_MOVE, 300f, 120f)
        touch(MotionEvent.ACTION_UP, 300f, 120f)
        val p = v.layoutParams as WindowManager.LayoutParams
        assertEquals(200 to 70, p.x to p.y)
        assertFalse(v.closable)
        tile.toggle(CAR); tile.toggle(CAR)
        val again = overlays().single().layoutParams as WindowManager.LayoutParams
        assertTrue("Lage gemerkt: ${again.x}, ${again.y}", again.x in 199..200 && again.y in 69..70)
    }

    @Test fun crossCloses() {
        tile.toggle(CAR)
        val v = overlays().single() as LiveTileView
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        fun tap(x: Float, y: Float) = listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { v.dispatchTouchEvent(MotionEvent.obtain(0, 0, it, x, y, 0)) }
        tap(v.width - 20f, 20f)
        assertTrue("erster Tipp zeigt nur das Kreuz", tile.visible && v.closable)
        pass(5)
        assertFalse("Kreuz verschwindet wieder", v.closable)
        tap(50f, 50f)
        tap(v.width - 20f, 20f)
        assertFalse(tile.visible)
        assertTrue(overlays().isEmpty())
    }

    @Test fun limits() {
        val l = TempLimits(80, 130)
        assertEquals(listOf(TempLimits.Zone.COLD, TempLimits.Zone.WARM, TempLimits.Zone.WARM, TempLimits.Zone.HOT), listOf(79, 80, 129, 130).map(l::zone))
        assertEquals(0f, l.position(-10), 0.001f)
        assertEquals(0.3f, l.position(80), 0.001f)
        assertEquals(0.55f, l.position(105), 0.001f)
        assertEquals(1f, l.position(200), 0.001f)
    }

    private companion object { const val CAR = "auto" }
}
