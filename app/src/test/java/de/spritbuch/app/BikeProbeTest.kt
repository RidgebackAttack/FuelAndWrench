package de.spritbuch.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Motorrad-Suche: nur lesende Dienste, Auswertung der Antworten (synthetische Daten). */
class BikeProbeTest {
    @Test fun onlyReadServicesAllowed() {
        for (ok in listOf("0100", "0900", "1A80", "2101", "22F187", "3E00", "3E01", "1902FF", "1904C10000FF")) assertTrue(ok, ObdSafe.ok(ok))
        // Sitzung, Zurücksetzen, Fehler löschen, Freischalten, Schreiben, Routinen, Kommunikation, Laden
        for (bad in listOf("1003", "1081", "1101", "14FFFFFF", "2701", "2E010203", "3101FF00", "2800", "8502", "3400", "3B01", "04", "ATZ", "22F1G7", "221"))
            assertFalse(bad, ObdSafe.ok(bad))
    }

    @Test fun reply29SingleAndMulti() {
        assertArrayEquals(intArrayOf(0x7E, 0x00), ObdParse.reply29("18DAF128027E00", 0x28))
        assertNull(ObdParse.reply29("18DAF128027E00", 0x60))
        val multi = "18DAF1601009620123414243\r18DAF16021444546"
        assertArrayEquals(intArrayOf(0x62, 0x01, 0x23, 0x41, 0x42, 0x43, 0x44, 0x45, 0x46), ObdParse.reply29(multi, 0x60))
    }

    @Test fun reply11AndResponders() {
        val r = "7E8037F3E11\r768027E00"
        assertEquals(setOf(0x7E8, 0x768), ObdParse.responders11(r))
        assertArrayEquals(intArrayOf(0x7E, 0x00), ObdParse.reply11(r, 0x768))
        assertEquals(emptySet<Int>(), ObdParse.responders11("NO DATA"))
    }

    @Test fun kwpLines() {
        // 83 F1 12 7F 3E 11 + Prüfsumme; mit Längenbyte: 80 F1 12 02 7E 01 + Prüfsumme
        assertArrayEquals(intArrayOf(0x7F, 0x3E, 0x11), ObdParse.kwpReply("BUS INIT: ...OK\r83F1127F3E1177", 0x12))
        assertArrayEquals(intArrayOf(0x7E, 0x01), ObdParse.kwpReply("80F112027E0100", 0x12))
        assertNull(ObdParse.kwpReply("83F1117F3E1177", 0x12))
        assertNull(ObdParse.kwpReply("BUS INIT: ...ERROR", 0x12))
        // „Antwort folgt“ wird übersprungen
        assertArrayEquals(intArrayOf(0x61, 0x05, 0xAA), ObdParse.kwpReply("83F1127F2178CC\r83F11261 05AACC", 0x12))
    }

    @Test fun answers() {
        val ok = ObdParse.answer(intArrayOf(0x62, 0xF1, 0x87, 0x31, 0x32), ObdParse.bytes("22F187"))!!
        assertTrue(ok.ok); assertArrayEquals(intArrayOf(0x31, 0x32), ok.data)
        val neg = ObdParse.answer(intArrayOf(0x7F, 0x22, 0x31), ObdParse.bytes("22F187"))!!
        assertFalse(neg.ok); assertEquals(0x31, neg.nrc)
        assertNull(ObdParse.answer(intArrayOf(0x62, 0xF1, 0x88, 0x00), ObdParse.bytes("22F187")))
        assertTrue(ObdParse.answer(intArrayOf(0x7E, 0x00), ObdParse.bytes("3E00"))!!.ok)
        assertTrue(ObdParse.answer(intArrayOf(0x61, 0x07, 0x01), ObdParse.bytes("2107"))!!.ok)
    }

    @Test fun vinNeverShown() {
        val vin = "XYZ0000TEST1234567".map { it.code }.toIntArray()
        assertTrue(ObdParse.hasVin(vin))
        assertTrue(ObdParse.show(vin).contains("ausgeblendet"))
        assertFalse(ObdParse.hasVin("SW 1.02.03".map { it.code }.toIntArray()))
    }

    @Test fun milesAndTightTwoByteTolerance() {
        // 12 345 Meilen ≈ 19 867 km (synthetisch), drei Bytes
        assertTrue(ObdParse.kmMatches(intArrayOf(0x00, 0x30, 0x39), 19_867, tol = 300, tol2 = 3).any { it.contains("Meilen") })
        // Zwei Bytes knapp daneben: mit enger Toleranz kein Treffer
        assertTrue(ObdParse.kmMatches(intArrayOf(0x4E, 0x20), 20_010, tol = 300, tol2 = 3).isEmpty())
        assertTrue(ObdParse.kmMatches(intArrayOf(0x4E, 0x20), 20_002, tol = 300, tol2 = 3).isNotEmpty())
    }

    @Test fun rawFramesGuarded() {
        assertEquals("0322F19000000000", ObdParse.isoFrame("22F190"))
        assertEquals("023E000000000000", ObdParse.isoFrame("3E00"))
        assertTrue(ObdSafe.okFrame(ObdParse.isoFrame("22F18C")))
        assertFalse(ObdSafe.okFrame(ObdParse.isoFrame("1003")))
        assertFalse(ObdSafe.okFrame("0211010000000000"))
        assertFalse(ObdSafe.okFrame("1014620000000000"))
        assertFalse(ObdSafe.okFrame("0322F190"))
    }

    @Test fun anyPriority29() {
        assertEquals(setOf(0x60), ObdParse.responders29("1CDAF160037F2231"))
        assertArrayEquals(intArrayOf(0x7F, 0x22, 0x31), ObdParse.reply29("1CDAF160037F2231", 0x60))
    }

    @Test fun raw11Replies() {
        val r = "540 5C 2C 01 00 00 00 00\r6A8037F223100000000\rSTOPPED"
        val f = ObdParse.raw11(r)
        assertEquals(listOf(0x540, 0x6A8), f.map { it.first })
        assertFalse(ObdParse.isoReply(f[0].second))
        assertTrue(ObdParse.isoReply(f[1].second))
        assertTrue(ObdParse.isoReply(ObdParse.bytes("101462F190414243")))
        assertEquals("STOPPED", ObdParse.kind(r))
        assertEquals("CAN ERROR", ObdParse.kind("CAN ERROR"))
    }

    @Test fun dtcList() {
        val a = ObdParse.answer(ObdParse.bytes("5902FFC1000008012300 2F".replace(" ", "")), ObdParse.bytes("1902FF"))!!
        assertTrue(a.ok)
        val d = ObdParse.dtcs(a.data)
        assertEquals(listOf(0xC10000 to 0x08, 0x012300 to 0x2F), d)
        assertEquals("U0100-00", ObdParse.dtcName(0xC10000))
        assertEquals("P0123-00", ObdParse.dtcName(0x012300))
        assertTrue(ObdParse.dtcs(intArrayOf(0xFF)).isEmpty())
    }

    @Test fun rawPayload() {
        assertArrayEquals(intArrayOf(0x7F, 0x22, 0x31), ObdParse.framePayload(ObdParse.bytes("037F223100000000")))
        assertArrayEquals(intArrayOf(0x62, 0xF1, 0x90, 0x41, 0x42, 0x43), ObdParse.framePayload(ObdParse.bytes("101462F190414243")))
    }

    @Test fun defaultSessionOnly() {
        assertTrue(ObdSafe.ok("1001"))
        for (bad in listOf("1002", "1003", "1081", "1085", "100101")) assertFalse(bad, ObdSafe.ok(bad))
        assertTrue(ObdSafe.okFrame(ObdParse.isoFrame("1001")))
        assertFalse(ObdSafe.okFrame(ObdParse.isoFrame("1003")))
        val a = ObdParse.answer(intArrayOf(0x50, 0x01, 0x00, 0x32, 0x01, 0xF4), ObdParse.bytes("1001"))!!
        assertTrue(a.ok)
        assertArrayEquals(intArrayOf(0x00, 0x32, 0x01, 0xF4), a.data)
        assertTrue(ObdParse.isoReply(ObdParse.bytes("0650010032 01F400".replace(" ", ""))))
    }

    @Test fun otherTester29() {
        val r = "18DAFAD6065001003201F4"
        assertEquals(setOf(0xD6), ObdParse.responders29(r, 0xFA))
        assertTrue(ObdParse.responders29(r).isEmpty())
        assertArrayEquals(intArrayOf(0x50, 0x01, 0x00, 0x32, 0x01, 0xF4), ObdParse.reply29(r, 0xD6, 0xFA))
        assertNull(ObdParse.reply29(r, 0xD6))
    }

    @Test fun extendedAddressing() {
        assertEquals("1203" + "22F190" + "000000", ObdParse.isoFrameExt(0x12, "22F190"))
        assertTrue(ObdSafe.okFrameExt(ObdParse.isoFrameExt(0x12, "1001")))
        assertFalse(ObdSafe.okFrameExt(ObdParse.isoFrameExt(0x12, "1003")))
        assertFalse(ObdSafe.okFrameExt("1207222233445566"))
        // Antwort von 612: F1, Einzel-Rahmen, 62 F1 8C …
        assertArrayEquals(intArrayOf(0x62, 0xF1, 0x8C, 0x41), ObdParse.replyExt("612F10462F18C41", 0x612))
        assertNull(ObdParse.replyExt("612120462F18C41", 0x612))
    }

    @Test fun j1939Distance() {
        assertTrue(ObdSafe.okJ1939("E0FE00"))
        assertFalse(ObdSafe.okJ1939("00EE00"))
        // Gesamtstrecke 400 000 × 1/8 km = 50 000 km (synthetisch), Bytes 4–7 little-endian
        val f = ObdParse.raw29("18FEE01700000000801A0600")
        assertEquals(0x18FEE017, f[0].first)
        assertEquals(50_000.0, ObdParse.j1939Km(f[0].first, f[0].second)!!, 0.01)
        assertNull(ObdParse.j1939Km(0x18FEE017, ObdParse.bytes("00000000FFFFFFFF")))
        assertNull(ObdParse.j1939Km(0x18FEF117, ObdParse.bytes("00000000801A0600")))
    }

    @Test fun busCapture() {
        val c = BusCapture()
        assertEquals(2, c.add(listOf("540 01 02", "5400102", "BUFFER FULL", "NO DATA")))
        assertEquals(setOf(0x540), c.ids)
        assertEquals(1, c.overflows)
        // Synthetisch: 00 C3 50 = 50 000 km in einer Botschaft
        c.add(listOf("4AA00C350000000"))
        val hits = c.report(50_000) { }
        assertTrue(hits.any { it.startsWith("4AA") })
    }
}
