package de.spritbuch.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Eine offene Verbindung zum Adapter, die Kilometerstand und Motorwerte liest: zuerst genormt, bei BMW ([bmw]) sonst
 * auf Herstellerart. [method] und [oilWay] nennen die Wege, die bei diesem Fahrzeug zu Kilometerstand und Öltemperatur führen.
 */
class ObdSession(private val elm: Elm327, var bmw: Boolean, var method: String, var oilWay: String) {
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
    suspend fun coolant(): Int? = temperature(0x05)

    private suspend fun temperature(pid: Int): Int? {
        init()
        standard()
        return ObdParse.mode01(elm.cmd("01%02X".format(pid), 1500), pid)?.let { ObdParse.celsius(it) }
    }

    /** Öltemperatur in °C auf dem bekannten Weg; null = keine Antwort oder kein Weg bekannt. */
    suspend fun oil(): Int? = when (oilWay) {
        OIL_STANDARD -> temperature(0x5C)
        OIL_BMW -> atEngine { BmwOil.celsius(elm.cmd(BmwOil.READ)) }
        OIL_BMW_LIST -> atEngine { oilFromList() }
        else -> null
    }

    /** Weg zur Öltemperatur suchen, den schonendsten zuerst. */
    suspend fun findOil(): Int? {
        for (way in if (bmw) listOf(OIL_STANDARD, OIL_BMW, OIL_BMW_LIST) else listOf(OIL_STANDARD)) {
            oilWay = way
            oil()?.let { return it }
        }
        oilWay = ""
        return null
    }

    /** Anfrage nur an die Motorsteuerung statt an alle Steuergeräte. */
    private suspend fun atEngine(ask: suspend () -> Double?): Int? {
        init()
        standard()
        elm.cmd("ATSH7E0")
        val v = ask()
        elm.cmd("ATSH7DF")
        return v?.roundToInt()
    }

    /** Die Leseliste besteht, bis die Zündung ausgeht: nur anlegen, wenn sie (noch) nichts liefert. */
    private suspend fun oilFromList(): Double? {
        BmwOil.celsius(elm.cmd(BmwOil.READ_LIST))?.let { return it }
        elm.cmd(BmwOil.CLEAR_LIST)
        elm.cmd("ATCAF0")
        ObdParse.longRequest(BmwOil.DEFINE_LIST).forEach { elm.cmd(it) }
        elm.cmd("ATCAF1")
        return BmwOil.celsius(elm.cmd(BmwOil.READ_LIST))
    }

    /** FIN (genormte Abfrage 09 02) – nur, um die Marke zu erkennen; null, wenn das Fahrzeug sie nicht nennt. */
    suspend fun vin(): String? {
        init()
        standard()
        return ObdParse.vin(elm.cmd("0902", 5000, secret = true))
    }

    suspend fun km(): Int? {
        init()
        if (method != "bmw") {
            standard()
            val r = elm.cmd("01A6", if (method == "a6") 2000 else 8000)
            ObdParse.mode01(r, 0xA6)?.let { ObdParse.odometer(it) }?.takeIf { it > 0 }?.let { method = "a6"; return it.roundToInt() }
            if (method == "a6") return null
        }
        if (!bmw) return null
        bmwMode()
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

    private suspend fun bmwMode() {
        if (mode == "bmw") return
        for (c in listOf("ATSP6", "ATH1", "ATCAF0", "ATSH6F1", "ATAL", "ATST19", "ATCRA672")) elm.cmd(c)
        mode = "bmw"
    }

    fun close() = elm.close()

    companion object {
        /** Wege zur Öltemperatur: genormt (PID 5C), einfache Leseanfrage an BMW-Diesel oder dort über eine Leseliste ([BmwOil]). */
        const val OIL_STANDARD = "pid"
        const val OIL_BMW = "bmw"
        const val OIL_BMW_LIST = "bmw-list"

        /** Verbinden, mit allem, was über dieses Fahrzeug schon bekannt ist. */
        suspend fun open(ctx: Context, vehicleId: String, device: BluetoothDevice): ObdSession {
            val bike = ctx.repo.db.vehicles().get(vehicleId)?.vehicleType == "Motorrad"
            return ObdSession(Elm327.connect(device), !bike && !ObdPrefs.notBmw(ctx, vehicleId), ObdPrefs.method(ctx, vehicleId), ObdPrefs.oilWay(ctx, vehicleId))
        }
    }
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
        return lock.withLock {
            withTimeoutOrNull(timeoutMs) {
                var s: ObdSession? = null
                try {
                    s = ObdSession.open(ctx, vehicleId, dev)
                    s.km()?.also { remember(ctx, vehicleId, it, s.method) }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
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
