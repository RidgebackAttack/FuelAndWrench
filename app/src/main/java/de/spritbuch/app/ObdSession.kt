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
 * auf Herstellerart. [method] und [ways] nennen die Wege, die bei diesem Fahrzeug zu Kilometerstand und Motorwerten führen.
 */
class ObdSession(private val elm: Elm327, var bmw: Boolean, var method: String, var ways: EngineWays) {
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

    /** Luftdruck in kPa, zuletzt genormt gelesen; ändert sich nur mit Höhe und Wetter. */
    private var ambient: Int? = null
    /** So viele Lesungen lang bleibt die Leseliste in Ruhe, nachdem sie sich nicht anlegen ließ. */
    private var pause = 0
    /** So oft hintereinander ließ sie sich nicht anlegen. */
    private var misses = 0

    /** Motorwerte [wanted] auf den bekannten Wegen lesen; was nicht antwortet, fehlt. */
    suspend fun read(wanted: Set<EngineValue>): Map<EngineValue, Int> {
        val standard = wanted.filter { ways[it] == ReadWay.STANDARD }
        // Den Luftdruck mit den trägen Werten auffrischen
        if (EngineValue.BOOST in standard && EngineValue.COOLANT in wanted) ambient = null
        val single = wanted.filter { ways[it] == ReadWay.BMW }.flatMap(ways::dde)
        val list = ways.list.takeIf { wanted.any { v -> ways[v] == ReadWay.BMW_LIST } }.orEmpty()
        val byNorm = standard.mapNotNull { v -> readStandard(v)?.let { v to it } }.toMap()
        if (single.isEmpty() && list.isEmpty()) return byNorm
        val dde = atEngine {
            val plain = single.mapNotNull { v -> readPlain(v)?.let { v to it } }.toMap()
            if (list.isEmpty()) plain else plain + readList(list).orEmpty()
        }
        return byNorm + wanted.mapNotNull { v -> fromDde(v, dde)?.let { v to it } }
    }

    private suspend fun pid(pid: Int): IntArray? {
        init()
        standard()
        return ObdParse.mode01(elm.cmd("01%02X".format(pid), 1500), pid)
    }

    /** Genormt lesen; null = keine Antwort oder kein genormter Wert. */
    suspend fun readStandard(value: EngineValue): Int? = when (value) {
        EngineValue.RPM -> rpm()
        EngineValue.COOLANT -> pid(0x05)?.let(ObdParse::celsius)
        EngineValue.OIL -> pid(0x5C)?.let(ObdParse::celsius)
        EngineValue.INTAKE -> pid(0x0F)?.let(ObdParse::celsius)
        EngineValue.CATALYST -> pid(0x3C)?.let(ObdParse::catalyst)
        EngineValue.RAIL -> pid(0x23)?.let(ObdParse::tenth)
        EngineValue.BATTERY -> pid(0x42)?.let(ObdParse::tenth)
        EngineValue.BOOST -> {
            val air = ambient ?: pid(0x33)?.firstOrNull()?.also { ambient = it }
            if (air == null) null else manifold()?.let { (it - air).coerceAtLeast(0) }
        }
        EngineValue.OIL_PRESSURE, EngineValue.EXHAUST -> null
    }

    /** Druck im Saugrohr in kPa, absolut (PID 0B); endet bei 255. */
    suspend fun manifold(): Int? = pid(0x0B)?.firstOrNull()

    private fun fromDde(value: EngineValue, dde: Map<DdeValue, Double>): Int? {
        val parts = ways.dde(value).map { dde[it] ?: return null }
        return when (parts.size) {
            1 -> parts[0].roundToInt()
            // Ladedruck: Druck im Saugrohr über dem Luftdruck
            2 -> (parts[0] - parts[1]).roundToInt().coerceAtLeast(0)
            else -> null
        }?.takeIf { it in value.real }
    }

    /** Anfragen nur an die Motorsteuerung statt an alle Steuergeräte. */
    suspend fun <T> atEngine(ask: suspend () -> T): T {
        init()
        standard()
        elm.cmd("ATSH7E0")
        return ask().also { elm.cmd("ATSH7DF") }
    }

    /** Einen Wert der BMW-Motorsteuerung mit einfacher Leseanfrage holen; nur innerhalb von [atEngine]. */
    suspend fun readPlain(value: DdeValue): Double? = Dde.parse(elm.cmd(Dde.read(value)), Dde.read(value), listOf(value))?.get(value)

    /** Die Leseliste besteht, bis die Zündung ausgeht: nur anlegen, wenn sie (noch) nichts Passendes liefert. */
    private suspend fun readList(values: List<DdeValue>): Map<DdeValue, Double>? {
        if (pause > 0) { pause--; return null }
        val (read, talk) = elm.recorded { currentList(values) ?: defineList(values) }
        if (read == null) {
            pause = LIST_PAUSE
            if (misses++ < 3 || misses % 50 == 0) DebugLog.info("BMW-Abfrage: keine Werte ($misses. Versuch): ${talk.joinToString("; ")}")
        } else if (misses > 0) {
            DebugLog.info("BMW-Abfrage: klappt wieder nach $misses Versuchen: ${talk.joinToString("; ")}")
            misses = 0
        }
        return read
    }

    private suspend fun currentList(values: List<DdeValue>) = Dde.parse(elm.cmd(Dde.READ_LIST), Dde.READ_LIST, values)

    /**
     * Leseliste mit [values] neu anlegen und lesen; nur innerhalb von [atEngine]. Die Anfrage passt nicht in einen Rahmen: Die
     * App schickt die Rahmen einzeln, das kann jeder Adapter. Kommen sie der Motorsteuerung zu langsam, etwa über eine träge
     * Bluetooth-Verbindung, soll der Adapter die Anfrage in einem Stück schicken.
     */
    suspend fun defineList(values: List<DdeValue>): Map<DdeValue, Double>? = defineInFrames(values) ?: defineAtOnce(values)

    private suspend fun defineInFrames(values: List<DdeValue>): Map<DdeValue, Double>? {
        elm.cmd(Dde.CLEAR_LIST)
        elm.cmd("ATCAF0")
        ObdParse.longRequest(Dde.define(values)).forEach { elm.cmd(it) }
        elm.cmd("ATCAF1")
        return currentList(values)
    }

    private suspend fun defineAtOnce(values: List<DdeValue>): Map<DdeValue, Double>? {
        elm.cmd(Dde.CLEAR_LIST)
        if ("?" in elm.cmd(Dde.defineAtOnce(values))) return null
        return currentList(values)?.also { DebugLog.info("BMW-Abfrage: erst in einem Stück angelegt") }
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
        private const val LIST_PAUSE = 10

        /** Verbinden, mit allem, was über dieses Fahrzeug schon bekannt ist. */
        suspend fun open(ctx: Context, vehicleId: String, device: BluetoothDevice): ObdSession {
            val bike = ctx.repo.db.vehicles().get(vehicleId)?.vehicleType == "Motorrad"
            return ObdSession(Elm327.connect(device), !bike && !ObdPrefs.notBmw(ctx, vehicleId), ObdPrefs.method(ctx, vehicleId), ObdPrefs.ways(ctx, vehicleId))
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
