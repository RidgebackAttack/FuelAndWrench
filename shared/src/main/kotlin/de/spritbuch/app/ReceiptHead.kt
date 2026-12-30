package de.spritbuch.app

/** Kopf eines Bons: Marke, Adresse und Datum der Tankstelle bzw. Ladesäule. */
internal object ReceiptHead {
    /** Allgemeine Wörter, die als eigener Betreiber gespeichert sein können, aber keinen benennen. */
    private val generic = setOf("tankstelle", "tankstation", "station", "tank", "freie tankstelle", "zuhause", "arbeitgeber", "service")

    /** „Total“ allein in einer Zeile oder mit einem Zusatz ist die Marke, mit einem Betrag daneben oder darunter die Summe. */
    private val totalBrandRe = Regex("""^total(?![^\n]*(?:\d|€|\beur|\bdkk|\bkr\b))[^\n]*$(?!\n\D{0,5}\d+[.,]\d{2}\b)""", RegexOption.MULTILINE)

    /** Marke aus den ersten Zeilen (dort steht sie auf dem Bon); nur bekannte Marken, ganze Wörter. */
    fun station(lines: List<String>, charging: Boolean, own: List<String>): String? {
        val head = lines.take(8).joinToString("\n").lowercase()
        val known = if (charging) Options.chargeNetworks.filter { it != "Zuhause" && it != "Arbeitgeber" }
        else Options.brands.filter { it != "Freie Tankstelle" }
        // Eigene Einträge (z. B. „Winkler“, „Wiking“) zählen mit, allgemeine Wörter nicht
        val names = (known + own.map { it.trim() }.filter { it.length >= 3 && it.lowercase() !in generic })
            .distinctBy { it.lowercase() }
        fun hit(alias: String) =
            Regex("(^|[^\\p{L}\\p{N}])" + Regex.escape(alias.lowercase()) + "($|[^\\p{L}\\p{N}])").containsMatchIn(head)
        // Längere Namen zuerst, damit z. B. „Shell Recharge“ vor „Shell“ greift
        return names.sortedByDescending { it.length }.firstOrNull { n -> n.split("/").any(::hit) }
            ?: "TotalEnergies".takeIf { !charging && totalBrandRe.containsMatchIn(head) }
    }

    /** Was neben Straße oder Ort stehen kann: Datum, Uhrzeit, Belegnummer und Telefon. */
    private val besideAddressRe = Regex(
        """\b\d{1,2}[./-]\d{1,2}[./-]\d{2,4}\b|\b\d{1,2}:\d{2}(?::\d{2})?\b|\b(?:beleg|bon|rechnung)s?[- ]?(?:nr|nummer)\b\.?:?\s*\S+|\b(?:tel|tlf)\b.*""",
        RegexOption.IGNORE_CASE,
    )

    /** „Straße 7, 12345 Ort“ in einer Zeile, auch mit einem Namen davor oder vor der Hausnummer umbrochen. */
    private val addressLineRe = Regex(
        """(?:^|,)[ \t]*(\p{L}[\p{L}\d .\-]*?)\s+(\d{1,4} ?[a-zA-Z]?(?: ?- ?\d{1,4} ?[a-zA-Z]?)?),\s*(?:[A-Z]{1,2}-)?(\d{4,5}) +(\p{L}[\p{L} .\-]*)$""",
        RegexOption.MULTILINE,
    )
    private val cityRe = Regex("""(?:[A-Z]{1,2}-)?\d{4,5}\s+\p{L}[\p{L} .\-]+""")
    private val streetRe = Regex("""\p{L}.*\d.*""")
    private val noStreetRe = Regex("""^(?:zapf)?(?:säule|saeule|punkt|stander|pumpe|kasse|terminal|bediener)""", RegexOption.IGNORE_CASE)

    /** Straße + PLZ/Ort aus dem Kopf (5-stellige PLZ wie in DE, 4-stellige wie in DK), untereinander oder in einer Zeile. */
    fun address(lines: List<String>): String? {
        val head = lines.take(10).map { it.replace(besideAddressRe, "").trim() }
        addressLineRe.find(head.joinToString("\n"))?.destructured?.let { (street, number, zip, city) -> return "$street $number, $zip $city" }
        val city = head.indexOfFirst(cityRe::matches)
        if (city < 0) return null
        val street = head.getOrNull(city - 1)?.takeIf { it.length in 4..60 && streetRe.matches(it) && !noStreetRe.containsMatchIn(it) }
        return listOfNotNull(street, head[city].replace(Regex("""\s+"""), " ")).joinToString(", ")
    }

    private val dayFirstRe = Regex("""\b(\d{1,2})[./-](\d{1,2})[./-](\d{4}|\d{2})\b""")
    private val yearFirstRe = Regex("""\b(\d{4})-(\d{2})-(\d{2})\b""")
    private val monthNameRe = Regex(
        """\b(\d{1,2})\.?\s*(jan|feb|mär|mar|apr|mai|maj|may|jun|jul|aug|sep|okt|oct|nov|dez|dec)\p{L}*\.?\s*(\d{4})\b""",
        RegexOption.IGNORE_CASE,
    )
    private val months = listOf("jan", "feb", "mär mar", "apr", "mai maj may", "jun", "jul", "aug", "sep", "okt oct", "nov", "dez dec")

    /** Datum als (Jahr, Monat 1–12, Tag): „24.12.2026“, „2026-12-24“ oder „24. Dezember 2026“. */
    fun date(text: String, nowYear: Int): Triple<Int, Int, Int>? {
        fun MatchResult.part(i: Int) = groupValues[i].toInt()
        val dates = dayFirstRe.findAll(text).map { m -> Triple(m.part(3).let { if (it < 100) it + 2000 else it }, m.part(2), m.part(1)) } +
            yearFirstRe.findAll(text).map { m -> Triple(m.part(1), m.part(2), m.part(3)) } +
            monthNameRe.findAll(text).map { m -> Triple(m.part(3), months.indexOfFirst { m.groupValues[2].lowercase() in it } + 1, m.part(1)) }
        return dates.firstOrNull { (y, m, d) -> y in (nowYear - 1)..nowYear && m in 1..12 && d in 1..31 }
    }
}
