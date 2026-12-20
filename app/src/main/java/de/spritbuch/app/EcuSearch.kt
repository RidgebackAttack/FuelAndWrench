package de.spritbuch.app

import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Steuergeräte-Suche (bisher für Motorräder, z. B. Triumph): findet Steuergeräte über 29- und 11-Bit-CAN und K-Line
 * und liest sie aus – streng nur lesend (siehe [ObdSafe]), nie eine Werkstattsitzung. Ergebnis ist ein Protokoll.
 */
class EcuSearch(
    private val elm: Elm327,
    private val log: (String) -> Unit,
    private val progress: (Float) -> Unit,
    private val summary: MutableList<String>,
    /** Schon früher vollständig ausgelesene Steuergeräte – ihre Tiefensuche entfällt. */
    private val doneBefore: Set<String> = emptySet(),
    private val markDone: (String) -> Unit = {},
) {
    private suspend fun at(c: String, t: Long = 1500): String = elm.cmd(c, t).also { log("> $c  →  ${it.replace("\r", " | ")}") }

    /** Steuergerät der Motorrad-Suche. [addr] nur für die Reihenfolge; [obd] = beantwortet OBD (Motorsteuerung). */
    private class Ecu(val name: String, val addr: Int, val setup: suspend () -> Unit, val ask: suspend (String) -> IntArray?) {
        var obd = false
        /** Seriennummer (22 F18C), falls bekannt – unterscheidet gleiche Adressen verschiedener Fahrzeuge. */
        var serial = ""
        val key get() = if (serial.isEmpty()) name else "$name:${serial.hashCode()}"
    }

    /** Zähler einer Leserunde. */
    private class Stats {
        var asked = 0
        var positive = 0
        val nrcs = sortedMapOf<String, Int>()
        fun text() = nrcs.entries.joinToString { "${it.key} ×${it.value}" }
    }

    /** Anfrage ans Fahrzeug – nur, wenn der Dienst lesend ist (siehe [ObdSafe]). */
    private suspend fun ask(req: String, t: Long = 2000): String {
        check(ObdSafe.ok(req)) { "Anfrage $req ist nicht erlaubt" }
        return elm.cmd(req, t)
    }

    /** Roher 11-Bit-Rahmen (Adapter ohne Formatierung), danach kurz mithören: Antworten dürfen von jeder Kennung kommen. */
    private suspend fun frame(req: String, ms: Long = 150): String {
        val f = ObdParse.isoFrame(req)
        check(ObdSafe.okFrame(f)) { "Rahmen $f ist nicht erlaubt" }
        return elm.sendListen(f, ms)
    }

    /** Adapter-Befehl ohne Protokollzeile (für die vielen Kopfzeilen-Wechsel). */
    private suspend fun quiet(c: String) = elm.cmd(c, 1500)

    private var t0 = 0L
    private fun since() = "(+%d s)".format((System.currentTimeMillis() - t0) / 1000)
    private var hits = 0
    /** Kopfzeilen für eine gezielte 29-Bit-Anfrage (Steuergerät, Tester) – je nach Adapter eine von zwei Schreibweisen. */
    private var hdr: ((Int, Int) -> List<String>)? = null

    /** Empfangsfilter: nur Antworten an den Tester (18DA[tester]xx, jede Priorität). */
    private fun filter29(tester: Int) = listOf("ATCRA", "ATCF00DA%02X00".format(tester), "ATCM00FFFF00")

    /** 29 Bit, an alle gerichtet – zum Erkennen von „Zündung an/aus“. */
    private suspend fun functional29() {
        for (c in listOf("ATSP7", "ATCAF1", "ATH1", "ATAT0", "ATST32", "ATFCSM0") + filter29(0xF1) + listOf("ATCP18", "ATSHDB33F1")) quiet(c)
    }

    private suspend fun waitOn(ms: Long): Set<Int> {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            val who = ObdParse.responders29(ask("0100", 3000))
            if (who.isNotEmpty()) return who
            delay(250)
        }
        return emptySet()
    }

    private suspend fun waitOff(ms: Long): Boolean {
        val until = System.currentTimeMillis() + ms
        var misses = 0
        while (System.currentTimeMillis() < until) {
            if (ObdParse.responders29(ask("0100", 3000)).isEmpty()) { if (++misses >= 3) return true } else misses = 0
            delay(250)
        }
        return false
    }

    /** Antwortet die Motorsteuerung noch? Sonst wären „keine Antwort“-Ergebnisse wertlos. */
    private suspend fun alive(what: String) {
        functional29()
        val ok = ObdParse.responders29(ask("0100", 3000)).isNotEmpty()
        log("Lebenszeichen $what: " + if (ok) "Motorsteuerung antwortet" else "KEINE Antwort – Ergebnisse danach unsicher")
    }

    /**
     * Motorrad (z. B. Triumph): Steuergeräte suchen und auslesen – streng nur lesend, nie eine Werkstattsitzung.
     * 1. Zündung an abwarten, 29-Bit-Adressen mit mehreren Anfragen abfragen (manche Geräte schweigen auf „Tester da“,
     *    antworten aber auf „Normalbetrieb“ 10 01).
     * 1b. Dieselben Adressen mit anderen Absenderadressen (manche Geräte antworten nur dem Werkstattgerät).
     * 2. Zündung aus und wieder an (manche Geräte sind nur kurz danach ansprechbar), dann 11-Bit-Kennungen 700–7FF;
     *    Antworten werden von jeder freien Kennung angenommen.
     * 3. Gefundene Geräte: Kennung, Fehlerspeicher samt Umgebungsdaten, bekannte km-Kennungen.
     * 4. Den ganzen Bus 000–3FF mithören (lückenlos, in Abschnitten), K-Line.
     * 5. Tiefensuche je Gerät, die Motorsteuerung zuletzt; schon früher vollständig gelesene Geräte entfallen.
     */
    suspend fun run(km: Int) {
        log("— Motorrad-Suche 3 (nur lesend, ohne Werkstattsitzung) —")
        at("ATZ", 3000); at("ATE0"); at("ATL0"); at("ATS0"); at("ATH1"); at("ATI"); at("ATRV")
        functional29()
        log("▶ Jetzt die Zündung einschalten – Motor nicht starten.")
        val ecms = waitOn(180_000)
        if (ecms.isEmpty()) {
            log("! Drei Minuten keine Antwort – Zündung an? Adapter richtig gesteckt?")
            summary += "Motorrad: keine Antwort (Zündung an?)"
            at("ATSP0"); at("ATH0")
            return
        }
        t0 = System.currentTimeMillis()
        log("Zündung an erkannt. OBD-Motorsteuerung: " + ecms.joinToString { "%02X".format(it) } + " (29 Bit)")
        val found = mutableListOf<Ecu>()

        scan29(ecms, found)
        scanTesters(ecms, found)
        alive("nach der 29-Bit-Suche")

        log("▶ Jetzt die Zündung AUSSCHALTEN.")
        functional29()
        log(if (waitOff(120_000)) "Zündung aus erkannt. ▶ Jetzt die Zündung wieder EINSCHALTEN." else "! „Zündung aus“ nicht erkannt – weiter")
        if (waitOn(180_000).isNotEmpty()) { t0 = System.currentTimeMillis(); log("Zündung an erkannt (+0 s)") }
        else log("! Keine Antwort nach dem Einschalten – weiter")
        scan11(found)
        alive("nach der 11-Bit-Suche")
        summary += "Motorrad: Steuergeräte gefunden: " + found.joinToString { it.name }.ifEmpty { "keine" }

        for ((i, e) in found.withIndex()) { identify(e, km); progress(0.5f + 0.05f * (i + 1) / found.size) }
        listen(km)
        kline(km, found)
        alive("vor der Tiefensuche")

        // Tiefensuche: zuerst Geräte weit weg von der Motorsteuerung, sie selbst zuletzt (die kennt man meist schon)
        val obdAddr = ecms.first()
        val order = found.sortedWith(compareBy<Ecu>({ it.obd }, { -abs(it.addr - obdAddr) }))
        for ((i, e) in order.withIndex()) deep(e, km, i, order.size)

        log("Fertig ${since()}.")
        if (hits == 0) summary += "Motorrad: kein passender Wert gefunden"
        at("ATSP0"); at("ATH0"); at("ATAT1"); at("ATCAF1"); at("ATCRA")
    }

    /** Phase 1: 29 Bit, funktional und je Adresse mit mehreren Anfragen. */
    private suspend fun scan29(ecms: Set<Int>, found: MutableList<Ecu>) {
        log("— Phase 1: 29-Bit-Steuergeräte ${since()} —")
        quiet("ATST19")
        // FIN, „Normalbetrieb“, Seriennummer, „Tester da“: worauf ein Gerät reagiert, ist unterschiedlich
        val probes = listOf("22F190", "1001", "22F18C", "3E00")
        for (req in probes) {
            val r = ask(req, 1500)
            val who = ObdParse.responders29(r)
            log("An alle $req: " + if (who.isEmpty()) ObdParse.kind(r) else who.joinToString { "%02X %s".format(it, shown(req, ObdParse.reply29(r, it))) })
        }
        val ecm = ecms.first()
        val modes: List<(Int, Int) -> List<String>> = listOf(
            { a, t -> listOf("ATCP18", "ATSHDA%02X%02X".format(a, t)) },
            { a, t -> listOf("ATSH18DA%02X%02X".format(a, t)) },
        )
        for ((i, m) in modes.withIndex()) {
            m(ecm, 0xF1).forEach { at(it) }
            val r = ask("0100")
            log("Gezielte Abfrage an %02X (Art %d): %s".format(ecm, i + 1, r.replace("\r", " | ")))
            if (ecm in ObdParse.responders29(r)) { hdr = m; break }
        }
        val h = hdr ?: run { log("! Der Adapter kann Steuergeräte nicht gezielt ansprechen – 29-Bit-Suche entfällt"); return }
        val order = order29(ecms, 0xF1)
        val seen = linkedMapOf<Int, String>()
        val kinds = sortedMapOf<String, Int>()
        for ((i, a) in order.withIndex()) {
            h(a, 0xF1).forEach { quiet(it) }
            for (req in probes) {
                val r = ask(req, 1500)
                val who = ObdParse.responders29(r)
                if (who.isEmpty()) { kinds.merge(ObdParse.kind(r), 1, Int::plus); continue }
                for (w in who) if (w !in seen) {
                    seen[w] = req
                    log("29 Bit %02X antwortet auf %s: %s %s".format(w, req, shown(req, ObdParse.reply29(r, w)), since()))
                }
                break
            }
            if (i % 8 == 0) progress(0.15f * i / order.size)
        }
        log("29 Bit, Anfragen ohne Antwort: " + kinds.entries.joinToString { "${it.key} ×${it.value}" })
        for (a in ecms) seen.putIfAbsent(a, "0100")
        for (a in seen.keys) found += ecu29(a, 0xF1).also { it.obd = a in ecms }
    }

    /** Herstellertypische Bereiche zuerst (die Motorsteuerung liegt z. B. bei D5/D6), dann Instrumente, ABS, Rest. */
    private fun order29(ecms: Set<Int>, tester: Int) = (ecms.toList() + (0xD0..0xDF) + (0xE0..0xEF) + (0xC0..0xCF) +
        (0x60..0x6F) + listOf(0x17) + (0x28..0x2F) + (0x10..0x1F) + (0x40..0x47) + (0x00..0xFD)).filter { it != tester }.distinct()

    /** Steuergerät mit 29-Bit-Adresse [a], angesprochen als Tester [tester]. */
    private fun ecu29(a: Int, tester: Int): Ecu {
        val h = hdr ?: error("Kopfzeilen unbekannt")
        val name = if (tester == 0xF1) "29 Bit %02X".format(a) else "29 Bit %02X (Absender %02X)".format(a, tester)
        return Ecu(name, a, {
            for (c in listOf("ATSP7", "ATCAF1", "ATH1", "ATAT0", "ATST32", "ATFCSM0") + filter29(tester)) quiet(c)
            h(a, tester).forEach { quiet(it) }
        }, { ObdParse.reply29(ask(it), a, tester) })
    }

    /**
     * Phase 1b: Manche Steuergeräte antworten nur einem bestimmten Tester (z. B. dem Werkstattgerät). Alle Adressen
     * noch einmal mit anderen üblichen Absenderadressen abfragen – mit „Normalbetrieb“ (10 01), das ändert nichts.
     */
    private suspend fun scanTesters(ecms: Set<Int>, found: MutableList<Ecu>) {
        val h = hdr ?: return
        log("— Phase 1b: andere Absenderadressen ${since()} —")
        val known = found.map { it.addr }.toMutableSet()
        for ((k, t) in TESTERS.withIndex()) {
            filter29(t).forEach { quiet(it) }
            quiet("ATCP18"); quiet("ATSHDB33%02X".format(t))
            val all = ObdParse.responders29(ask("1001", 1500), t)
            if (all.isNotEmpty()) log("Absender %02X, an alle: antworten %s".format(t, all.joinToString { "%02X".format(it) }))
            val hits = all.toMutableSet()
            for (a in order29(ecms, t)) {
                h(a, t).forEach { quiet(it) }
                val r = ask("1001", 1500)
                for (w in ObdParse.responders29(r, t)) if (hits.add(w) || w == a)
                    log("Absender %02X: %02X antwortet: %s %s".format(t, w, shown("1001", ObdParse.reply29(r, w, t)), since()))
            }
            for (w in hits) if (known.add(w)) found += ecu29(w, t)
            log("Absender %02X: %s %s".format(t, if (hits.isEmpty()) "keine Antwort" else hits.joinToString { "%02X".format(it) }, since()))
            progress(0.15f + 0.15f * (k + 1) / TESTERS.size)
        }
    }

    /** Phase 2: 11 Bit, direkt nach „Zündung an“. Belegte Kennungen werden vorher gelernt und nie benutzt. */
    private suspend fun scan11(found: MutableList<Ecu>) {
        log("— Phase 2: 11-Bit-Steuergeräte ${since()} —")
        at("ATSP6"); at("ATH1"); at("ATS0"); at("ATCAF0"); at("ATR1"); at("ATAT0"); at("ATSTFF"); at("ATAL"); at("ATCF400"); at("ATCM400")
        // Lange genug mithören, damit auch seltene Botschaften auffallen – ihre Kennungen werden nie benutzt
        val busy = ObdParse.raw11(elm.monitor(15_000).joinToString("\r")).map { it.first }.toSortedSet()
        log("11 Bit belegt (400–7FF, werden nicht benutzt): " + busy.joinToString(" ") { "%03X".format(it) })
        val probes = listOf("22F190", "1001", "3E00")
        val pairs = linkedMapOf<Int, Int>() // Antwort-Kennung → Anfrage-Kennung
        val kinds = sortedMapOf<String, Int>()
        suspend fun probe(id: Int, reqs: List<String>) {
            quiet("ATSH%03X".format(id))
            for (req in reqs) {
                val r = frame(req)
                val svc = req.substring(0, 2).toInt(16)
                val got = ObdParse.raw11(r).filter { (rid, b) -> rid !in busy && rid != id && ObdParse.isoReply(b) }
                    .map { (rid, b) -> rid to ObdParse.framePayload(b) }
                    .filter { (_, pl) -> pl[0] == svc + 0x40 || (pl[0] == 0x7F && pl.getOrNull(1) == svc) }
                if (got.isEmpty()) { kinds.merge(ObdParse.kind(r), 1, Int::plus); continue }
                for ((rid, b) in got) if (rid !in pairs) {
                    pairs[rid] = id
                    log("11 Bit %03X → %03X antwortet auf %s: %s %s".format(id, rid, req, shown(req, b), since()))
                }
                return
            }
        }
        probe(0x7DF, probes) // an alle
        val ids7 = (0x700..0x7FF).filter { it != 0x7DF && it !in busy }
        // Nur 700–7FF: dort senden Steuergeräte üblicherweise keine eigenen Botschaften
        for ((i, id) in ids7.withIndex()) { probe(id, probes); if (i % 16 == 0) progress(0.3f + 0.2f * i / ids7.size) }
        log("11 Bit, Anfragen ohne Antwort: " + kinds.entries.joinToString { "${it.key} ×${it.value}" })
        at("ATCAF1"); at("ATCRA"); at("ATST32")
        for ((rid, req) in pairs) {
            val q = if (req == 0x7DF) rid - 8 else req
            found += Ecu("11 Bit %03X".format(q), 0x1000 + q, {
                for (c in listOf("ATSP6", "ATCAF1", "ATH1", "ATR1", "ATAT0", "ATST32", "ATSH%03X".format(q), "ATCRA%03X".format(rid),
                    "ATFCSH%03X".format(q), "ATFCSD300000", "ATFCSM1")) quiet(c)
            }, { ObdParse.reply11(ask(it), rid) })
        }
    }

    /** Antwort fürs Protokoll; der Inhalt einer FIN-Anfrage wird nie gezeigt. */
    private fun shown(req: String, p: IntArray?): String = when {
        p == null || p.isEmpty() -> "(leer)"
        p[0] == 0x7F -> "NRC %02X".format(p.getOrElse(2) { 0 })
        req == "22F190" && p.size >= 3 && p[0] == 0x62 && p[1] == 0xF1 && p[2] == 0x90 -> "FIN vorhanden (ausgeblendet)"
        req == "22F190" -> "unklare Antwort " + ObdParse.hex(p.take(3).toIntArray())
        else -> ObdParse.show(p)
    }

    private suspend fun one(e: Ecu, req: String, km: Int, s: Stats): ObdParse.Ans? {
        s.asked++
        val a = ObdParse.answer(e.ask(req), ObdParse.bytes(req))
        when {
            a == null -> s.nrcs.merge("${req.take(2)}: keine Antwort", 1, Int::plus)
            !a.ok -> s.nrcs.merge("${req.take(2)}: NRC %02X".format(a.nrc ?: 0), 1, Int::plus)
            else -> {
                s.positive++
                // Enge Toleranz für 2-Byte-Werte (sonst Zufallstreffer), weiter für 3–4 Bytes (Stand evtl. älter)
                val m = ObdParse.kmMatches(a.data, km, tol = 300, tol2 = 3)
                log("${e.name} $req: ${ObdParse.show(a.data)}" + if (m.isNotEmpty()) "   ◀ passt: " + m.joinToString("; ") else "")
                if (m.isNotEmpty() && !ObdParse.hasVin(a.data)) { hits++; summary += "${e.name} $req: ${m.first()}" }
            }
        }
        return a
    }

    /** Dienst vorhanden? „Nicht unterstützt“ (NRC 11) oder keine Antwort = nein. */
    private fun usable(a: ObdParse.Ans?) = a != null && a.nrc != 0x11

    private fun sessionNote(e: Ecu, service: String, a: ObdParse.Ans?) {
        if (a?.nrc == 0x7F || a?.nrc == 0x80 || a?.nrc == 0x33)
            log("${e.name}: $service verlangt Werkstattsitzung/Freischaltung (NRC %02X) – wird bewusst nicht geöffnet".format(a.nrc))
    }

    /** Phase 3: Kennung, Fehlerspeicher mit Umgebungsdaten (enthalten oft den km-Stand beim Fehler), km-Kennungen. */
    private suspend fun identify(e: Ecu, km: Int) {
        log("— ${e.name}: Kennung und Fehlerspeicher ${since()} —")
        e.setup()
        val s = Stats()
        if (ObdParse.answer(e.ask("0100"), ObdParse.bytes("0100"))?.ok == true) { e.obd = true; log("${e.name}: beantwortet OBD") }
        for (did in 0xF180..0xF19F) if (did != 0xF190) one(e, "22%04X".format(did), km, s)?.let { if (did == 0xF18C && it.ok) e.serial = ObdParse.hex(it.data) }
        for (did in ODO_DIDS) one(e, "22%04X".format(did), km, s)
        val d = one(e, "1902FF", km, s)
        sessionNote(e, "19", d)
        if (d?.ok == true) {
            val list = ObdParse.dtcs(d.data)
            log("${e.name}: ${list.size} Fehlercodes" + if (list.isEmpty()) "" else ": " + list.joinToString { "%s (Status %02X)".format(ObdParse.dtcName(it.first), it.second) })
            for ((dtc, _) in list.take(8)) { one(e, "1904%06XFF".format(dtc), km, s); one(e, "1906%06XFF".format(dtc), km, s) }
        }
        log("${e.name}: ${s.asked} Anfragen, ${s.positive} mit Daten; ${s.text()} ${since()}")
    }

    /** Phase 4: lückenlos mithören, in Abschnitten zu 32 Kennungen (sonst läuft der Puffer über). */
    private suspend fun listen(km: Int) {
        log("— Phase 4: Mithören 000–3FF (nur Empfang) ${since()} —")
        at("ATSP6"); at("ATCSM1"); at("ATH1"); at("ATS0"); at("ATCAF0"); at("ATAL")
        val seen = sortedMapOf<Int, LinkedHashSet<String>>()
        val counts = mutableMapOf<Int, Int>()
        var full = 0
        for (base in 0x000 until 0x400 step 0x20) {
            quiet("ATCF%03X".format(base)); quiet("ATCM7E0")
            for (line in elm.monitor(4000)) {
                val t = line.replace(" ", "").uppercase()
                if ("BUFFER" in t) { full++; continue }
                if (t.length < 5 || !t.all { it in "0123456789ABCDEF" }) continue
                val id = t.substring(0, 3).toInt(16)
                counts.merge(id, 1, Int::plus)
                seen.getOrPut(id) { linkedSetOf() }.let { if (it.size < 100) it += t.substring(3) }
            }
            progress(0.55f + 0.08f * (base + 0x20) / 0x400)
        }
        at("ATCSM0"); at("ATCRA"); at("ATCAF1")
        log("Mithören 000–3FF: ${seen.size} Kennungen" + if (full > 0) " ($full× Puffer voll)" else "")
        for ((id, datas) in seen) {
            val m = datas.flatMap { d -> ObdParse.kmMatches(ObdParse.bytes(d), km, tol = 3).map { d to it } }
            log("%03X: %d Nachrichten, %d Varianten, z. B. %s".format(id, counts[id] ?: 0, datas.size, datas.take(4).joinToString(" / ")) +
                if (m.isNotEmpty()) "   ◀ passt: ${m.first().first} → ${m.first().second}" else "")
            if (m.isNotEmpty()) { hits++; summary += "Motorrad (mithören) %03X: %s".format(id, m.first().second) }
        }
    }

    /** K-Line (ISO 14230, schnelle Initialisierung). */
    private suspend fun kline(km: Int, found: MutableList<Ecu>) {
        log("— K-Line ${since()} —")
        at("ATSP5"); at("ATH1"); at("ATAT1"); at("ATST32")
        for ((i, a) in listOf(0x12, 0x11, 0x10, 0x13, 0x17, 0x18, 0x28, 0x29, 0x60, 0x61).withIndex()) {
            quiet("ATPC"); quiet("ATSH81%02XF1".format(a)); quiet("ATWM81%02XF13E".format(a))
            val r = ask("3E01", 8000)
            val p = ObdParse.kwpReply(r, a)
            log("K-Line %02X: %s".format(a, if (p != null) "antwortet: " + ObdParse.show(p) else r.replace("\r", " | ")))
            if (p != null) {
                val e = Ecu("K-Line %02X".format(a), 0x2000 + a, {}, { ObdParse.kwpReply(ask(it, 3000), a) })
                found += e
                identify(e, km)
            }
            progress(0.63f + 0.02f * (i + 1) / 10)
        }
        at("ATPC")
    }

    /** Phase 5: alle lesbaren Kennungen (KWP 1A/21, UDS 22 in Stichproben, volle Blöcke, wo etwas antwortet). */
    private suspend fun deep(e: Ecu, km: Int, idx: Int, n: Int) {
        if (e.key in doneBefore) { log("— ${e.name}: Tiefensuche übersprungen – schon früher vollständig ausgelesen —"); return }
        log("— ${e.name}: Tiefensuche${if (e.obd) " (Motorsteuerung)" else ""} ${since()} —")
        e.setup()
        val s = Stats()
        val k1 = one(e, "1A80", km, s)
        if (usable(k1)) for (id in 0x81..0x9F) if (id != 0x90) one(e, "1A%02X".format(id), km, s)
        sessionNote(e, "1A", k1)
        val k2 = one(e, "2101", km, s)
        if (usable(k2)) for (id in 0x00..0xFF) if (id != 0x01) one(e, "21%02X".format(id), km, s)
        sessionNote(e, "21", k2)
        val u = one(e, "22F187", km, s)
        sessionNote(e, "22", u)
        if (usable(u)) {
            for (did in 0xF100..0xF1FF) if (did !in 0xF180..0xF19F) one(e, "22%04X".format(did), km, s)
            val lows = listOf(0x00, 0x01, 0x02, 0x10, 0x20, 0x40, 0x80, 0xC0)
            val live = mutableListOf<Int>()
            for (hi in 0x00..0xFF) {
                if (hi == 0xF1) continue
                val before = s.positive
                for (lo in lows) one(e, "22%02X%02X".format(hi, lo), km, s)
                if (s.positive > before) live += hi
                if (hi % 16 == 0) progress(0.65f + 0.35f * (idx + hi / 512f) / n)
            }
            for (hi in live) for (lo in 0x00..0xFF) if (lo !in lows) one(e, "22%02X%02X".format(hi, lo), km, s)
        }
        log("${e.name}: ${s.asked} Anfragen, ${s.positive} mit Daten; ${s.text()} ${since()}")
        markDone(e.key)
        progress(0.65f + 0.35f * (idx + 1) / n)
    }

    private companion object {
        /** Kennungen, unter denen manche Hersteller den km-Stand führen (UDS 22). */
        /** Übliche Absenderadressen von Testgeräten außer F1 (ISO 15765 / J1939). */
        val TESTERS = listOf(0xF0, 0xF2, 0xF3, 0xF4, 0xF8, 0xF9, 0xFA, 0xFB)

        val ODO_DIDS = listOf(0xDD01, 0xDD00, 0xF4A6, 0x1700, 0xD107, 0x2203, 0xE101, 0x0295, 0xF15B, 0x200D)
    }
}
