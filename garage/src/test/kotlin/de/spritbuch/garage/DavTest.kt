package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncCrypto
import de.spritbuch.app.SyncData
import de.spritbuch.app.TemplateItem
import io.ktor.client.HttpClient
import io.ktor.client.request.basicAuth
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Die App spricht mit Garage wie mit Nextcloud – hier derselbe Ablauf wie in ihrem Abgleich. */
class DavTest {
    private val g = Garage(testConfig(), testDb())
    private val uid = g.users.createLocal("martin").user.id
    private val key = g.users.addDevice(uid, "Headunit").second

    private fun ApplicationTestBuilder.dav(): HttpClient {
        application { garage(g) }
        return client
    }

    private fun json(d: SyncData) = Records.json.encodeToString(SyncData.serializer(), d).toByteArray()

    /** Die App vergleicht Größe und ETag: Hier darf nichts komprimiert werden. */
    @Test
    fun davStaysUncompressed() = testApplication {
        val c = dav()
        g.records.save(uid, SyncData(refuels = (1..50).map { Refuel(id = "r$it", updatedAt = 1) }))
        val r = c.get("/dav/spritbuch.json") { basicAuth("martin", key); header(HttpHeaders.AcceptEncoding, "gzip") }
        assertEquals(null, r.headers[HttpHeaders.ContentEncoding])
        assertTrue(r.headers[HttpHeaders.ETag]!!.startsWith("\"s"))
    }

    @Test
    fun appLikeRoundTrip() = testApplication {
        val c = dav()
        // Leer: Datei fehlt
        assertEquals(HttpStatusCode.NotFound, c.get("/dav/spritbuch.json") { basicAuth("martin", key) }.status)
        // Erstes Hochladen (If-None-Match: *)
        val first = json(SyncData(refuels = listOf(Refuel(id = "r1", updatedAt = 1))))
        val put = c.put("/dav/spritbuch.json") { basicAuth("martin", key); header(HttpHeaders.IfNoneMatch, "*"); setBody(first) }
        assertEquals(HttpStatusCode.Created, put.status)
        // Größenprüfung der App: HEAD liefert genau die hochgeladene Größe
        val head = c.head("/dav/spritbuch.json") { basicAuth("martin", key) }
        assertEquals(first.size.toString(), head.headers[HttpHeaders.ContentLength])
        // Lesen: gleiche Bytes, ETag passt
        val got = c.get("/dav/spritbuch.json") { basicAuth("martin", key) }
        assertTrue(got.readRawBytes().contentEquals(first))
        val etag = got.headers[HttpHeaders.ETag]!!
        // Mit altem ETag schreiben → 412, mit aktuellem → ok
        val second = json(SyncData(refuels = listOf(Refuel(id = "r1", updatedAt = 1), Refuel(id = "r2", updatedAt = 2))))
        assertEquals(HttpStatusCode.PreconditionFailed, c.put("/dav/spritbuch.json") { basicAuth("x", key); header(HttpHeaders.IfMatch, "\"s0\""); setBody(second) }.status)
        assertEquals(HttpStatusCode.Created, c.put("/dav/spritbuch.json") { basicAuth("x", key); header(HttpHeaders.IfMatch, etag); setBody(second) }.status)
        assertEquals(setOf("r1", "r2"), g.records.all(uid).refuels.map { it.id }.toSet())
    }

    @Test
    fun keyWithSpacesAndLowercaseWorks() = testApplication {
        val c = dav()
        val typed = key.lowercase().replace("-", " ")
        assertEquals(HttpStatusCode.MultiStatus, c.request("/dav/") { method = HttpMethod("PROPFIND"); basicAuth("martin", typed); header("Depth", "1") }.status)
        assertEquals(HttpStatusCode.Unauthorized, c.request("/dav/") { method = HttpMethod("PROPFIND"); basicAuth("martin", "falsch") }.status)
    }

    @Test
    fun foldersAndFiles() = testApplication {
        val c = dav()
        val root = c.request("/dav/") { method = HttpMethod("PROPFIND"); basicAuth("martin", key); header("Depth", "1") }.bodyAsText()
        assertTrue("/dav/photos/" in root && "/dav/routes/" in root && "/dav/attachments/" in root)
        assertEquals(HttpStatusCode.MethodNotAllowed, c.request("/dav/photos") { method = HttpMethod("MKCOL"); basicAuth("martin", key) }.status)
        assertEquals(HttpStatusCode.Created, c.put("/dav/photos/v1_7.jpg") { basicAuth("martin", key); setBody(byteArrayOf(1, 2, 3)) }.status)
        assertEquals("3", c.head("/dav/photos/v1_7.jpg") { basicAuth("martin", key) }.headers[HttpHeaders.ContentLength])
        val list = c.request("/dav/photos") { method = HttpMethod("PROPFIND"); basicAuth("martin", key); header("Depth", "1") }.bodyAsText()
        assertTrue("v1_7.jpg" in list)
        assertEquals(HttpStatusCode.NotFound, c.get("/dav/photos/..%2Fgeheim") { basicAuth("martin", key) }.status)
    }

    @Test
    fun encryptionIsRefused() = testApplication {
        val c = dav()
        assertEquals(HttpStatusCode.NotFound, c.get("/dav/${SyncCrypto.KEY_FILE}") { basicAuth("martin", key) }.status)
        assertEquals(HttpStatusCode.Forbidden, c.put("/dav/${SyncCrypto.KEY_FILE}") { basicAuth("martin", key); setBody(byteArrayOf(1)) }.status)
        val k = SyncCrypto.derive("pw", SyncCrypto.newSalt())
        val enc = SyncCrypto.encrypt(k, json(SyncData()))
        assertEquals(HttpStatusCode.Forbidden, c.put("/dav/spritbuch.json") { basicAuth("martin", key); setBody(enc) }.status)
    }

    @Test
    fun folderFromNextcloudIsIgnored() = testApplication {
        val c = dav()
        c.put("/dav/photos/a.jpg") { basicAuth("martin", key); setBody(byteArrayOf(5)) }
        assertEquals("1", c.head("/dav/FuelAndWrench/photos/a.jpg") { basicAuth("martin", key) }.headers[HttpHeaders.ContentLength])
        assertEquals(HttpStatusCode.MethodNotAllowed, c.request("/dav/FuelAndWrench") { method = HttpMethod("MKCOL"); basicAuth("martin", key) }.status)
    }

    @Test
    fun nestedFolderFromNextcloudIsIgnored() = testApplication {
        val c = dav()
        val data = json(SyncData(refuels = listOf(Refuel(id = "r1", updatedAt = 1))))
        assertEquals(HttpStatusCode.MethodNotAllowed, c.request("/dav/Fahrzeuge/FuelAndWrench/routes") { method = HttpMethod("MKCOL"); basicAuth("martin", key) }.status)
        assertEquals(HttpStatusCode.Created, c.put("/dav/Fahrzeuge/FuelAndWrench/spritbuch.json") { basicAuth("martin", key); setBody(data) }.status)
        assertEquals(HttpStatusCode.Created, c.put("/dav/Fahrzeuge/FuelAndWrench/routes/t.poly") { basicAuth("martin", key); setBody(byteArrayOf(1)) }.status)
        assertTrue(c.get("/dav/spritbuch.json") { basicAuth("martin", key) }.readRawBytes().contentEquals(data))
        assertEquals("1", c.head("/dav/routes/t.poly") { basicAuth("martin", key) }.headers[HttpHeaders.ContentLength])
        // Auch ein Ordner, der wie einer von Garage heißt, geht
        assertEquals(HttpStatusCode.OK, c.get("/dav/photos/spritbuch.json") { basicAuth("martin", key) }.status)
    }

    @Test
    fun uploadCheckSurvivesOtherDevice() = testApplication {
        val c = dav()
        val other = g.users.addDevice(uid, "Tablet").second
        val phone = json(SyncData(refuels = listOf(Refuel(id = "telefon", updatedAt = 1)), reminderTemplates = listOf(TemplateItem("Ölwechsel", 10000))))
        assertEquals(HttpStatusCode.Created, c.put("/dav/spritbuch.json") { basicAuth("martin", key); setBody(phone) }.status)
        // Das Tablet speichert, bevor das Telefon seine Größe prüft
        c.put("/dav/spritbuch.json") { basicAuth("martin", other); setBody(json(SyncData(refuels = listOf(Refuel(id = "tablet", updatedAt = 2))))) }
        assertEquals(phone.size.toString(), c.head("/dav/spritbuch.json") { basicAuth("martin", key) }.headers[HttpHeaders.ContentLength])
        val all = g.records.all(uid)
        assertEquals(setOf("telefon", "tablet"), all.refuels.map { it.id }.toSet())
        assertEquals("Ölwechsel", all.reminderTemplates.single().title)
    }
}
