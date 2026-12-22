package de.spritbuch.garage.export

import java.time.format.DateTimeFormatter

/** OpenDocument: Text (.odt) für LibreOffice Writer, Tabelle (.ods) für LibreOffice Calc. */
object OpenDocument {
    private const val NS = """xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0" xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" xmlns:draw="urn:oasis:names:tc:opendocument:xmlns:drawing:1.0" xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0" xmlns:svg="urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0" xmlns:xlink="http://www.w3.org/1999/xlink" xmlns:number="urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:meta="urn:oasis:names:tc:opendocument:xmlns:meta:1.0" office:version="1.3""""
    private const val XML = """<?xml version="1.0" encoding="UTF-8"?>"""
    const val TEXT = "application/vnd.oasis.opendocument.text"
    const val SHEET = "application/vnd.oasis.opendocument.spreadsheet"

    private fun pack(mime: String, r: Report, styles: String, content: String, image: ByteArray? = null) = Archive().apply {
        addStored("mimetype", mime)
        add("META-INF/manifest.xml", """$XML<manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" manifest:version="1.3"><manifest:file-entry manifest:full-path="/" manifest:version="1.3" manifest:media-type="$mime"/><manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/><manifest:file-entry manifest:full-path="styles.xml" manifest:media-type="text/xml"/><manifest:file-entry manifest:full-path="meta.xml" manifest:media-type="text/xml"/>${if (image != null) """<manifest:file-entry manifest:full-path="Pictures/foto.jpg" manifest:media-type="image/jpeg"/>""" else ""}</manifest:manifest>""")
        add("meta.xml", """$XML<office:document-meta $NS><office:meta><meta:generator>Fuel &amp; Wrench Garage</meta:generator><dc:title>${xml(r.title + " – " + r.subject)}</dc:title><dc:language>de-DE</dc:language></office:meta></office:document-meta>""")
        add("styles.xml", styles)
        add("content.xml", content)
        if (image != null) add("Pictures/foto.jpg", image)
    }.finish()

    // ---------------- Text ----------------

    fun text(r: Report): ByteArray {
        val photo = Photo.load(r.photo)
        val usable = if (r.landscape) 25.7 else 17.0
        val auto = StringBuilder()
        val body = StringBuilder()
        fun p(style: String, s: String, tag: String = "text:p", attr: String = "") {
            body.append("<$tag text:style-name=\"$style\"$attr>").append(xml(s).replace("\n", "<text:line-break/>")).append("</$tag>")
        }
        fun head() { p("Kopf", r.title.uppercase()); p("Titel", r.subject); p("Info", r.info) }
        if (photo == null) head() else {
            // Text links, Foto rechts – ein frei schwebendes Bild würde über die erste Tabelle ragen
            val w = photo.width(3.8).toDouble() + .1
            fun column(name: String, width: Double) = """<style:style style:name="$name" style:family="table-column"><style:table-column-properties style:column-width="${"%.2f".format(java.util.Locale.ROOT, width)}cm"/></style:style>"""
            auto.append("""<style:style style:name="Briefkopf" style:family="table"><style:table-properties style:width="${usable}cm" table:align="left" fo:margin-bottom="0.4cm"/></style:style>""")
                .append(column("Briefkopf.0", usable - w)).append(column("Briefkopf.1", w))
            body.append("""<table:table table:name="Briefkopf" table:style-name="Briefkopf"><table:table-column table:style-name="Briefkopf.0"/><table:table-column table:style-name="Briefkopf.1"/><table:table-row><table:table-cell table:style-name="ZelleFrei">""")
            head()
            body.append("""</table:table-cell><table:table-cell table:style-name="ZelleBild"><text:p text:style-name="ZellentextRechts"><draw:frame draw:name="Foto" text:anchor-type="as-char" svg:width="${photo.width(3.8)}cm" svg:height="3.8cm"><draw:image xlink:href="Pictures/foto.jpg" xlink:type="simple" xlink:show="embed" xlink:actuate="onLoad"/></draw:frame></text:p></table:table-cell></table:table-row></table:table>""")
        }
        var tables = 0
        r.sections.forEach { s ->
            if (r.sections.size > 1 || s.title != r.title) p("Heading_20_1", s.title, "text:h", " text:outline-level=\"1\"")
            s.blocks.forEach { b ->
                when (b) {
                    is Sub -> p("Heading_20_2", b.text, "text:h", " text:outline-level=\"2\"")
                    is Note -> p("Hinweis", b.text)
                    is Pairs, is Table -> {
                        val name = "Tabelle${++tables}"
                        val cols = if (b is Table) b.printColumns.map { b.columns[it] } else listOf(Column("", 6f), Column("", 11f))
                        val sum = cols.sumOf { it.weight.toDouble() }
                        auto.append("""<style:style style:name="$name" style:family="table"><style:table-properties style:width="${usable}cm" table:align="left"/></style:style>""")
                        cols.forEachIndexed { i, c -> auto.append("""<style:style style:name="$name.$i" style:family="table-column"><style:table-column-properties style:column-width="${"%.3f".format(java.util.Locale.ROOT, c.weight / sum * usable)}cm"/></style:style>""") }
                        body.append("""<table:table table:name="$name" table:style-name="$name">""")
                        cols.indices.forEach { body.append("""<table:table-column table:style-name="$name.$it"/>""") }
                        fun row(cell: String, cells: List<Triple<String, String, Boolean>>, style: String) {
                            body.append("""<table:table-row table:style-name="Zeile">""")
                            cells.forEach { (main, sub, right) ->
                                body.append("""<table:table-cell table:style-name="$cell" office:value-type="string">""")
                                p(style + if (right) "Rechts" else "", main)
                                if (sub.isNotBlank()) p("Klein", sub)
                                body.append("</table:table-cell>")
                            }
                            body.append("</table:table-row>")
                        }
                        if (b is Table) {
                            body.append("<table:table-header-rows>")
                            row("ZelleKopf", cols.map { Triple(it.title, "", it.right) }, "Fett")
                            body.append("</table:table-header-rows>")
                            fun print(cells: List<Cell>) = b.printColumns.map { Triple(r.text(cells[it]), (cells[it] as? Txt)?.sub.orEmpty(), b.columns[it].right) }
                            b.rows.forEach { row("Zelle", print(it), "Zellentext") }
                            b.total?.let { row("Zelle", print(it), "Fett") }
                        } else (b as Pairs).items.forEach { (k, v) -> row("ZelleFrei", listOf(Triple(k, "", false), Triple(v, "", false)), "Zellentext") }
                        body.append("</table:table>")
                    }
                }
            }
        }
        val cell = """fo:padding="0.08cm" fo:padding-right="0.18cm" fo:border-bottom="0.5pt solid #dae0e8" """
        val content = """$XML<office:document-content $NS><office:automatic-styles>$auto<style:style style:name="ZelleBild" style:family="table-cell"><style:table-cell-properties fo:padding="0cm"/></style:style><style:style style:name="Zeile" style:family="table-row"><style:table-row-properties fo:keep-together="always"/></style:style><style:style style:name="Zelle" style:family="table-cell"><style:table-cell-properties $cell/></style:style><style:style style:name="ZelleKopf" style:family="table-cell"><style:table-cell-properties $cell fo:background-color="#ecf1f7"/></style:style><style:style style:name="ZelleFrei" style:family="table-cell"><style:table-cell-properties fo:padding="0.04cm"/></style:style></office:automatic-styles><office:body><office:text>$body</office:text></office:body></office:document-content>"""
        fun para(name: String, props: String, text: String, extra: String = "") = """<style:style style:name="$name" style:display-name="${name.replace("_20_", " ")}" style:family="paragraph" style:parent-style-name="Standard"$extra><style:paragraph-properties $props/><style:text-properties $text/></style:style>"""
        val (w, h) = if (r.landscape) "29.7cm" to "21cm" else "21cm" to "29.7cm"
        val bold = "fo:font-weight=\"bold\""
        val styles = """$XML<office:document-styles $NS><office:font-face-decls><style:font-face style:name="Liberation Sans" svg:font-family="'Liberation Sans', Arial, sans-serif"/></office:font-face-decls><office:styles><style:default-style style:family="paragraph"><style:text-properties style:font-name="Liberation Sans" fo:font-size="10pt" fo:color="#1c2028" fo:language="de" fo:country="DE"/></style:default-style><style:style style:name="Standard" style:family="paragraph" style:class="text"/>${
            para("Kopf", "", "fo:font-size=\"9pt\" fo:color=\"#646c78\" $bold")}${
            para("Titel", "fo:margin-top=\"0.15cm\"", "fo:font-size=\"22pt\" fo:color=\"#122a47\" $bold")}${
            para("Info", "fo:margin-bottom=\"0.4cm\"", "fo:color=\"#646c78\"")}${
            para("Heading_20_1", "fo:margin-top=\"0.6cm\" fo:margin-bottom=\"0.2cm\" fo:keep-with-next=\"always\"", "fo:font-size=\"14pt\" fo:color=\"#122a47\" $bold", " style:default-outline-level=\"1\"")}${
            para("Heading_20_2", "fo:margin-top=\"0.3cm\" fo:margin-bottom=\"0.1cm\" fo:keep-with-next=\"always\"", "fo:font-size=\"11pt\" $bold", " style:default-outline-level=\"2\"")}${
            para("Hinweis", "fo:margin-top=\"0.2cm\"", "fo:color=\"#646c78\"")}${
            para("Zellentext", "", "fo:font-size=\"9pt\"")}${para("ZellentextRechts", "fo:text-align=\"end\"", "fo:font-size=\"9pt\"")}${
            para("Fett", "", "fo:font-size=\"9pt\" $bold")}${para("FettRechts", "fo:text-align=\"end\"", "fo:font-size=\"9pt\" $bold")}${
            para("Klein", "", "fo:font-size=\"8pt\" fo:color=\"#646c78\"")}${
            para("Fuss", "fo:text-align=\"end\"", "fo:font-size=\"8pt\" fo:color=\"#646c78\"")
        }</office:styles><office:automatic-styles><style:page-layout style:name="Seite"><style:page-layout-properties fo:page-width="$w" fo:page-height="$h" style:print-orientation="${if (r.landscape) "landscape" else "portrait"}" fo:margin="2cm"/><style:footer-style><style:header-footer-properties fo:margin-top="0.4cm"/></style:footer-style></style:page-layout></office:automatic-styles><office:master-styles><style:master-page style:name="Standard" style:page-layout-name="Seite"><style:footer><text:p text:style-name="Fuss">Seite <text:page-number text:select-page="current">1</text:page-number> von <text:page-count>1</text:page-count></text:p></style:footer></style:master-page></office:master-styles></office:document-styles>"""
        return pack(TEXT, r, styles, content, photo?.jpeg)
    }

    // ---------------- Tabelle ----------------

    fun sheet(r: Report): ByteArray {
        val formats = linkedMapOf<Pair<Int, String>, String>()
        val used = linkedMapOf<String, Pair<String, Boolean>>()   // Zellstil → (Zahlenformat, fett)
        fun style(c: Cell, bold: Boolean): String {
            val format = when (c) {
                is Num -> formats.getOrPut(c.decimals to c.unit) { "Z${formats.size}" }
                is Moment -> if (c.time) "DatumZeit" else "Datum"
                is Txt -> return if (bold) "Fett" else "Text"
            }
            return (format + if (bold) "Fett" else "Zelle").also { used[it] = format to bold }
        }
        val widths = StringBuilder()
        val sheets = StringBuilder()
        val names = sheetNames(r.sections)
        r.sections.forEachIndexed { n, s ->
            val rows = sheetRows(s)
            sheets.append("""<table:table table:name="${xml(names[n])}" table:style-name="Blatt">""")
            columnChars(r, rows).forEachIndexed { i, chars ->
                widths.append("""<style:style style:name="B$n.$i" style:family="table-column"><style:table-column-properties style:column-width="${"%.2f".format(java.util.Locale.ROOT, chars * .2)}cm"/></style:style>""")
                sheets.append("""<table:table-column table:style-name="B$n.$i" table:default-cell-style-name="Text"/>""")
            }
            rows.forEach { row ->
                sheets.append("<table:table-row>")
                if (row.cells.isEmpty()) sheets.append("<table:table-cell/>")
                row.cells.forEach { c ->
                    val text = xml(r.text(c)).split("\n").joinToString("") { "<text:p>$it</text:p>" }
                    val st = if (row.kind == SheetRow.Kind.HEAD) "Kopf" else style(c, row.kind != SheetRow.Kind.BODY)
                    val value = when {
                        c is Num && c.value != null -> """office:value-type="float" office:value="${c.value.toBigDecimal().toPlainString()}""""
                        c is Moment && c.ms != null -> r.local(c.ms).let { """office:value-type="date" office:date-value="${if (c.time) it.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")) else it.toLocalDate()}"""" }
                        c is Txt && c.text.isNotEmpty() -> """office:value-type="string""""
                        else -> null
                    }
                    sheets.append(if (value == null) """<table:table-cell table:style-name="$st"/>""" else """<table:table-cell table:style-name="$st" $value>$text</table:table-cell>""")
                }
                sheets.append("</table:table-row>")
            }
            sheets.append("</table:table>")
        }
        val numbers = formats.entries.joinToString("") { (f, name) ->
            """<number:number-style style:name="$name" $GERMAN><number:number number:decimal-places="${f.first}" number:min-decimal-places="${f.first}" number:min-integer-digits="1" number:grouping="true"/>${if (f.second.isEmpty()) "" else "<number:text>\u00a0${xml(f.second)}</number:text>"}</number:number-style>"""
        }
        val day = """<number:day number:style="long"/><number:text>.</number:text><number:month number:style="long"/><number:text>.</number:text><number:year number:style="long"/>"""
        val dates = """<number:date-style style:name="Datum" $GERMAN>$day</number:date-style><number:date-style style:name="DatumZeit" $GERMAN>$day<number:text> </number:text><number:hours number:style="long"/><number:text>:</number:text><number:minutes number:style="long"/></number:date-style>"""
        val cells = used.entries.joinToString("") { (name, f) -> """<style:style style:name="$name" style:family="table-cell" style:parent-style-name="Default" style:data-style-name="${f.first}">${if (f.second) BOLD else ""}</style:style>""" }
        val content = """$XML<office:document-content $NS><office:automatic-styles>$widths<style:style style:name="Blatt" style:family="table"><style:table-properties table:display="true"/></style:style>$numbers$dates$cells<style:style style:name="Text" style:family="table-cell" style:parent-style-name="Default"/><style:style style:name="Fett" style:family="table-cell" style:parent-style-name="Default">$BOLD</style:style><style:style style:name="Kopf" style:family="table-cell" style:parent-style-name="Default"><style:table-cell-properties fo:background-color="#122a47"/><style:text-properties fo:color="#ffffff" fo:font-weight="bold"/></style:style></office:automatic-styles><office:body><office:spreadsheet>$sheets</office:spreadsheet></office:body></office:document-content>"""
        val styles = """$XML<office:document-styles $NS><office:styles><style:default-style style:family="table-cell"><style:table-cell-properties style:vertical-align="top"/><style:text-properties style:font-name="Liberation Sans" fo:font-family="'Liberation Sans', Arial" fo:font-size="10pt" fo:language="de" fo:country="DE"/></style:default-style><style:style style:name="Default" style:family="table-cell"/></office:styles></office:document-styles>"""
        return pack(SHEET, r, styles, content)
    }

    private const val GERMAN = """number:language="de" number:country="DE""""
    private const val BOLD = """<style:text-properties fo:font-weight="bold"/>"""
}
