package de.spritbuch.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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
                c == "010B" -> "410B65"
                c == "0133" -> "413365"
                c == "0123" -> "41230BB8"
                c == "010F" -> "410F3D"
                c == "013C" -> "413C0320"
                c == "0142" -> "41423138"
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
        val dde = FakeDde { mapOf(DdeValue.OIL to 9.5, DdeValue.PRESSURE_6 to 101.0, DdeValue.AMBIENT to 101.0, DdeValue.EXHAUST to 38.0) }
        val r = check(adapter(BMW, dde))!!
        assertTrue(r.bmw)
        assertEquals(DriveSimulation.WAYS, r.ways)
        assertEquals("10 °C", r.text(R.string.vehicle_check_oil))
        assertEquals("140.000 km", r.text(R.string.obd_km_mode))
        assertEquals("0,00 bar", r.text(R.string.curve_boost))
        assertEquals("300 bar", r.text(R.string.curve_rail))
        assertEquals("12,6 V", r.text(R.string.curve_battery))
        assertEquals("21 °C", r.text(R.string.curve_intake))
        assertEquals("38 °C", r.text(R.string.curve_exhaust))
        assertTrue("zum Vergleich im Protokoll", log.any { "013C" in it })
        val oil = Dde.read(DdeValue.OIL)
        assertEquals("erst genormt, dann einfach, dann die Liste", listOf("015C", oil, Dde.READ_LIST), asked.filter { it in setOf("015C", oil, Dde.READ_LIST) }.distinct())
        assertTrue("FIN bleibt aus dem Protokoll", log.none { "WBA" in it || "574241" in it })
    }

    @Test fun plainReadingIsEnough() {
        val dde = FakeDde(plain = true) { mapOf(DdeValue.OIL to 88.0, DdeValue.PRESSURE_6 to 101.0, DdeValue.AMBIENT to 101.0, DdeValue.EXHAUST to 180.0, DdeValue.OIL_PRESSURE to 0.0) }
        val ways = check(adapter(BMW, dde))!!.ways
        for (value in listOf(EngineValue.OIL, EngineValue.BOOST, EngineValue.EXHAUST)) assertEquals(ReadWay.BMW, ways[value])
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
        assertEquals(ReadWay.STANDARD, ObdPrefs.ways(ctx, "v")[EngineValue.OIL])
        assertEquals("a6", ObdPrefs.method(ctx, "v"))
    }

    @Test fun missingValuesAndSilentVehicle() {
        assertNull(check(adapter(null, null))!!.text(R.string.vehicle_check_oil))
        assertNull("Zündung aus", check(adapter(null, null, mapOf("010C" to "NO DATA"))))
    }

    @Test fun listIsDefinedOncePerIgnition() {
        val dde = FakeDde { mapOf(DdeValue.OIL to 50.0, DdeValue.PRESSURE_6 to 290.0, DdeValue.AMBIENT to 100.0, DdeValue.EXHAUST to 455.0) }
        val s = ObdSession(adapter(BMW, dde), bmw = true, method = "", ways = DriveSimulation.WAYS)
        runBlocking {
            val dynamic = mapOf(EngineValue.OIL to 50, EngineValue.BOOST to 190, EngineValue.EXHAUST to 455)
            repeat(5) { assertEquals(dynamic, s.read(dynamic.keys)) }
        }
        assertEquals(1, dde.defined)
    }

    /** Lässt sich die Leseliste nicht anlegen, fragt die App nicht jede Sekunde neu. */
    @Test fun refusedListGetsABreak() {
        val s = ObdSession(adapter(BMW, FakeDde { emptyMap() }), bmw = true, method = "", ways = DriveSimulation.WAYS)
        runBlocking { repeat(10) { assertEquals(emptyMap<EngineValue, Int>(), s.read(setOf(EngineValue.BOOST))) } }
        assertEquals("ein Versuch auf beiden Wegen", listOf(1, 1), listOf("10", "STPX").map { way -> asked.count { "2C01F303" in it && it.startsWith(way) } })
    }

    /** Der genormte Wert endet bei 255 kPa; ob der BMW-Wert bis 6 oder 10 bar reicht, verrät der Vergleich im Stand. */
    @Test fun boostRangeIsFoundByComparison() {
        fun ways(pressure: DdeValue, kpa: Double) = check(adapter(BMW, FakeDde { mapOf(pressure to kpa, DdeValue.AMBIENT to 101.0) }))!!.ways
        assertEquals(ReadWay.BMW_LIST to true, ways(DdeValue.PRESSURE_10, 102.0).let { it[EngineValue.BOOST] to it.wideBoost })
        assertEquals("passt zu keinem Messbereich", ReadWay.STANDARD, ways(DdeValue.PRESSURE_6, 140.0)[EngineValue.BOOST])
    }

    @Test fun motorcyclesHaveNoBoost() {
        val r = runBlocking { VehicleCheck(adapter(OTHER, null), { log += it }) {}.run(Vehicle(name = "Motorrad", vehicleType = "Motorrad"), maybeBmw = false) }!!
        assertEquals(setOf(EngineValue.COOLANT, EngineValue.RAIL, EngineValue.INTAKE, EngineValue.CATALYST, EngineValue.BATTERY), r.ways.ways.keys)
    }

    /** Die Temperatur vor dem Katalysator geht vor; nur wo sie fehlt oder ein Füllwert kommt, gilt die genormte. */
    @Test fun oneExhaustTemperature() {
        fun exhaust(vin: String, extra: Map<String, String> = emptyMap(), vararg dde: Pair<DdeValue, Double>) =
            check(adapter(vin, FakeDde { dde.toMap() }, extra))!!.ways.ways.filterKeys { it == EngineValue.EXHAUST || it == EngineValue.CATALYST }
        assertEquals(mapOf(EngineValue.EXHAUST to ReadWay.BMW_LIST), exhaust(BMW, dde = arrayOf(DdeValue.EXHAUST to 412.0)))
        val catalyst = mapOf(EngineValue.CATALYST to ReadWay.STANDARD)
        assertEquals("unbekannt", catalyst, exhaust(BMW))
        assertEquals("Füllwert", catalyst, exhaust(BMW, dde = arrayOf(DdeValue.EXHAUST to -50.0)))
        assertEquals("andere Marke", catalyst, exhaust(OTHER))
        for (nothing in listOf("NO DATA", "413C0000", "413CFFFF")) assertEquals(nothing, emptyMap<EngineValue, ReadWay>(), exhaust(OTHER, mapOf("013C" to nothing)))
    }

    /**
     * Mancher Motor hat nur einen Schalter: Als Messwert gilt der Öldruck erst, wenn er bei laufendem Motor glaubhaft ist –
     * nicht bei 0 und nicht beim festen Füllwert.
     */
    @Test fun oilPressureNeedsARunningEngine() {
        val idling = mapOf("010C" to "410C0C80")
        fun result(kpa: Double, extra: Map<String, String> = emptyMap(), known: EngineWays = EngineWays()) =
            runBlocking { VehicleCheck(adapter(BMW, FakeDde(plain = true) { mapOf(DdeValue.OIL_PRESSURE to kpa) }, extra), { log += it }) {}.run(Vehicle(name = "Kombi"), maybeBmw = true, known) }!!
        fun VehicleCheck.Result.row() = rows.singleOrNull { it.name == R.string.curve_oil_pressure }
        val off = result(0.0)
        assertEquals(R.string.vehicle_check_engine_needed, off.row()!!.missing)
        assertFalse(EngineValue.OIL_PRESSURE in off.ways)
        val on = result(182.0, idling)
        assertEquals("1,8 bar", on.row()!!.text)
        assertEquals(ReadWay.BMW, on.ways[EngineValue.OIL_PRESSURE])
        assertTrue("bleibt bekannt", EngineValue.OIL_PRESSURE in result(0.0, known = on.ways).ways)
        for (switch in listOf(0.0, 950.0)) {
            val r = result(switch, idling, known = on.ways)
            assertNull("$switch kPa", r.row())
            assertFalse("$switch kPa", EngineValue.OIL_PRESSURE in r.ways)
        }
    }

    /** Ein Füllwert kommt auch dann nicht in die Fahrt, wenn der Öldruck von früher als bekannt gilt. */
    @Test fun fillValuesAreNotRead() {
        fun read(kpa: Double) = runBlocking {
            ObdSession(adapter(BMW, FakeDde { mapOf(DdeValue.OIL_PRESSURE to kpa) }), bmw = true, method = "", ways = EngineWays(mapOf(EngineValue.OIL_PRESSURE to ReadWay.BMW_LIST)))
                .read(setOf(EngineValue.OIL_PRESSURE))
        }
        assertEquals(mapOf(EngineValue.OIL_PRESSURE to 310), read(310.0))
        assertEquals(emptyMap<EngineValue, Int>(), read(950.0))
    }

    /** Abgewähltes wird nicht gelesen, bleibt aber wählbar und übersteht eine neue Prüfung. */
    @Test fun unwantedValues() {
        ObdPrefs.setWays(ctx, "v", DriveSimulation.WAYS)
        ObdPrefs.setUnwanted(ctx, "v", setOf(EngineValue.RPM, EngineValue.BOOST, EngineValue.BATTERY))
        assertEquals(listOf(DdeValue.OIL, DdeValue.EXHAUST), ObdPrefs.ways(ctx, "v").list)
        ObdPrefs.setWays(ctx, "v", DriveSimulation.WAYS)
        val ways = ObdPrefs.ways(ctx, "v")
        assertFalse(EngineValue.BOOST in ways || EngineValue.BATTERY in ways)
        assertEquals((DriveSimulation.WAYS.ways.keys + EngineValue.RPM).sorted(), ObdPrefs.available(ctx, "v"))
        assertTrue("je Fahrzeug", EngineValue.COOLANT in ObdPrefs.ways(ctx, "anderes") && ObdPrefs.unwanted(ctx, "anderes").isEmpty())
    }

    @Test fun waysAreRemembered() {
        assertEquals("ohne Prüfung nur das Kühlmittel", EngineWays(), ObdPrefs.ways(ctx, "neu"))
        val ways = EngineWays(DriveSimulation.WAYS.ways, wideBoost = true)
        ObdPrefs.setWays(ctx, "v", ways)
        assertEquals(ways, ObdPrefs.ways(ctx, "v"))
        assertEquals("Unbekanntes aus einer anderen Version", EngineWays(mapOf(EngineValue.OIL to ReadWay.BMW)), EngineWays.decode("oil=bmw;turbo=pid;rail=neu"))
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
