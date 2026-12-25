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
        backToObd()
    }

    /** Nach der BMW-Adressierung wieder auf die genormten Abfragen umstellen. */
    private suspend fun backToObd() { at("ATCAF1"); at("ATH0"); at("ATCRA"); at("ATSH7DF"); at("ATST32"); at("ATSP0") }

    /** BMW mit Dieselmotor (F-Reihe): Öltemperatur nach [BmwOil] lesen; jede Antwort steht im Protokoll. */
    suspend fun oil() {
        log("— Öltemperatur aus der Motorsteuerung —")
        val water = ObdParse.mode01(at("0105", 10_000), 0x05)?.let { ObdParse.coolant(it) }
        log("Kühlmittel: ${water ?: "?"} °C")
        at("ATSP6"); at("ATH1"); at("ATCAF0"); at("ATAL")
        at("ATSH6F1"); at("ATCRA612")
        progress(0.3f)
        var answer = oilVia("%02X".format(BmwOil.ECU)) { ObdParse.reply(it, BmwOil.ECU) }
        if (!answer.heard) {
            log("Motorsteuerung meldet sich nicht unter der BMW-Adresse – Versuch unter der genormten")
            at("ATSH7E0"); at("ATCRA7E8")
            answer = oilVia("") { ObdParse.reply11(it, 0x7E8) }
        }
        if (!answer.heard) {
            log("Auch dort keine Antwort – wer meldet sich überhaupt?")
            at("ATSH6F1"); at("ATCRA"); at("ATCF600"); at("ATCM700"); at("ATST32")
            for (address in 0x10..0x1F) at(ObdParse.isoFrames("%02X".format(address), "22F150").single())
        }
        val oil = answer.celsius
        summary += when {
            oil != null -> "Öltemperatur: %.1f °C (Kühlmittel ${water ?: "?"} °C)".format(oil)
            answer.heard -> "Öltemperatur: Die Motorsteuerung antwortet, gibt den Wert aber nicht heraus"
            else -> "Öltemperatur: keine Antwort der Motorsteuerung"
        }
        backToObd()
    }

    private class OilAnswer(val heard: Boolean, val celsius: Double?)

    /** [prefix]: Zieladresse vor jedem Rahmen (leer bei genormter Adressierung); [reply] liest die Nutzdaten einer Antwort. */
    private suspend fun oilVia(prefix: String, reply: (String) -> IntArray?): OilAnswer {
        at("ATSTFF")
        suspend fun ask(request: String): IntArray? {
            val frames = ObdParse.isoFrames(prefix, request)
            if (frames.size == 1) return reply(at(frames.single(), 5_000))
            // Mehrteilig: Nach der Freigabe durch das Steuergerät muss der Rest binnen einer Sekunde folgen
            at("ATST19")
            at(frames.first())
            at("ATSTFF")
            return reply(frames.drop(1).map { at(it, 5_000) }.last())
        }
        if (listOf(BmwOil.PRESENT, BmwOil.IDENTIFY).map { ask(it) }.all { it == null }) return OilAnswer(false, null)
        progress(0.6f)
        ask(BmwOil.CLEAR)
        ask(BmwOil.DEFINE)
        val values = List(3) { ask(BmwOil.READ)?.let(BmwOil::celsius) }
        ask(BmwOil.CLEAR)
        progress(0.9f)
        return OilAnswer(true, values.filterNotNull().lastOrNull() ?: ask(BmwOil.READ_OLD)?.let(BmwOil::celsius))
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
