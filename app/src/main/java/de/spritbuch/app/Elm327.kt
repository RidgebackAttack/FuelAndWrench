package de.spritbuch.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Verbindung zu einem ELM327 über klassisches Bluetooth (SPP). */
class Elm327 private constructor(private val socket: BluetoothSocket) {
    private val input = socket.inputStream
    private val output = socket.outputStream

    /** Befehl senden und bis zur Eingabeaufforderung „>“ lesen. */
    suspend fun cmd(c: String, timeoutMs: Long = 1500): String = withContext(Dispatchers.IO) {
        while (input.available() > 0) input.read()
        output.write((c + "\r").toByteArray())
        output.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            ensureActive()
            if (input.available() > 0) {
                val ch = input.read()
                if (ch < 0) throw IOException("closed")
                if (ch.toChar() == '>') return@withContext sb.toString().trim()
                sb.append(ch.toChar())
            } else delay(5)
        }
        sb.toString().trim() + " [timeout]"
    }

    /** Bis zur Eingabeaufforderung „>“ lesen, höchstens [ms]; true, wenn sie kam. */
    private suspend fun readPrompt(sb: StringBuilder, ms: Long): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            currentCoroutineContext().ensureActive()
            if (input.available() > 0) {
                val ch = input.read()
                if (ch < 0) throw IOException("closed")
                if (ch.toChar() == '>') return true
                sb.append(ch.toChar())
            } else delay(2)
        }
        return false
    }

    /**
     * Befehl senden, [ms] lang alles mitschreiben und dann abbrechen. Abgebrochen wird mit einem Leerzeichen:
     * Ein Zeilenende an der Eingabeaufforderung würde den letzten Befehl wiederholen.
     */
    suspend fun sendListen(c: String, ms: Long): String = withContext(Dispatchers.IO) {
        while (input.available() > 0) input.read()
        output.write((c + "\r").toByteArray())
        output.flush()
        val sb = StringBuilder()
        if (!readPrompt(sb, ms)) {
            output.write(" ".toByteArray())
            output.flush()
            readPrompt(sb, 1500)
        }
        sb.toString().trim()
    }

    /** Mithören (ATMA): [ms] lang alle Rahmen auf dem Bus (Filter ATCF/ATCM gelten) mitschreiben. */
    suspend fun monitor(ms: Long): List<String> =
        sendListen("ATMA", ms).split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun close() = runCatching { socket.close() }

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        suspend fun connect(device: BluetoothDevice): Elm327 = withContext(Dispatchers.IO) {
            val s = runCatching {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
            }.recoverCatching {
                // Manche Adapter melden den SPP-Dienst nicht sauber – direkter Kanal 1 als Ausweg
                (device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket)
                    .also { it.connect() }
            }.getOrThrow()
            Elm327(s)
        }
    }
}
