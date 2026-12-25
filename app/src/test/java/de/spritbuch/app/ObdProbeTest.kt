package de.spritbuch.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream

/** Suche in den BMW-Steuergeräten, gegen einen nachgebauten Adapter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ObdProbeTest {
    private val asked = mutableListOf<String>()

    private fun reply(c: String) = when {
        c.startsWith("AT") -> "OK"
        c == "0105" -> "41055F"
        c.startsWith("120322F45C") -> "612F10462F45C5D"
        c.startsWith("120322") -> "612F1037F2231"
        else -> "NO DATA"
    }

    private fun adapter(): Elm327 {
        val answer = StringBuilder()
        val command = StringBuilder()
        return Elm327(
            object : InputStream() {
                override fun available() = answer.length
                override fun read() = answer[0].code.also { answer.deleteCharAt(0) }
            },
            object : OutputStream() {
                override fun write(b: Int) {
                    if (b.toChar() != '\r') { command.append(b.toChar()); return }
                    command.toString().let { asked += it; answer.append(reply(it)).append("\r\r>") }
                    command.clear()
                }
            },
        ) {}
    }

    @Test fun oilSearchReadsTheEngineControlUnitOnly() {
        val log = mutableListOf<String>()
        val probe = ObdProbe(adapter(), { log += it }) {}
        runBlocking { probe.oil() }
        assertTrue(log.toString(), "MOTOR F45C: 5D" in log)
        assertTrue("KOMBI (60): keine Antwort" in log)
        assertEquals("Öltemperatur: 1 Werte gelesen, Kühlmittel 55 °C, am Ende 55 °C", probe.summary.single())
        val requests = asked.filter { !it.startsWith("AT") && it != "0105" }
        assertTrue("nur „Daten lesen“", requests.all { it.substring(2, 6) == "0322" })
    }
}
