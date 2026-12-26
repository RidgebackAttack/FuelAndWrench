package de.spritbuch.garage.export

import java.awt.Color
import java.io.ByteArrayOutputStream
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject

/** PDF in A4: Kopf mit Foto, Abschnitte, Tabellen mit wiederholter Kopfzeile, Seitenzahlen. */
object Pdf {
    private const val MARGIN = 42f
    private const val LINE = 12.5f
    private val INK = Color(28, 32, 40)
    private val MUTED = Color(100, 108, 120)
    private val NAVY = Color(18, 42, 71)
    private val GOLD = Color(229, 161, 31)
    private val RULE = Color(218, 224, 232)
    private val HEAD = Color(236, 241, 247)

    fun write(r: Report): ByteArray = PDDocument().use { doc ->
        Writer(doc, r).run()
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }

    private class Font(doc: PDDocument, name: String) {
        val font: PDType0Font = Pdf::class.java.getResourceAsStream("/fonts/$name")!!.use { PDType0Font.load(doc, it) }
        private val known = HashMap<Int, Boolean>()

        /** Zeichen, die die Schrift nicht hat (z. B. Emojis), entfallen. */
        fun clean(s: String): String = buildString {
            s.replace('\t', ' ').codePoints().forEach { c ->
                val ch = String(Character.toChars(c))
                if (known.getOrPut(c) { runCatching { font.encode(ch) }.isSuccess }) append(ch)
            }
        }

        fun width(s: String, size: Float) = font.getStringWidth(s) / 1000 * size
    }

    private class Writer(private val doc: PDDocument, private val r: Report) {
        private val regular = Font(doc, "LiberationSans-Regular.ttf")
        private val bold = Font(doc, "LiberationSans-Bold.ttf")
        private val size = if (r.landscape) PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width) else PDRectangle.A4
        private val width = size.width - 2 * MARGIN
        private lateinit var out: PDPageContentStream
        private var open = false
        /** Abstand von oben. */
        private var y = 0f

        fun run() {
            newPage()
            header()
            r.sections.forEachIndexed { i, s ->
                // Ein einzelner Abschnitt, der so heißt wie die Datei, braucht keine eigene Überschrift
                if (r.sections.size > 1 || s.title != r.title) heading(s.title, if (i == 0) 6f else 20f) else y += 8f
                s.blocks.forEach(::block)
            }
            out.close()
            footers()
        }

        private fun newPage() {
            if (open) out.close()
            val page = PDPage(size)
            doc.addPage(page)
            out = PDPageContentStream(doc, page)
            open = true
            y = MARGIN
        }

        /** Neue Seite, wenn [h] nicht mehr passt; true = es wurde umgebrochen. */
        private fun need(h: Float): Boolean {
            if (y + h <= size.height - 46f) return false
            newPage()
            return true
        }

        private fun text(s: String, x: Float, base: Float, f: Font, pt: Float, color: Color) {
            if (s.isEmpty()) return
            out.beginText()
            out.setFont(f.font, pt)
            out.setNonStrokingColor(color)
            out.newLineAtOffset(x, size.height - base)
            out.showText(s)
            out.endText()
        }

        private fun rect(x: Float, top: Float, w: Float, h: Float, color: Color) {
            out.setNonStrokingColor(color)
            out.addRect(x, size.height - top - h, w, h)
            out.fill()
        }

        private fun header() {
            val image = r.photo?.let { f -> runCatching { PDImageXObject.createFromFileByContent(f, doc) }.getOrNull() }
            val pw = 176f
            val ph = 108f
            text(bold.clean(r.title.uppercase()), MARGIN, y + 9f, bold, 9f, MUTED)
            var base = y + 34f
            wrap(r.subject, bold, 22f, width - if (image == null) 0f else pw + 16f).forEach { text(it, MARGIN, base, bold, 22f, NAVY); base += 26f }
            wrap(r.info, regular, 9.5f, width - if (image == null) 0f else pw + 16f).forEach { text(it, MARGIN, base - 6f, regular, 9.5f, MUTED); base += LINE }
            if (image != null) {
                // Ausschnitt füllen, ohne zu verzerren
                val k = maxOf(pw / image.width, ph / image.height)
                val x = size.width - MARGIN - pw
                val bottom = size.height - y - ph
                out.saveGraphicsState()
                out.addRect(x, bottom, pw, ph)
                out.clip()
                out.drawImage(image, x + (pw - image.width * k) / 2, bottom + (ph - image.height * k) / 2, image.width * k, image.height * k)
                out.restoreGraphicsState()
                base = maxOf(base, y + ph + 12f)
            }
            y = base
            rect(MARGIN, y, width, 1.6f, GOLD)
            y += 12f
        }

        private fun heading(t: String, before: Float) {
            // Nie allein am Seitenende: Platz für Überschrift und Anfang des Abschnitts
            if (!need(before + 70f)) y += before
            text(bold.clean(t), MARGIN, y + 13f, bold, 13f, NAVY)
            y += 22f
        }

        private fun block(b: Block) {
            when (b) {
                is Sub -> {
                    need(40f)
                    text(bold.clean(b.text), MARGIN, y + 13f, bold, 10.5f, INK)
                    y += 19f
                }
                is Note -> wrap(b.text, regular, 9.5f, width).forEach { need(LINE); text(it, MARGIN, y + 11f, regular, 9.5f, MUTED); y += LINE }
                is Pairs -> b.items.forEach { (k, v) ->
                    val left = 170f
                    val keys = wrap(k, regular, 9.5f, left - 10f)
                    val values = wrap(v, regular, 9.5f, width - left)
                    val h = maxOf(keys.size, values.size) * LINE + 2f
                    need(h)
                    keys.forEachIndexed { i, s -> text(s, MARGIN, y + 10f + i * LINE, regular, 9.5f, MUTED) }
                    values.forEachIndexed { i, s -> text(s, MARGIN + left, y + 10f + i * LINE, regular, 9.5f, INK) }
                    y += h
                }
                is Table -> table(b)
            }
            if (b !is Sub) y += 6f
        }

        private fun table(t: Table) {
            val cols = t.printColumns
            val sum = cols.sumOf { t.columns[it].weight.toDouble() }.toFloat()
            val widths = cols.map { t.columns[it].weight / sum * width }

            fun row(cells: List<Pair<String, String>>, f: Font, fill: Color?, repeatHead: Boolean) {
                val lines = cells.mapIndexed { i, (main, sub) ->
                    wrap(main, f, 9f, widths[i] - 10f).map { it to false } + if (sub.isBlank()) emptyList() else wrap(sub, regular, 8f, widths[i] - 8f).map { it to true }
                }
                // Übergroße Notizen werden auf eine Seite begrenzt, statt endlos umzubrechen
                val count = lines.maxOf { it.size }.coerceIn(1, ((size.height - 2 * MARGIN - 60f) / LINE).toInt())
                val h = count * LINE + 5f
                if (need(h) && repeatHead) row(cols.map { t.columns[it].title to "" }, bold, HEAD, false)
                if (fill != null) rect(MARGIN, y, width, h, fill)
                var x = MARGIN
                lines.forEachIndexed { i, list ->
                    list.take(count).forEachIndexed { j, (s, sub) ->
                        val pt = if (sub) 8f else 9f
                        val font = if (sub) regular else f
                        val tx = if (t.columns[cols[i]].right) x + widths[i] - 8f - font.width(s, pt) else x + 4f
                        text(s, tx, y + 11f + j * LINE, font, pt, if (sub) MUTED else INK)
                    }
                    x += widths[i]
                }
                y += h
                rect(MARGIN, y - .5f, width, .5f, RULE)
            }

            fun print(cells: List<Cell>) = cols.map { i -> r.text(cells[i]) to ((cells[i] as? Txt)?.sub.orEmpty()) }
            need(3 * LINE + 15f)
            row(cols.map { t.columns[it].title to "" }, bold, HEAD, false)
            t.rows.forEach { row(print(it), regular, null, true) }
            t.total?.let { row(print(it), bold, null, true) }
        }

        private fun footers() {
            val n = doc.numberOfPages
            for (i in 0 until n) PDPageContentStream(doc, doc.getPage(i), PDPageContentStream.AppendMode.APPEND, true, true).use {
                out = it
                text(regular.clean("Fuel & Wrench · ${r.title} · ${r.subject}"), MARGIN, size.height - 24f, regular, 8f, MUTED)
                val s = "Seite ${i + 1} von $n"
                text(s, size.width - MARGIN - regular.width(s, 8f), size.height - 24f, regular, 8f, MUTED)
            }
        }

        private fun wrap(raw: String, f: Font, pt: Float, max: Float): List<String> = raw.split('\n').flatMap { para ->
            val lines = mutableListOf<String>()
            var line = ""
            f.clean(para).split(' ').forEach { word ->
                var w = word
                val joined = if (line.isEmpty()) w else "$line $w"
                if (f.width(joined, pt) <= max) { line = joined; return@forEach }
                if (line.isNotEmpty()) lines += line
                // Ein Wort, das allein zu breit ist, wird getrennt
                while (f.width(w, pt) > max && w.length > 1) {
                    var n = w.length - 1
                    while (n > 1 && f.width(w.take(n), pt) > max) n--
                    lines += w.take(n)
                    w = w.drop(n)
                }
                line = w
            }
            lines + line
        }
    }
}
