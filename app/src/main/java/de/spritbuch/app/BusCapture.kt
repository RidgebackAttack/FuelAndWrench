package de.spritbuch.app

/** Mitgehörte 11-Bit-Rahmen (Adapter mit Kopfzeilen, ohne Formatierung): je Kennung Anzahl und bis zu 100 Inhalte. */
class BusCapture {
    private val counts = sortedMapOf<Int, Int>()
    private val datas = mutableMapOf<Int, LinkedHashSet<String>>()
    var overflows = 0
        private set
    val ids: Set<Int> get() = counts.keys

    /** Zeilen aus ATMA übernehmen; gibt die Zahl der Rahmen zurück. */
    fun add(lines: List<String>): Int {
        var n = 0
        for (line in lines) {
            val t = line.replace(" ", "").uppercase()
            if ("BUFFER" in t) { overflows++; continue }
            if (t.length < 5 || !t.all { it in "0123456789ABCDEF" }) continue
            val id = t.substring(0, 3).toInt(16)
            counts.merge(id, 1, Int::plus)
            datas.getOrPut(id) { linkedSetOf() }.let { if (it.size < 100) it += t.substring(3) }
            n++
        }
        return n
    }

    /** Je Kennung eine Protokollzeile mit Beispielen; gibt die Treffer beim km-Stand zurück („ID: Deutung“). */
    fun report(km: Int, log: (String) -> Unit): List<String> {
        val hits = mutableListOf<String>()
        for ((id, n) in counts) {
            val d = datas[id].orEmpty()
            val m = d.flatMap { x -> ObdParse.kmMatches(ObdParse.bytes(x), km, tol = 3).map { x to it } }
            log("%03X: %d Nachrichten, %d Varianten, z. B. %s".format(id, n, d.size, d.take(4).joinToString(" / ")) +
                if (m.isNotEmpty()) "   ◀ passt: ${m.first().first} → ${m.first().second}" else "")
            if (m.isNotEmpty()) hits += "%03X: %s".format(id, m.first().second)
        }
        return hits
    }
}

/**
 * Was die Steuergeräte-Suche je Fahrzeug auf dem Gerät behält: vollständig gelesene Steuergeräte (Tiefensuche entfällt)
 * und belegte 11-Bit-Kennungen (an die nie eine Anfrage geht – auch wenn sie in einem Lauf zufällig nicht auftauchen).
 */
class SearchMemory(
    val deepDone: Set<String> = emptySet(),
    val busy: Set<Int> = emptySet(),
    val markDeep: (String) -> Unit = {},
    val addBusy: (Set<Int>) -> Unit = {},
)
