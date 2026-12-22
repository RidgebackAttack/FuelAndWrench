package de.spritbuch.garage.importing

import de.spritbuch.app.CsvImport
import de.spritbuch.app.Options
import de.spritbuch.app.ServiceImport
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.TimeZone
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** Umsatz eines Kontoauszugs; Abbuchungen sind negativ. */
class Booking(val date: Long, val payee: String, val purpose: String, val amount: Double)

/** Kontoauszüge lesen: CSV (Banken und Banking-Programme), CAMT (.xml) und MT940 (.sta). */
object Bank {
    private fun isCamt(text: String) = text.trimStart().startsWith("<") && "BkToCstmr" in text
    private fun isMt940(text: String) = Regex("""(?m)^:61:\d{6}""").containsMatchIn(text)

    /** null, wenn es kein Kontoauszug ist. */
    fun parse(text: String, zone: TimeZone): List<Booking>? = when {
        isCamt(text) -> camt(text, zone)
        isMt940(text) -> mt940(text, zone)
        else -> csv(text, zone)
    }?.map { Booking(it.date, it.payee, plain(it.purpose), it.amount) }

    /** SEPA-Kürzel aus dem Verwendungszweck: Es zählt, was hinter „SVWZ+“ steht. */
    private fun plain(s: String): String {
        val tag = Regex("""\b(EREF|KREF|MREF|CRED|DEBT|ABWA|ABWE|SVWZ)\+""")
        return if ("SVWZ+" in s) s.substringAfter("SVWZ+").split(tag).first().trim() else s
    }

    // ---------------- CSV ----------------

    private class Columns(header: List<String>) {
        private val h = header.map { it.trim().lowercase().replace(Regex("\\s+"), " ") }
        private fun first(vararg names: String, not: List<String> = emptyList()): Int = names.firstNotNullOfOrNull { n ->
            h.indexOf(n).takeIf { it >= 0 } ?: h.indexOfFirst { c -> n.length >= 4 && n in c && not.none { it in c } }.takeIf { it >= 0 }
        } ?: -1

        private val account = listOf("iban", "bic", "konto", "blz", "kennung", "id")
        val date = first("buchungstag", "buchungsdatum", "bookgdt", "buchung", "datum", "date", "wertstellung", "valuta", "valdt", not = listOf("text", "id"))
        val amount = first("betrag", "umsatz", "amt", "amount", not = listOf("währung", "waehrung", "ursprung", "auslagen", "saldo", "typ", "art", "nach", "ccy"))
        /** Kennzeichen Soll/Haben neben einem Betrag ohne Vorzeichen. */
        val sign = h.indexOfFirst { it == "s/h" || it == "cdtdbtind" || it.startsWith("soll/haben") || it.startsWith("soll-/haben") || it.startsWith("credit/debit") }
        val debit = h.indexOfFirst { it == "soll" || it == "belastung" || it == "debit" }
        val credit = h.indexOfFirst { it == "haben" || it == "gutschrift" || it == "credit" }
        val payee = first(
            "zahlungsempfänger", "beguenstigter", "begünstigter", "empfänger", "empfaenger", "auftraggeber", "rmtdnm", "gegenseite", "payee", "partner", "name",
            not = account + "inhaber",
        )
        val purpose = h.indices.filter { i -> listOf("verwendungszweck", "buchungstext", "rmtinf", "bookgtxt", "beschreibung", "vorgang", "purpose", "notiz").any { it in h[i] } }
        /** Ein Auszug nennt außer Datum und Betrag immer auch die Gegenseite oder den Zweck. */
        val complete = date >= 0 && (amount >= 0 || debit >= 0) && (h.any { "verwendungszweck" in it || it == "rmtinf" } || (payee >= 0 && purpose.isNotEmpty()))
    }

    private fun csv(text: String, zone: TimeZone): List<Booking>? {
        for (sep in listOf(';', ',', '\t')) {
            val rows = ServiceImport.parseCsv(text, sep)
            // Vor der Kopfzeile stehen oft Kontonummer, Zeitraum und Saldo
            val at = rows.take(30).indexOfFirst { it.size >= 3 && Columns(it).complete }
            if (at < 0) continue
            val c = Columns(rows[at])
            return rows.drop(at + 1).mapNotNull { r ->
                fun v(i: Int) = r.getOrNull(i)?.trim().orEmpty()
                val date = CsvImport.parseDate(v(c.date), "", zone) ?: return@mapNotNull null
                val amount = if (c.amount >= 0) {
                    val x = CsvImport.parseNum(v(c.amount), false) ?: return@mapNotNull null
                    if (c.sign >= 0 && v(c.sign).uppercase().let { it.startsWith("S") || it.startsWith("D") }) -kotlin.math.abs(x) else x
                } else {
                    val debit = CsvImport.parseNum(v(c.debit), false)?.takeIf { it != 0.0 }
                    if (debit != null) -kotlin.math.abs(debit) else CsvImport.parseNum(v(c.credit), false) ?: return@mapNotNull null
                }
                Booking(date, v(c.payee), c.purpose.map(::v).filter { it.isNotBlank() }.distinct().joinToString(" · "), amount)
            }
        }
        return null
    }

    // ---------------- CAMT.052/053 ----------------

    private fun camt(text: String, zone: TimeZone): List<Booking> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // Die Datei kommt von außen: keine Verweise auf andere Dateien oder Adressen auflösen
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            isExpandEntityReferences = false
        }
        val xml = text.trimStart().replace(Regex("""^<\?xml[^>]*\?>"""), "")
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        return doc.documentElement.all("Ntry").flatMap { entry ->
            val date = CsvImport.parseDate((entry.child("BookgDt") ?: entry.child("ValDt"))?.textContent?.trim()?.take(10).orEmpty(), "", zone) ?: return@flatMap emptyList()
            val debit = entry.child("CdtDbtInd")?.textContent?.trim() == "DBIT"
            val total = entry.child("Amt")?.textContent?.trim()?.toDoubleOrNull() ?: return@flatMap emptyList()
            fun booking(amount: Double, d: Element?) = Booking(
                date, d?.all(if (debit) "Cdtr" else "Dbtr")?.firstOrNull()?.all("Nm")?.firstOrNull()?.textContent?.trim().orEmpty(),
                (d?.all("Ustrd")?.map { it.textContent.trim() }.orEmpty() + entry.child("AddtlNtryInf")?.textContent?.trim().orEmpty()).filter { it.isNotEmpty() }.joinToString(" · "),
                if (debit) -amount else amount,
            )
            val details = entry.all("TxDtls")
            // Sammelbuchung: jede enthaltene Zahlung einzeln, wenn ihr Betrag dabeisteht
            val single = details.mapNotNull { d -> (d.child("Amt") ?: d.all("TxAmt").firstOrNull()?.child("Amt"))?.textContent?.trim()?.toDoubleOrNull()?.let { it to d } }
            if (details.size > 1 && single.size == details.size) single.map { (a, d) -> booking(a, d) } else listOf(booking(total, details.firstOrNull()))
        }
    }

    private fun Element.all(name: String): List<Element> = getElementsByTagNameNS("*", name).let { l -> (0 until l.length).map { l.item(it) as Element } }
    private fun Element.child(name: String): Element? {
        var n: Node? = firstChild
        while (n != null) { if (n is Element && n.localName == name) return n; n = n.nextSibling }
        return null
    }

    // ---------------- MT940 ----------------

    private val LINE_61 = Regex("""^(\d{6})(\d{4})?(R?[CD])[A-Z]?(\d+,\d*)""")

    private fun mt940(text: String, zone: TimeZone): List<Booking> {
        // Felder beginnen mit „:nn:“, Fortsetzungen stehen in den Zeilen darunter
        val fields = mutableListOf<Pair<String, StringBuilder>>()
        text.lines().forEach { line ->
            val m = Regex("""^:(\d{2}[A-Z]?):(.*)$""").find(line)
            if (m != null) fields += m.groupValues[1] to StringBuilder(m.groupValues[2])
            else if (line.trim() != "-") fields.lastOrNull()?.second?.append(line.trimEnd('\r'))
        }
        return fields.mapIndexedNotNull { i, (tag, value) ->
            val m = if (tag == "61") LINE_61.find(value) else null
            if (m == null) return@mapIndexedNotNull null
            val (d, _, kind, amount) = m.destructured
            val date = CsvImport.parseDate("20${d.take(2)}-${d.substring(2, 4)}-${d.drop(4)}", "", zone) ?: return@mapIndexedNotNull null
            val x = amount.replace(',', '.').toDoubleOrNull() ?: return@mapIndexedNotNull null
            val info = fields.getOrNull(i + 1)?.takeIf { it.first == "86" }?.second?.toString().orEmpty()
            val parts = Regex("""\?(\d{2})([^?]*)""").findAll(info).map { it.groupValues[1].toInt() to it.groupValues[2] }.toList()
            fun join(vararg range: IntRange) = parts.filter { (n, _) -> range.any { n in it } }.joinToString("") { it.second }.trim()
            Booking(date, join(32..33), if (parts.isEmpty()) info.trim() else listOf(join(0..0), join(20..29, 60..63)).filter { it.isNotEmpty() }.joinToString(" · "), if (kind == "D" || kind == "RC") -x else x)
        }
    }
}

/** Erkennt an Empfänger und Verwendungszweck, ob eine Abbuchung mit dem Fahrzeug zu tun hat. */
object BankRules {
    const val REFUEL = "refuel"

    /** Marken, die auch Supermärkte, Vereine oder Alltagswörter sein können: nur zusammen mit „Tank“. */
    private val AMBIGUOUS = setOf(
        "Classic", "ED", "Elan", "famila", "Globus", "Hoyer", "Ingo", "Kaufland", "Marktkauf", "Mundorf", "OK", "Raiffeisen", "Score", "Sprint", "Star", "Team",
        "Westfalen", "Freie Tankstelle", "OIL!", "F24", "Calpam", "BP",
    )
    private val TANK = Regex("""tankstelle|tankst\b|\btank(en|hof|center|stop|automat)?\b|autohof""", RegexOption.IGNORE_CASE)

    private val RULES = listOf(
        "expense:Steuer" to """kfz-?\s?steuer|kraftfahrzeugst|kraftfahrtst""",
        "expense:Versicherung" to """(kfz|kraftfahr|motorrad|auto|fahrzeug).{0,40}(versich|haftpflicht|kasko|beitrag)|(versich|haftpflicht|kasko).{0,80}(kfz|kraftfahr|motorrad|auto|fahrzeug)""",
        "service:HU/AU" to """\btüv\b|\btuev\b|\btuv\b|dekra|\bgtü\b|hauptuntersuchung""",
        "expense:Wäsche" to """wasch(stra|anlage|park|center|welt|box|haus auto)|auto-?wasch|autowäsche|car ?wash|\bimo\b.*wash|mr\.? ?wash|bilvask""",
        "expense:Parken" to """park(haus|en\b|platz|geb|schein|raum|ing\b|deck)|tiefgarage|apcoa|contipark|easypark|paybyphone|parkster|q-park""",
        "expense:Maut" to """\bmaut|vignette|asfinag|brobizz|øresund|oeresund|storeb(æ|ae)lt|\btoll\b""",
        "service:Reifen" to """\breifen|vergölst|vergoelst|euromaster|\bpremio\b""",
        "service:Zubehör" to """kfzteile24|autodoc|atp auto|leebmann|detlev louis|\blouis\b.*motorrad|polo motorrad|pkwteile""",
        "service:Reparatur" to """werkstatt|autohaus|\bkfz[- ](service|technik|meister|betrieb|reparatur)|\ba\.?t\.?u\b|pitstop|motorradhaus""",
        "expense:Gebühren" to """zulassungs(stelle|behörde)|kfz-?zulass|bu(ß|ss)geld|verwarn(ungs)?geld""",
        "expense:Finanzierung" to """leasing|autokredit|autobank|\b(bmw|vw|volkswagen|mercedes|toyota) (bank|financial)""",
    ).map { (target, pattern) -> target to Regex(pattern, RegexOption.IGNORE_CASE) }

    /** „expense:Kategorie“, „service:Kategorie“, [REFUEL] oder leer. */
    fun target(b: Booking): String {
        val text = b.payee + " " + b.purpose
        RULES.firstOrNull { it.second.containsMatchIn(text) }?.let { return it.first }
        return if (brand(b).isNotEmpty() || TANK.containsMatchIn(text)) REFUEL else ""
    }

    /** Tankstellenmarke; leer, wenn keine sicher erkannt ist. */
    fun brand(b: Booking): String {
        val text = b.payee + " " + b.purpose
        val found = Options.matchBrand(b.payee).takeIf { it in Options.brands } ?: Options.matchBrand(text).takeIf { it in Options.brands } ?: return ""
        return if (found in AMBIGUOUS && !TANK.containsMatchIn(text)) "" else found
    }
}
