package de.spritbuch.app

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
        raw(seconds).forEach { rpm(it.t, it.value) }
        for (s in 0..seconds step 10) { coolant(s * 1000L, minOf(90, 5 + s * 85 / 600)); oil(s * 1000L, minOf(98, 5 + s * 93 / 900)) }
    }

    @Test fun curveStaysTrueAndSmall() {
        val log = recorder().log { t0 + it }
        val saved = EngineLog.decode(log.encode())
        assertEquals(log, saved)
        val rpm = saved.rpm!!
        assertTrue(raw().all { abs(rpm.at(t0 + it.t)!! - it.value) <= 41 }, "überall nah an der Messung")
        assertEquals(raw().maxOf { it.value }, rpm.max, "Höchstwert bleibt")
        assertTrue(abs(rpm.mean - raw().map { it.value }.average()) < 15)
        assertTrue(log.encode()!!.length < 12_500, "höchstens 12 KB je Stunde: ${log.encode()!!.length}")
    }

    @Test fun warmingUp() {
        val log = recorder().log { t0 + it }
        assertTrue(abs(log.coolant!!.warmAfter!! - 530_000) <= 20_000 && abs(log.oil!!.warmAfter!! - 726_000) <= 20_000, "${log.coolant!!.warmAfter} ${log.oil!!.warmAfter}")
        fun of(vararg c: Int) = EngineRecorder().apply { c.forEachIndexed { i, v -> coolant(i * 10_000L, v) } }.log { it }.coolant!!.warmAfter
        assertNull(of(75, 78, 82, 90), "warm gestartet")
        assertNull(of(10, 20, 40), "nicht warm geworden")
    }

    @Test fun gapsStayGaps() {
        val r = EngineRecorder()
        for (s in (0..100) + (300..400)) r.rpm(s * 1000L, 2000)
        val rpm = r.log { t0 + it }.rpm!!
        assertEquals(2, rpm.sections.size)
        assertEquals(2000, rpm.at(t0 + 50_000))
        assertNull(rpm.at(t0 + 200_000), "in der Lücke gibt es keinen Wert")
        assertEquals(listOf(t0 + 90_000, t0 + 100_000), EngineRecorder().apply { for (s in 0..200) rpm(s * 1000L, if (s % 10 == 0) 3000 else 1000) }
            .log { t0 + it }.rpm!!.between(t0 + 90_000, t0 + 100_000).sections.single().filter { it.value == 3000 }.map { it.t })
    }

    @Test fun cuttingKeepsStraightStretches() {
        // Gleichmäßig wärmer, dann lange konstant: gespeichert sind nur Anfang, Knick und Ende
        val c = EngineRecorder().apply { for (s in 0..1200 step 10) coolant(s * 1000L, minOf(90, 30 + s / 10)) }.log { it }.coolant!!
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
        assertEquals(2, both.rpm!!.sections.size)
        assertEquals(a.coolant!!.warmAfter, both.coolant!!.warmAfter)
        assertEquals(2, both.oil!!.sections.size)
        assertEquals(a, a + EngineLog())
        assertEquals(a, EngineLog() + a)
    }

    @Test fun nothingMeasuredAndDamagedFiles() {
        assertNull(EngineRecorder().log { it }.encode())
        assertEquals(EngineLog(), EngineLog.decode(null))
        assertEquals(EngineLog(), EngineLog.decode("rpm ?"))
        assertEquals(EngineLog(), EngineLog.decode("boost ? ?\nrpm ?? ?"))
    }

    @Test fun axisHasRoundLines() {
        fun lines(min: Int, max: Int, most: Int) = ChartAxis.of(min, max, most).lines.toList()
        assertEquals(listOf(0, 50, 100), lines(0, 124, 5))
        assertEquals(listOf(0, 1000, 2000, 3000), lines(790, 3125, 4))
        assertEquals(listOf(-20, 0, 20, 40, 60, 80), lines(-12, 88, 5))
        assertTrue(ChartAxis.of(0, 0, 4).let { it.to > it.from })
    }

    @Test fun winter() {
        val r = EngineRecorder().apply { coolant(0, -12); coolant(10_000, -8) }
        assertEquals(-12, EngineLog.decode(r.log { t0 + it }.encode()).coolant!!.at(t0))
    }
}
