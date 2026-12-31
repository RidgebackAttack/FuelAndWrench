package de.spritbuch.app

import de.spritbuch.app.EngineValue.BATTERY
import de.spritbuch.app.EngineValue.BOOST
import de.spritbuch.app.EngineValue.COOLANT
import de.spritbuch.app.EngineValue.OIL
import de.spritbuch.app.EngineValue.OIL_PRESSURE
import de.spritbuch.app.EngineValue.RAIL
import de.spritbuch.app.EngineValue.RPM
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineLogTest {
    private val t0 = 1_800_000_000_000L

    /** Eine Stunde: Drehzahl schwankt mit den Gängen, das Kühlmittel wird in zehn Minuten von 5 auf 90 °C warm. */
    private fun raw(seconds: Int = 3600) = (0..seconds).map { s -> Sample(s * 1000L, (1700 + 700 * sin(s / 9.0) + if (s % 300 == 50) 1500 else 0).toInt()) }
    private fun recorder(seconds: Int = 3600) = EngineRecorder().apply {
        raw(seconds).forEach { add(RPM, it.t, it.value) }
        for (s in 0..seconds step 10) { add(COOLANT, s * 1000L, minOf(90, 5 + s * 85 / 600)); add(OIL, s * 1000L, minOf(98, 5 + s * 93 / 900)) }
    }

    @Test fun curveStaysTrueAndSmall() {
        val log = recorder().log { t0 + it }
        val saved = EngineLog.decode(log.encode())
        assertEquals(log, saved)
        val rpm = saved[RPM]!!
        assertTrue(raw().all { abs(rpm.at(t0 + it.t)!! - it.value) <= 41 }, "überall nah an der Messung")
        assertEquals(raw().maxOf { it.value }, rpm.max, "Höchstwert bleibt")
        assertTrue(abs(rpm.mean - raw().map { it.value }.average()) < 15)
        assertTrue(log.encode()!!.length < 12_500, "höchstens 12 KB je Stunde: ${log.encode()!!.length}")
    }

    @Test fun warmingUp() {
        val log = recorder().log { t0 + it }
        assertTrue(abs(log[COOLANT]!!.warmAfter!! - 530_000) <= 20_000 && abs(log[OIL]!!.warmAfter!! - 726_000) <= 20_000, "${log[COOLANT]!!.warmAfter} ${log[OIL]!!.warmAfter}")
        fun of(vararg c: Int) = EngineRecorder().apply { c.forEachIndexed { i, v -> add(COOLANT, i * 10_000L, v) } }.log { it }[COOLANT]!!.warmAfter
        assertNull(of(75, 78, 82, 90), "warm gestartet")
        assertNull(of(10, 20, 40), "nicht warm geworden")
    }

    @Test fun gapsStayGaps() {
        val r = EngineRecorder()
        for (s in (0..100) + (300..400)) r.add(RPM, s * 1000L, 2000)
        val rpm = r.log { t0 + it }[RPM]!!
        assertEquals(2, rpm.sections.size)
        assertEquals(2000, rpm.at(t0 + 50_000))
        assertNull(rpm.at(t0 + 200_000), "in der Lücke gibt es keinen Wert")
        assertEquals(listOf(t0 + 90_000, t0 + 100_000), EngineRecorder().apply { for (s in 0..200) add(RPM, s * 1000L, if (s % 10 == 0) 3000 else 1000) }
            .log { t0 + it }[RPM]!!.between(t0 + 90_000, t0 + 100_000).sections.single().filter { it.value == 3000 }.map { it.t })
    }

    @Test fun cuttingKeepsStraightStretches() {
        // Gleichmäßig wärmer, dann lange konstant: gespeichert sind nur Anfang, Knick und Ende
        val c = EngineRecorder().apply { for (s in 0..1200 step 10) add(COOLANT, s * 1000L, minOf(90, 30 + s / 10)) }.log { it }[COOLANT]!!
        assertTrue(c.sections.single().size <= 4)
        val part = c.between(100_000, 1_100_000)
        assertEquals(listOf(100_000L to 40, 1_100_000L to 90), part.sections.single().let { listOf(it.first(), it.last()) }.map { it.t to it.value })
        assertEquals(90, part.at(1_000_000))
        assertEquals(emptyList(), c.between(2_000_000, 3_000_000).sections)
    }

    @Test fun mergedTrips() {
        val a = recorder(600).log { t0 + it }
        val b = recorder(300).log { t0 + 1_000_000 + it }
        val both = EngineLog.decode((a + b).encode())
        assertEquals(2, both[RPM]!!.sections.size)
        assertEquals(a[COOLANT]!!.warmAfter, both[COOLANT]!!.warmAfter)
        assertEquals(2, both[OIL]!!.sections.size)
        assertEquals(a, a + EngineLog())
        assertEquals(a, EngineLog() + a)
    }

    @Test fun nothingMeasuredAndDamagedFiles() {
        assertNull(EngineRecorder().log { it }.encode())
        assertEquals(EngineLog(), EngineLog.decode(null))
        assertEquals(EngineLog(), EngineLog.decode("rpm ?"))
        assertEquals(EngineLog(), EngineLog.decode("turbine ? ?\nrpm ?? ?"))
    }

    /** Der feste Wert eines Öldruckschalters ist keine Messung und verschwindet auch aus schon gespeicherten Fahrten. */
    @Test fun fillValuesAreDropped() {
        fun saved(bar100: Int) = EngineRecorder().apply { repeat(3) { add(OIL, it * 10_000L, 80); add(OIL_PRESSURE, it * 10_000L, bar100) } }.log { t0 + it }.encode()
        assertEquals(310, EngineLog.decode(saved(310))[OIL_PRESSURE]!!.max)
        assertEquals(setOf(OIL), EngineLog.decode(saved(950)).curves.keys)
    }

    @Test fun axisHasRoundLines() {
        fun lines(min: Int, max: Int, most: Int) = ChartAxis.of(min, max, most).lines.toList()
        assertEquals(listOf(0, 50, 100), lines(0, 124, 5))
        assertEquals(listOf(0, 1000, 2000, 3000), lines(790, 3125, 4))
        assertEquals(listOf(-20, 0, 20, 40, 60, 80), lines(-12, 88, 5))
        assertTrue(ChartAxis.of(0, 0, 4).let { it.to > it.from })
    }

    /** Ladedruck und Raildruck springen jede Sekunde: Die Datei bleibt trotzdem klein, die Spitzen bleiben erhalten. */
    @Test fun pressures() {
        val r = EngineRecorder()
        fun boost(s: Int) = (40 + 35 * sin(s / 7.0) + if (s % 200 in 30..34) 110 else 0).toInt()
        fun rail(s: Int) = (600 + 250 * sin(s / 7.0) + 12 * sin(s * 2.1) + if (s % 200 in 30..34) 900 else 0).toInt()
        for (s in 0..3600) { r.add(BOOST, s * 1000L, boost(s)); r.add(RAIL, s * 1000L, rail(s)) }
        val log = EngineLog.decode(r.log { t0 + it }.encode())
        assertEquals((0..3600).maxOf(::boost), log[BOOST]!!.max)
        assertTrue((0..3600).all { abs(log[RAIL]!!.at(t0 + it * 1000L)!! - rail(it)) <= 21 })
        assertTrue(log.encode()!!.length < 16_000, "höchstens 16 KB je Stunde: ${log.encode()!!.length}")
    }

    @Test fun withoutTurbochargerThereIsNoBoost() {
        val r = EngineRecorder().apply { for (s in 0..60) { add(BOOST, s * 1000L, s % 5); add(BATTERY, s * 1000L, 1430) } }
        assertEquals(setOf(BATTERY), r.log { it }.curves.keys)
        r.add(BOOST, 61_000, 35)
        assertEquals(0, r.log { it }[BOOST]!!.at(0), "sobald Druck da ist, gehört auch der Anfang dazu")
    }

    @Test fun numbers() {
        assertEquals("1,08", BOOST.number(108, Locale.GERMANY))
        assertEquals("14.3", BATTERY.number(1427, Locale.UK))
        assertEquals("1.650", RAIL.number(1650, Locale.GERMANY))
        fun lines(v: EngineValue, min: Int, max: Int, most: Int) = ChartAxis.of(min, max, most, v.axis).lines.map { v.line(it, Locale.GERMANY) }
        assertEquals(listOf("0,0", "0,5", "1,0", "1,5"), lines(BOOST, 0, 188, 4))
        assertEquals(listOf("11,0", "12,0", "13,0", "14,0"), lines(BATTERY, 1240, 1440, 4))
        assertEquals(listOf("9,0", "10,0", "11,0", "12,0", "13,0", "14,0"), lines(BATTERY, 930, 1440, 4))
    }

    @Test fun winter() {
        val r = EngineRecorder().apply { add(COOLANT, 0, -12); add(COOLANT, 10_000, -8) }
        assertEquals(-12, EngineLog.decode(r.log { t0 + it }.encode())[COOLANT]!!.at(t0))
    }
}
