package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SyncData
import de.spritbuch.app.Vehicle
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.awt.Color
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts

class BackupAndReceiptTest {
    private val g = Garage(testConfig(), testDb())

    private suspend fun ApplicationTestBuilder.browser(name: String): Pair<User, HttpClient> {
        val c = g.users.createLocal(name)
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", name); append("password", c.password); append("code", code) })
        return c.user to web
    }
    private suspend fun HttpClient.send(path: String, body: ByteArray): HttpResponse = post("/api/web/$path") { contentType(ContentType.Application.OctetStream); setBody(body) }

    @Test
    fun backupMovesToAnotherAccountAndKeepsNewerEntries() = testApplication {
        application { garage(g) }
        val (a, webA) = browser("anna")
        val (b, webB) = browser("bert")
        g.files.write(a.id, "attachments", "x.pdf", byteArrayOf(1, 2, 3))
        g.records.save(a.id, SyncData(
            vehicles = listOf(Vehicle(id = "v", name = "Kombi", updatedAt = 5)), refuels = listOf(Refuel(id = "r", vehicleId = "v", note = "alt", updatedAt = 5)),
            services = listOf(ServiceEntry(id = "s", vehicleId = "v", attachments = "x.pdf", updatedAt = 5)),
        ))
        g.records.save(b.id, SyncData(refuels = listOf(Refuel(id = "r", vehicleId = "v", note = "neu", updatedAt = 9))))
        val zip = webA.get("/api/web/backup").readRawBytes()
        assertEquals(HttpStatusCode.OK, webB.send("backup/part/0", zip.copyOf(100)).status)
        assertEquals(HttpStatusCode.BadRequest, webB.send("backup/part/5", zip).status)
        assertEquals(HttpStatusCode.OK, webB.send("backup/part/100", zip.copyOfRange(100, zip.size)).status)
        val r = webB.post("/api/web/backup/restore")
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue("1 Dateien" in r.bodyAsText())
        assertEquals("neu", g.records.all(b.id).refuels.single().note)
        assertEquals(listOf<Byte>(1, 2, 3), g.files.file(b.id, "attachments", "x.pdf").readBytes().toList())
        // Etwas anderes als eine Sicherung
        webB.send("backup/part/0", "Hallo".toByteArray())
        assertEquals(HttpStatusCode.BadRequest, webB.post("/api/web/backup/restore").status)
    }

    private fun photo(lines: List<String>): ByteArray {
        val img = BufferedImage(700, 80 + lines.size * 50, BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply {
            color = Color(235, 235, 230); fillRect(0, 0, img.width, img.height)
            color = Color(70, 70, 75); font = Font(Font.SANS_SERIF, Font.PLAIN, 34)
            lines.forEachIndexed { i, l -> drawString(l, 40, 70 + i * 50) }
            dispose()
        }
        return ByteArrayOutputStream().also { ImageIO.write(img, "jpg", it) }.toByteArray()
    }

    @Test
    fun receiptIsReadOnTheServer() = testApplication {
        application { garage(g) }
        val (u, web) = browser("paul")
        g.records.save(u.id, SyncData(vehicles = listOf(Vehicle(id = "v", name = "Kombi", defaultFuelType = "Diesel", updatedAt = 1))))
        val year = java.time.LocalDate.now().year
        val r = web.send("receipt/v", photo(listOf("SHELL Station", "Musterweg 12", "24937 Flensburg", "Datum 05.01.$year", "Diesel", "40,00 l", "1,629 EUR/l", "Summe 65,16 EUR")))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val x = Records.json.decodeFromString(ReceiptView.serializer(), r.bodyAsText())
        assertEquals(listOf(40.0, 65.16, "Diesel", "Shell", "EUR", "$year-01-05"), listOf(x.amount, x.total, x.fuelType, x.station, x.currency, x.date))
    }

    @Test
    fun profilePhotoIsPrivate() = testApplication {
        application { garage(g) }
        val (rita, web) = browser("rita")
        val (_, other) = browser("tom")
        assertEquals(HttpStatusCode.NotFound, web.get("/api/web/account/photo").status)
        assertEquals(HttpStatusCode.BadRequest, web.send("account/photo", "%PDF-1.4".toByteArray()).status)
        val image = photo(listOf("Rita"))
        assertEquals(HttpStatusCode.OK, web.send("account/photo", image).status)
        assertTrue(image.contentEquals(web.get("/api/web/account/photo").readRawBytes()))
        assertNotNull(state(g, rita).photo)
        assertEquals(HttpStatusCode.NotFound, other.get("/api/web/account/photo").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/web/users/${rita.id}/photo").status)
        assertEquals(HttpStatusCode.OK, web.delete("/api/web/account/photo").status)
        assertNull(state(g, rita).photo)
    }

    /** Digitaler Bon als PDF: Text wird direkt gelesen, ohne Texterkennung. */
    @Test
    fun pdfReceiptIsRead() = testApplication {
        application { garage(g) }
        val (u, web) = browser("petra")
        g.records.save(u.id, SyncData(vehicles = listOf(Vehicle(id = "v", name = "Kombi", defaultFuelType = "Diesel", updatedAt = 1))))
        val pdf = PDDocument().use { doc ->
            val page = PDPage().also { doc.addPage(it) }
            PDPageContentStream(doc, page).use { c ->
                c.beginText(); c.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f); c.setLeading(16f); c.newLineAtOffset(50f, 700f)
                listOf("TEAM Tankstelle", "Diesel", "40,00 l", "1,629 EUR/l", "Summe 65,16 EUR").forEach { c.showText(it); c.newLine() }
                c.endText()
            }
            ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
        }
        val r = web.send("receipt/v", pdf)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val x = Records.json.decodeFromString(ReceiptView.serializer(), r.bodyAsText())
        assertEquals(listOf(40.0, 65.16, "Diesel", "Team"), listOf(x.amount, x.total, x.fuelType, x.station))
        assertEquals(HttpStatusCode.BadRequest, web.send("receipt/v", "%PDF-kaputt".toByteArray()).status)
    }

    @Test
    fun fuelOnTheReceiptMustFitTheVehicle() {
        val v = Vehicle(id = "v", defaultFuelType = "Super E10")
        assertNull(readReceipt("Diesel 40,00 l", v, emptyList()).fuelType)
        assertNotNull(readReceipt("Super E5 40,00 l", v, emptyList()).fuelType)
    }
}
