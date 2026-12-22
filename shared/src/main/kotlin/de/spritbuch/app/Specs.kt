package de.spritbuch.app

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// Fahrzeug-Steckbrief: Felder, Reihenfolge und Abschnitte – gemeinsam für App und Garage.
// Die Bezeichnungen der Felder stehen in tools/i18n/strings.tsv unter „spec_<Schlüssel>“.

/** Ein Feld im Fahrzeug-Steckbrief: vordefinierter Schlüssel ([Specs.keys]) oder eigenes Feld mit [label]. */
@Serializable
data class SpecField(val k: String, val v: String, val label: String = "") {
    /** Abschnitts-Überschrift ([v] = Titel) oder einfache Trennlinie. */
    val isSection get() = k == Specs.SECTION
    val isLine get() = k == Specs.LINE
    val isSeparator get() = isSection || isLine
    /** Zwischenüberschrift innerhalb eines Abschnitts (Unterbündel, z. B. „Öl“ im „Hinterachsdifferential“). */
    val isSub get() = k == Specs.SUB
}

/** Fahrzeug-Steckbrief: Ölsorte, Reifendruck, Teilenummern, FIN … – griffbereit und per Antippen kopierbar. */
object Specs {
    const val CUSTOM = "custom"
    /** Abschnitt mit Überschrift: alle folgenden Einträge bis zur nächsten Linie bzw. zum nächsten Abschnitt gehören dazu. */
    const val SECTION = "#section"
    /** Trennlinie ohne Überschrift (Wert ist ein Platzhalter, weil leere Felder nicht gespeichert werden). */
    const val LINE = "#line"
    /** Unterbündel: Zwischenüberschrift innerhalb eines Abschnitts; trennt keine Karten. */
    const val SUB = "#sub"
    private val json = Json { ignoreUnknownKeys = true }

    private val common = listOf(
        "vin", "hsn", "tsn", "engine_code", "oil_spec", "oil_capacity", "oil_filter", "air_filter", "spark_plugs",
        "tire_size_front", "tire_size_rear", "tire_pressure_front", "tire_pressure_rear",
    )
    private val car = common + listOf("cabin_filter", "brake_fluid", "coolant", "battery", "wipers")
    private val motorcycle = common + listOf(
        "chain", "sprockets", "chain_slack", "brake_pads_front", "brake_pads_rear", "fork_oil", "brake_fluid", "coolant", "battery",
    )

    /** Vordefinierte Felder passend zur Fahrzeugart (Motorrad mit Kette, Ritzel, Gabelöl …). */
    fun keys(vehicleType: String): List<String> = if (vehicleType == "Motorrad") motorcycle else car

    fun parse(s: String): List<SpecField> =
        if (s.isBlank()) emptyList() else runCatching { json.decodeFromString<List<SpecField>>(s) }.getOrDefault(emptyList())

    /** Markiert eine selbst festgelegte Reihenfolge (ältere Stände werden nach der Standardreihenfolge sortiert). */
    private const val ORDERED = "#order"

    /** Speichert in der Reihenfolge der Liste – so erscheinen die Felder auch in der Übersicht. */
    fun encode(l: List<SpecField>): String = l.filter { it.v.isNotBlank() && it.k != ORDERED }
        .let { if (it.isEmpty()) "" else json.encodeToString(listOf(SpecField(ORDERED, "1")) + it) }

    /** Standardreihenfolge: vordefinierte Felder der Fahrzeugart, dann die übrigen, dann eigene. */
    fun defaultOrder(v: Vehicle, fields: List<SpecField>): List<SpecField> {
        val order = keys(v.vehicleType) + (car + motorcycle).distinct()
        return fields.filter { it.k != CUSTOM }.sortedBy { order.indexOf(it.k).let { i -> if (i < 0) Int.MAX_VALUE else i } } +
            fields.filter { it.k == CUSTOM }
    }

    /** Ausgefüllte Felder in der gespeicherten Reihenfolge (frei verschiebbar). */
    fun of(v: Vehicle): List<SpecField> {
        val raw = parse(v.specs)
        val all = raw.filter { it.v.isNotBlank() && it.k != ORDERED }
        return if (raw.any { it.k == ORDERED }) all else defaultOrder(v, all)
    }

    fun value(v: Vehicle, key: String): String? = parse(v.specs).firstOrNull { it.k == key }?.v?.takeIf { it.isNotBlank() }
}

/** Ein Abschnitt des Steckbriefs: Überschrift (oder keine, nach einer Linie) und seine Einträge. */
data class SpecGroup(val title: String?, val fields: List<SpecField>)

object SpecGroups {
    /** Teilt an Überschriften und Linien; leere Gruppen ohne Überschrift entfallen. */
    fun of(fields: List<SpecField>): List<SpecGroup> {
        val out = mutableListOf<SpecGroup>()
        var title: String? = null
        var cur = mutableListOf<SpecField>()
        fun flush() { if (title != null || cur.isNotEmpty()) out += SpecGroup(title, cur); cur = mutableListOf() }
        for (f in fields) when {
            f.isSection -> { flush(); title = f.v.ifBlank { null } }
            f.isLine -> { flush(); title = null }
            else -> cur += f
        }
        flush()
        return out
    }

    /** Art des Abschnitts anhand der Überschrift (de/en/da), für das Symbol. */
    fun kind(title: String): String {
        val t = title.lowercase()
        fun has(vararg w: String) = w.any { it in t }
        return when {
            has("reifen", "rad", "räder", "felge", "tire", "tyre", "wheel", "rim", "dæk", "hjul", "fælg") -> "tire"
            has("öl", "oel", "oil", "olie", "flüssig", "fluid", "væske", "kühl", "cool", "køle") -> "fluid"
            has("brems", "brake") -> "brake"
            has("batter", "akku", "elektr", "electr", "strom", "strøm", "lade", "charg") -> "electric"
            has("licht", "lampe", "leucht", "light", "lamp", "bulb", "lys", "pære") -> "light"
            has("filter", "luft", "klima", "air", "klima", "kabine", "cabin") -> "air"
            has("maß", "mass", "abmess", "gewicht", "dimension", "weight", "size", "mål", "vægt") -> "measure"
            has("papier", "dokument", "zulassung", "schein", "versicher", "document", "paper", "registr", "insur", "papir", "forsikr") -> "doc"
            has(
                "motor", "engine", "getriebe", "gear", "antrieb", "drive", "gearkasse", "kupplung", "clutch", "kobling",
                "differential", "achsgetriebe", "verteiler", "transfer",
            ) -> "engine"
            has("werkzeug", "tool", "ersatz", "spare", "værktøj", "reserve") -> "tool"
            else -> "other"
        }
    }
}
