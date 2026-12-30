package de.spritbuch.app

import kotlin.math.abs
import kotlin.math.round

/** Was getankt oder geladen wurde; nicht erkannte Werte bleiben null. */
internal class Purchase(val amount: Double?, val price: Double?, val total: Double?)

/**
 * Sucht auf einem Bon die drei Zahlen, die zusammengehören: Menge × Preis = Betrag. Wo sie stehen, ist jeder Marke
 * selbst überlassen (nebeneinander, untereinander, als Tabelle, mit Einkauf oder Rabatt auf demselben Bon). Einheiten,
 * Überschriften und „Summe“ entscheiden deshalb nur, wenn mehrere Zahlen zusammenpassen oder eine davon fehlt.
 */
internal class ReceiptNumbers(private val text: String, private val lines: List<String>, currency: String?) {
    /** Einheit, plausible Mengen und der kleinste plausible Preis je Einheit. */
    private class Energy(unit: String, val amounts: ClosedFloatingPointRange<Double>, val minPrice: Double) {
        /** „40,10 l“; die Einheit darf auch die nächste Zeile beginnen, mit Resten der Texterkennung dazwischen. */
        val amount = re("""$NUM(?: (?!$CURRENCY)\S{1,3} ?\n)?\s*(?:$unit)\b""")
        val price = re("""$NUM\s*$CURRENCY?\s*/\s*(?:$unit)\b""")
        val priceAfterUnit = re("""(?:/|\b(?:pro|je|pr\.?|per))\s*(?:$unit)\b\D{0,6}$NUM""")
    }

    /** Einzelne Zahl des Bons mit ihrer Stelle im Text und der Zahl ihrer Nachkommastellen. */
    private class Number(val at: Int, val value: Double, val places: Int)

    private class Match(val amount: Number, val price: Number, val total: Double, val marks: Int)

    /** Ladequittung: Energie in kWh oder Preis pro kWh. */
    val isCharge = listOf(CHARGE.amount, CHARGE.price).any { it.containsMatchIn(text) }
    private val energy = if (isCharge) CHARGE else FUEL

    /** In Kronen sind Preise zweistellig und auf Hundertstel, sonst meist auf Tausendstel. Steht „kr“ da, ist der Euro nur Beiwerk. */
    private val inKroner = currency in setOf("DKK", "SEK", "NOK", "CZK") || kroneRe.containsMatchIn(text)
    private val prices = energy.minPrice..when {
        !inKroner && currency in setOf("EUR", "CHF", "GBP") -> 4.0
        currency == "CZK" -> 60.0
        else -> 30.0
    }
    private val numbers = numberRe.findAll(text).mapNotNull { m ->
        ReceiptParser.num(m.value)?.let { Number(m.range.first, it, m.groupValues[1].length) }
    }.toList()
    private val money = money(text)
    private val totals = beside(totalRe).filter { it >= 1.0 }
    private val amounts = marked(energy.amount).filterValues { it in energy.amounts }
    private val unitPrices = (marked(energy.price) + marked(thousandthsRe)).filterValues { it in prices }
    private val pricesAfterUnit = marked(energy.priceAfterUnit).filterValues { it in prices }

    fun purchase(): Purchase {
        val found = match()?.let { Purchase(it.amount.value, exactPrice(it), it.total) } ?: withoutMatch()
        return discounted(found)
    }

    /** Die beste Dreiergruppe: erst die Einheiten neben den Zahlen, dann Genauigkeit, Reihenfolge und Summe. */
    private fun match(): Match? {
        val amountLabel = amountLabelRe.find(text)?.range?.first
        val priceLabel = priceLabelRe.find(text)?.range?.first
        val amountFirst = amountLabel == null || priceLabel == null || amountLabel < priceLabel
        val labelled = amountLabel != null && priceLabel != null
        val named = isCharge || fuelRe.containsMatchIn(text) || ReceiptParser.fuelType(text) != null
        val possiblePrices = numbers.filter { it.value in prices }
        return numbers.flatMap(::asAmount).filter { it.value in energy.amounts }.flatMap { a ->
            // Ein Preis hat nie weniger Nachkommastellen als die Menge
            possiblePrices.filter { it.at != a.at && it.places >= a.places }.mapNotNull { p ->
                val marks = (if (a.at in amounts) 2 else 0) + (if (p.at in unitPrices) 2 else if (p.at in pricesAfterUnit) 1 else 0)
                totalOf(a, p)?.let { Match(a, p, it, marks) }
            }
        }.filter { it.marks > 0 || named && (labelled || it.price.places == 3 || it.total in totals) }.maxWithOrNull(
            compareBy(
                { it.marks }, { if (inKroner) 0 else it.price.places }, { (it.amount.at < it.price.at) == amountFirst }, { it.total in totals }, { it.total },
            ),
        )
    }

    /** Der Betrag auf dem Bon zu Menge × Preis. Der Preis darf auf seine letzte Stelle gerundet sein, Menge und Betrag auf Hundertstel. */
    private fun totalOf(amount: Number, price: Number): Double? {
        val product = amount.value * price.value
        val rounding = amount.value * (if (price.places == 2) 0.005 else 0.0005) + 0.02
        return money.filter { abs(it - product) <= rounding && it != amount.value && it != price.value }
            .minWithOrNull(compareBy({ it !in totals }, { abs(it - product) }))
    }

    /** „40,101“ kann auch „40,10 l“ sein: Die Texterkennung hält das „l“ für eine 1. */
    private fun asAmount(n: Number) =
        if (n.places == 3 && round(n.value * 1000) % 10 == 1.0) listOf(n, Number(n.at, hundredths(n.value - 0.001), 2)) else listOf(n)

    /** Ein auf Cent gerundeter Preis („2,05“ statt 2,049) wird aus Betrag und Menge genau. */
    private fun exactPrice(m: Match) =
        if (m.price.places == 3 || abs(m.amount.value * m.price.value - m.total) <= 0.006) m.price.value else unitPrice(m.total, m.amount.value)

    /** Mindestens eine der drei Zahlen fehlt oder ist falsch gelesen: Was eine Einheit oder eine Überschrift hat, zählt. */
    private fun withoutMatch(): Purchase {
        val amount = amounts.values.firstOrNull() ?: marked(amountAfterLabelRe).values.firstOrNull { it in energy.amounts }
        val price = (unitPrices.values + pricesAfterUnit.values).firstOrNull()
        if (amount != null && price != null) return repaired(amount, price) ?: run {
            val expected = amount * price
            val total = (totals + money).minByOrNull { abs(it - expected) }?.takeIf { abs(it - expected) <= maxOf(0.05, expected * 0.01) }
            Purchase(amount, price, total ?: hundredths(expected))
        }
        if (amount != null) return inOneLine() ?: run {
            // Stehen außer der Menge keine weiteren Zahlen da, ist die andere der Betrag
            val total = listOf(totals, beside(totalRe, bare = true), money.distinct().takeIf { it.size <= 2 }.orEmpty())
                .firstNotNullOfOrNull { largest(it, amount) }
            Purchase(amount, total?.let { unitPrice(it, amount) }, total)
        }
        val total = totals.maxOrNull()
        return Purchase(if (total != null && price != null) hundredths(total / price) else null, price, total)
    }

    /** Menge oder Preis mit einer verlesenen oder verlorenen Ziffer: Die Summe des Bons ergibt den richtigen Wert. */
    private fun repaired(amount: Double, price: Double): Purchase? = totals.firstNotNullOfOrNull { total ->
        val realAmount = hundredths(total / price)
        val realPrice = unitPrice(total, amount)
        when {
            realAmount in energy.amounts && oneDigitOff(realAmount, amount) -> Purchase(realAmount, price, total)
            realPrice in prices && oneDigitOff(realPrice, price) -> Purchase(amount, realPrice, total)
            else -> null
        }
    }

    private fun oneDigitOff(a: Double, b: Double): Boolean {
        val (short, long) = listOf(a, b).map { round(it * 1000).toLong().toString() }.sortedBy { it.length }
        val start = short.commonPrefixWith(long).length
        return when (long.length - short.length) {
            0 -> short != long && short.drop(start + 1) == long.drop(start + 1)
            1 -> short.drop(start) == long.drop(start + 1)
            else -> false
        }
    }

    /** Ohne Preis: Menge und Betrag in einer Zeile, ohne den Einkauf. Bei mehreren Sorten zählt die teuerste (Diesel vor AdBlue). */
    private fun inOneLine(): Purchase? = lines.mapNotNull { line ->
        val amount = energy.amount.find(line)?.let { ReceiptParser.num(it.groupValues[1]) }?.takeIf { it in energy.amounts }
        amount?.let { a -> largest(money(line), a)?.let { a to it } }
    }.maxByOrNull { it.second }?.let { (amount, total) -> Purchase(amount, unitPrice(total, amount), total) }

    /** Der größte Betrag, der zu dieser Menge einen glaubhaften Preis ergibt. */
    private fun largest(all: List<Double>, amount: Double) = all.filter { it != amount && it / amount in prices }.maxOrNull()

    /**
     * Mit Rabatt zählt, was bezahlt wurde: die letzte Summe knapp unter dem Betrag (der Nettobetrag liegt weiter darunter)
     * oder, wenn die Texterkennung Wörter und Beträge trennt, die Zahl, die nach Abzug einer anderen bleibt.
     */
    private fun discounted(p: Purchase): Purchase {
        if (p.amount == null || p.total == null || !discountRe.containsMatchIn(text)) return p
        fun near(sum: Double) = sum < p.total && sum > p.total * 0.86
        val paid = totals.lastOrNull(::near)
            ?: money.firstOrNull { sum -> near(sum) && numbers.any { abs(p.total - it.value - sum) <= 0.011 } }
            ?: return p
        return Purchase(p.amount, unitPrice(paid, p.amount), paid)
    }

    /**
     * Beträge, die zu einem Wort gehören: in seiner Zeile, sonst allein in der Zeile darunter – so setzen Webseiten
     * den Wert unter „Gesamt“. [bare]: auch ohne Währung und in der Zeile darüber.
     */
    private fun beside(word: Regex, bare: Boolean = false): List<Double> = lines.indices.filter { word.containsMatchIn(lines[it]) }.flatMap { i ->
        val near = if (bare) listOf(i + 1, i - 1) else listOf(i + 1)
        val only = if (bare) bareMoneyRe else moneyLineRe
        money(lines[i]).ifEmpty { near.mapNotNull(lines::getOrNull).firstOrNull(only::matches)?.let(::money).orEmpty() }
    }

    /** Zahlen, die [re] als Menge oder Preis ausweist, nach ihrer Stelle im Text. */
    private fun marked(re: Regex): Map<Int, Double> =
        re.findAll(text).mapNotNull { m -> m.groups[1]?.let { g -> ReceiptParser.num(g.value)?.let { g.range.first to it } } }.toMap()

    private fun money(text: String): List<Double> =
        moneyRe.findAll(text).mapNotNull { ReceiptParser.num(it.groupValues[1]) }.filter { it <= 5000.0 }.toList()

    private fun unitPrice(total: Double, amount: Double) = round(total / amount * 1000) / 1000
    private fun hundredths(v: Double) = round(v * 100) / 100

    private companion object {
        const val NUM = """(\d{1,4}(?:[.,]\d{3})*[.,]\d{2,3})"""
        const val MONEY = """(\d{1,5}(?:[.,]\d{3})*[.,]\d{2})(?![.,]?\d|\s?%)"""
        const val CURRENCY = """(?:€|eur|euro|kr\.?|dkk|chf|£|\$)"""
        fun re(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

        val FUEL = Energy("l|ltr|liter|litre|lt", 1.0..500.0, 0.3)
        val CHARGE = Energy("kwh", 0.5..250.0, 0.05)

        /** Einzelne Dezimalzahl: kein Teil eines Datums, einer Uhrzeit oder eines Betrags mit Tausenderpunkt, kein Steuersatz. */
        val numberRe = Regex("""(?<![\d.,:])\d{1,4}[.,](\d{2,3})(?![.,:]?\d|\s?%)""")

        /** Ein Betrag in Euro mit drei Nachkommastellen ist immer ein Preis je Einheit, auch wenn „/l“ fehlt oder falsch gelesen ist. */
        val thousandthsRe = re("""(?<![\d.,])(\d{1,2}[.,]\d{3})\s*(?:€|eur|chf|£)""")
        val moneyRe = Regex(MONEY)
        val moneyLineRe = re("""-?\s*(?:$CURRENCY\s*$MONEY|$MONEY\s*$CURRENCY)""")
        val bareMoneyRe = re("""$CURRENCY?\s*$MONEY\s*$CURRENCY?""")
        val totalRe = re("""summe|gesamt|total|betrag|zu zahlen|[il|] ?alt\b|at betale|amount|bar|ec[- ]?karte|girocard|kartenzahlung|visa|mastercard|dankort""")
        val discountRe = re("""rabat|nachlass|discount|preisvorteil""")
        val amountLabelRe = re("""menge|m\p{L}{1,2}ngde|volume|quantity|antal|anzahl|\bliter|\bltr""")
        val priceLabelRe = re("""preis|pris\b|price""")
        val amountAfterLabelRe = re("""(?:(?:menge|mængde|volume|quantity)\D{0,12}|(?<![/\p{L}]|pro |je |per |pr\. |pr )(?:liter|ltr\.?):? )$NUM""")
        val fuelRe = re("""(?<!\p{L})(?:liter|litre|ltr)\b|tankst|säule|saeule|zapf|stander""")
        val kroneRe = re("""(?<!\p{L})kr\b""")
    }
}
