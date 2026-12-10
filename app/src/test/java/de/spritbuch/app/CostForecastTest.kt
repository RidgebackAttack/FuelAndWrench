package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class CostForecastTest {
    private fun ts(y: Int, m: Int, d: Int) = Calendar.getInstance().apply { clear(); set(y, m - 1, d, 12, 0) }.timeInMillis

    @Test fun fuelProjectedOneOffsNot() {
        // Halbes Jahr: 600 € Sprit → 1.200 €; 400 € Werkstatt bleiben, dazu halbe Vorjahres-Werkstatt (300 €)
        val r = CostForecast.compute(
            CostForecast.Year(600.0, 400.0, 0.0, 6_000),
            CostForecast.Year(1_100.0, 600.0, 0.0, 12_000),
            0.5,
        )
        assertEquals(1_900.0, r.projected!!, 0.01)
        assertEquals(1_700.0, r.previousTotal!!, 0.01)
        assertEquals(1_000.0 / 6_000, r.perKm!!, 1e-9)
    }

    @Test fun tooEarly() {
        assertNull(CostForecast.compute(CostForecast.Year(50.0, 0.0, 0.0, 300), null, 0.03).projected)
    }

    @Test fun fractionWholeYear() {
        assertEquals(0.5, CostForecast.elapsedFraction(ts(2026, 7, 2), null), 0.01)
    }

    @Test fun fractionSeasonal() {
        // Saison März–Oktober: Anfang Juli ist gut die Hälfte der Saison vorbei, im Winter ganz
        assertEquals(0.5, CostForecast.elapsedFraction(ts(2026, 7, 1), 3 to 10), 0.02)
        assertEquals(1.0, CostForecast.elapsedFraction(ts(2026, 12, 1), 3 to 10), 0.0)
        assertEquals(0.0, CostForecast.elapsedFraction(ts(2026, 2, 1), 3 to 10), 0.0)
    }
}
