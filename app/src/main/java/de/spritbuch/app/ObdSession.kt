package de.spritbuch.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Eine offene Verbindung zum Adapter, die den Kilometerstand liest.
 * Zuerst der Standardwert (PID A6), sonst bei Autos BMW-Fußraummodul (Kennung 1700).
 */
class ObdSession(private val elm: Elm327, private val bike: Boolean, var method: String) {
    private var mode = ""
    /** Erkanntes OBD-Protokoll (ATDPN), damit nach dem BMW-Modus nicht jedes Mal neu gesucht wird. */
    private var proto = ""

    /** Letzte Antwort auf die Drehzahl-Abfrage – fürs Protokoll, wenn der Motor nicht erkannt wird. */
    var lastRaw = ""
        private set

    private suspend fun init() {
        if (mode.isNotEmpty()) return
        elm.cmd("ATZ", 3000)
        for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0")) elm.cmd(c)
        // Verfahren immer ausdrücklich setzen – nach dem Zurücksetzen gilt sonst, was der Adapter zuletzt gespeichert hat
        elm.cmd(if (proto.isEmpty()) "ATSP0" else "ATSP$proto")
        mode = "std"
    }

    /** Drehzahl (PID 0C); null = Motorsteuergerät antwortet nicht (Zündung aus). */
    suspend fun rpm(): Int? {
        init()
        standard()
        val r = elm.cmd("010C", if (proto.isEmpty()) 8000 else 1500).also { lastRaw = it.replace("\r", " ").trim() }
        val rpm = ObdParse.mode01(r, 0x0C)?.let { ObdParse.rpm(it) }
        if (rpm != null && proto.isEmpty()) proto = elm.cmd("ATDPN").trim().takeLast(1).takeIf { it.isNotBlank() && it != "0" } ?: ""
        return rpm
    }

    /** Geschwindigkeit in km/h (PID 0D); null = keine Antwort. */
    suspend fun speed(): Int? {
        init()
        standard()
        return ObdParse.mode01(elm.cmd("010D", 1500), 0x0D)?.firstOrNull()
    }

    /** Kühlmitteltemperatur in °C (PID 05); null = keine Antwort. */
    suspend fun coolant(): Int? {
        init()
        standard()
        return ObdParse.mode01(elm.cmd("0105", 1500), 0x05)?.let { ObdParse.coolant(it) }
    }

    suspend fun km(): Int? {
        init()
        if (method != "bmw") {
            standard()
            val r = elm.cmd("01A6", if (method == "a6") 2000 else 8000)
            ObdParse.mode01(r, 0xA6)?.let { ObdParse.odometer(it) }?.takeIf { it > 0 }?.let { method = "a6"; return it.roundToInt() }
            if (method == "a6") return null
        }
        if (bike) return null
        bmw()
        val km = ObdParse.bmwKm(elm.cmd("7203221700000000", 600), 0x72)
        if (km != null) method = "bmw"
        return km
    }

    private suspend fun standard() {
        if (mode == "std") { if (method.isEmpty() && proto.isEmpty()) elm.cmd("ATSP0"); return }
        // Aus dem BMW-Modus zurück: Kopfzeile, Empfangsfilter und Wartezeit wieder auf Standard
        for (c in listOf("ATCAF1", "ATH0", "ATCRA", "ATSH7DF", "ATST32", if (proto.isEmpty()) "ATSP0" else "ATSP$proto")) elm.cmd(c)
        mode = "std"
    }

    private suspend fun bmw() {
        if (mode == "bmw") return
        for (c in listOf("ATSP6", "ATH1", "ATCAF0", "ATSH6F1", "ATAL", "ATST19", "ATCRA672")) elm.cmd(c)
        mode = "bmw"
    }

    fun close() = elm.close()
}

/** Kilometerstand eines Fahrzeugs einmalig lesen (z. B. beim Anlegen eines Eintrags). */
object ObdReader {
    private val lock = Mutex()

    @SuppressLint("MissingPermission")
    fun device(ctx: Context, vehicleId: String): BluetoothDevice? {
        val addr = ObdPrefs.adapter(ctx, vehicleId).ifEmpty { return null }
        if (!hasBtPermission(ctx)) return null
        return runCatching { ctx.getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(addr) }.getOrNull()
    }

    /** Liest und merkt sich den Stand; null, wenn Adapter oder Fahrzeug nicht antworten. */
    suspend fun read(ctx: Context, vehicleId: String, timeoutMs: Long = 20_000): Int? {
        // Läuft gerade die Fahrt-Erkennung, deren Verbindung nutzen (der Adapter erlaubt nur eine)
        // Mitzählen: kein Lesen am Fahrzeug, der Zählstand ist der Stand
        if (ObdPrefs.counting(ctx, vehicleId)) return KmCounter.estimate(ctx, vehicleId)
        if (ObdDriveService.runningFor(vehicleId)) return ObdDriveService.readNow(vehicleId)
        val dev = device(ctx, vehicleId) ?: return null
        val bike = ctx.repo.db.vehicles().get(vehicleId)?.vehicleType == "Motorrad"
        return lock.withLock {
            withTimeoutOrNull(timeoutMs) {
                var s: ObdSession? = null
                try {
                    s = ObdSession(Elm327.connect(dev), bike, ObdPrefs.method(ctx, vehicleId))
                    s.km()?.also { remember(ctx, vehicleId, it, s.method) }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    DebugLog.info("OBD: ${e.javaClass.simpleName} ${e.message}")
                    null
                } finally {
                    s?.close()
                }
            }
        }
    }

    fun remember(ctx: Context, vehicleId: String, km: Int, method: String) {
        ObdPrefs.setLast(ctx, vehicleId, km, System.currentTimeMillis())
        if (method.isNotEmpty() && method != ObdPrefs.method(ctx, vehicleId)) ObdPrefs.setMethod(ctx, vehicleId, method)
    }
}
