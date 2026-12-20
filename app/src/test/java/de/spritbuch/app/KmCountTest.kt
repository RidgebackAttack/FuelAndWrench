package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kilometer mitzählen: Summieren, neu ansetzen, Abgleich lernen (synthetische Werte). */
class KmCountTest {
    private val h = 3_600_000L

    @Test fun addsDistanceFromSpeed() {
        // 1 Stunde mit 60 km/h in Sekundenschritten = 60 km
        var c = KmCount(baseKm = 10_000, baseAt = 1)
        repeat(3600) { c = c.add(60, 1000, 2 + it.toLong()) }
        assertEquals(10_060, c.estimate)
    }

    @Test fun learnsFactorWhenEntryAfterLastRide() {
        var c = KmCount(baseKm = 10_000, baseAt = 1).add(100, 2 * h, 10) // 200 km gezählt
        c = c.rebase(10_190, 20)                                         // echt 190 km
        assertEquals(10_190, c.baseKm)
        assertEquals(0.0, c.meters, 0.001)
        assertEquals((1.0 + 0.95) / 2, c.factor, 0.0001)
    }

    @Test fun noLearningWhenEntryDuringRideOrTooShort() {
        val c = KmCount(baseKm = 10_000, baseAt = 1).add(100, 2 * h, 30)
        assertEquals(1.0, c.rebase(10_190, 20).factor, 0.0)                         // Eingabe vor Ende der Zählung
        assertEquals(1.0, KmCount(10_000, 1).add(60, h / 2, 5).rebase(10_030, 9).factor, 0.0) // nur 30 km
        assertEquals(1.0, KmCount().add(100, 2 * h, 5).rebase(10_190, 9).factor, 0.0)          // noch kein Ausgangswert
    }

    @Test fun ignoresOlderEntriesAndClampsFactor() {
        val c = KmCount(baseKm = 10_000, baseAt = 50)
        assertEquals(c, c.rebase(9_000, 40))
        val wild = KmCount(10_000, 1).add(100, h, 5).rebase(10_400, 9) // 100 gezählt, 400 echt
        assertEquals(1.2, wild.factor, 0.0)
    }

    @Test fun keepsDeliveredAcrossRebase() {
        val c = KmCount(10_000, 1, delivered = 10_050).rebase(10_100, 9)
        assertEquals(10_050, c.delivered)
    }
}
