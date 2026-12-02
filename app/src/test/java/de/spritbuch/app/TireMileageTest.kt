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
