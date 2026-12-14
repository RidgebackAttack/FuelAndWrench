package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Reifen wandern zwischen den Achsen: Laufleistung zieht mit. */
class TireMoveTest {
    private fun e(ts: Long, odo: Int, mount: String = "", renewed: String = "", axles: String = "", tread: String = "") = ServiceEntry(
        vehicleId = "v", timestamp = ts, odometer = odo, category = "Reifen",
        tireSetId = mount, renewedSetId = renewed, renewedAxles = axles, treadDepth = tread,
    )

    @Test fun newRearOldRearToFront() {
        val h = listOf(
            e(1, 1_000, mount = "W"),
            e(2, 3_000, renewed = "W", axles = AXLE_FRONT),
            e(3, 6_000, renewed = "W", axles = "$AXLE_REAR,$MOVE_REAR_TO_FRONT"),
        )
        val m = TireMileage.compute("W", h, 7_000)
        // vorne: die bisherigen Hinterreifen (seit Montage 6.000 km), hinten: neu seit 6.000 → 1.000 km
        assertEquals(6_000, m.front.km)
        assertEquals(1_000, m.rear.km)
    }

    @Test fun swapExchangesMileage() {
        val h = listOf(
            e(1, 1_000, mount = "W"),
            e(2, 3_000, renewed = "W", axles = AXLE_REAR),
            e(3, 5_000, renewed = "W", axles = AXLE_SWAP),
        )
        val m = TireMileage.compute("W", h, 6_000)
        // vorher: vorne 5.000 (seit Montage), hinten 3.000 (seit Erneuerung) → getauscht
        assertEquals(3_000, m.front.km)
        assertEquals(5_000, m.rear.km)
    }

    @Test fun treadSourceMoved() {
        val set = TireSet(id = "W", vehicleId = "v")
        val h = listOf(
            e(1, 1_000, mount = "W", tread = "VL::7.0;VR::7.0;HL::6.0;HR::6.0"),
            e(2, 6_000, renewed = "W", axles = "$AXLE_REAR,$MOVE_REAR_TO_FRONT", tread = "VL::6.0;VR::6.0;HL::8.0;HR::8.0"),
        )
        val t = lastTreadOf(set, h)!!
        assertEquals(TreadKind.MOVED, t.sources["VL"]!!.kind)
        assertEquals(TreadKind.NEW, t.sources["HR"]!!.kind)
        assertEquals("VL", TireMileage.otherAxlePos("HL"))
    }
}
