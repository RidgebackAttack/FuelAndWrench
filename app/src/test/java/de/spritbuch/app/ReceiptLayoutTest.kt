package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** Jede Marke setzt ihre Bons anders: Dieselbe Betankung muss aus jeder Bauart gleich herauskommen (alle Angaben erfunden). */
class ReceiptLayoutTest {
    private fun check(name: String, text: String, amount: Double?, price: Double?, total: Double?): ReceiptData {
        val r = ReceiptParser.parse(text, nowYear = 2026)
        assertEquals("$name: Menge", amount, r.amount)
        assertEquals("$name: Preis", price, r.pricePerUnit)
        assertEquals("$name: Betrag", total, r.total)
        return r
    }

    /** 38,50 l × 1,799 € = 69,26 €. */
    private fun fuel(name: String, text: String) = check(name, text, 38.5, 1.799, 69.26)

    @Test
    fun columnsAndLines() {
        fuel("Einheit und Preis am Wert", "Super E10\nZP 04 38,50 l 1,799 EUR/l\nGesamtbetrag 69,26 EUR")
        fuel("Tabelle ohne Einheiten", "Artikel Liter EUR/L Betrag\nDiesel 38,50 1,799 69,26\nSumme EUR 69,26")
        fuel("ganz ohne Einheiten", "Super E10    38,50   1,799   69,26\nSumme   69,26\nEC-Karte   69,26")
        fuel("Preis vor Menge", "Diesel\nPreis Menge Summe\n1,799 38,50 69,26\nEUR Liter EUR\nGesamt 69,26 EUR")
        fuel("jede Angabe in eigener Zeile", "Sorte\nPreis\nMenge\nBetrag\nSuper E5\n1,799 €\n38,50 l\n69,26 €\nSumme\n69,26 €")
        fuel("Dezimalpunkt", "SUPER 95 E5\nVOLUME 38.50 L\nPRICE 1.799 EUR/L\nAMOUNT 69.26 EUR\nVAT 19% 11.06")
        fuel("Preis auf Cent gerundet", "Menge St. Preis Preis\n38.50\nLiter 1,80 EUR 69,26 EUR 19%\nGesamt 69,26 EUR")
    }

    @Test
    fun missingValuesAreCompleted() {
        fuel("ohne Preis, Betrag unter Gesamt", "Super E10 38,50 Liter\nGesamt\n69,26")
        fuel("ohne Preis, Betrag über Gesamt", "38,50 Liter Diesel\n69,26 EUR\nGesamt")
        fuel("Menge hinter dem Wort Liter", "SUPER E10 69,26 EUR\nLiter 38,50\nBar 69,26 EUR")
        fuel("ohne Menge", "Diesel 1,799 EUR/l\nSumme 69,26 EUR")
    }

    @Test
    fun onlyTheFuelCounts() {
        fuel("mit Einkauf", "* Super E5 # 69,26*A\nZp:02 38,50 l 1,799 EUR/l\nKaffee 2,50 A\nTotal EUR 71,76")
        fuel("mit Einkauf als Tabelle", "Menge St. Preis Preis\n38.50\nLiter 1,80 EUR 69,26 EUR\n1 Stk 2,50 EUR 2,50 EUR\nGesamt 71,76 EUR")
        fuel("mit Einkauf ohne Preis", "Diesel 38,50 l 69,26 EUR\nEis 2,50 EUR\nSumme 71,76 EUR")
        val r = fuel("AdBlue zuerst", "AdBlue 8,99\n10,00 l 0,899 EUR/l\nDiesel 69,26\n38,50 l 1,799 EUR/l\nSumme EUR 78,25")
        assertEquals("Diesel", r.fuelType)
        fuel("AdBlue zuerst, ohne Preise", "AdBlue 10,00 l 8,99 EUR\nDiesel 38,50 l 69,26 EUR\nSumme 78,25 EUR")
    }

    @Test
    fun discountIsDeducted() {
        check("Rabatt", "Super E10 69,26\n38,50 l 1,799 EUR/l\nRabatt -1,16\nZu zahlen EUR 68,10\nVisa 68,10", 38.5, 1.769, 68.10)
        // Texterkennung: erst alle Wörter, dann alle Beträge
        check("Rabatt, Spalten getrennt", "38,50 l 1,799 EUR/l\nRabatt\nZu zahlen\nVisa\n69,26\n-1,16\n68,10\n68,10", 38.5, 1.769, 68.10)
        fuel("Nettobetrag ist kein Rabatt", "38,50 l 1,799 EUR/l\nGesamt netto 58,20\nGesamt 69,26\nNächstes Mal 2 Cent Rabatt")
    }

    @Test
    fun danishReceipts() {
        fun dk(name: String, text: String) = check(name, text, 25.0, 13.49, 337.25)
        val r = dk("Total oben", "Circle K\nTotal DKK 337,25\nDiesel 25,00 L\nPris 13,49\nHeraf moms 67,45\n24-12-2026")
        assertEquals("Circle K", r.station)
        dk("Preis vor Menge", "Diesel\nPris Mængde Beløb\n13,49 25,00 337,25\nI ALT\n337,25 kr")
        dk("Kopf falsch gelesen", "Diesel\nPris Mangde Belob\n13,49 25,00 337,25\n| ALT\n337,25 kr")
        dk("eigene Zeilen", "Mængde\n25,00 liter\nPris pr. liter\n13,49 kr.\nBeløb\n337,25 kr.\nMoms\n67,45 kr.")
        dk("Euro daneben", "Diesel 25,00 L à 13,49 kr.\nTotal 337,25 kr.\nBetalt i EUR 45,21\nKurs 7,46")
    }

    @Test
    fun charging() {
        val r = check("Einheit darunter", "IONITY\nMenge Preis Betrag\n31,20\nkWh 0,79 EUR 24,65 EUR\nGesamt\n24,65 EUR", 31.2, 0.79, 24.65)
        assertEquals(ELECTRIC, r.fuelType)
        check("Netto und brutto", "Geladene Menge 31,20 kWh\nArbeitspreis 0,79 €/kWh\nNettobetrag 20,71 €\nBruttobetrag 24,65 €", 31.2, 0.79, 24.65)
    }

    /** Was die Texterkennung aus „l“, „/l“ und einzelnen Ziffern macht. */
    @Test
    fun misreadings() {
        fuel("l als 1", "Diesel\n38,50 1 1,799 EUR/1\nSumme 69,26")
        fuel("l an der Zahl", "Diesel\n38,501 1,799 EURII\nSumme 69,26")
        fuel("l am Preis", "Super E10 38,50 11,799 €/1\nSumme 69,26 €")
        fuel("l hinter der Sorte", "Diesel 38,50 I 69,26 EUR\nEis 2,50 EUR\nSumme 71,76 EUR")
        fuel("Leerzeichen im Betrag", "Super E5\n38,50 1 1,799 EUR/L\nTotal EUR\n69, 26*A\n69, 26")
        fuel("Ziffer im Preis verlesen", "Super E10 38,50 l 1,199 €/l\nSumme 69,26 €")
        fuel("Ziffer der Menge verlesen", "Super E10 33,50 l 1,799 €/l\nSumme 69,26 €")
        check("Ziffer im Preis verloren", "Pris pr. liter: 3,49 kr\nMængde: 25,00 liter\nAt betale: 337,25 kr.\nHeraf moms: 67,45 kr.", 25.0, 13.49, 337.25)
    }

    /** Die Menge wird nur aus Zahlen erschlossen, die zusammen den Betrag ergeben, und nie auf einem Bon ohne Kraftstoff. */
    @Test
    fun nothingIsInvented() {
        check("Zahlen passen nicht", "Liter\n40,10\n1,95\nSumme 72,14", null, null, 72.14)
        check("Einkauf", "Milch 1,19\n2,00 x 0,99 1,98\nKaffee 2,50\n4,00\nSumme 10,00", null, null, 10.0)
        check("Stückzahl", "Liter\n1,00 x 72,14\nSumme 72,14", null, null, 72.14)
        check("Datum", "Menge 11,10\nGesamt\n24.12.2026\nBar 24.12.2026 19,98", 11.1, 1.8, 19.98)
    }

    @Test
    fun headOfTheReceipt() {
        fun head(text: String) = ReceiptParser.parse("$text\nDiesel 38,50 l 1,799 EUR/l\nSumme 69,26", nowYear = 2026)
        val address = "Musterstr. 30, 24999 Musterstadt"
        assertEquals(address, head("star Tankstelle, $address").address)
        assertEquals(address, head("star Tankstelle, Musterstr. 24.12.2026 15:03\n30,24999 Musterstadt Beleg Nr.: 100").address)
        assertEquals(address, head("HOYER\nMusterstr. 30     24.12.2026\n24999 Musterstadt   Beleg Nr. 7\nTel.: 04625 1234").address)
        assertEquals("24999 Musterstadt", head("Säule 3 24.12.2026 17:42\n24999 Musterstadt").address)
        for (date in listOf("24.12.2026", "24-12-26", "2026-12-24", "24. Dezember 2026", "24 dec. 2026")) assertEquals(date, Triple(2026, 12, 24), head(date).date)
        assertEquals("TotalEnergies", head("TOTAL\nTankstelle Mustermann").station)
        assertEquals("JET", head("JET\nTotal EUR 69,26").station)
        assertEquals(null, head("Total\n69,26").station)
    }
}
