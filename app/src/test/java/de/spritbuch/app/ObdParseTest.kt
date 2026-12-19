package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParseTest {
    @Test
    fun odometerPidA6() {
        // 1.539.310 × 0,1 km = 153.931,0 km
        val b = ObdParse.mode01("SEARCHING...\r41A60017 7CEE\r\r", 0xA6)!!
        assertEquals(153_931.0, ObdParse.odometer(b)!!, 0.01)
        assertNull(ObdParse.mode01("NO DATA", 0xA6))
    }

    @Test
    fun distancePid31() {
        assertEquals(12_345, ObdParse.distance(ObdParse.mode01("41 31 30 39", 0x31)!!))
    }

    @Test
    fun supportedBitmap() {
        // BE 1F A8 13: u. a. 01, 03–07, 0C, 0D, 11, 13, 15, 1C, 1F, 20
        val s = ObdParse.supported(0x00, ObdParse.mode01("4100BE1FA813", 0x00)!!)
        assertTrue(0x0C in s && 0x0D in s && 0x20 in s)
        assertFalse(0x02 in s)
    }

    @Test
    fun bmwSingleFrame() {
        val r = ObdParse.uds("660F1066217010259AB\r", 0x60, 0x1701)!!
        assertTrue(r.ok)
        assertEquals("02 59 AB", ObdParse.hex(r.data))
        assertEquals(listOf("Bytes 0–2 BE = 154027 km"), ObdParse.kmMatches(r.data, 154_000))
    }

    @Test
    fun bmwMultiFrame() {
        assertTrue(ObdParse.needsFlowControl("660F1100862D10700", 0x60))
        val resp = "660F1100862D10700\r660F1210259AB0000"
        val r = ObdParse.uds(resp, 0x60, 0xD107)!!
        assertEquals("00 02 59 AB 00", ObdParse.hex(r.data))
        assertTrue(ObdParse.kmMatches(r.data, 154_030).any { it.startsWith("Bytes 1–3 BE") })
    }

    @Test
    fun bmwNegativeAndOtherEcu() {
        val neg = ObdParse.uds("660F1037F2231", 0x60, 0x1701)!!
        assertFalse(neg.ok)
        assertEquals(0x31, neg.nrc)
        assertNull(ObdParse.uds("640F1066217010259AB", 0x60, 0x1701))
        assertNull(ObdParse.uds("NO DATA", 0x60, 0x1701))
    }

    @Test
    fun tenthKm() {
        // 1.540.270 × 0,1
        val m = ObdParse.kmMatches(intArrayOf(0x17, 0x80, 0xAE), 154_027)
        assertTrue(m.any { it.contains("×0,1") })
    }

    @Test
    fun bmwOdometerFrm() {
        // Fußraummodul, Kennung 1700: 02 59 4B = 153.931 km
        assertEquals(153_931, ObdParse.bmwKm("672 F1 06 62 17 00 02 59 4B", 0x72))
        assertNull(ObdParse.bmwKm("672F1037F2231", 0x72))
        assertNull(ObdParse.bmwKm("NO DATA", 0x72))
    }

    @Test fun can29SingleFrame() {
        // Steuergerät 17 antwortet auf 22 0123 mit 3 Bytes: 00 C3 50 = 50 000 (synthetisch)
        val r = "18DAF1170662012300C35000"
        val u = ObdParse.answer(ObdParse.reply29(r, 0x17), ObdParse.bytes("220123"))!!
        assertTrue(u.ok)
        assertEquals(listOf(0x00, 0xC3, 0x50), u.data.toList())
        assertTrue(ObdParse.kmMatches(u.data, 50_000).isNotEmpty())
        assertNull(ObdParse.reply29(r, 0x18))
    }

    @Test fun can29NegativeAndMultiFrame() {
        assertFalse(ObdParse.answer(ObdParse.reply29("18DAF110037F223100000000", 0x10), ObdParse.bytes("22F100"))!!.ok)
        val r = "18DAF117100862F1A0010203\r18DAF1172104050600000000"
        assertEquals(listOf(1, 2, 3, 4, 5), ObdParse.answer(ObdParse.reply29(r, 0x17), ObdParse.bytes("22F1A0"))!!.data.toList())
    }

    @Test fun can29Responders() {
        assertEquals(setOf(0x10, 0x17), ObdParse.responders29("18DAF110027E000000000000\r18DAF117027E000000000000\rNO DATA"))
    }
}
