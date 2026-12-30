package de.spritbuch.app

import java.util.Calendar

/** Ergebnis der Kassenzettel-Erkennung; nicht erkannte Werte bleiben null. */
data class ReceiptData(
    val amount: Double? = null,
    val pricePerUnit: Double? = null,
    val total: Double? = null,
    /** Datum als (Jahr, Monat 1–12, Tag). */
    val date: Triple<Int, Int, Int>? = null,
    /** Schlüssel aus Options.fuelTypes. */
    val fuelType: String? = null,
    /** Erkannte Marke der Tankstelle bzw. des Ladeanbieters (Kopf des Belegs). */
    val station: String? = null,
    /** Adresse aus dem Kopf des Belegs, z. B. „Husumer Str. 30, 24941 Flensburg“. */
    val address: String? = null,
)

/**
 * Liest einen Tank- oder Ladebeleg aus dem erkannten Text: Menge, Preis und Betrag ([ReceiptNumbers]), Marke, Adresse
 * und Datum ([ReceiptHead]) und die Sorte. Reines Kotlin ohne Android-Abhängigkeiten, damit es sich testen lässt.
 */
object ReceiptParser {
    /**
     * Währung auf dem Bon (ISO-Code), soweit eindeutig erkennbar: ausgeschriebene Codes und typische
     * Zeichen (£, zł, Kč, Lei). „kr“ allein ist mehrdeutig (DKK/SEK/NOK/ISK) und wird nicht ausgewertet.
     */
    fun currency(raw: String): String? {
        val t = raw.uppercase()
        // „RON“ steht auf Bons meist für die Oktanzahl – Lei nur über „LEI“ erkennen
        val codes = Options.currencies.filter { it != "EUR" && it != "RON" } + "EUR"
        val counts = codes.associateWith { c -> Regex("""(?<![A-Z])$c(?![A-Z])""").findAll(t).count() }.filterValues { it > 0 }
        counts.maxByOrNull { it.value }?.let { return it.key }
        return when {
            raw.contains('£') -> "GBP"
            Regex("""\d\s*ZŁ|ZŁ\s*\d|PLN""").containsMatchIn(t) -> "PLN"
            Regex("""\d\s*KČ|KČ\s*\d""").containsMatchIn(t) -> "CZK"
            Regex("""\d\s*LEI\b""").containsMatchIn(t) -> "RON"
            raw.contains('€') -> "EUR"
            else -> null
        }
    }

    fun num(s: String): Double? {
        val lc = s.lastIndexOf(',')
        val ld = s.lastIndexOf('.')
        val norm = when {
            lc >= 0 && ld >= 0 -> if (lc > ld) s.replace(".", "").replace(',', '.') else s.replace(",", "")
            lc >= 0 -> s.replace(',', '.')
            else -> s
        }
        return norm.toDoubleOrNull()
    }

    /**
     * Typische OCR-Verwechsler in Zahlen korrigieren (O→0, I→1, S→5, B→8) – nur innerhalb von
     * Zeichenfolgen, die bereits Ziffern enthalten. „l“ bleibt, das ist meist die Einheit Liter.
     */
    private fun cleanDigits(text: String): String = Regex("""[\dOoISB][\dOoISB.,]*""").replace(text) { m ->
        val t = m.value
        if (t.none { it.isDigit() } || t.count { it.isLetter() } > t.count { it.isDigit() } + 2) t
        else t.map { c -> when (c) { 'O', 'o' -> '0'; 'I' -> '1'; 'S' -> '5'; 'B' -> '8'; else -> c } }.joinToString("")
    }

    /** Häufige Fehler der Texterkennung rund um „l“ und Komma, in dieser Reihenfolge berichtigt. */
    private val misreadings = listOf(
        // Breite Spaltenabstände und Tabulatoren aus Webseiten
        Regex("""[ \t\u00A0]+""") to " ",
        // Leerzeichen zwischen Komma und Cent: „72, 14“
        Regex("""(?<![\d.,])(\d{1,4},) (\d{2,3})(?![\d.,])""") to "$1$2",
        // „40,00 |“ und „EUR/I“
        Regex("""(?<=\d) ?\|(?=\s|$)""") to " l",
        Regex("""/\s?[IU|1](?![\p{L}\d])""") to "/l",
        // „Ltr“
        Regex("""\bItr\b""") to "ltr",
        // Vor dem Preis: „40,00 1 1,799“, „40,001 1,799“, „40,00 1 à kr. 13,49“ und „40,00 11,799“
        Regex("""(?<=\d[.,]\d{2}) ?[1IU](?= ?(?:[axàáåä×*@&] ?(?:kr\.? |EUR |€ ?)?\d{1,2}[.,]\d{2,3}| \d{1,2}[.,]\d{3})(?!\d))""") to " l",
        Regex("""(?<=\d[.,]\d{2} )1(?=\d[.,]\d{3}(?!\d))""") to "l ",
    )

    /** Hinter der Sorte steht die Menge: „Diesel 40,00 1 71,96“. */
    private val litersAfterFuel = Regex("""(?<=\d[.,]\d{2} |\d\d[.,]\d{2})[1IU](?= \d{1,3}[.,]\d{2}(?!\d))""")

    private fun corrected(raw: String): String {
        val text = misreadings.fold(raw) { t, (wrong, right) -> wrong.replace(t, right) }
        return cleanDigits(text.lines().joinToString("\n") { if (fuelType(it) == null) it else litersAfterFuel.replace(it, " l") })
    }

    fun parse(
        raw: String,
        nowYear: Int = Calendar.getInstance().get(Calendar.YEAR),
        /** Vom Nutzer schon verwendete Betreiber (z. B. kleine freie Tankstellen). */
        ownStations: List<String> = emptyList(),
    ): ReceiptData {
        val text = corrected(raw)
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val numbers = ReceiptNumbers(text, lines, currency(raw))
        val bought = numbers.purchase()
        return ReceiptData(
            bought.amount, bought.price, bought.total, ReceiptHead.date(text, nowYear), if (numbers.isCharge) ELECTRIC else fuelType(text),
            ReceiptHead.station(lines, numbers.isCharge, ownStations), ReceiptHead.address(lines),
        )
    }

    fun fuelType(text: String): String? {
        val t = text.lowercase()
        return when {
            Regex("""\bhvo""").containsMatchIn(t) -> "HVO100"
            Regex("""diesel""").containsMatchIn(t) && Regex("""ultimate|v-power|premium|excellium""").containsMatchIn(t) -> "Premium-Diesel"
            Regex("""diesel""").containsMatchIn(t) -> "Diesel"
            Regex("""\b(lpg|autogas)\b""").containsMatchIn(t) -> "LPG"
            Regex("""\bcng\b|erdgas""").containsMatchIn(t) -> "CNG"
            // Markenkraftstoffe mit 100+ Oktan (V-Power, Ultimate, Excellium …)
            Regex("""ultimate|v-power|excellium|\b10[02]\s*oktan|super\s*10[02]\b|blyfri\s*100""").containsMatchIn(t) -> "Premium"
            Regex("""super\s*plus|super\s*98\b""").containsMatchIn(t) -> "Super Plus"
            Regex("""(?:\b|super)e\s?10\b|blyfri\s*95""").containsMatchIn(t) -> "Super E10"
            Regex("""(?:\b|super)e\s?5\b|super\s*95|super\b""").containsMatchIn(t) -> "Super E5"
            else -> null
        }
    }

    /**
     * Alle Zahlen im erkannten Text (für die manuelle Zuordnung), ohne Dubletten und Uhrzeiten,
     * größere bzw. dezimale Zahlen zuerst.
     */
    fun numbers(raw: String, max: Int = 30): List<Pair<String, Double>> {
        val text = cleanDigits(raw)
        val found = Regex("""(?<![\d:])\d{1,3}(?:[. ]\d{3})+(?:,\d{1,3})?(?![\d:])|(?<![\d:])\d+(?:[.,]\d{1,3})?(?![\d:])""")
            .findAll(text)
            .map { it.value.trim() }
            .mapNotNull { s -> num(s.replace(" ", "").let { if (Regex("""^\d{1,3}(\.\d{3})+$""").matches(it)) it.replace(".", "") else it })?.let { s to it } }
            .filter { (s, v) -> v > 0 && (s.any { it == ',' || it == '.' } || v >= 10) }
            .distinctBy { it.second }
            .toList()
        return found.sortedWith(compareByDescending<Pair<String, Double>> { (s, _) -> s.any { it == ',' || it == '.' } }.thenByDescending { it.second })
            .take(max)
    }
}
