package de.spritbuch.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiptParserTest {
    private fun close(expected: Double, actual: Double?) = assertEquals(expected, actual ?: Double.NaN, 0.005)

    @Test
    fun germanReceipt() {
        val text = """
            TEAM Tankstelle
            Husumer Str. 30
            24941 Flensburg
            12.11.2026  17:42
            Säule 3  Diesel
            45,32 l   x  1,689 EUR/l
            Diesel                    76,55 EUR
            SUMME EUR                 76,55
            girocard                  76,55
            MwSt 19% 12,22
        """.trimIndent()
        val r = ReceiptParser.parse(text, nowYear = 2026)
        close(45.32, r.amount)
        close(1.689, r.pricePerUnit)
        close(76.55, r.total)
        assertEquals(Triple(2026, 11, 12), r.date)
        assertEquals("Diesel", r.fuelType)
        assertEquals("Team", r.station)
        assertEquals("Husumer Str. 30, 24941 Flensburg", r.address)
    }

    /** Digitaler Bon im Browserfenster: jeder Wert steht in einer eigenen Zeile. */
    @Test
    fun textOfAWebPage() {
        val text = "NORDOEL\nTankstelle Musterstadt\nMusterweg 4\n24999 Musterstadt\nSäule 2\nSuper E10\n38,50 l\n1,799 €/l\nSumme\n69,26 €\nBezahlt mit\ngirocard\n24.12.2026 09:15\nPDF herunterladen"
        val r = ReceiptParser.parse(text, nowYear = 2026)
        close(38.50, r.amount)
        close(1.799, r.pricePerUnit)
        close(69.26, r.total)
        assertEquals("Nordoel", r.station)
        assertEquals("Super E10", r.fuelType)
        assertEquals("Musterweg 4, 24999 Musterstadt", r.address)
        // Seite noch ohne Bon: nichts, was wie Menge und Betrag aussieht
        val empty = ReceiptParser.parse("Ihr Beleg ist in Kürze verfügbar.\nBitte schließen Sie die Zahlung ab. Säule 2", nowYear = 2026)
        assertNull(empty.amount)
        assertNull(empty.total)
    }

    /** Bon als Tabelle: „Liter“ steht unter der Menge, der Preis ohne „/l“ und auf Cent gerundet, die Adresse in einer Zeile. */
    @Test
    fun tableReceipt() {
        val web = "star Tankstelle, Musterdamm 7, 12345 Musterstadt\n24.12.2026 15:03\nBeleg Nr.: 100\nKassenbon\nMenge\nSt. Preis\nPreis\nUSt.\n" +
            "40.10\nLiter\n1,80 EUR\n72,14 EUR\n19%\nGesamt\n72,14 EUR\nPDF herunterladen"
        val cells = "star Tankstelle, Musterdamm 7, 12345 Musterstadt\n24.12.2026 15:03\nMenge\tSt. Preis\tPreis\tUSt.\n" +
            "40.10 Liter\t1,80 EUR\t72,14 EUR\t19%\nGesamt\t72,14 EUR"
        // Texterkennung des Bildes: Spalten nebeneinander, Reste neben der Menge
        val image = "star\nstar Tankstelle, Musterdamm 24.12.2026 15:03\n7,12345 Musterstadt Beleg Nr.: 100\nKassenbon\n\nMenge St. Preis Preis USt.\n\n" +
            "40.10 9\n\nLiter 1,80 EUR 72,14 EUR 19%\n\nGesamt 72,14 EUR"
        for (text in listOf(web, cells, image)) {
            val r = ReceiptParser.parse(text, nowYear = 2026)
            close(40.10, r.amount)
            assertEquals(1.799, r.pricePerUnit!!, 1e-9)
            close(72.14, r.total)
            assertEquals(Triple(2026, 12, 24), r.date)
            assertEquals("Star", r.station)
            assertEquals("Musterdamm 7, 12345 Musterstadt", r.address)
        }
    }

    /** Die Menge wird nur aus Zahlen erschlossen, die zusammen den Betrag ergeben, und nie auf einem Bon ohne Liter. */
    @Test
    fun amountIsNotGuessed() {
        assertNull(ReceiptParser.parse("Liter\n40,10\n1,95\nSumme 72,14", nowYear = 2026).amount)
        assertNull(ReceiptParser.parse("Kaffee 2,50\n4,00\nSumme 10,00", nowYear = 2026).amount)
        assertNull(ReceiptParser.parse("Liter\n1,00 x 72,14\nSumme 72,14", nowYear = 2026).amount)
        // Menge und Preis vertauscht: Der Preis ist die Zahl mit drei Nachkommastellen
        close(15.0, ReceiptParser.parse("Preis je Liter\n1,799\n15,00\nSumme 26,99", nowYear = 2026).amount)
    }

    @Test
    fun dateIsNoTotal() {
        val r = ReceiptParser.parse("Menge 11,10\nGesamt\n24.12.2026\nBar 24.12.2026 19,98", nowYear = 2026)
        close(19.98, r.total)
    }

    @Test
    fun totalAndAmountOnly() {
        val text = """
            ARAL
            Super E10
            Menge: 38,12
            Betrag  69,95
        """.trimIndent()
        val r = ReceiptParser.parse(text, nowYear = 2026)
        close(38.12, r.amount)
        close(69.95, r.total)
        close(1.835, r.pricePerUnit)
        assertEquals("Super E10", r.fuelType)
    }

    @Test
    fun danishReceipt() {
        val text = """
            Q8
            Blyfri 95 E10
            32,50 L  13,49 kr/L
            I ALT  438,43
            Dankort
            03-11-26
        """.trimIndent()
        val r = ReceiptParser.parse(text, nowYear = 2026)
        close(32.5, r.amount)
        close(13.49, r.pricePerUnit)
        close(438.43, r.total)
        assertEquals(Triple(2026, 11, 3), r.date)
        assertEquals("Super E10", r.fuelType)
        assertEquals("Q8", r.station)
    }

    @Test
    fun ocrConfusions() {
        val r = ReceiptParser.parse("4O,OO l 1,7S9 EUR/l", nowYear = 2026)
        close(40.0, r.amount)
        close(1.759, r.pricePerUnit)
    }


    @Test
    fun numbers() {
        close(1234.56, ReceiptParser.num("1.234,56"))
        close(1234.56, ReceiptParser.num("1,234.56"))
        close(1.689, ReceiptParser.num("1,689"))
    }

    @Test
    fun chargingReceipt() {
        val text = """
            EnBW mobility+
            Ladevorgang 12.11.2026
            Energie: 42,35 kWh
            0,59 EUR/kWh
            Gesamtbetrag 24,99 EUR
        """.trimIndent()
        val r = ReceiptParser.parse(text, nowYear = 2026)
        close(42.35, r.amount)
        close(0.59, r.pricePerUnit)
        close(24.99, r.total)
        assertEquals(ELECTRIC, r.fuelType)
        assertEquals("EnBW", r.station)
    }

    @Test
    fun numbersForManualAssignment() {
        val nums = ReceiptParser.numbers("SUMME 76,55\n45,32 l x 1,689\n12:30 Säule 3\n413 158 km")
        val values = nums.map { it.second }
        assertEquals(true, 76.55 in values)
        assertEquals(true, 45.32 in values)
        assertEquals(true, 1.689 in values)
        assertEquals(true, 413158.0 in values)
        assertEquals(false, values.any { it == 12.0 || it == 30.0 || it == 3.0 })
    }

    @Test
    fun ownStationsAreRecognized() {
        val text = "WIKING Tankstelle\nHauptstr. 5\n25899 Niebüll\n40,00 l x 1,699 EUR/l\nSUMME 67,96"
        assertEquals(null, ReceiptParser.parse(text, nowYear = 2026).station)
        assertEquals("Wiking", ReceiptParser.parse(text, nowYear = 2026, ownStations = listOf("Wiking", "Tankstelle")).station)
        assertEquals("Hauptstr. 5, 25899 Niebüll", ReceiptParser.parse(text, nowYear = 2026).address)
    }

    @Test fun premiumFuels() {
        assertEquals("Premium", ReceiptParser.fuelType("Shell V-Power 100"))
        assertEquals("Premium", ReceiptParser.fuelType("Aral Ultimate 102"))
        assertEquals("Super Plus", ReceiptParser.fuelType("Super Plus 98"))
        assertEquals("Premium-Diesel", ReceiptParser.fuelType("V-Power Diesel"))
        assertEquals("Diesel", ReceiptParser.fuelType("Diesel"))
    }

    @Test fun literReadAsBarOrCapitalI() {
        val r = ReceiptParser.parse("Diesel\n40,00 |\n1,629 EUR/I\nSumme 65,16 EUR")
        assertEquals(40.0, r.amount!!, 1e-9)
        assertEquals(1.629, r.pricePerUnit!!, 1e-9)
    }
}
