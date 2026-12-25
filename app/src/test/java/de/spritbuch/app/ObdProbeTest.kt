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

/** Öltemperatur beim BMW, gegen eine nachgebaute Motorsteuerung. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ObdProbeTest {
    private val asked = mutableListOf<String>()
    private var listDefined = false

    /** Nutzdaten der Anfrage → Nutzdaten der Antwort; null = schweigt. */
    private fun engine(request: String): String? = when {
        request.startsWith("3E00") -> "7E00"
        request.startsWith("22F150") -> "62F1500F1F70"
        request.startsWith("2C03F303") -> { listDefined = false; "6C03F303" }
        request.startsWith("22F303") -> if (listDefined) "62F3032B20" else "7F2231"
        else -> "7F2C12"
    }

    /** Adapter mit einer Motorsteuerung, die unter [header] und [prefix] zu erreichen ist und als [sender] antwortet. */
    private fun adapter(header: String, prefix: String, sender: String): Elm327 {
        var sendAs = "7DF"
        fun reply(c: String): String {
            if (c.startsWith("ATSH")) sendAs = c.drop(4)
            if (c.startsWith("AT")) return "OK"
            if (c == "0105") return "410532"
            if (sendAs != header || !c.startsWith(prefix)) return "NO DATA"
            val frame = c.drop(prefix.length)
            return when {
                frame.startsWith("1008" + "2C01F303") -> "${sender}300000"
                frame.startsWith("21") -> { listDefined = true; "${sender}037F2C78\r${sender}046C01F303" }
                else -> engine(frame.drop(2))?.let { sender + "%02X".format(it.length / 2) + it } ?: "NO DATA"
            }
        }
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

    private fun oil(elm: Elm327): String {
        val log = mutableListOf<String>()
        val probe = ObdProbe(elm, { log += it }) {}
        runBlocking { probe.oil() }
        assertTrue("nur anmelden, lesen und die Leseliste", asked.filter { !it.startsWith("AT") && it != "0105" }.none { "2E" == it.drop(4).take(2) || "14" == it.drop(4).take(2) })
        return probe.summary.single()
    }

    @Test fun engineAnswersAtTheBmwAddress() {
        assertEquals("Öltemperatur: 10,4 °C (Kühlmittel 10 °C)", oil(adapter("6F1", "12", "612F1")).replace('.', ','))
        assertTrue("1210082C01F30345" in asked && "1221170102000000" in asked)
        assertTrue("Leseliste am Ende leer", !listDefined)
    }

    @Test fun engineAnswersAtTheStandardAddress() {
        assertEquals("Öltemperatur: 10,4 °C (Kühlmittel 10 °C)", oil(adapter("7E0", "", "7E8")).replace('.', ','))
    }

    @Test fun silentEngine() {
        assertEquals("Öltemperatur: keine Antwort der Motorsteuerung", oil(adapter("nie", "", "")))
        assertTrue("sucht die Umgebung ab", asked.any { it.startsWith("1F0322F150") })
    }

    @Test fun oilTemperature() {
        fun celsius(hex: String) = BmwOil.celsius(ObdParse.bytes(hex))
        assertEquals(10.4, celsius("62F3032B20")!!, 0.001)
        assertEquals(98.0, celsius("6C104D58")!!, 0.001)
        assertEquals(null, celsius("7F2231"))
    }
}
