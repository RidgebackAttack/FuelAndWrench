package de.spritbuch.app

/** Profiltiefe je Position: alt (ausgebaut/vorher) und neu (eingebaut/nachher), in mm. */
data class Tread(val old: Double?, val new: Double?)

object TreadCodec {
    fun parse(s: String): Map<String, Tread> = s.split(";").mapNotNull { part ->
        val p = part.split(":")
        if (p.size < 3 || p[0].isBlank()) null
        else p[0] to Tread(p[1].toDoubleOrNull(), p[2].toDoubleOrNull())
    }.toMap()

    fun encode(m: Map<String, Tread>): String = m.filterValues { it.old != null || it.new != null }
        .entries.joinToString(";") { (k, t) -> "$k:${t.old ?: ""}:${t.new ?: ""}" }
}

/** Woher ein Profilwert stammt. */
enum class TreadKind { MOUNTED, STORED, MEASURED, NEW, MOVED }

/** Quelle eines Profilwerts: Zeitpunkt und Art des Eintrags. */
data class TreadSource(val ts: Long, val kind: TreadKind)

data class SetTread(
    val entry: ServiceEntry,
    val values: Map<String, Double>,
    val stored: Boolean,
    val sources: Map<String, TreadSource> = emptyMap(),
)

/** Letzte bekannte Profiltiefe eines Radsatzes (beim Einlagern gemessen oder beim Montieren). */
fun lastTreadOf(set: TireSet, tireHistory: List<ServiceEntry>): SetTread? {
    // War der Satz vor dem Eintrag schon montiert? Dann ist ein Eintrag mit Profil eine Messung, kein Montieren.
    val wasMounted = mutableMapOf<String, Boolean>()
    var on: String? = null
    for (e in tireHistory.sortedBy { it.timestamp }) {
        wasMounted[e.id] = on == set.id
        if (e.tireSetId.isNotBlank() || e.removedTireSetId.isNotBlank()) on = e.tireSetId.ifBlank { null }
    }
    // Je Position der jüngste Wert – so bleibt nach dem Erneuern einer Achse das Profil der anderen erhalten
    val merged = mutableMapOf<String, Double>()
    val sources = mutableMapOf<String, TreadSource>()
    var first: Pair<ServiceEntry, Boolean>? = null
    for (s in tireHistory.sortedByDescending { it.timestamp }) {
        val t = TreadCodec.parse(s.treadDepth)
        val parts = buildList {
            if (s.removedTireSetId == set.id) add(true to t.mapNotNull { (k, v) -> v.old?.let { k to it } }.toMap())
            if (s.tireSetId == set.id || s.renewedSetId == set.id) add(false to t.mapNotNull { (k, v) -> v.new?.let { k to it } }.toMap())
        }
        for ((stored, m) in parts) {
            if (m.isEmpty()) continue
            if (first == null) first = s to stored
            val renewedHere = s.renewedAxleList()
            fun kindOf(pos: String) = when {
                stored -> TreadKind.STORED
                s.renewedSetId == set.id && TireMileage.axleOf(pos) !in renewedHere &&
                    renewedHere.any { it == AXLE_SWAP || it.contains(">") } -> TreadKind.MOVED
                s.renewedSetId == set.id && renewedHere.isNotEmpty() -> TreadKind.NEW
                s.renewedSetId == set.id -> TreadKind.MEASURED
                wasMounted[s.id] == true -> TreadKind.MEASURED
                else -> TreadKind.MOUNTED
            }
            m.forEach { (k, mm) -> if (merged.putIfAbsent(k, mm) == null) sources[k] = TreadSource(s.timestamp, kindOf(k)) }
        }
    }
    val (entry, stored) = first ?: return null
    val order = listOf("VL", "VR", "HL", "HR", "V", "H")
    return SetTread(entry, merged.toSortedMap(compareBy { order.indexOf(it).let { i -> if (i < 0) 99 else i } }), stored, sources)
}

/** Zurzeit montierter Radsatz nach dem letzten Radwechsel; null, wenn keiner bekannt ist oder nur abmontiert wurde. */
fun mountedSetId(services: List<ServiceEntry>): String? =
    services.filter { !it.deleted && (it.tireSetId.isNotBlank() || it.removedTireSetId.isNotBlank()) }
        .maxByOrNull { it.timestamp }?.tireSetId?.ifBlank { null }

/** Seit wann der Satz montiert ist (letzter Wechsel auf diesen Satz), sonst null. */
fun mountedSinceOf(set: TireSet, tireHistory: List<ServiceEntry>): Long? {
    var on: String? = null
    var since: Long? = null
    for (e in tireHistory.sortedBy { it.timestamp }) {
        if (e.tireSetId.isBlank() && e.removedTireSetId.isBlank()) continue
        val next = e.tireSetId.ifBlank { null }
        if (next == set.id && on != set.id) since = e.timestamp
        on = next
    }
    return if (on == set.id) since else null
}

/** Vorne mindestens 0,5 mm mehr Profil als hinten? Dann gehören die besseren Reifen nach hinten (nur Autos). */
fun betterTiresFront(tread: SetTread?): Boolean {
    val v = tread?.values ?: return false
    val front = listOfNotNull(v["VL"], v["VR"])
    val rear = listOfNotNull(v["HL"], v["HR"])
    return front.isNotEmpty() && rear.isNotEmpty() && front.average() - rear.average() >= 0.5
}

/** Reifenalter aus der DOT-Nummer: ab 6 Jahren Hinweis, ab 8 Jahren Warnung. */
object TireAge {
    const val WARN_YEARS = 6.0
    const val OLD_YEARS = 8.0

    /** „WWJJ“ (die letzten 4 Ziffern der DOT-Nummer) → Montag der Herstellungswoche, sonst null. */
    fun produced(dot: String, now: Long = now()): Long? {
        val d = dot.filter { it.isDigit() }
        if (d.length != 4) return null
        val week = d.take(2).toInt()
        val year = 2000 + d.drop(2).toInt()
        if (week !in 1..53) return null
        val cal = java.util.Calendar.getInstance().apply {
            clear()
            firstDayOfWeek = java.util.Calendar.MONDAY
            minimalDaysInFirstWeek = 4
            set(java.util.Calendar.YEAR, year)
            set(java.util.Calendar.WEEK_OF_YEAR, week)
            set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY)
        }
        return cal.timeInMillis.takeIf { it <= now }
    }

    fun years(dot: String, now: Long = now()): Double? =
        produced(dot, now)?.let { (now - it) / (365.25 * 24 * 3600 * 1000) }

    fun level(years: Double): Int = when {
        years >= OLD_YEARS -> 2
        years >= WARN_YEARS -> 1
        else -> 0
    }

    /** Höchstes Alter eines Satzes (vorne/hinten) oder null ohne gültige DOT. */
    fun max(set: TireSet, now: Long = now()): Double? = listOfNotNull(years(set.dotFront, now), years(set.dotRear, now)).maxOrNull()

}
