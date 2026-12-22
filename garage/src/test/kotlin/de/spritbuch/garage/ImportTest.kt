package de.spritbuch.garage

import de.spritbuch.app.Expense
import de.spritbuch.app.CsvImport
import de.spritbuch.app.Refuel
import de.spritbuch.app.Reminder
import de.spritbuch.app.SyncData
import de.spritbuch.app.Vehicle
import de.spritbuch.garage.importing.ImportItem
import de.spritbuch.garage.importing.ImportPreview
import de.spritbuch.garage.importing.ImportRequest
import de.spritbuch.garage.importing.Imports
import java.util.Base64
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Import: Formate, Abgleich mit dem Bestand, Folgen und Zurücknehmen (alle Daten erfunden). */
class ImportTest {
    private fun day(s: String) = CsvImport.parseDate(s, "", TimeZone.getTimeZone("Europe/Berlin"))!!
    private val data = SyncData(
        vehicles = listOf(Vehicle(id = "v", name = "Kombi", plate = "AB-CD 123", defaultFuelType = "Diesel"), Vehicle(id = "m", name = "Bike", plate = "AB-XY 99")),
        refuels = listOf(Refuel(id = "r", vehicleId = "v", timestamp = day("03.03.2026"), odometer = 1000, amount = 50.0, totalPrice = 85.12)),
        expenses = listOf(Expense(id = "w", vehicleId = "v", category = "Wäsche", timestamp = day("10.03.2026"), amount = 14.9)),
        reminders = listOf(Reminder(id = "o", vehicleId = "v", title = "Ölwechsel", lastDoneKm = 100)),
    )

    private fun preview(text: String, kind: String = "") =
        Imports(data, ImportRequest("v", kind, "Europe/Berlin", Base64.getEncoder().encodeToString(text.toByteArray()))).preview()
    private fun ImportPreview.brief() = items.map { it.target to it.amount }

    @Test
    fun bankCsvFindsWhatBelongsToTheCar() {
        val p = preview(
            """
            "Girokonto";"DE00"
            "Kontostand vom 01.04.2026:";"1.000,00 €"

            "Buchungsdatum";"Wertstellung";"Status";"Zahlungspflichtige*r";"Zahlungsempfänger*in";"Verwendungszweck";"Umsatztyp";"IBAN";"Betrag (€)";"Gläubiger-ID"
            "13.03.26";"12.03.26";"Gebucht";"Ich";"Waschstrasse Nord";"Kartenzahlung";"Ausgang";"";"-14,9";""
            "12.03.26";"12.03.26";"Gebucht";"Ich";"Waschstrasse Nord";"Kartenzahlung";"Ausgang";"";"-14,9";""
            "05.03.26";"05.03.26";"Gebucht";"Ich";"ARAL STATION MUSTER";"VISA";"Ausgang";"";"-85,12";""
            "09.02.26";"09.02.26";"Gebucht";"Ich";"Bundeskasse";"Kfz-Steuer fuer AB-XY 99";"Ausgang";"DE1";"-1.391,00";""
            "08.02.26";"08.02.26";"Gebucht";"Ich";"Star Pizza";"Lecker";"Ausgang";"";"-20,00";""
            "01.02.26";"01.02.26";"Gebucht";"Firma";"Ich";"Gehalt";"Eingang";"";"2.000,00";""
            """.trimIndent(),
        )
        assertEquals("konto", p.kind)
        assertEquals(listOf("expense:Wäsche" to 14.9, "expense:Wäsche" to 14.9, "refuel" to 85.12, "expense:Steuer" to 1391.0, "" to 20.0), p.brief())
        // Ein Eintrag deckt nur eine der beiden gleich teuren Wäschen
        assertNull(p.items[0].duplicate)
        assertEquals("Wäsche 10.03.2026", p.items[1].duplicate)
        assertEquals("Betankung 03.03.2026", p.items[2].duplicate)
        assertEquals("m", p.items[3].vehicleId, "Kennzeichen im Verwendungszweck")
        assertEquals(day("09.02.2026"), p.items[3].timestamp)
    }

    @Test
    fun otherStatementFormats() {
        assertEquals(
            listOf("refuel" to 70.0, "expense:Parken" to 12.5),
            preview("Id;OwnrAcctIBAN;BookgDt;ValDt;Amt;AmtCcy;CdtDbtInd;RmtInf;RmtdNm\n1;DE;2026-02-03;2026-02-03;12.50;EUR;DBIT;Ticket 5;Contipark\n2;DE;2026-02-04;2026-02-03;70.00;EUR;DBIT;Tankstelle 4711;Team energie\n").brief(),
        )
        val camt = preview("""<?xml version="1.0" encoding="UTF-8"?><Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08"><BkToCstmrStmt><Stmt><Ntry><Amt Ccy="EUR">49.99</Amt><CdtDbtInd>DBIT</CdtDbtInd><BookgDt><Dt>2026-04-01</Dt></BookgDt><NtryDtls><TxDtls><RltdPties><Cdtr><Pty><Nm>TÜV NORD</Nm></Pty></Cdtr></RltdPties><RmtInf><Ustrd>Rechnung 1</Ustrd></RmtInf></TxDtls></NtryDtls></Ntry></Stmt></BkToCstmrStmt></Document>""")
        assertEquals(listOf("service:HU/AU" to 49.99), camt.brief())
        assertEquals("TÜV NORD" to "Rechnung 1", camt.items[0].title to camt.items[0].note)
        val mt = preview(":20:S\r\n:61:2603050305DR85,12NMSCNONREF\r\n:86:106?00KARTE?20EREF+1SVWZ+JET Tank?21stelle?32JET TANKSTE?33LLE 12\r\n:61:2603060306CR10,00NMSC\r\n:86:166?20Hallo\r\n-")
        assertEquals(listOf("refuel" to 85.12), mt.brief())
        assertEquals("JET Tankstelle", mt.items[0].note)
    }

    /** Verweise auf Dateien des Servers in einer XML-Datei dürfen nicht gelesen werden. */
    @Test
    fun xmlMayNotReadServerFiles() {
        assertFailsWith<Exception> { preview("""<!DOCTYPE a [<!ENTITY x SYSTEM "file:///etc/passwd">]><a><BkToCstmrStmt>&x;</BkToCstmrStmt></a>""") }
    }

    @Test
    fun tablesFromSpritmonitor() {
        val p = preview("Datum;Km-Stand;Teil-Km;Spritmenge;Kosten;Währung;Tankart;Reifen;Strecken;Fahrweise;Kraftstoff;Bemerkung;Tankstelle\n03.03.2026;1000,00;0,00;50,00;85,12;\"EUR\";1;1;2;1;1;\"\";\"Aral\"\n15.04.2026;1700,00;700,00;52,50;600,00;\"DKK\";1;1;2;1;1;\"\";\"Team\"\n")
        assertEquals("betankungen", p.kind)
        assertEquals("Betankung 03.03.2026", p.items[1].duplicate)
        assertEquals("Diesel", p.items[0].refuel!!.fuelType)
        assertEquals(80.43, p.items[0].amount, 0.01)
        assertEquals(listOf("DKK"), p.rates.map { it.currency })
        assertEquals(listOf("service:Wartung" to 199.0, "expense:Wäsche" to 14.9), preview("Datum;Km-Stand;Kostenart;Gesamtkosten;Währung;Bemerkung;Wiederholung\n10.03.2026;;Wagenpflege;14,90;\"EUR\";\"\";0\n11.03.2026;1200;Wartung;199,00;\"EUR\";\"\";0\n").brief())
        assertNotNull(preview("%PDF-1.4").error)
        assertNotNull(preview("a;b\n1;2").error)
    }

    @Test
    fun takingOverAndUndo() {
        val items = preview("Datum;Km-Stand;Titel;Kategorie;Kosten;Werkstatt;Notiz\n10.03.2026;1300;Ölwechsel;Wartung;99,5;Meier;x\n").items
        val new = Imports.build(items, data, 99)
        assertEquals("Meier", new.services.single().workshop)
        assertEquals(1300, new.reminders.single().lastDoneKm)
        assertEquals(1300, new.vehicles.single().manualOdometer)
        val undo = Imports.undo(new, data, 100)
        assertTrue(undo.services.single().deleted)
        assertEquals(100, undo.reminders.single().lastDoneKm)
        assertEquals(0, undo.vehicles.single().manualOdometer)
        // Tankvorgang aus dem Kontoauszug und fremdes Fahrzeug gehen nicht durch
        assertFailsWith<IllegalArgumentException> { Imports.build(listOf(ImportItem("refuel", "v", 1, "Aral", 10.0)), data, 1) }
        assertFailsWith<IllegalArgumentException> { Imports.build(listOf(ImportItem("expense:Parken", "x", 1, "", 10.0)), data, 1) }
        assertFailsWith<IllegalArgumentException> { Imports.build(listOf(ImportItem("", "v", 1, "", 10.0)), data, 1) }
    }
}
