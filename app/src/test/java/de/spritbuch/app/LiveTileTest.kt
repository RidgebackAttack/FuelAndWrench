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
import org.robolectric.RuntimeEnvironment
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
        assertEquals("Öl 48 °C, Kühlmittel 62 °C", overlays().single().contentDescription)
        tile.update(mapOf(EngineValue.RPM to 1500), null)
        assertEquals("Öl 48 °C, Kühlmittel 62 °C", overlays().single().contentDescription)
        pass(40)
        assertEquals("Öl –, Kühlmittel –", overlays().single().contentDescription)
        tile.toggle(CAR)
        tile.toggle("motorrad")
        tile.update(mapOf(EngineValue.RPM to 4200, EngineValue.COOLANT to 85), null)
        assertEquals("Kühlmittel 85 °C, Drehzahl 4.200 U/min", overlays().single().contentDescription)
    }

    /** Auswahl in den Einstellungen: gilt sofort, und nur, was das Fahrzeug liefert. */
    @Test fun chosenValues() {
        tile.toggle(CAR)
        prefs.liveValues = setOf(LiveValue.BOOST, LiveValue.CATALYST, LiveValue.BATTERY, LiveValue.SPEED).map { it.name }.toSet()
        fun shown(boost: Int, battery: Int, kmh: Int): String {
            tile.update(mapOf(EngineValue.BOOST to boost, EngineValue.BATTERY to battery), kmh)
            return overlays().single().contentDescription.toString()
        }
        assertEquals("Ladedruck 1,9 bar, Batterie 14,3 V, Tempo 97 km/h", shown(188, 1430, 97))
        assertEquals("Ladedruck 0,4 bar, Batterie 11,8 V, Tempo 50 km/h", shown(41, 1180, 50))
        tile.miles = true
        assertEquals("Ladedruck 0,4 bar, Batterie 11,8 V, Tempo 31 mph", shown(41, 1180, 50))
    }

    /** Was die App nicht mehr liest, steht für die Kachel nicht zur Wahl; ganz leer wird sie nie. */
    @Test fun unwantedValuesLeaveTheTile() {
        choose(LiveValue.OIL, LiveValue.BOOST)
        fun shown() = LiveValue.chosen(ctx, CAR)
        ObdPrefs.setUnwanted(ctx, CAR, setOf(EngineValue.BOOST))
        assertEquals(setOf(LiveValue.OIL), shown())
        ObdPrefs.setUnwanted(ctx, CAR, setOf(EngineValue.BOOST, EngineValue.OIL))
        assertEquals(setOf(LiveValue.COOLANT, LiveValue.RPM), shown())
        ObdPrefs.setUnwanted(ctx, CAR, EngineValue.entries.toSet())
        assertEquals(setOf(LiveValue.SPEED), shown())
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

    private fun choose(vararg values: LiveValue) { prefs.liveValues = values.map { it.name }.toSet() }
    /** Größe der Kachel mit den jetzigen Einstellungen. */
    private fun size(): Pair<Int, Int> { tile.update(emptyMap(), null); return overlays().single().run { measuredWidth to measuredHeight } }
    private val screen get() = ctx.resources.displayMetrics.run { widthPixels to heightPixels }

    /** Zwei Reihen auf Wunsch; ohne Platz für alle nebeneinander auch von selbst. */
    @Test fun rowsOfTheTile() {
        choose(LiveValue.OIL, LiveValue.COOLANT, LiveValue.BOOST, LiveValue.BATTERY)
        tile.toggle(CAR)
        val one = size()
        prefs.liveLayout = LiveLayout.TWO_ROWS
        val two = size()
        assertTrue("$one, $two", two.first < one.first * 0.6 && two.second > one.second * 1.8)
    }

    /** Die Spalte ist schmal, und Werte ohne Skala brauchen darin weniger Höhe. */
    @Test fun column() {
        prefs.liveLayout = LiveLayout.COLUMN
        choose(LiveValue.OIL, LiveValue.COOLANT)
        tile.toggle(CAR)
        assertEquals(128 to 168, size())
        choose(LiveValue.OIL, LiveValue.SPEED)
        assertEquals(128 to 142, size())
    }

    /** Alles gewählt, in jeder Anordnung, Größe und Lage: Die Kachel passt auf den Bildschirm. */
    @Test fun fitsTheScreen() {
        choose(*LiveValue.entries.toTypedArray())
        tile.toggle(CAR)
        for (turn in listOf("land", "port")) {
            RuntimeEnvironment.setQualifiers("+$turn")
            tile.screenTurned()
            for (layout in LiveLayout.entries) for (large in LiveSize.entries) {
                prefs.liveLayout = layout
                prefs.liveSize = large
                val (width, height) = size()
                assertTrue("$turn $layout $large: $width × $height auf $screen", width in 1..screen.first && height in 1..screen.second)
            }
        }
    }

    /** Am rechten Rand bleibt die Kachel dort, auch wenn sie breiter wird. */
    @Test fun staysAtTheEdge() {
        prefs.liveX = 1f
        prefs.liveLayout = LiveLayout.COLUMN
        tile.toggle(CAR)
        fun right() = size().first + (overlays().single().layoutParams as WindowManager.LayoutParams).x
        assertEquals(screen.first, right())
        prefs.liveLayout = LiveLayout.ONE_ROW
        assertEquals(screen.first, right())
    }

    @Test fun drawsOnlyWhatChanged() {
        choose(LiveValue.COOLANT)
        tile.toggle(CAR)
        val view = shadowOf(overlays().single())
        fun drawn(coolant: Int): Boolean { view.clearWasInvalidated(); tile.update(mapOf(EngineValue.COOLANT to coolant), null); return view.wasInvalidated() }
        assertEquals(listOf(true, false, true), listOf(80, 80, 81).map(::drawn))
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
