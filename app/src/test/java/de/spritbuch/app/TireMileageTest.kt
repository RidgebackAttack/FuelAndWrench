package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TireMileageTest {
    private fun change(ts: Long, odo: Int, mount: String, remove: String = "", tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = odo, category = "Reifen",
        tireSetId = mount, removedTireSetId = remove, treadDepth = tread,
    )

    // Sommer → Winter → Sommer → Winter, Winter ist jetzt drauf
    private val history = listOf(
        change(1, 10_000, mount = "S"),
        change(2, 16_000, mount = "W", remove = "S"),
        change(3, 20_000, mount = "S", remove = "W"),
        change(4, 27_000, mount = "W", remove = "S"),
    )

    @Test fun sumsStintsOfStoredSet() {
        val r = TireMileage.compute("S", history, 30_000)
        assertEquals(6_000 + 7_000, r.totalKm)
        assertFalse(r.incomplete)
        assertNull(r.currentKm)
    }

    @Test fun mountedSetCountsUpToCurrentOdometer() {
        val r = TireMileage.compute("W", history, 30_000)
        assertEquals(4_000 + 3_000, r.totalKm)
        assertEquals(3_000, r.currentKm)
        assertTrue(r.stints.last().current)
    }

    @Test fun setMountedBeforeFirstEntryIsAtLeast() {
        val h = listOf(change(1, 50_000, mount = "W", remove = "S"), change(2, 55_000, mount = "S", remove = "W"))
        val r = TireMileage.compute("S", h, 58_000)
        assertEquals(3_000, r.totalKm)
        assertTrue(r.incomplete)
    }

    @Test fun missingOdometerMarksIncomplete() {
        val h = listOf(change(1, 10_000, mount = "S"), change(2, 0, mount = "W", remove = "S"))
        val r = TireMileage.compute("S", h, 20_000)
        assertEquals(0, r.totalKm)
        assertTrue(r.incomplete)
    }

    @Test fun wearFromMountAndStorageTread() {
        val h = listOf(
            change(1, 10_000, mount = "S", tread = "VL::8.0;VR::8.0"),
            change(2, 20_000, mount = "W", remove = "S", tread = "VL:6.0:;VR:6.0:"),
        )
        val r = TireMileage.compute("S", h, 21_000)
        assertEquals(0.2, r.wearPer1000!!, 1e-9)
    }

    @Test fun deletedEntriesIgnored() {
        val h = history + change(5, 29_000, mount = "S", remove = "W").copy(deleted = true)
        assertEquals(3_000, TireMileage.compute("W", h, 30_000).currentKm)
    }
}

class TireMileageAxleTest {
    private fun change(ts: Long, odo: Int, mount: String, remove: String = "", tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = odo, category = "Reifen",
        tireSetId = mount, removedTireSetId = remove, treadDepth = tread,
    )
    private fun renew(ts: Long, odo: Int, set: String, axles: String, tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = odo, category = "Reifen",
        renewedSetId = set, renewedAxles = axles, treadDepth = tread,
    )

    @Test fun renewedFrontCountsFromRenewalWhileMounted() {
        val h = listOf(
            change(1, 10_000, mount = "W"),
            renew(2, 14_000, "W", AXLE_FRONT),
        )
        val r = TireMileage.compute("W", h, 15_500)
        assertEquals(5_500, r.totalKm)
        assertEquals(1_500, r.front.km)
        assertEquals(5_500, r.rear.km)
        assertTrue(r.renewed)
        assertFalse(r.front.incomplete)
    }

    @Test fun renewalOfStoredSetStartsAtZeroForThatAxle() {
        val h = listOf(
            change(1, 10_000, mount = "W"),
            change(2, 16_000, mount = "S", remove = "W"),
            renew(3, 18_000, "W", AXLE_REAR),
            change(4, 22_000, mount = "W", remove = "S"),
        )
        val r = TireMileage.compute("W", h, 25_000)
        assertEquals(9_000, r.totalKm)
        assertEquals(3_000, r.rear.km)
        assertEquals(9_000, r.front.km)
    }

    @Test fun renewalHidesOldGapsForThatAxle() {
        val h = listOf(
            change(1, 50_000, mount = "W", remove = "S"), // S war vorher schon drauf → unvollständig
            change(2, 55_000, mount = "S", remove = "W"),
            renew(3, 56_000, "S", AXLE_FRONT),
        )
        val r = TireMileage.compute("S", h, 58_000)
        assertTrue(r.rear.incomplete)
        assertFalse(r.front.incomplete)
        assertEquals(2_000, r.front.km)
    }

    @Test fun wearPerAxleAfterRenewal() {
        val h = listOf(
            change(1, 10_000, mount = "W", tread = "VL::6.0;VR::6.0;HL::6.0;HR::6.0"),
            renew(2, 12_000, "W", AXLE_FRONT, tread = "VL::8.0;VR::8.0"),
            change(3, 22_000, mount = "S", remove = "W", tread = "VL:7.0:;VR:7.0:;HL:4.0:;HR:4.0:"),
        )
        val r = TireMileage.compute("W", h, 22_000)
        assertEquals(0.1, r.front.wearPer1000!!, 1e-9)   // 1 mm auf 10.000 km
        assertEquals(0.1667, r.rear.wearPer1000!!, 1e-3) // 2 mm auf 12.000 km
    }
}

class TireRemainingTest {
    private fun change(ts: Long, odo: Int, mount: String, remove: String = "", tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = odo, category = "Reifen",
        tireSetId = mount, removedTireSetId = remove, treadDepth = tread,
    )

    @Test fun remainingFromWorstWheelAndWear() {
        // 8 → 6 mm (schlechtestes Rad) auf 10.000 km = 0,2 mm/1.000 km; seit Messung 2.000 km gefahren
        val h = listOf(
            change(1, 10_000, mount = "W", tread = "VL::8.0;VR::8.0;HL::8.0;HR::8.0"),
            change(2, 20_000, mount = "S", remove = "W", tread = "VL:7.0:;VR:7.0:;HL:6.0:;HR:7.0:"),
            change(3, 30_000, mount = "W", remove = "S"),
        )
        val r = TireMileage.compute("W", h, 32_000)
        // Abrieb über alle Räder: 8 → 6,75 im Mittel = 0,125 mm/1.000 km; (6 − 4) / 0,125 × 1.000 = 16.000, minus 2.000
        assertEquals(14_000, r.remainingKm(null, 4.0))
    }

    @Test fun reachedIsZeroOrBelow() {
        val h = listOf(
            change(1, 1_000, mount = "S", tread = "VL::5.0;VR::5.0"),
            change(2, 11_000, mount = "W", remove = "S", tread = "VL:3.0:;VR:3.0:"),
        )
        assertTrue(TireMileage.compute("S", h, 11_000).remainingKm(null, 3.0)!! <= 0)
    }

    @Test fun noWearNoEstimate() {
        val h = listOf(change(1, 1_000, mount = "S", tread = "VL::8.0"))
        assertNull(TireMileage.compute("S", h, 5_000).remainingKm(null, 3.0))
    }

    @Test fun limits() {
        assertEquals(4.0, TireMileage.limitMm("Winterreifen", false), 0.0)
        assertEquals(3.0, TireMileage.limitMm("Sommerreifen", false), 0.0)
        assertEquals(2.0, TireMileage.limitMm("Sommerreifen", true), 0.0)
    }
}
