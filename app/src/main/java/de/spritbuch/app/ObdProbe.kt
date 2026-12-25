package de.spritbuch.app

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

    /** BMW (F-Reihe): Steuergeräte nach dem Kilometerstand durchsuchen. */
    suspend fun bmw(km: Int) {
        log("— BMW-Suche (nur Lesen, UDS 0x22) —")
        val ranges = listOf(0x1700..0x17FF, 0x1000..0x10FF, 0x4000..0x40FF, 0xD000..0xD3FF)
        var found = 0
        scan(listOf(0x60 to "KOMBI", 0x40 to "CAS/FEM", 0x10 to "ZGM", 0x72 to "FRM").map { (address, name) -> Ecu(address, name, ranges) }) { ecu, did, data ->
            val m = ObdParse.kmMatches(data, km)
            if (m.isNotEmpty()) { found++; summary += "BMW %s DID %04X: %s".format(ecu.name, did, m.first()) }
            if (m.isNotEmpty()) "   ◀ passt: " + m.joinToString("; ") else ""
        }
        if (found == 0) summary += "BMW: kein passender Wert gefunden"
    }

    /**
     * BMW (F-Reihe): alle Werte der Motorsteuerung und die Anzeigewerte des Kombiinstruments lesen. Unter welcher Kennung
     * die Öltemperatur steht, zeigt der Vergleich zweier Läufe mit kaltem und warmem Motor.
     */
    suspend fun oil() {
        log("— Öltemperatur suchen (nur Lesen, UDS 0x22) —")
        val before = coolant()
        var count = 0
        scan(listOf(Ecu(0x12, "MOTOR", listOf(0xF400..0xF4FF, 0x4000..0x4FFF, 0xD000..0xD3FF)), Ecu(0x60, "KOMBI", listOf(0xD100..0xD1FF)))) { _, _, _ -> count++; "" }
        val after = coolant()
        summary += "Öltemperatur: $count Werte gelesen, Kühlmittel ${before ?: "?"} °C, am Ende ${after ?: "?"} °C"
    }

    private suspend fun coolant(): Int? = ObdParse.mode01(at("0105", 10_000), 0x05)?.let { ObdParse.coolant(it) }.also { log("Kühlmittel: ${it ?: "?"} °C") }

    private class Ecu(val address: Int, val name: String, val ranges: List<IntRange>)

    /** BMW-Steuergeräte per UDS „Daten lesen“ abfragen; [hit] bekommt jeden gelesenen Wert und liefert einen Zusatz fürs Protokoll. */
    private suspend fun scan(ecus: List<Ecu>, hit: (Ecu, Int, IntArray) -> String) {
        at("ATSP6"); at("ATH1"); at("ATCAF0"); at("ATSH6F1"); at("ATAL"); at("ATST19")
        val total = ecus.sumOf { e -> e.ranges.sumOf { it.count() } }
        var done = 0
        for (ecu in ecus) {
            at("ATCRA%03X".format(0x600 + ecu.address))
            // Erreichbarkeit prüfen (FIN wird nicht protokolliert)
            val vin = ObdParse.uds(read(ecu.address, 0xF190), ecu.address, 0xF190)
            log("${ecu.name} (%02X): ".format(ecu.address) + when {
                vin == null -> "keine Antwort"
                vin.ok -> "antwortet"
                else -> "antwortet (NRC %02X)".format(vin.nrc ?: 0)
            })
            if (vin == null) { done += ecu.ranges.sumOf { it.count() }; progress(0.15f + 0.85f * done / total); continue }
            for (did in ecu.ranges.flatten()) {
                val res = ObdParse.uds(read(ecu.address, did), ecu.address, did)
                if (res?.ok == true) log("%s %04X: %s".format(ecu.name, did, ObdParse.hex(res.data)) + hit(ecu, did, res.data))
                if (++done % 16 == 0) progress(0.15f + 0.85f * done / total)
            }
        }
        at("ATCAF1"); at("ATH0"); at("ATCRA"); at("ATSH7DF"); at("ATST32"); at("ATSP0")
    }

    /** Motorrad bzw. allgemein: alle Steuergeräte suchen und auslesen (siehe [EcuSearch]). */
    suspend fun bike(km: Int, memory: SearchMemory = SearchMemory()) = EcuSearch(elm, log, progress, summary, memory).run(km)

    private suspend fun read(ecu: Int, did: Int): String {
        val r = elm.cmd("%02X0322%04X000000".format(ecu, did), 400)
        if (!ObdParse.needsFlowControl(r, ecu)) return r
        // Mehrteilige Antwort: Flusskontrolle schicken, damit das Steuergerät den Rest sendet und wieder frei ist
        return r + "\r" + elm.cmd("%02X30000000000000".format(ecu), 800)
    }
}
