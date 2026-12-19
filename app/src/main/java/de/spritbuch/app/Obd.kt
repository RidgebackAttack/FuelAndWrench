package de.spritbuch.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import kotlin.math.abs

/*
 * OBD2 über einen ELM327-kompatiblen Bluetooth-Adapter.
 * Bisher nur eine Testseite: sie fragt ausschließlich Daten ab (Mode 01 und UDS 0x22) und schreibt nichts ins Fahrzeug.
 * Adapter-Zuordnung je Fahrzeug bleibt auf dem Gerät (Bluetooth-Kopplungen sind gerätebezogen) und wird nicht synchronisiert.
 */

/** Gerätebezogene OBD-Einstellungen je Fahrzeug. */
object ObdPrefs {
    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("obd", Context.MODE_PRIVATE)

    /** Bluetooth-Adresse des OBD-Adapters dieses Fahrzeugs. */
    fun adapter(ctx: Context, vehicleId: String): String = sp(ctx).getString("adapter.$vehicleId", "") ?: ""
    fun setAdapter(ctx: Context, vehicleId: String, address: String) = sp(ctx).edit().putString("adapter.$vehicleId", address).apply()

    /** Bluetooth-Gerät, dessen Verbindung eine Fahrt anzeigt (Freisprecheinrichtung, Helm-Headset). */
    fun trigger(ctx: Context, vehicleId: String): String = sp(ctx).getString("trigger.$vehicleId", "") ?: ""
    fun setTrigger(ctx: Context, vehicleId: String, address: String) = sp(ctx).edit().putString("trigger.$vehicleId", address).apply()

    /** Kilometerstand automatisch lesen (während der Fahrt und beim Anlegen von Einträgen). */
    fun auto(ctx: Context, vehicleId: String): Boolean = sp(ctx).getBoolean("auto.$vehicleId", false)
    fun setAuto(ctx: Context, vehicleId: String, on: Boolean) = sp(ctx).edit().putBoolean("auto.$vehicleId", on).apply()

    /** Weg, der zuletzt funktioniert hat: „a6“ (Standard) oder „bmw“ (Fußraummodul). */
    fun method(ctx: Context, vehicleId: String): String = sp(ctx).getString("method.$vehicleId", "") ?: ""
    fun setMethod(ctx: Context, vehicleId: String, m: String) = sp(ctx).edit().putString("method.$vehicleId", m).apply()

    /** Zuletzt gelesener Kilometerstand (in km) und Zeitpunkt. */
    fun lastKm(ctx: Context, vehicleId: String): Int = sp(ctx).getInt("km.$vehicleId", 0)
    fun lastAt(ctx: Context, vehicleId: String): Long = sp(ctx).getLong("at.$vehicleId", 0L)
    fun setLast(ctx: Context, vehicleId: String, km: Int, at: Long) =
        sp(ctx).edit().putInt("km.$vehicleId", km).putLong("at.$vehicleId", at).apply()

    /** Fahrzeuge, deren Fahrt an diesem Gerät erkannt wird. */
    fun vehiclesForTrigger(ctx: Context, address: String): List<String> =
        sp(ctx).all.keys.filter { it.startsWith("trigger.") && sp(ctx).getString(it, "") == address }
            .map { it.removePrefix("trigger.") }
            .filter { auto(ctx, it) && adapter(ctx, it).isNotEmpty() }

    /** Bereit zum automatischen Lesen? */
    fun ready(ctx: Context, vehicleId: String) = auto(ctx, vehicleId) && adapter(ctx, vehicleId).isNotEmpty()
}

/** Reine Auswertung der Adapter-Antworten (ohne Bluetooth, testbar). */
object ObdParse {
    /** Antwort in Zeilen aus Hex-Zeichen zerlegen; Statuszeilen wie „SEARCHING...“ fallen weg. */
    fun lines(resp: String): List<String> =
        resp.replace(">", "").split('\r', '\n')
            .map { it.trim().replace(" ", "").uppercase() }
            .filter { it.isNotEmpty() && it.all { c -> c.isDigit() || c in 'A'..'F' } }

    /** Datenbytes einer Mode-01-Antwort („41 A6 …“) oder null. */
    fun mode01(resp: String, pid: Int): IntArray? {
        val head = "41%02X".format(pid)
        val l = lines(resp).firstOrNull { it.startsWith(head) } ?: return null
        return bytes(l.substring(4))
    }

    fun bytes(hex: String): IntArray = IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }

    /** PID 0C: Drehzahl in 1/min. */
    fun rpm(b: IntArray): Int? = if (b.size < 2) null else ((b[0] shl 8) or b[1]) / 4

    /** PID A6: Kilometerstand in 0,1 km. */
    fun odometer(b: IntArray): Double? =
        if (b.size < 4) null else ((b[0].toLong() shl 24) or (b[1].toLong() shl 16) or (b[2].toLong() shl 8) or b[3].toLong()) / 10.0

    /** PID 31: Strecke seit dem Löschen der Fehlerspeicher in km. */
    fun distance(b: IntArray): Int? = if (b.size < 2) null else b[0] * 256 + b[1]

    /** Unterstützte PIDs aus einer Bitmaske (Antwort auf 0100, 0120, …). */
    fun supported(base: Int, b: IntArray): List<Int> =
        (0 until 32).filter { i -> b.size == 4 && (b[i / 8] shr (7 - i % 8)) and 1 == 1 }.map { base + 1 + it }

    /** Ergebnis einer BMW-Abfrage (erweiterte CAN-Adressierung, Kopfzeilen an). */
    data class Uds(val ok: Boolean, val nrc: Int?, val data: IntArray)

    /** Rahmen des Steuergeräts an den Tester (ohne Absender-ID): Ziel F1, PCI, Daten. */
    private fun frames(resp: String, ecu: Int): List<IntArray> =
        lines(resp).filter { it.length >= 7 && it.substring(0, 3) == "%03X".format(0x600 + ecu) }
            .map { bytes(it.substring(3)) }.filter { it.size >= 3 && it[0] == 0xF1 }

    /** Kam ein Erst-Rahmen (mehrteilige Antwort), der eine Flusskontrolle braucht? */
    fun needsFlowControl(resp: String, ecu: Int): Boolean = frames(resp, ecu).any { it[1] shr 4 == 1 }

    /**
     * Rahmen wie „660 F1 06 62 D1 07 01 23 45“: Absender, Ziel F1, PCI, dann die UDS-Antwort.
     * Einzel-Rahmen oder Erst-Rahmen samt Folge-Rahmen werden zur Antwort zusammengesetzt.
     */
    fun uds(resp: String, ecu: Int, did: Int): Uds? = udsFrom(frames(resp, ecu), did)

    /**
     * CAN mit 29-Bit-Kennung (z. B. Motorräder, Protokoll 7), Kopfzeilen an: „18DAF1xx“ + PCI + Daten.
     * Für die gemeinsame Auswertung wie die BMW-Rahmen aufbereitet (vorne ein F1).
     */
    private fun frames29(resp: String, ecu: Int): List<IntArray> =
        lines(resp).filter { it.length >= 10 && it.substring(0, 8).equals("18DAF1%02X".format(ecu), ignoreCase = true) }
            .map { intArrayOf(0xF1) + bytes(it.substring(8)) }.filter { it.size >= 3 }

    fun uds29(resp: String, ecu: Int, did: Int): Uds? = udsFrom(frames29(resp, ecu), did)

    fun needsFlowControl29(resp: String, ecu: Int): Boolean = frames29(resp, ecu).any { it[1] shr 4 == 1 }

    /** Absender aller Antworten an den Tester (18DAF1xx) – welche Steuergeräte gibt es? */
    fun responders29(resp: String): Set<Int> =
        lines(resp).filter { it.length >= 10 && it.substring(0, 6).equals("18DAF1", ignoreCase = true) }
            .mapNotNull { it.substring(6, 8).toIntOrNull(16) }.toSet()

    /** Nutzdaten einer ISO-TP-Antwort (Einzel- oder Erst- plus Folge-Rahmen); „Antwort folgt“ (7F xx 78) wird übersprungen. */
    private fun payload(fs: List<IntArray>): IntArray? {
        var payload: List<Int>? = null
        var i = 0
        while (i < fs.size && payload == null) {
            val d = fs[i]
            when (d[1] shr 4) {
                0 -> payload = d.drop(2).take(d[1] and 0x0F).takeIf { it.isNotEmpty() }
                1 -> if (d.size >= 3) {
                    val len = ((d[1] and 0x0F) shl 8) or d[2]
                    val p = d.drop(3).toMutableList()
                    var j = i + 1
                    while (j < fs.size && fs[j][1] shr 4 == 2 && p.size < len) { p += fs[j].drop(2); j++ }
                    payload = p.take(len)
                }
            }
            if (payload != null && payload.size >= 3 && payload[0] == 0x7F && payload[2] == 0x78) payload = null
            i++
        }
        return payload?.takeIf { it.isNotEmpty() }?.toIntArray()
    }

    private fun udsFrom(fs: List<IntArray>, did: Int): Uds? {
        val p = payload(fs) ?: return null
        if (p[0] == 0x7F) return Uds(false, p.getOrNull(2), IntArray(0))
        if (p[0] == 0x62 && p.size >= 3 && p[1] == did shr 8 && p[2] == did and 0xFF) return Uds(true, null, p.drop(3).toIntArray())
        return null
    }

    /** Antwort eines Steuergeräts mit 29-Bit-Kennung 18DAF1xx (normale Adressierung). */
    fun reply29(resp: String, ecu: Int): IntArray? = payload(frames29(resp, ecu))

    /** Rahmen mit 11-Bit-Kennung [id] (Kopfzeilen an, normale Adressierung), wie BMW aufbereitet (vorne ein F1). */
    private fun frames11(resp: String, id: Int): List<IntArray> =
        lines(resp).filter { it.length >= 5 && it.substring(0, 3).equals("%03X".format(id), ignoreCase = true) }
            .map { intArrayOf(0xF1) + bytes(it.substring(3)) }.filter { it.size >= 3 }

    fun reply11(resp: String, id: Int): IntArray? = payload(frames11(resp, id))

    /** Absender von Antworten mit 11-Bit-Kennung 700–7FF. */
    fun responders11(resp: String): Set<Int> =
        lines(resp).filter { it.length in 5..19 }.mapNotNull { it.substring(0, 3).toIntOrNull(16) }.filter { it in 0x700..0x7FF }.toSet()

    /** K-Line (ISO 14230, Kopfzeilen an): Format, Ziel, Absender, [Länge], Daten, Prüfsumme → (Absender, Daten). */
    fun kwp(resp: String): List<Pair<Int, IntArray>> = lines(resp).mapNotNull { l ->
        val b = bytes(l)
        if (b.size < 4 || b[0] and 0x80 == 0) return@mapNotNull null
        var len = b[0] and 0x3F
        var start = 3
        if (len == 0) { len = b[3]; start = 4 }
        if (len == 0 || b.size < start + len) null else b[2] to b.copyOfRange(start, start + len)
    }

    fun kwpReply(resp: String, ecu: Int): IntArray? =
        kwp(resp).filter { it.first == ecu }.map { it.second }
            .firstOrNull { !(it.size >= 3 && it[0] == 0x7F && it[2] == 0x78) }

    /** Ergebnis einer beliebigen Leseanfrage. */
    data class Ans(val ok: Boolean, val nrc: Int?, val data: IntArray)

    /** Positive Antwort = Dienst + 0x40 und Wiederholung der Anfrage-Bytes; danach folgen die Daten. */
    fun answer(p: IntArray?, req: IntArray): Ans? {
        if (p == null || p.isEmpty() || req.isEmpty()) return null
        if (p[0] == 0x7F) return Ans(false, p.getOrNull(2), IntArray(0))
        if (p[0] == req[0] + 0x40 && p.size >= req.size && (1 until req.size).all { p[it] == req[it] })
            return Ans(true, null, p.copyOfRange(req.size, p.size))
        return null
    }

    /** Enthält die Antwort eine Fahrgestellnummer (17 Zeichen)? Die wird nie protokolliert. */
    fun hasVin(b: IntArray): Boolean {
        var run = 0
        for (x in b) {
            val c = x.toChar()
            if (c in '0'..'9' || (c in 'A'..'Z' && c !in "IOQ")) { if (++run >= 17) return true } else run = 0
        }
        return false
    }

    /** Bytes fürs Protokoll: Hex (gekürzt), bei lesbarem Text zusätzlich als Text; FIN ausgeblendet. */
    fun show(b: IntArray): String {
        if (hasVin(b)) return "(enthält FIN – ausgeblendet)"
        val h = hex(b.take(48).toIntArray()) + if (b.size > 48) " …(${b.size} Bytes)" else ""
        val text = b.count { it in 0x20..0x7E } >= maxOf(4, b.size * 3 / 4)
        return if (text) "$h  „" + b.filter { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() } + "“" else h
    }

    /** Deutungen der Bytes, die zum Kilometerstand passen (±tol km), z. B. „Bytes 0–2 · km“. */
    fun kmMatches(b: IntArray, km: Int, tol: Int = 150, tol2: Int = tol): List<String> {
        if (km <= 0) return emptyList()
        val out = mutableListOf<String>()
        for (len in 2..4) for (off in 0..b.size - len) {
            var be = 0L
            var le = 0L
            for (i in 0 until len) {
                be = (be shl 8) or b[off + i].toLong()
                le = le or (b[off + i].toLong() shl (8 * i))
            }
            val t = if (len == 2) tol2 else tol
            for ((v, order) in listOf(be to "BE", le to "LE")) {
                val at = "Bytes $off–${off + len - 1} $order"
                if (abs(v - km) <= t) out += "$at = $v km"
                else if (abs(v / 10.0 - km) <= t) out += "$at = ${v / 10.0} km (×0,1)"
                else if (abs(v * MILE - km) <= t) out += "$at = $v Meilen"
                else if (abs(v * MILE / 10 - km) <= t) out += "$at = ${v / 10.0} Meilen (×0,1)"
            }
        }
        return out.distinct()
    }

    fun hex(b: IntArray) = b.joinToString(" ") { "%02X".format(it) }

    private const val MILE = 1.609344

    /** BMW: Kilometerstand aus der Kennung 1700 (drei Bytes, km). */
    fun bmwKm(resp: String, ecu: Int): Int? {
        val r = uds(resp, ecu, 0x1700) ?: return null
        if (!r.ok || r.data.size < 3) return null
        return ((r.data[0] shl 16) or (r.data[1] shl 8) or r.data[2]).takeIf { it in 1..2_000_000 }
    }
}

/**
 * Sicherheitsnetz für die Steuergeräte-Suche: Nur lesende Dienste dürfen das Fahrzeug erreichen –
 * OBD (01, 09), Kennungen lesen (1A, 21, 22) und „Tester da“ (3E). Nie eine Werkstattsitzung (10), nie
 * Schreiben, Löschen, Zurücksetzen oder Freischalten.
 */
object ObdSafe {
    private val allowed = setOf(0x01, 0x09, 0x1A, 0x21, 0x22, 0x3E)
    fun ok(req: String): Boolean =
        req.length >= 2 && req.length % 2 == 0 && req.all { it in "0123456789ABCDEF" } && req.substring(0, 2).toInt(16) in allowed
}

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

    /**
     * Mithören (ATMA): [ms] lang alle Rahmen auf dem Bus mitschreiben, dann mit einem Zeichen beenden.
     * Liefert die empfangenen Zeilen (ohne „>“).
     */
    suspend fun monitor(ms: Long): List<String> = withContext(Dispatchers.IO) {
        while (input.available() > 0) input.read()
        output.write("ATMA\r".toByteArray())
        output.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            ensureActive()
            if (input.available() > 0) {
                val ch = input.read()
                if (ch < 0) throw IOException("closed")
                if (ch.toChar() == '>') break
                sb.append(ch.toChar())
            } else delay(2)
        }
        // Beliebiges Zeichen beendet das Mithören; Rest bis zur Eingabeaufforderung lesen
        output.write("\r".toByteArray())
        output.flush()
        val stop = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < stop) {
            if (input.available() > 0) {
                val ch = input.read()
                if (ch < 0 || ch.toChar() == '>') break
                sb.append(ch.toChar())
            } else delay(5)
        }
        sb.split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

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

/** Ablauf des Tests; schreibt ein Protokoll, das sich teilen lässt. */
class ObdProbe(
    private val elm: Elm327,
    private val log: (String) -> Unit,
    private val progress: (Float) -> Unit,
) {
    var summary = mutableListOf<String>()

    private suspend fun at(c: String, t: Long = 1500): String = elm.cmd(c, t).also { log("> $c  →  ${it.replace("\r", " | ")}") }

    suspend fun standard() {
        at("ATZ", 3000)
        at("ATE0"); at("ATL0"); at("ATS0"); at("ATH0")
        at("ATI"); at("AT@1"); at("ATRV")
        at("ATSP0")
        val first = at("0100", 10000)
        at("ATDPN")
        if (ObdParse.mode01(first, 0x00) == null) {
            log("! Keine Antwort vom Fahrzeug – Zündung an?")
            summary += "Fahrzeug antwortet nicht (Zündung an?)"
            return
        }
        // Liste der unterstützten PIDs, Block für Block
        val supported = mutableListOf<Int>()
        var base = 0x00
        var resp = first
        while (true) {
            val b = ObdParse.mode01(resp, base) ?: break
            val s = ObdParse.supported(base, b)
            supported += s
            if ((base + 0x20) !in s || base >= 0xC0) break
            base += 0x20
            resp = at("01%02X".format(base))
        }
        log("Unterstützte PIDs: " + supported.joinToString(" ") { "%02X".format(it) })
        progress(0.1f)

        val odo = ObdParse.mode01(at("01A6"), 0xA6)?.let { ObdParse.odometer(it) }
        summary += if (odo != null) "Kilometerstand (PID A6): %.1f km".format(odo) else "Kilometerstand (PID A6): nicht verfügbar"
        val dist = ObdParse.mode01(at("0131"), 0x31)?.let { ObdParse.distance(it) }
        summary += if (dist != null) "Strecke seit Fehlerspeicher löschen (PID 31): $dist km" else "Strecke seit Fehlerspeicher löschen (PID 31): nicht verfügbar"
        val mil = ObdParse.mode01(at("0121"), 0x21)?.let { ObdParse.distance(it) }
        if (mil != null) log("Strecke mit Warnleuchte (PID 21): $mil km")
        progress(0.15f)
    }

    /** BMW (F-Reihe): Steuergeräte per UDS „Daten lesen“ abfragen und nach dem Kilometerstand suchen. */
    suspend fun bmw(km: Int) {
        log("— BMW-Suche (nur Lesen, UDS 0x22) —")
        at("ATSP6"); at("ATH1"); at("ATCAF0"); at("ATSH6F1"); at("ATAL"); at("ATST19")
        val ecus = listOf(0x60 to "KOMBI", 0x40 to "CAS/FEM", 0x10 to "ZGM", 0x72 to "FRM")
        val ranges = listOf(0x1700..0x17FF, 0x1000..0x10FF, 0x4000..0x40FF, 0xD000..0xD3FF)
        val total = ecus.size * ranges.sumOf { it.count() }
        var done = 0
        var found = 0
        for ((ecu, name) in ecus) {
            at("ATCRA%03X".format(0x600 + ecu))
            // Erreichbarkeit prüfen (FIN wird nicht protokolliert)
            val vin = ObdParse.uds(read(ecu, 0xF190), ecu, 0xF190)
            log("$name (%02X): ".format(ecu) + when {
                vin == null -> "keine Antwort"
                vin.ok -> "antwortet"
                else -> "antwortet (NRC %02X)".format(vin.nrc ?: 0)
            })
            if (vin == null) { done += ranges.sumOf { it.count() }; progress(0.15f + 0.85f * done / total); continue }
            for (r in ranges) for (did in r) {
                val res = ObdParse.uds(read(ecu, did), ecu, did)
                if (res?.ok == true) {
                    val m = ObdParse.kmMatches(res.data, km)
                    log("%s %04X: %s".format(name, did, ObdParse.hex(res.data)) + if (m.isNotEmpty()) "   ◀ passt: " + m.joinToString("; ") else "")
                    if (m.isNotEmpty()) { found++; summary += "BMW %s DID %04X: %s".format(name, did, m.first()) }
                }
                done++
                if (done % 16 == 0) progress(0.15f + 0.85f * done / total)
            }
        }
        if (found == 0) summary += "BMW: kein passender Wert gefunden"
        at("ATCAF1"); at("ATH0"); at("ATSP0")
    }

    /** Steuergerät der Motorrad-Suche: wie es eingestellt und gefragt wird. */
    private class Ecu(val name: String, val setup: suspend () -> Unit, val ask: suspend (String) -> IntArray?)

    /** Anfrage ans Fahrzeug – nur, wenn der Dienst lesend ist (siehe [ObdSafe]). */
    private suspend fun ask(req: String, t: Long = 2000): String {
        check(ObdSafe.ok(req)) { "Anfrage $req ist nicht erlaubt" }
        return elm.cmd(req, t)
    }

    /** Adapter-Befehl ohne Protokollzeile (für die vielen Kopfzeilen-Wechsel beim Durchsuchen). */
    private suspend fun quiet(c: String) = elm.cmd(c, 1500)

    private var t0 = 0L
    private fun since() = "(+%d s)".format((System.currentTimeMillis() - t0) / 1000)
    private var hits = 0

    /**
     * Motorrad (z. B. Triumph): Steuergeräte suchen und ihre Kennungen lesen – streng nur lesend.
     * Ablauf: Test bei ausgeschalteter Zündung starten, die App wartet auf „Zündung an“ (manche Triumph-Steuergeräte
     * sind nur kurz danach ansprechbar). Dann alle Adressen mit 29-Bit- und 11-Bit-Kennung abfragen, gefundene
     * Steuergeräte per UDS (22) und KWP2000 (21, 1A) auslesen, zuletzt die K-Line. Es wird nie eine Werkstattsitzung
     * geöffnet – das würde laut Triumph die ABS-Botschaften unterbrechen und Fehler speichern.
     */
    suspend fun bike(km: Int) {
        log("— Motorrad-Suche (nur lesend, ohne Werkstattsitzung) —")
        at("ATZ", 3000); at("ATE0"); at("ATL0"); at("ATS0"); at("ATH1"); at("ATI"); at("ATRV")
        at("ATSP7"); at("ATAT0"); at("ATST32")

        // 1. Auf „Zündung an“ warten: die Motorsteuerung beantwortet dann OBD und verrät ihre Adresse
        log("▶ Jetzt die Zündung einschalten – Motor nicht starten.")
        var ecms = emptySet<Int>()
        val until = System.currentTimeMillis() + 180_000
        var tries = 0
        while (ecms.isEmpty() && System.currentTimeMillis() < until) {
            val r = ask("0100", 3000)
            ecms = ObdParse.responders29(r)
            if (tries++ == 0) log("Erste Abfrage: ${r.replace("\r", " | ")}" + if (ecms.isNotEmpty()) " (Zündung war schon an)" else "")
            if (ecms.isEmpty()) delay(250)
        }
        if (ecms.isEmpty()) {
            log("! Drei Minuten keine Antwort – Zündung an? Adapter richtig gesteckt?")
            summary += "Motorrad: keine Antwort (Zündung an?)"
            at("ATSP0"); at("ATH0")
            return
        }
        t0 = System.currentTimeMillis()
        log("Zündung an erkannt. Motorsteuerung antwortet als " + ecms.joinToString { "%02X".format(it) } + " (29 Bit)")
        progress(0.05f)
        val found = mutableListOf<Ecu>()

        // 2. 29 Bit: physische Adressierung prüfen (an der Motorsteuerung) und alle Adressen abfragen
        at("ATCAF1"); at("ATST20"); at("ATCF18DAF100"); at("ATCM1FFFFF00")
        val ecm = ecms.first()
        val modes: List<(Int) -> List<String>> = listOf(
            { a -> listOf("ATCP18", "ATSHDA%02XF1".format(a)) },
            { a -> listOf("ATSH18DA%02XF1".format(a)) },
        )
        var hdr: ((Int) -> List<String>)? = null
        for ((i, m) in modes.withIndex()) {
            m(ecm).forEach { at(it) }
            val r = ask("0100")
            log("Physische Abfrage an %02X (Art %d): %s".format(ecm, i + 1, r.replace("\r", " | ")))
            if (ecm in ObdParse.responders29(r)) { hdr = m; break }
        }
        if (hdr == null) {
            log("! Der Adapter kann die Motorsteuerung nicht gezielt ansprechen – 29-Bit-Suche entfällt")
        } else {
            val h = hdr
            log("— 29-Bit-Adressen abfragen (Tester da, 3E) ${since()} —")
            // Wahrscheinliche Adressen zuerst: Motor, Instrumente (60–6F), ABS (28–2F), Motor/Getriebe, Karosserie
            val order = (ecms.toList() + (0x60..0x6F) + (0x28..0x2F) + (0x10..0x1F) + (0x40..0x47) + (0x00..0xFD))
                .filter { it != 0xF1 }.distinct()
            val seen = linkedSetOf<Int>()
            for ((i, a) in order.withIndex()) {
                h(a).forEach { quiet(it) }
                val r = ask("3E00", 1500)
                for (w in ObdParse.responders29(r)) if (seen.add(w)) {
                    log("29 Bit %02X antwortet: %s %s".format(w, ObdParse.show(ObdParse.reply29(r, w) ?: IntArray(0)), since()))
                }
                if (i % 8 == 0) progress(0.05f + 0.25f * i / order.size)
            }
            // Gerät ohne Antwort auf 3E, das aber OBD spricht: trotzdem auslesen
            seen += ecms
            log("29 Bit: Steuergeräte " + seen.joinToString { "%02X".format(it) } + " ${since()}")
            // Nicht-Motor-Steuergeräte zuerst lesen (falls sie nur kurz nach Zündung an antworten)
            for (a in seen.sortedBy { if (it in ecms) 1 else 0 }) {
                found += Ecu("29 Bit %02X".format(a), { h(a).forEach { quiet(it) } }, { ObdParse.reply29(ask(it), a) })
            }
            for ((i, e) in found.withIndex()) { readAll(e, km); progress(0.3f + 0.3f * (i + 1) / found.size) }
        }

        // 3. 11 Bit: Anfragen an 700–7FF (auf dem Bus sonst unbenutzt), Antworten aus 700–7FF
        log("— 11-Bit-Adressen abfragen ${since()} —")
        at("ATSP6"); at("ATCAF1"); at("ATH1"); at("ATAT0"); at("ATST20"); at("ATCF700"); at("ATCM700")
        val pairs = linkedMapOf<Int, Int>() // Antwort-Kennung → Anfrage-Kennung
        for (id in 0x700..0x7FF) {
            if (id == 0x7DF) continue
            quiet("ATSH%03X".format(id))
            val r = ask("3E00", 1500)
            for (w in ObdParse.responders11(r)) if (w !in pairs) {
                pairs[w] = id
                log("11 Bit %03X → %03X antwortet: %s %s".format(id, w, ObdParse.show(ObdParse.reply11(r, w) ?: IntArray(0)), since()))
            }
            if (id % 16 == 0) progress(0.6f + 0.1f * (id - 0x700) / 0x100)
        }
        val e11 = pairs.map { (resp, req) ->
            Ecu("11 Bit %03X".format(req), {
                quiet("ATSH%03X".format(req)); quiet("ATCRA%03X".format(resp))
                quiet("ATFCSH%03X".format(req)); quiet("ATFCSD300000"); quiet("ATFCSM1")
            }, { ObdParse.reply11(ask(it), resp) })
        }
        for ((i, e) in e11.withIndex()) { readAll(e, km); progress(0.7f + 0.1f * (i + 1) / e11.size) }
        found += e11
        at("ATFCSM0"); at("ATCRA"); at("ATCF000"); at("ATCM000")

        // 4. K-Line (ISO 14230, schnelle Initialisierung) – Triumph nutzt sie für eigene Werkstatt-Abfragen
        log("— K-Line ${since()} —")
        at("ATSP5"); at("ATH1"); at("ATAT1"); at("ATST32")
        for ((i, a) in listOf(0x12, 0x11, 0x10, 0x13, 0x17, 0x18, 0x28, 0x29, 0x60, 0x61).withIndex()) {
            quiet("ATPC"); quiet("ATSH81%02XF1".format(a)); quiet("ATWM81%02XF13E".format(a))
            val r = ask("3E01", 8000)
            val p = ObdParse.kwpReply(r, a)
            log("K-Line %02X: %s".format(a, if (p != null) "antwortet: " + ObdParse.show(p) else r.replace("\r", " | ")))
            if (p != null) {
                val e = Ecu("K-Line %02X".format(a), {}, { ObdParse.kwpReply(ask(it, 3000), a) })
                found += e
                readAll(e, km)
            }
            progress(0.8f + 0.2f * (i + 1) / 10)
        }
        at("ATPC")

        log("Fertig ${since()}. Steuergeräte: " + found.joinToString { it.name }.ifEmpty { "keine" })
        summary += "Motorrad: Steuergeräte gefunden: " + found.joinToString { it.name }.ifEmpty { "keine" }
        if (hits == 0) summary += "Motorrad: kein passender Wert gefunden"
        at("ATSP0"); at("ATH0"); at("ATAT1")
    }

    /** Alle lesbaren Kennungen eines Steuergeräts abfragen und auf den Kilometerstand prüfen. */
    private suspend fun readAll(e: Ecu, km: Int) {
        log("— ${e.name} auslesen ${since()} —")
        e.setup()
        val nrcs = sortedMapOf<String, Int>()
        var asked = 0
        var positive = 0
        suspend fun one(req: String): ObdParse.Ans? {
            asked++
            val a = ObdParse.answer(e.ask(req), ObdParse.bytes(req))
            when {
                a == null -> nrcs.merge("${req.take(2)}: keine Antwort", 1, Int::plus)
                !a.ok -> nrcs.merge("${req.take(2)}: NRC %02X".format(a.nrc ?: 0), 1, Int::plus)
                else -> {
                    positive++
                    // Enge Toleranz für 2-Byte-Werte (sonst Zufallstreffer), weiter für 3–4 Bytes (Stand evtl. älter)
                    val m = ObdParse.kmMatches(a.data, km, tol = 300, tol2 = 3)
                    log("${e.name} $req: ${ObdParse.show(a.data)}" + if (m.isNotEmpty()) "   ◀ passt: " + m.joinToString("; ") else "")
                    if (m.isNotEmpty() && !ObdParse.hasVin(a.data)) { hits++; summary += "${e.name} $req: ${m.first()}" }
                }
            }
            return a
        }
        /** Dienst vorhanden? „Nicht unterstützt“ (NRC 11) oder keine Antwort = nein. */
        fun usable(a: ObdParse.Ans?) = a != null && a.nrc != 0x11
        fun needsSession(a: ObdParse.Ans?) = a?.nrc == 0x7F || a?.nrc == 0x80

        // KWP2000: Steuergeräte-Kennung (1A 80–9F, ohne 90 = FIN)
        val k1 = one("1A80")
        if (usable(k1)) for (id in 0x81..0x9F) if (id != 0x90) one("1A%02X".format(id))
        if (needsSession(k1)) log("${e.name}: 1A verlangt eine Werkstattsitzung – wird bewusst nicht geöffnet")

        // KWP2000: lokale Kennungen (21 00–FF)
        val k2 = one("2101")
        if (usable(k2)) for (id in 0x00..0xFF) if (id != 0x01) one("21%02X".format(id))
        if (needsSession(k2)) log("${e.name}: 21 verlangt eine Werkstattsitzung – wird bewusst nicht geöffnet")

        // UDS 22: Identifikation, dann Stichproben je Bereich und volle Bereiche, wo etwas antwortet
        val u = one("22F187")
        if (needsSession(u)) log("${e.name}: 22 verlangt eine Werkstattsitzung – wird bewusst nicht geöffnet")
        if (usable(u)) {
            for (did in 0xF180..0xF19F) if (did != 0xF187 && did != 0xF190) one("22%04X".format(did))
            val live = mutableListOf<Int>()
            for (hi in 0x00..0xFF) {
                if (hi == 0xF1) continue
                val before = positive
                for (lo in listOf(0x00, 0x01, 0x10, 0x80)) one("22%02X%02X".format(hi, lo))
                if (positive > before) live += hi
            }
            for (hi in live) for (lo in 0x00..0xFF) if (lo !in listOf(0x00, 0x01, 0x10, 0x80)) one("22%02X%02X".format(hi, lo))
        }
        log("${e.name}: $asked Anfragen, $positive Antworten mit Daten; " + nrcs.entries.joinToString { "${it.key} ×${it.value}" } + " ${since()}")
    }

    private suspend fun read(ecu: Int, did: Int): String {
        val r = elm.cmd("%02X0322%04X000000".format(ecu, did), 400)
        if (!ObdParse.needsFlowControl(r, ecu)) return r
        // Mehrteilige Antwort: Flusskontrolle schicken, damit das Steuergerät den Rest sendet und wieder frei ist
        return r + "\r" + elm.cmd("%02X30000000000000".format(ecu), 800)
    }
}

internal fun hasBtPermission(ctx: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

@SuppressLint("MissingPermission")
internal fun bondedDevices(ctx: Context): List<BluetoothDevice> =
    if (!hasBtPermission(ctx)) emptyList()
    else runCatching {
        ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices?.toList().orEmpty()
    }.getOrDefault(emptyList()).sortedBy { runCatching { it.name }.getOrNull() ?: "" }

@SuppressLint("MissingPermission")
internal fun BluetoothDevice.label(): String {
    val n = runCatching { name }.getOrNull() ?: "?"
    return "$n (…${address.takeLast(5)})"
}

/** Testseite: Testlauf mit Protokoll. */
@SuppressLint("MissingPermission")
@Composable
fun ObdTestSection() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles by ctx.repo.vehicles.collectAsStateWithLifecycle(emptyList())
    val active = vehicles.filter { !it.archived }
    var permission by remember { mutableStateOf(hasBtPermission(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permission = it }
    var vehicleId by remember { mutableStateOf("") }
    LaunchedEffect(active) { if (vehicleId.isEmpty()) vehicleId = active.firstOrNull()?.id ?: "" }
    val vehicle = active.firstOrNull { it.id == vehicleId }
    var devices by remember { mutableStateOf<List<BluetoothDevice>>(emptyList()) }
    LaunchedEffect(permission) { devices = bondedDevices(ctx) }
    var address by remember { mutableStateOf("") }
    var km by remember { mutableStateOf("") }
    LaunchedEffect(vehicleId) {
        if (vehicleId.isNotEmpty()) {
            address = ObdPrefs.adapter(ctx, vehicleId)
            km = ctx.repo.currentOdometer(vehicleId).takeIf { it > 0 }?.toString() ?: ""
        }
    }
    var bmw by remember { mutableStateOf(false) }
    val log = remember { mutableStateListOf<String>() }
    val summary = remember { mutableStateListOf<String>() }
    var job by remember { mutableStateOf<Job?>(null) }
    var prog by remember { mutableStateOf(0f) }

    Text(str(R.string.obd_test_info), style = MaterialTheme.typography.bodyMedium)
    if (!permission) {
        Text(str(R.string.obd_permission_info), style = MaterialTheme.typography.bodySmall)
        Button(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text(str(R.string.obd_permission)) }
        return
    }
    if (active.isNotEmpty()) {
        ChoiceField(str(R.string.obd_vehicle), vehicle?.name ?: "", active.map { it.name }) { n ->
            active.firstOrNull { it.name == n }?.let { vehicleId = it.id }
        }
    }
    if (devices.isEmpty()) {
        Text(str(R.string.obd_no_devices), style = MaterialTheme.typography.bodySmall)
    } else {
        val labels = devices.map { it.label() }
        val current = devices.firstOrNull { it.address == address }?.label() ?: ""
        ChoiceField(str(R.string.obd_adapter), current, labels) { l ->
            devices.getOrNull(labels.indexOf(l))?.let {
                address = it.address
                if (vehicleId.isNotEmpty()) ObdPrefs.setAdapter(ctx, vehicleId, it.address)
            }
        }
        Text(str(R.string.obd_pair_hint), style = MaterialTheme.typography.bodySmall)
    }
    OutlinedTextField(
        km, { km = it.filter(Char::isDigit) }, label = { Text(str(R.string.obd_km_now)) },
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
    val isBike = vehicle?.vehicleType == "Motorrad"
    LabeledSwitch(str(if (isBike) R.string.obd_bike_search else R.string.obd_bmw), bmw) { bmw = it }
    Text(str(if (isBike) R.string.obd_bike_search_info else R.string.obd_bmw_info), style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (job?.isActive == true) {
            OutlinedButton(onClick = { job?.cancel() }) { Text(str(R.string.cancel)) }
        } else {
            Button(enabled = address.isNotEmpty(), onClick = {
                log.clear(); summary.clear(); prog = 0f
                val dev = devices.firstOrNull { it.address == address } ?: return@Button
                job = scope.launch {
                    log += "Fuel & Wrench ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE}"
                    log += "Fahrzeug: ${vehicle?.vehicleType ?: "?"} · Adapter: ${runCatching { dev.name }.getOrNull()} · Typ ${dev.type}"
                    var elm: Elm327? = null
                    try {
                        elm = Elm327.connect(dev)
                        log += "Verbunden."
                        val p = ObdProbe(elm, { log += it }, { prog = it })
                        if (bmw && isBike) {
                            // Wartet selbst auf „Zündung an“ – Test bei ausgeschalteter Zündung starten
                            p.bike(km.toIntOrNull() ?: 0)
                        } else {
                            p.standard()
                            if (bmw && p.summary.none { it.startsWith("Fahrzeug antwortet nicht") }) p.bmw(km.toIntOrNull() ?: 0)
                        }
                        summary += p.summary
                        prog = 1f
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) { log += "Abgebrochen."; throw e }
                        log += "Fehler: ${e.javaClass.simpleName}: ${e.message}"
                        summary += str(R.string.obd_connect_failed)
                    } finally {
                        elm?.close()
                    }
                }
            }) { Text(str(R.string.obd_run)) }
        }
        if (log.isNotEmpty() && job?.isActive != true) {
            TextButton(onClick = { shareLog(ctx, summary + listOf("") + log) }) { Text(str(R.string.share)) }
        }
    }
    if (job?.isActive == true) LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
    if (summary.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            summary.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    if (log.isNotEmpty()) {
        Text(
            log.takeLast(60).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )
    }
}

private fun shareLog(ctx: Context, lines: List<String>) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Fuel & Wrench – OBD-Test")
        .putExtra(Intent.EXTRA_TEXT, lines.joinToString("\n"))
    ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
