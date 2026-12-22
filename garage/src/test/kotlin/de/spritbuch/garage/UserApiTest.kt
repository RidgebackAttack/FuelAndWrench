package de.spritbuch.garage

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
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserApiTest {
    private val g = Garage(testConfig(), testDb())

    private suspend fun ApplicationTestBuilder.browser(name: String, password: String, secret: String): HttpClient {
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(secret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", name); append("password", password); append("code", code) })
        return web
    }
    private suspend fun HttpClient.json(path: String, body: String = "{}"): HttpResponse =
        post("/api/web/$path") { contentType(ContentType.Application.Json); setBody(body) }

    @Test
    fun adminManagesUsers() = testApplication {
        application { garage(g) }
        val chef = g.users.createLocal("chef", admin = true)
        val web = browser("chef", chef.password, chef.totpSecret)

        // Anlegen mit eigenem Passwort: Die angezeigten Zugangsdaten funktionieren
        val saved = Records.json.decodeFromString(UserSaved.serializer(), web.json("users", """{"name":"gast","admin":false,"local":true}""").bodyAsText())
        val c = assertNotNull(saved.credentials)
        assertTrue(c.size >= 21 && c.qr.startsWith("M"))
        val guest = browser("gast", c.password, c.totpSecret)
        assertEquals(HttpStatusCode.OK, guest.get("/api/web/state").status)
        assertEquals(HttpStatusCode.BadRequest, web.json("users", """{"name":"gast","admin":false}""").status, "Name ist vergeben")

        // Umbenennen lässt Bestand und Anmeldung stehen
        val u = g.users.byName("gast")!!
        g.records.save(u.id, SyncData(vehicles = listOf(Vehicle(id = "v1", updatedAt = 1))))
        g.files.write(u.id, "attachments", "a.jpg", byteArrayOf(1))
        assertEquals(HttpStatusCode.OK, web.json("users/${u.id}", """{"name":"besuch","admin":false}""").status)
        assertTrue("\"user\":\"besuch\"" in guest.get("/api/web/state").bodyAsText())
        assertTrue("\"vehicles\":1" in web.get("/api/web/users").bodyAsText())

        // Ohne Authelia darf niemand sein Passwort verlieren
        assertEquals(HttpStatusCode.BadRequest, web.delete("/api/web/users/${u.id}/login").status)

        // Löschen nimmt Daten und Dateien mit
        assertEquals(HttpStatusCode.OK, web.delete("/api/web/users/${u.id}").status)
        assertNull(g.users.byId(u.id))
        assertTrue(g.files.list(u.id, "attachments").isEmpty())
    }

    @Test
    fun othersMayNotAndAdminKeepsAccess() = testApplication {
        application { garage(g) }
        val chef = g.users.createLocal("chef", admin = true)
        val other = g.users.createLocal("andere")
        val web = browser("andere", other.password, other.totpSecret)
        assertEquals(HttpStatusCode.Forbidden, web.get("/api/web/users").status)
        assertEquals(HttpStatusCode.Forbidden, web.json("users", """{"name":"x","admin":true}""").status)
        assertEquals(HttpStatusCode.Forbidden, web.json("users/${other.user.id}", """{"name":"andere","admin":true}""").status)
        assertEquals(HttpStatusCode.Forbidden, web.json("users/${chef.user.id}/login").status)
        assertEquals(HttpStatusCode.Forbidden, web.delete("/api/web/users/${chef.user.id}").status)

        val admin = browser("chef", chef.password, chef.totpSecret)
        assertEquals(HttpStatusCode.BadRequest, admin.json("users/${chef.user.id}", """{"name":"chef","admin":false}""").status)
        assertEquals(HttpStatusCode.BadRequest, admin.delete("/api/web/users/${chef.user.id}").status)
    }

    @Test
    fun preparedAccountIsLinkedOnFirstSignIn() {
        val u = g.users.createForOidc("robert", admin = false)
        assertEquals(u.id, g.users.fromOidc("sub-1", "robert", autoCreate = false)?.id)
    }

    @Test
    fun receiptUpload() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("inga")
        val web = browser("inga", c.password, c.totpSecret)
        suspend fun send(data: ByteArray) = web.post("/api/web/attachments") { contentType(ContentType.Application.OctetStream); setBody(data) }
        val ok = send("%PDF-1.4 Beispiel".toByteArray())
        assertEquals(HttpStatusCode.OK, ok.status)
        val name = Records.json.decodeFromString(Uploaded.serializer(), ok.bodyAsText()).name
        assertTrue(name.endsWith(".pdf"))
        assertEquals(HttpStatusCode.OK, web.get("/api/web/files/attachments/$name").status)
        assertEquals(HttpStatusCode.BadRequest, send("<html>".toByteArray()).status)
    }
}
