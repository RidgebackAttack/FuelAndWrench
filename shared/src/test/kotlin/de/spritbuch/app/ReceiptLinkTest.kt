package de.spritbuch.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReceiptLinkTest {
    @Test fun onlyWebLinks() {
        assertEquals("https://bon.example.org/de/123?x=1", ReceiptLink.url(" https://bon.example.org/de/123?x=1\n"))
        assertEquals("https://bon.example.org/1", ReceiptLink.url("http://bon.example.org/1"))
        assertNull(ReceiptLink.url("WIFI:S:Gast;T:WPA;P:geheim;;"))
        assertNull(ReceiptLink.url("file:///data/x.pdf"))
        assertNull(ReceiptLink.url("https://shell.de@bon.example.org/1"))
        assertNull(ReceiptLink.url("Danke für Ihren Einkauf"))
    }

    @Test fun fiscalCodeOfPrintedReceipts() {
        val qr = "V0;KASSE-1;Kassenbeleg-V1;Beleg^75.33_0.00_0.00_0.00_0.00^75.33:Unbar;1;2;2026-12-01T10:00:00.000Z;2026-12-01T10:00:01.000Z;ecdsa-plain-SHA256;unixTime;abc;def"
        assertTrue(ReceiptLink.isFiscal(qr))
        assertNull(ReceiptLink.url(qr))
        assertFalse(ReceiptLink.isFiscal("https://bon.example.org/V0;"))
    }

    @Test fun findsThePdfOnThePage() {
        val html = """
            <a href="/files/Datenschutz.pdf">Datenschutz</a> <a href='/agb.pdf'>AGB</a>
            <a class="btn" href="download/4711.pdf?lang=de&amp;t=1">Herunterladen</a>
            <a href="/bon/4711/pdf">PDF</a> <script>window.bon={"url":"https:\/\/cdn.example.org\/b\/4711.pdf"}</script>
            <a href="http://unsicher.example.org/x.pdf">x</a> <img src="/img/pdf-icon.png">
        """
        assertEquals(
            listOf("https://bon.example.org/de/download/4711.pdf?lang=de&t=1", "https://bon.example.org/bon/4711/pdf", "https://cdn.example.org/b/4711.pdf"),
            ReceiptLink.pdfLinks(html, "https://bon.example.org/de/4711"),
        )
    }

    @Test fun refuelReceiptsCountAsUsedFiles() {
        val d = SyncData(
            refuels = listOf(Refuel(id = "r", vehicleId = "a", attachments = "bon.pdf|2.jpg"), Refuel(id = "x", vehicleId = "a", attachments = "weg.pdf", deleted = true)),
            expenses = listOf(Expense(id = "e", vehicleId = "b", attachments = "e.jpg")),
        )
        assertEquals(setOf("bon.pdf", "2.jpg", "e.jpg"), SyncFiles.referenced(d).getValue(SyncFiles.ATTACHMENTS))
        assertEquals(setOf("bon.pdf", "2.jpg"), SyncFiles.attachments(d) { it == "a" })
    }
}
