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

    /** Motorrad bzw. allgemein: alle Steuergeräte suchen und auslesen (siehe [EcuSearch]). */
    suspend fun bike(km: Int, doneBefore: Set<String> = emptySet(), markDone: (String) -> Unit = {}) =
        EcuSearch(elm, log, progress, summary, doneBefore, markDone).run(km)

    private suspend fun read(ecu: Int, did: Int): String {
        val r = elm.cmd("%02X0322%04X000000".format(ecu, did), 400)
        if (!ObdParse.needsFlowControl(r, ecu)) return r
        // Mehrteilige Antwort: Flusskontrolle schicken, damit das Steuergerät den Rest sendet und wieder frei ist
        return r + "\r" + elm.cmd("%02X30000000000000".format(ecu), 800)
    }
}
