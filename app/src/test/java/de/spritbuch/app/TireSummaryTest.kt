package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TireSummaryTest {
    private fun e(ts: Long, mount: String = "", remove: String = "", renewed: String = "", axles: String = "", tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = 1_000 + ts.toInt(), category = "Reifen",
        tireSetId = mount, removedTireSetId = remove, renewedSetId = renewed, renewedAxles = axles, treadDepth = tread,
    )

    private val w = TireSet(id = "W", vehicleId = "v")

    @Test fun commonPrefixOfSizes() {
        assertEquals(Triple("245/40 R19", "98Y", "98V"), splitCommon("245/40 R19 98Y", "245/40 R19 98V"))
        assertEquals(Triple("245/40 R19 98V", "", ""), splitCommon("245/40 R19 98V", "245/40 R19 98V"))
        assertEquals(Triple("", "245/40 ZR 19", "245/40R19 98Y"), splitCommon("245/40 ZR 19", "245/40R19 98Y"))
    }

    @Test fun treadSourcePerAxle() {
        val h = listOf(
            e(1, mount = "W", remove = "S", tread = "VL::8.0;VR::8.0;HL::8.0;HR::8.0"),
            e(2, mount = "W", tread = "VL::7.5;VR::7.5;HL::4.0;HR::4.0"),
            e(3, renewed = "W", axles = AXLE_REAR, tread = "HL::8.0;HR::8.0"),
        )
        val t = lastTreadOf(w, h)!!
        assertEquals(TreadSource(2, TreadKind.MEASURED), t.sources["VL"])
        assertEquals(TreadSource(3, TreadKind.NEW), t.sources["HR"])
        assertEquals(8.0, t.values["HL"]!!, 1e-9)
        assertEquals(7.5, t.values["VR"]!!, 1e-9)
    }

    @Test fun firstMountAndStorage() {
        val h = listOf(
            e(1, mount = "W", tread = "VL::8.0;VR::8.0"),
            e(2, mount = "S", remove = "W", tread = "VL:6.0:;VR:6.1:"),
        )
        assertEquals(TreadSource(2, TreadKind.STORED), lastTreadOf(w, h)!!.sources["VL"])
        assertEquals(TreadSource(1, TreadKind.MOUNTED), lastTreadOf(w, h.take(1))!!.sources["VR"])
    }

    /** Profil am eingelagerten Satz gemessen (aus Garage): kein Montieren, keine neuen Reifen. */
    @Test fun measuredWhileStored() {
        val h = listOf(e(1, mount = "W"), e(2, mount = "S", remove = "W", tread = "VL:6.0:"), e(3, renewed = "W", tread = "VL::5.8"))
        assertEquals(TreadSource(3, TreadKind.MEASURED), lastTreadOf(w, h)!!.sources["VL"])
        assertEquals("S", mountedSetId(h))
        assertEquals(1, TireMileage.compute("W", h, 2_000).totalKm)
        // Nur abmontiert: kein Satz mehr montiert
        assertNull(mountedSetId(h + e(4, remove = "S")))
    }

    @Test fun mountedSinceIgnoresMeasurements() {
        val h = listOf(
            e(1, mount = "S"),
            e(4, mount = "W", remove = "S"),
            e(5, mount = "W", tread = "VL::7.0"),
            e(6, renewed = "W", axles = AXLE_REAR, tread = "HL::8.0"),
        )
        assertEquals(4L, mountedSinceOf(w, h))
        assertNull(mountedSinceOf(w, h + e(7, mount = "S", remove = "W")))
    }
}
