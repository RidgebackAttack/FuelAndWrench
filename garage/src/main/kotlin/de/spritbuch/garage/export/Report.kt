package de.spritbuch.garage.export

import java.io.File
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Inhalt eines Exports, unabhängig vom Dateiformat. Was hineinkommt, bestimmt Reports.kt;
// PDF, OpenDocument, Word, Excel und CSV setzen dasselbe Modell jeweils auf ihre Art.

class Report(
    /** Art des Exports, z. B. „Betankungen“. */
    val title: String,
    /** Fahrzeug oder „Alle Fahrzeuge“. */
    val subject: String,
    /** Zeile unter dem Namen: Kennzeichen, Zeitraum, Erstellungsdatum. */
    val info: String,
    val sections: List<Section>,
    val zone: ZoneId,
    val photo: File? = null,
) {
    /** Viele Spalten brauchen Querformat. */
    val landscape: Boolean get() = sections.any { s -> s.blocks.any { it is Table && it.printColumns.size > 6 } }

    fun text(c: Cell): String = when (c) {
        is Txt -> c.text
        is Num -> c.value?.let { number(it, c.decimals) + if (c.unit.isEmpty()) "" else "\u00a0" + c.unit }.orEmpty()
        is Moment -> c.ms?.let { local(it).format(if (c.time) DATE_TIME else DATE) }.orEmpty()
    }

    fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")
        private val DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")

        fun number(x: Double, decimals: Int, grouping: Boolean = true): String =
            DecimalFormat(if (grouping) "#,##0" else "0", DecimalFormatSymbols(Locale.GERMANY)).apply {
                minimumFractionDigits = decimals
                maximumFractionDigits = decimals
                roundingMode = java.math.RoundingMode.HALF_UP
            }.format(x)
    }
}

/** Abschnitt mit Überschrift; in Tabellenformaten ein eigenes Blatt, bei CSV eine eigene Datei. */
class Section(val title: String, val blocks: List<Block>)

sealed interface Block
class Sub(val text: String) : Block
class Pairs(val items: List<Pair<String, String>>) : Block
class Note(val text: String) : Block
class Table(val columns: List<Column>, val rows: List<List<Cell>>, val total: List<Cell>? = null) : Block {
    /** Spalten der Druckformate; Einzelheiten stehen dort als zweite Zeile in der Zelle oder entfallen. */
    val printColumns: List<Int> get() = columns.indices.filter { !columns[it].detail }
}

/** [weight] = Breite im Verhältnis zu den anderen; [detail] = nur in Tabellenformaten eine eigene Spalte. */
class Column(val title: String, val weight: Float = 1f, val right: Boolean = false, val detail: Boolean = false)

sealed interface Cell
/** [sub]: zweite, kleinere Zeile in den Druckformaten. */
data class Txt(val text: String, val sub: String = "") : Cell
data class Num(val value: Double?, val decimals: Int = 0, val unit: String = "") : Cell
data class Moment(val ms: Long?, val time: Boolean = false) : Cell
