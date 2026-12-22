package de.spritbuch.garage.export

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** ZIP im Speicher – Hülle von OpenDocument und Office-Dateien. */
class Archive {
    private val bytes = ByteArrayOutputStream()
    private val zip = ZipOutputStream(bytes)

    fun add(name: String, content: String) = add(name, content.toByteArray())

    fun add(name: String, content: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }

    /** Unkomprimiert, wie OpenDocument es für „mimetype“ am Anfang verlangt. */
    fun addStored(name: String, content: String) {
        val b = content.toByteArray()
        zip.putNextEntry(ZipEntry(name).apply { method = ZipEntry.STORED; size = b.size.toLong(); crc = CRC32().apply { update(b) }.value })
        zip.write(b)
        zip.closeEntry()
    }

    fun finish(): ByteArray { zip.close(); return bytes.toByteArray() }
}

/** Text für XML; Steuerzeichen, die XML nicht erlaubt, entfallen. */
fun xml(s: String): String = buildString {
    s.forEach {
        when {
            it == '&' -> append("&amp;")
            it == '<' -> append("&lt;")
            it == '>' -> append("&gt;")
            it == '"' -> append("&quot;")
            it < ' ' && it != '\n' && it != '\t' -> Unit
            it == '\uFFFE' || it == '\uFFFF' -> Unit
            else -> append(it)
        }
    }
}

/** Name eines Tabellenblatts: höchstens 31 Zeichen, ohne verbotene, je Datei nur einmal. */
fun sheetNames(sections: List<Section>): List<String> {
    val used = mutableSetOf<String>()
    return sections.map { s ->
        val base = s.title.replace(Regex("""[\[\]:*?/\\']"""), " ").trim().ifEmpty { "Blatt" }.take(31).trim()
        generateSequence(1) { it + 1 }.map { if (it == 1) base else base.take(27) + " ($it)" }.first { used.add(it.lowercase()) }
    }
}

/** Zeile eines Tabellenblatts. */
class SheetRow(val cells: List<Cell>, val kind: Kind) { enum class Kind { HEAD, BODY, TOTAL, TITLE } }

/** Ein Abschnitt als Zeilen eines Blatts; Tabellen mit allen Spalten, auch den Einzelheiten. */
fun sheetRows(s: Section): List<SheetRow> = s.blocks.flatMap { b ->
    when (b) {
        is Sub -> listOf(SheetRow(listOf(Txt(b.text)), SheetRow.Kind.TITLE))
        is Note -> listOf(SheetRow(emptyList(), SheetRow.Kind.BODY), SheetRow(listOf(Txt(b.text)), SheetRow.Kind.BODY))
        is Pairs -> b.items.map { (k, v) -> SheetRow(listOf(Txt(k), Txt(v)), SheetRow.Kind.BODY) }
        is Table -> listOf(SheetRow(b.columns.map { Txt(it.title) }, SheetRow.Kind.HEAD)) +
            b.rows.map { SheetRow(it, SheetRow.Kind.BODY) } + listOfNotNull(b.total?.let { SheetRow(it, SheetRow.Kind.TOTAL) })
    }
}

/** Spaltenbreiten in Zeichen, nach dem längsten Inhalt. Überschriften und Hinweise dürfen überstehen. */
fun columnChars(r: Report, rows: List<SheetRow>): List<Int> {
    val table = rows.filter { it.cells.size > 1 }
    return List(table.maxOfOrNull { it.cells.size } ?: 1) { i ->
        (table.maxOfOrNull { row -> row.cells.getOrNull(i)?.let { r.text(it).lines().maxOf(String::length) } ?: 0 } ?: 40).coerceIn(8, 60) + 2
    }
}
