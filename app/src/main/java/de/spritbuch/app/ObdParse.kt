package de.spritbuch.app

import kotlin.math.abs
import kotlin.math.roundToInt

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

    /**
     * Daten einer Antwort, die mit [head] beginnt, ein- oder mehrzeilig (Länge, dann „0:…“, „1:…“); null bei jeder anderen.
     */
    fun message(resp: String, head: String): IntArray? {
        val rows = resp.replace(">", "").split('\r', '\n').map { it.trim().replace(" ", "").uppercase() }
        val parts = rows.filter { ':' in it }
        val hex = if (parts.isEmpty()) lines(resp).firstOrNull { it.startsWith(head) } ?: return null else {
            val size = rows.firstOrNull { it.length == 3 }?.toIntOrNull(16) ?: return null
            parts.joinToString("") { it.substringAfter(':') }.take(2 * size)
        }
        if (!hex.startsWith(head) || hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return bytes(hex.drop(head.length))
    }

    fun bytes(hex: String): IntArray = IntArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16) }

    /** PID 0C: Drehzahl in 1/min. */
    fun rpm(b: IntArray): Int? = if (b.size < 2) null else ((b[0] shl 8) or b[1]) / 4

    /** PID 05 und 5C: Kühlmittel- und Öltemperatur in °C. */
    fun celsius(b: IntArray): Int? = b.firstOrNull()?.minus(40)

    /** PID 23 (Raildruck in 0,1 bar) und 42 (Spannung in mV): zwei Bytes, geteilt durch 10. */
    fun tenth(b: IntArray): Int? = if (b.size < 2) null else (((b[0] shl 8) or b[1]) / 10.0).roundToInt()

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
     * CAN mit 29-Bit-Kennung (z. B. Motorräder, Protokoll 7), Kopfzeilen an: „18DA“ + Tester + Steuergerät + PCI + Daten
     * (Tester meist F1). Für die gemeinsame Auswertung wie die BMW-Rahmen aufbereitet (vorne ein F1).
     */
    private fun frames29(resp: String, ecu: Int, tester: Int): List<IntArray> =
        lines(resp).filter { it.length >= 10 && it.substring(2, 8).equals("DA%02X%02X".format(tester, ecu), ignoreCase = true) }
            .map { intArrayOf(0xF1) + bytes(it.substring(8)) }.filter { it.size >= 3 }

    /** Absender aller Antworten an den Tester (18DA[tester]xx) – welche Steuergeräte gibt es? */
    fun responders29(resp: String, tester: Int = 0xF1): Set<Int> =
        lines(resp).filter { it.length >= 10 && it.substring(2, 6).equals("DA%02X".format(tester), ignoreCase = true) }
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

    /** Anfrage [request] (Hex), die nicht in einen CAN-Rahmen passt, in Erst- und Folge-Rahmen zu 8 Bytes zerlegen. */
    fun longRequest(request: String): List<String> =
        listOf("10%02X".format(request.length / 2) + request.take(12)) +
            request.drop(12).chunked(14).mapIndexed { i, part -> ("2%X".format((i + 1) % 16) + part).padEnd(16, '0') }

    /** FIN aus der Antwort auf 09 02, ein- oder mehrzeilig; null, wenn das Fahrzeug sie nicht nennt. */
    fun vin(resp: String): String? {
        val rows = resp.split('\r', '\n').map { it.trim().replace(" ", "").uppercase() }
        val can = rows.filter { ':' in it }.joinToString("") { it.substringAfter(':') }.removePrefix("4902").drop(2)
        val hex = can.ifEmpty { rows.filter { it.startsWith("4902") }.joinToString("") { it.drop(6) } }
        if (!hex.all { it.isDigit() || it in 'A'..'F' }) return null
        return bytes(hex).map { it.toChar() }.filter { it in '0'..'9' || it in 'A'..'Z' }.joinToString("").takeIf { it.length >= 17 }?.take(17)
    }

    /** BMW und Mini nach dem Herstellerkürzel der FIN (ohne Motorräder). */
    fun isBmw(vin: String) = vin.take(3) in setOf("WBA", "WBS", "WBX", "WBY", "WMW", "WMZ", "4US", "5UX", "5UM", "5YM", "3MW", "LBV")

    private fun udsFrom(fs: List<IntArray>, did: Int): Uds? {
        val p = payload(fs) ?: return null
        if (p[0] == 0x7F) return Uds(false, p.getOrNull(2), IntArray(0))
        if (p[0] == 0x62 && p.size >= 3 && p[1] == did shr 8 && p[2] == did and 0xFF) return Uds(true, null, p.drop(3).toIntArray())
        return null
    }

    /** Antwort eines Steuergeräts mit 29-Bit-Kennung 18DAF1xx (normale Adressierung). */
    fun reply29(resp: String, ecu: Int, tester: Int = 0xF1): IntArray? = payload(frames29(resp, ecu, tester))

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
        val n = minOf(echoLen(req[0]), req.size)
        if (p[0] == req[0] + 0x40 && p.size >= n && (1 until n).all { p[it] == req[it] })
            return Ans(true, null, p.copyOfRange(n, p.size))
        return null
    }

    /** Wie viele Anfrage-Bytes die positive Antwort wiederholt (Dienst + Kennung). */
    private fun echoLen(service: Int) = when (service) {
        0x22 -> 3
        0x01, 0x09, 0x10, 0x19, 0x1A, 0x21, 0x3E -> 2
        else -> 1
    }

    /** Fehlercodes aus „59 02“: Verfügbarkeitsmaske, dann je 3 Bytes Code + 1 Byte Status. */
    fun dtcs(d: IntArray): List<Pair<Int, Int>> =
        (1 until d.size - 3 step 4).map { i -> ((d[i] shl 16) or (d[i + 1] shl 8) or d[i + 2]) to d[i + 3] }

    /** Fehlercode lesbar, z. B. 0xC10000 → „U0100-00“. */
    fun dtcName(d: Int): String {
        val hi = (d shr 8) and 0xFFFF
        return "%c%04X-%02X".format("PCBU"[(hi shr 14) and 3], hi and 0x3FFF, d and 0xFF)
    }

    /** Art einer Adapter-Antwort ohne Daten, fürs Protokoll. */
    fun kind(r: String): String {
        val u = r.uppercase()
        return when {
            "NO DATA" in u -> "NO DATA"
            "CAN ERROR" in u -> "CAN ERROR"
            "BUFFER" in u -> "BUFFER FULL"
            "BUS" in u && "ERROR" in u -> "BUS ERROR"
            "STOPPED" in u -> "STOPPED"
            "TIMEOUT" in u -> "Zeitüberschreitung"
            u.isBlank() -> "leer"
            else -> "sonstiges"
        }
    }

    /** Rohe 11-Bit-Rahmen (Kopfzeilen an, ohne Formatierung): „7E8037F2231…“ → (Kennung, Bytes). */
    fun raw11(resp: String): List<Pair<Int, IntArray>> =
        lines(resp).filter { it.length in 5..19 }.mapNotNull { l -> l.substring(0, 3).toIntOrNull(16)?.let { it to bytes(l.substring(3)) } }

    /** Sieht ein roher Rahmen wie eine Diagnose-Antwort aus (Einzel- oder Erst-Rahmen mit Antwort-Dienst)? */
    fun isoReply(b: IntArray): Boolean {
        val answers = setOf(0x41, 0x50, 0x59, 0x5A, 0x61, 0x62, 0x7E, 0x7F)
        if (b.size < 2) return false
        return when (b[0] shr 4) {
            0 -> (b[0] and 0x0F) in 1..7 && b[1] in answers
            1 -> b.size >= 3 && b[2] in answers
            else -> false
        }
    }

    /** Anfrage als roher Rahmen mit erweiterter Adressierung: Zieladresse, Länge, Daten, aufgefüllt mit 00. */
    fun isoFrameExt(target: Int, req: String): String =
        "%02X%02X".format(target, req.length / 2) + req + "00".repeat(6 - req.length / 2)

    /** Antwort mit erweiterter Adressierung (erstes Byte = Tester F1), Kopfzeilen an, Adapter formatiert. */
    fun replyExt(resp: String, id: Int): IntArray? = payload(
        lines(resp).filter { it.length >= 7 && it.substring(0, 3).equals("%03X".format(id), ignoreCase = true) }
            .map { bytes(it.substring(3)) }.filter { it.size >= 3 && it[0] == 0xF1 })

    /** Rohe 29-Bit-Rahmen (Kopfzeilen an): „18FEE0F9…“ → (Kennung, Bytes). */
    fun raw29(resp: String): List<Pair<Int, IntArray>> =
        lines(resp).filter { it.length in 10..24 }.mapNotNull { l -> l.substring(0, 8).toIntOrNull(16)?.let { it to bytes(l.substring(8)) } }

    /** J1939-Gesamtstrecke in km aus einer Antwort mit PGN FEE0 (1/8 km) oder FEC1 (5 m), sonst null. */
    fun j1939Km(id: Int, b: IntArray): Double? {
        if (b.size < 8) return null
        val total = (b[4].toLong() or (b[5].toLong() shl 8) or (b[6].toLong() shl 16) or (b[7].toLong() shl 24))
        if (total == 0xFFFFFFFFL) return null
        return when ((id shr 8) and 0xFFFF) {
            0xFEE0 -> total * 0.125
            0xFEC1 -> total * 0.005
            else -> null
        }
    }

    /** Nutzdaten eines rohen Einzel- oder Erst-Rahmens (ohne Längenangabe). */
    fun framePayload(b: IntArray): IntArray =
        if (b[0] shr 4 == 1) b.copyOfRange(2, b.size) else b.copyOfRange(1, minOf(b.size, 1 + (b[0] and 0x0F)))

    /** Anfrage als roher 8-Byte-Rahmen: Länge, Daten, aufgefüllt mit 00. */
    fun isoFrame(req: String): String = "%02X".format(req.length / 2) + req + "00".repeat(7 - req.length / 2)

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
 * OBD (01, 09), Kennungen lesen (1A, 21, 22), Fehlerspeicher lesen (19), „Tester da“ (3E) und „Normalbetrieb“ (10 01). Nie eine Werkstattsitzung (10), nie
 * Schreiben, Löschen, Zurücksetzen oder Freischalten.
 */
object ObdSafe {
    private val allowed = setOf(0x01, 0x09, 0x19, 0x1A, 0x21, 0x22, 0x3E)

    /** Einzeln erlaubte Anfragen: 10 01 = „in den Normalbetrieb wechseln“ – ändert nichts, öffnet keine Sitzung. */
    private val exact = setOf("1001")

    fun ok(req: String): Boolean =
        req.length >= 2 && req.length % 2 == 0 && req.all { it in "0123456789ABCDEF" } &&
            (req.substring(0, 2).toInt(16) in allowed || req in exact)

    /** Roher Rahmen mit erweiterter Adressierung: Zieladresse, Einzel-Rahmen (Länge 1–6), Inhalt wie bei [ok]. */
    fun okFrameExt(f: String): Boolean {
        if (f.length != 16 || !f.all { it in "0123456789ABCDEF" }) return false
        val n = f.substring(2, 4).toInt(16)
        return n in 1..6 && ok(f.substring(4, 4 + n * 2))
    }

    /** J1939-Anforderung (an alle) – nur „Gesamtstrecke“ (PGN FEE0) und „Gesamtstrecke fein“ (PGN FEC1). */
    fun okJ1939(f: String): Boolean = f in setOf("E0FE00", "C1FE00")

    /** Roher Rahmen: 8 Bytes, Einzel-Rahmen (Länge 1–7), Inhalt wie bei [ok]. */
    fun okFrame(f: String): Boolean {
        if (f.length != 16 || !f.all { it in "0123456789ABCDEF" }) return false
        val n = f.substring(0, 2).toInt(16)
        return n in 1..7 && ok(f.substring(2, 2 + n * 2))
    }
}
