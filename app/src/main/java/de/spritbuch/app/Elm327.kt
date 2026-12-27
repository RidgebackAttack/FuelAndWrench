package de.spritbuch.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Verbindung zu einem ELM327 über klassisches Bluetooth (SPP); in den Testfahrten ein nachgebauter Adapter. */
class Elm327(private val input: InputStream, private val output: OutputStream, private val disconnect: () -> Unit) {
    private constructor(socket: BluetoothSocket) : this(socket.inputStream, socket.outputStream, socket::close)

    /** Bekommt jeden Befehl mit seiner Antwort (Protokoll beim Prüfen eines Fahrzeugs). */
    var trace: ((String) -> Unit)? = null

    /** Befehl senden und bis zur Eingabeaufforderung „>“ lesen. [secret]: Die Antwort gehört nicht ins Protokoll. */
    suspend fun cmd(c: String, timeoutMs: Long = 1500, secret: Boolean = false): String = withContext(Dispatchers.IO) {
        send(c)
        val sb = StringBuilder()
        if (readPrompt(sb, timeoutMs)) sb.toString().trim() else sb.toString().trim() + " [timeout]"
    }.also { trace?.invoke("> $c  →  " + if (secret) "(nicht protokolliert)" else it.replace("\r", " | ")) }

    /** [talk] ausführen; dazu alle Befehle mit Antwort und Dauer. */
    suspend fun <T> recorded(talk: suspend () -> T): Pair<T, List<String>> {
        val outer = trace
        val lines = ArrayList<String>()
        var at = SystemClock.elapsedRealtime()
        trace = {
            outer?.invoke(it)
            val now = SystemClock.elapsedRealtime()
            lines += "$it (${now - at} ms)"
            at = now
        }
        try {
            return talk() to lines
        } finally {
            trace = outer
        }
    }

    /** Alte Antworten verwerfen und Befehl senden – nimmt der Adapter nichts mehr an, bricht das Senden ab. */
    private suspend fun send(c: String) = BtGuard.run(SEND_MS, disconnect) {
        while (input.available() > 0) input.read()
        output.write((c + "\r").toByteArray())
        output.flush()
    }

    /** Bis zur Eingabeaufforderung „>“ lesen, höchstens [ms]; true, wenn sie kam. */
    private suspend fun readPrompt(sb: StringBuilder, ms: Long): Boolean {
        // Nicht die Uhrzeit: Ein Headunit stellt sie nach dem Hochfahren noch um
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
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
        send(c)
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

    fun close() = runCatching { disconnect() }

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        private const val CONNECT_MS = 15_000L
        private const val SEND_MS = 5_000L

        /** Ersatz für die Bluetooth-Verbindung in Tests. */
        @Volatile internal var simulated: (() -> Elm327)? = null

        @SuppressLint("MissingPermission")
        suspend fun connect(device: BluetoothDevice): Elm327 = simulated?.invoke() ?: Elm327(
            try {
                open(device.createRfcommSocketToServiceRecord(SPP))
            } catch (e: BtGuard.HungException) {
                throw e
            } catch (e: IOException) {
                // Manche Adapter melden den SPP-Dienst nicht sauber – direkter Kanal 1 als Ausweg
                open(device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket)
            },
        )

        /** Verbinden; ein gescheiterter Versuch wird immer geschlossen, sonst blockiert er den nächsten. */
        @SuppressLint("MissingPermission")
        private suspend fun open(s: BluetoothSocket): BluetoothSocket {
            try {
                BtGuard.run(CONNECT_MS, { s.close() }) { s.connect() }
            } catch (e: IOException) {
                runCatching { s.close() }
                throw e
            }
            return s
        }
    }
}

/**
 * Bluetooth-Aufrufe mit Zeitgrenze. Android blockiert beim Verbinden und Senden mitunter ohne Ende (etwa kurz nach dem
 * Hochfahren oder nach dem Tiefschlaf) und lässt sich dabei nicht unterbrechen. Deshalb läuft der Aufruf losgelöst:
 * Nach Ablauf wird die Verbindung geschlossen und der Aufruf aufgegeben.
 */
object BtGuard {
    class HungException(ms: Long) : IOException("keine Antwort seit ${ms / 1000} s (Adapter außer Reichweite oder Bluetooth hängt) – Versuch abgebrochen")

    /** Eigene, begrenzte Threads: Hängende Aufrufe nehmen der übrigen App nichts weg. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(8))

    suspend fun run(ms: Long, abort: () -> Unit, call: () -> Unit) {
        val job = scope.async { call() }
        var done = false
        try {
            withTimeoutOrNull(ms) { job.await(); done = true }
        } catch (e: CancellationException) {
            giveUp(job, abort)
            throw e
        }
        if (!done) { giveUp(job, abort); throw HungException(ms) }
    }

    private fun giveUp(job: Job, abort: () -> Unit) {
        job.cancel()
        // Auch das Schließen kann blockieren
        scope.launch { runCatching { abort() } }
    }
}
