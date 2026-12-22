package de.spritbuch.garage.export

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/** Microsoft Office: Word (.docx) und Excel (.xlsx). */
object Office {
    private const val XML = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>"""
    private const val DOC = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG = "http://schemas.openxmlformats.org/package/2006"
    const val WORD = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val EXCEL = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun Archive.common(main: String, type: String, overrides: String) {
        add("[Content_Types].xml", """$XML<Types xmlns="$PKG/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Default Extension="jpg" ContentType="image/jpeg"/><Override PartName="/$main" ContentType="$type.main+xml"/>$overrides</Types>""")
        add("_rels/.rels", """$XML<Relationships xmlns="$PKG/relationships"><Relationship Id="rId1" Type="$DOC/officeDocument" Target="$main"/></Relationships>""")
    }

    // ---------------- Word ----------------

    fun word(r: Report): ByteArray {
        val photo = Photo.load(r.photo)
        val body = StringBuilder()
        // Maße in Zwanzigstelpunkt; Seitenrand 2 cm
        val (pw, ph) = if (r.landscape) 16838 to 11906 else 11906 to 16838
        val usable = pw - 2 * 1134
        fun p(style: String, s: String, right: Boolean = false, before: String = "") {
            body.append("""<w:p><w:pPr><w:pStyle w:val="$style"/>${if (right) """<w:jc w:val="right"/>""" else ""}</w:pPr>$before<w:r>""")
            s.split("\n").forEachIndexed { i, line -> body.append(if (i > 0) "<w:br/>" else "").append("""<w:t xml:space="preserve">${xml(line)}</w:t>""") }
            body.append("</w:r></w:p>")
        }
        val image = photo?.let {
            val cy = (3.8 * 360000).toLong()
            val cx = (it.width(3.8).toDouble() * 360000).toLong()
            """<w:r><w:drawing><wp:anchor distT="0" distB="0" distL="114300" distR="0" simplePos="0" relativeHeight="1" behindDoc="0" locked="0" layoutInCell="1" allowOverlap="0"><wp:simplePos x="0" y="0"/><wp:positionH relativeFrom="margin"><wp:align>right</wp:align></wp:positionH><wp:positionV relativeFrom="paragraph"><wp:posOffset>0</wp:posOffset></wp:positionV><wp:extent cx="$cx" cy="$cy"/><wp:effectExtent l="0" t="0" r="0" b="0"/><wp:wrapSquare wrapText="left"/><wp:docPr id="1" name="Foto" descr="Foto des Fahrzeugs"/><wp:cNvGraphicFramePr/><a:graphic xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:pic xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"><pic:nvPicPr><pic:cNvPr id="1" name="foto.jpg"/><pic:cNvPicPr/></pic:nvPicPr><pic:blipFill><a:blip r:embed="rId2"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill><pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:anchor></w:drawing></w:r>"""
        }.orEmpty()
        p("Kopf", r.title.uppercase(), before = image)
        p("Title", r.subject)
        p("Info", r.info)
        // Der erste Abschnitt beginnt unter dem Foto
        if (photo != null) body.append("""<w:p><w:pPr><w:pStyle w:val="Info"/></w:pPr><w:r><w:br w:type="textWrapping" w:clear="all"/></w:r></w:p>""")
        r.sections.forEach { s ->
            if (r.sections.size > 1 || s.title != r.title) p("Heading1", s.title)
            s.blocks.forEach { b ->
                when (b) {
                    is Sub -> p("Heading2", b.text)
                    is Note -> p("Info", b.text)
                    is Pairs, is Table -> {
                        val cols = if (b is Table) b.printColumns.map { b.columns[it] } else listOf(Column("", 6f), Column("", 11f))
                        val sum = cols.sumOf { it.weight.toDouble() }
                        val widths = cols.map { (it.weight / sum * usable).toInt() }
                        val borders = if (b is Table) """<w:tblBorders><w:bottom w:val="single" w:sz="4" w:space="0" w:color="DAE0E8"/><w:insideH w:val="single" w:sz="4" w:space="0" w:color="DAE0E8"/></w:tblBorders>""" else ""
                        body.append("""<w:tbl><w:tblPr><w:tblW w:w="${widths.sum()}" w:type="dxa"/>$borders<w:tblLayout w:type="fixed"/><w:tblCellMar><w:left w:w="70" w:type="dxa"/><w:right w:w="120" w:type="dxa"/></w:tblCellMar></w:tblPr><w:tblGrid>${widths.joinToString("") { """<w:gridCol w:w="$it"/>""" }}</w:tblGrid>""")
                        fun row(cells: List<Triple<String, String, Boolean>>, style: String, head: Boolean = false) {
                            body.append("""<w:tr><w:trPr><w:cantSplit/>${if (head) "<w:tblHeader/>" else ""}</w:trPr>""")
                            cells.forEachIndexed { i, (main, sub, right) ->
                                body.append("""<w:tc><w:tcPr><w:tcW w:w="${widths[i]}" w:type="dxa"/>${if (head) """<w:shd w:val="clear" w:color="auto" w:fill="ECF1F7"/>""" else ""}</w:tcPr>""")
                                p(style, main, right)
                                if (sub.isNotBlank()) p("Klein", sub)
                                body.append("</w:tc>")
                            }
                            body.append("</w:tr>")
                        }
                        if (b is Table) {
                            row(cols.map { Triple(it.title, "", it.right) }, "ZelleFett", head = true)
                            fun print(cells: List<Cell>) = b.printColumns.map { Triple(r.text(cells[it]), (cells[it] as? Txt)?.sub.orEmpty(), b.columns[it].right) }
                            b.rows.forEach { row(print(it), "Zelle") }
                            b.total?.let { row(print(it), "ZelleFett") }
                        } else (b as Pairs).items.forEach { (k, v) -> row(listOf(Triple(k, "", false), Triple(v, "", false)), "Zelle") }
                        body.append("</w:tbl>")
                        p("Zelle", "")
                    }
                }
            }
        }
        val w = """xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="$DOC" xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing""""
        fun style(id: String, name: String, pPr: String, rPr: String) = """<w:style w:type="paragraph" w:styleId="$id"><w:name w:val="$name"/><w:basedOn w:val="Normal"/><w:qFormat/><w:pPr>$pPr</w:pPr><w:rPr>$rPr</w:rPr></w:style>"""
        val grey = """<w:color w:val="646C78"/>"""
        fun field(name: String) = """<w:r><w:fldChar w:fldCharType="begin"/></w:r><w:r><w:instrText xml:space="preserve"> $name </w:instrText></w:r><w:r><w:fldChar w:fldCharType="separate"/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType="end"/></w:r>"""
        return Archive().apply {
            val part = "application/vnd.openxmlformats-officedocument.wordprocessingml"
            common("word/document.xml", "$part.document", """<Override PartName="/word/styles.xml" ContentType="$part.styles+xml"/><Override PartName="/word/footer1.xml" ContentType="$part.footer+xml"/>""")
            add("word/_rels/document.xml.rels", """$XML<Relationships xmlns="$PKG/relationships"><Relationship Id="rId1" Type="$DOC/styles" Target="styles.xml"/>${if (photo != null) """<Relationship Id="rId2" Type="$DOC/image" Target="media/foto.jpg"/>""" else ""}<Relationship Id="rId3" Type="$DOC/footer" Target="footer1.xml"/></Relationships>""")
            if (photo != null) add("word/media/foto.jpg", photo.jpeg)
            add("word/styles.xml", """$XML<w:styles $w><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Arial" w:hAnsi="Arial" w:cs="Arial"/><w:color w:val="1C2028"/><w:sz w:val="20"/><w:lang w:val="de-DE"/></w:rPr></w:rPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>${
                style("Kopf", "Kopf", "", """<w:b/>$grey<w:sz w:val="18"/>""")}${
                style("Title", "Title", """<w:spacing w:before="80" w:after="40"/>""", """<w:b/><w:color w:val="122A47"/><w:sz w:val="44"/>""")}${
                style("Info", "Info", """<w:spacing w:after="120"/>""", grey)}${
                style("Heading1", "heading 1", """<w:keepNext/><w:spacing w:before="320" w:after="120"/><w:outlineLvl w:val="0"/>""", """<w:b/><w:color w:val="122A47"/><w:sz w:val="28"/>""")}${
                style("Heading2", "heading 2", """<w:keepNext/><w:spacing w:before="160" w:after="60"/><w:outlineLvl w:val="1"/>""", """<w:b/><w:sz w:val="22"/>""")}${
                style("Zelle", "Zelle", """<w:spacing w:before="30" w:after="30"/>""", """<w:sz w:val="18"/>""")}${
                style("ZelleFett", "Zelle fett", """<w:spacing w:before="30" w:after="30"/>""", """<w:b/><w:sz w:val="18"/>""")}${
                style("Klein", "Klein", """<w:spacing w:after="30"/>""", """$grey<w:sz w:val="16"/>""")
            }</w:styles>""")
            add("word/footer1.xml", """$XML<w:ftr $w><w:p><w:pPr><w:pStyle w:val="Klein"/><w:jc w:val="right"/></w:pPr><w:r><w:t xml:space="preserve">Seite </w:t></w:r>${field("PAGE")}<w:r><w:t xml:space="preserve"> von </w:t></w:r>${field("NUMPAGES")}</w:p></w:ftr>""")
            add("word/document.xml", """$XML<w:document $w><w:body>$body<w:sectPr><w:footerReference w:type="default" r:id="rId3"/><w:pgSz w:w="$pw" w:h="$ph"${if (r.landscape) """ w:orient="landscape"""" else ""}/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="567" w:footer="567" w:gutter="0"/></w:sectPr></w:body></w:document>""")
        }.finish()
    }

    // ---------------- Excel ----------------

    fun excel(r: Report): ByteArray {
        val main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        val formats = linkedMapOf<String, Int>()
        // Zellformate (Zahlenformat, Schrift, Füllung); 0 = ohne alles
        val styles = linkedMapOf(Triple(0, 0, 0) to 0)
        fun style(c: Cell, kind: SheetRow.Kind): Int {
            if (kind == SheetRow.Kind.HEAD) return styles.getOrPut(Triple(0, 2, 2)) { styles.size }
            val code = when (c) {
                is Num -> "#,##0" + (if (c.decimals > 0) "." + "0".repeat(c.decimals) else "") + if (c.unit.isEmpty()) "" else "\"\u00a0${c.unit.replace("\"", "")}\""
                is Moment -> if (c.time) "dd\\.mm\\.yyyy\\ hh:mm" else "dd\\.mm\\.yyyy"
                is Txt -> null
            }
            val format = if (code == null) 0 else formats.getOrPut(code) { 164 + formats.size }
            return styles.getOrPut(Triple(format, if (kind == SheetRow.Kind.BODY) 0 else 1, 0)) { styles.size }
        }
        fun ref(col: Int, row: Int): String { var n = col; var s = ""; do { s = 'A' + n % 26 + s; n = n / 26 - 1 } while (n >= 0); return s + (row + 1) }
        val names = sheetNames(r.sections)
        val sheets = r.sections.map { s ->
            val rows = sheetRows(s)
            val data = rows.withIndex().joinToString("") { (y, row) ->
                """<row r="${y + 1}">""" + row.cells.withIndex().joinToString("") { (x, c) ->
                    val at = """r="${ref(x, y)}" s="${style(c, row.kind)}""""
                    when {
                        c is Num && c.value != null -> "<c $at><v>${c.value.toBigDecimal().toPlainString()}</v></c>"
                        c is Moment && c.ms != null -> "<c $at><v>${serial(r.local(c.ms), c.time)}</v></c>"
                        c is Txt && c.text.isNotEmpty() -> """<c $at t="inlineStr"><is><t xml:space="preserve">${xml(c.text.take(32767))}</t></is></c>"""
                        else -> "<c $at/>"
                    }
                } + "</row>"
            }
            // Listen: Kopfzeile bleibt stehen und lässt sich filtern
            val table = s.blocks.firstOrNull() as? Table
            val view = if (table == null) "" else """<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews>"""
            val filter = if (table == null) "" else """<autoFilter ref="A1:${ref(table.columns.size - 1, table.rows.size)}"/>"""
            val cols = columnChars(r, rows).withIndex().joinToString("") { (i, n) -> """<col min="${i + 1}" max="${i + 1}" width="${n + 2}" customWidth="1"/>""" }
            """$XML<worksheet xmlns="$main">$view<cols>$cols</cols><sheetData>$data</sheetData>$filter</worksheet>"""
        }
        return Archive().apply {
            val part = "application/vnd.openxmlformats-officedocument.spreadsheetml"
            common("xl/workbook.xml", "$part.sheet", """<Override PartName="/xl/styles.xml" ContentType="$part.styles+xml"/>""" + sheets.indices.joinToString("") { """<Override PartName="/xl/worksheets/sheet${it + 1}.xml" ContentType="$part.worksheet+xml"/>""" })
            add("xl/workbook.xml", """$XML<workbook xmlns="$main" xmlns:r="$DOC"><sheets>${names.withIndex().joinToString("") { (i, n) -> """<sheet name="${xml(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }}</sheets></workbook>""")
            add("xl/_rels/workbook.xml.rels", """$XML<Relationships xmlns="$PKG/relationships">${sheets.indices.joinToString("") { """<Relationship Id="rId${it + 1}" Type="$DOC/worksheet" Target="worksheets/sheet${it + 1}.xml"/>""" }}<Relationship Id="rId${sheets.size + 1}" Type="$DOC/styles" Target="styles.xml"/></Relationships>""")
            sheets.forEachIndexed { i, s -> add("xl/worksheets/sheet${i + 1}.xml", s) }
            val fonts = listOf("", "<b/>", "<b/>").mapIndexed { i, b -> """<font>$b<sz val="10"/><color rgb="${if (i == 2) "FFFFFFFF" else "FF1C2028"}"/><name val="Arial"/></font>""" }.joinToString("")
            add("xl/styles.xml", """$XML<styleSheet xmlns="$main">${if (formats.isEmpty()) "" else """<numFmts count="${formats.size}">${formats.entries.joinToString("") { """<numFmt numFmtId="${it.value}" formatCode="${xml(it.key)}"/>""" }}</numFmts>"""}<fonts count="3">$fonts</fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF122A47"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="${styles.size}">${styles.keys.joinToString("") { (n, f, b) -> """<xf numFmtId="$n" fontId="$f" fillId="$b" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="top"/></xf>""" }}</cellXfs></styleSheet>""")
        }.finish()
    }

    /** Excel zählt Tage seit dem 30.12.1899. */
    private fun serial(t: LocalDateTime, time: Boolean): String {
        val zero = LocalDateTime.of(1899, 12, 30, 0, 0)
        val minutes = ChronoUnit.MINUTES.between(zero, if (time) t else t.toLocalDate().atStartOfDay())
        return if (time) (minutes / 1440.0).toBigDecimal().toPlainString() else (minutes / 1440).toString()
    }
}
