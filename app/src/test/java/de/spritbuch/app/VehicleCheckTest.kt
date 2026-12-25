package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream

/** „Fahrzeug prüfen“ gegen nachgebaute Fahrzeuge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "de")
class VehicleCheckTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    private val asked = mutableListOf<String>()
    private val log = mutableListOf<String>()

    /** [vin] in der Form, in der sie der Adapter liefert; [extra]: Antworten dieses Fahrzeugs. */
    private fun adapter(vin: String?, dde: FakeDde?, extra: Map<String, String> = emptyMap()): Elm327 {
        fun reply(c: String): String {
            if (c.startsWith("ATSH")) dde?.address(c)
            return extra[c] ?: dde?.reply(c) ?: when {
                c == "ATDPN" -> "A6"
                c.startsWith("AT") -> "OK"
                c == "0100" -> "4100983BA013"
                c == "0120" -> "4120B019A011"
                c == "0140" -> "4140CCD00000"
                c == "010C" -> "410C0000"
                c == "010D" -> "410D00"
                c == "0105" -> "410532"
                c == "0902" -> vin ?: "NO DATA"
                c.startsWith("720322") -> "672F1066217000222E0"
                else -> "NO DATA"
            }
        }
        val answer = StringBuilder()
        val command = StringBuilder()
        return Elm327(
            object : InputStream() {
                override fun available() = answer.length
                override fun read() = answer[0].code.also { answer.deleteCharAt(0) }
            },
            object : OutputStream() {
                override fun write(b: Int) {
                    if (b.toChar() != '\r') { command.append(b.toChar()); return }
                    command.toString().let { asked += it; answer.append(reply(it)).append("\r\r>") }
                    command.clear()
                }
            },
        ) {}
    }

    private fun check(elm: Elm327, maybeBmw: Boolean = false) = runBlocking { VehicleCheck(elm, { log += it }) {}.run(Vehicle(name = "Kombi"), maybeBmw) }
    private fun VehicleCheck.Result.text(name: Int) = rows.single { it.name == name }.text

    @Test fun bmwWithReadingList() {
        val dde = FakeDde { 9.5 }
        val r = check(adapter(BMW, dde))!!
        assertTrue(r.bmw)
        assertEquals(ObdSession.OIL_BMW_LIST, r.oilWay)
        assertEquals("10 °C", r.text(R.string.vehicle_check_oil))
        assertEquals("140.000 km", r.text(R.string.obd_km_mode))
        assertEquals("erst genormt, dann einfach, dann die Liste", listOf("015C", BmwOil.READ, BmwOil.READ_LIST), asked.filter { it in setOf("015C", BmwOil.READ, BmwOil.READ_LIST) }.distinct())
        assertTrue("FIN bleibt aus dem Protokoll", log.none { "WBA" in it || "574241" in it })
    }

    @Test fun plainReadingIsEnough() {
        val dde = FakeDde(plain = true) { 88.0 }
        assertEquals(ObdSession.OIL_BMW, check(adapter(BMW, dde))!!.oilWay)
        assertEquals("keine Leseliste", 0, dde.defined)
        assertTrue(asked.none { it.startsWith("2C") })
    }

    @Test fun otherMakesGetNoBmwRequests() {
        val r = check(adapter(OTHER, null, mapOf("015C" to "415C7B", "01A6" to "41A60012D687")), maybeBmw = true)!!
        assertFalse(r.bmw)
        assertEquals("83 °C", r.text(R.string.vehicle_check_oil))
        assertEquals("123.457 km", r.text(R.string.obd_km_mode))
        assertTrue(asked.none { it == "ATSH6F1" || it == "ATSH7E0" })
        VehicleCheck.remember(ctx, "v", r)
        assertTrue(ObdPrefs.notBmw(ctx, "v"))
        assertEquals(ObdSession.OIL_STANDARD, ObdPrefs.oilWay(ctx, "v"))
        assertEquals("a6", ObdPrefs.method(ctx, "v"))
    }

    @Test fun missingValuesAndSilentVehicle() {
        assertNull(check(adapter(null, null))!!.text(R.string.vehicle_check_oil))
        assertNull("Zündung aus", check(adapter(null, null, mapOf("010C" to "NO DATA"))))
    }

    @Test fun listIsDefinedOncePerIgnition() {
        val dde = FakeDde { 50.0 }
        val s = ObdSession(adapter(BMW, dde), bmw = true, method = "", oilWay = ObdSession.OIL_BMW_LIST)
        runBlocking { repeat(5) { assertEquals(50, s.oil()) } }
        assertEquals(1, dde.defined)
    }

    @Test fun vinFormats() {
        assertEquals("WBAXX11000AB12345", ObdParse.vin(BMW))
        assertEquals("WVWZZZ1KZ6W000001", ObdParse.vin(OTHER))
        assertNull(ObdParse.vin("NO DATA"))
        assertTrue(ObdParse.isBmw("WMWXX"))
        assertFalse(ObdParse.isBmw("WVWZZ"))
    }

    private companion object {
        /** Erfundene FIN, mehrzeilig (CAN). */
        const val BMW = "014\r0:490201574241\r1:58583131303030\r2:41423132333435"
        /** Erfundene FIN, je Zeile vier Zeichen (ältere Verfahren). */
        const val OTHER = "49020100000057\r49020256575A5A\r4902035A314B5A\r49020436573030\r49020530303031"
    }
}
