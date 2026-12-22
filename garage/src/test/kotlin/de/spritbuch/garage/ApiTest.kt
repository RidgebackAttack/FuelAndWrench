package de.spritbuch.garage

import de.spritbuch.app.HU_CATEGORY
import de.spritbuch.app.Refuel
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SpecField
import de.spritbuch.app.Specs
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.SyncResponse
import de.spritbuch.app.Vehicle
import de.spritbuch.app.VehicleDoc
import de.spritbuch.app.VehicleImage
import io.ktor.client.request.basicAuth
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApiTest {
    private val g = Garage(testConfig(), testDb())

    @Test
    fun syncNeedsDeviceToken() = testApplication {
        application { garage(g) }
        assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/sync").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/v1/me") { bearerAuth("gw_falsch") }.status)
    }

    @Test
    fun syncRoundTrip() = testApplication {
        application { garage(g) }
        val uid = g.users.createLocal("martin").user.id
        val (_, token) = g.users.addDevice(uid, "Handy")
        val body = Records.json.encodeToString(SyncRequest.serializer(), SyncRequest(0, SyncData(refuels = listOf(Refuel(id = "r1", updatedAt = 1)))))
        val r = client.post("/api/v1/sync") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        assertEquals(HttpStatusCode.OK, r.status)
        val resp = Records.json.decodeFromString(SyncResponse.serializer(), r.bodyAsText())
        assertTrue(resp.changes.refuels.isEmpty(), "Eigene Änderungen kommen nicht zurück")
        assertEquals("r1", g.records.all(uid).refuels.single().id)
    }

    @Test
    fun webPagesNeedLogin() = testApplication {
        application { garage(g) }
        val noRedirect = createClient { followRedirects = false }
        assertEquals(HttpStatusCode.Found, noRedirect.get("/").status)
        val login = client.get("/login")
        assertEquals(HttpStatusCode.OK, login.status)
        assertTrue("Anmelden" in login.bodyAsText())
        assertEquals("ok", client.get("/health").bodyAsText())
        assertEquals(HttpStatusCode.OK, client.get("/static/app.js").status)
    }

    @Test
    fun webStateAfterLocalLogin() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("martin")
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", "martin"); append("password", c.password); append("code", code) })
        val st = web.get("/api/web/state")
        assertEquals(HttpStatusCode.OK, st.status)
        assertTrue("\"user\":\"martin\"" in st.bodyAsText())
        assertTrue("\"version\":\"$VERSION\"" in st.bodyAsText())
        assertTrue("<script src=\"/static/app.js\">" in web.get("/").bodyAsText())
    }

    @Test
    fun editInBrowser() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("inga")
        g.records.save(c.user.id, SyncData(vehicles = listOf(de.spritbuch.app.Vehicle(id = "v1", updatedAt = 1))))
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", "inga"); append("password", c.password); append("code", code) })
        fun body(d: SyncData) = Records.json.encodeToString(SyncData.serializer(), d)
        val ok = web.post("/api/web/save") {
            contentType(ContentType.Application.Json)
            setBody(body(SyncData(refuels = listOf(Refuel(id = "neu", vehicleId = "v1", odometer = 100, updatedAt = 1)))))
        }
        assertEquals(HttpStatusCode.OK, ok.status)
        val saved = g.records.all(c.user.id).refuels.single()
        assertTrue(saved.updatedAt > 1, "Zeitstempel setzt der Server")
        // Fremdes Fahrzeug wird abgelehnt
        val bad = web.post("/api/web/save") {
            contentType(ContentType.Application.Json)
            setBody(body(SyncData(refuels = listOf(Refuel(id = "x", vehicleId = "fremd")))))
        }
        assertEquals(HttpStatusCode.BadRequest, bad.status)
    }

    @Test
    fun appSignsInThroughTheBrowser() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("robert")
        assertTrue("\"installed\":true" in client.get("/status.php").bodyAsText())
        val start = client.post("/index.php/login/v2").bodyAsText()
        val token = Regex("\"token\":\"([^\"]+)").find(start)!!.groupValues[1]
        val page = Regex("\"login\":\"http://localhost([^\"]+)").find(start)!!.groupValues[1]
        suspend fun poll() = client.submitForm("/login/v2/poll", parameters { append("token", token) })
        assertEquals(HttpStatusCode.NotFound, poll().status)

        // Browser: noch nicht angemeldet → Anmeldung → zurück zur Seite „Gerät verbinden“
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies); followRedirects = false }
        assertEquals("/login", web.get(page).headers["Location"])
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        val back = web.submitForm("/auth/local", parameters { append("name", "robert"); append("password", c.password); append("code", code) })
        assertEquals(page, back.headers["Location"])
        assertTrue("Zugriff erlauben" in web.get(page).bodyAsText())
        assertEquals(HttpStatusCode.NotFound, poll().status)
        web.submitForm(page, parameters { append("name", "Headunit") })

        val key = Regex("\"appPassword\":\"([^\"]+)").find(poll().bodyAsText())!!.groupValues[1]
        assertEquals(HttpStatusCode.NotFound, poll().status, "Schlüssel gibt es nur einmal")
        val me = client.get("/api/v1/me") { bearerAuth(key) }.bodyAsText()
        assertTrue("\"garage\":" in me && "\"device\":\"Headunit\"" in me)
        // Unter dem Nextcloud-Pfad liegt der Ordner der App
        val put = client.put("/remote.php/dav/files/robert/FuelAndWrench/photos/a.jpg") { basicAuth("robert", key); setBody(byteArrayOf(1)) }
        assertEquals(HttpStatusCode.Created, put.status)
        assertTrue("abgelaufen" in web.get(page).bodyAsText())
    }

    @Test
    fun photosWithChosenCrop() {
        val uid = g.users.createLocal("paula").user
        val extra = VehicleImage.encodeList(listOf(VehicleImage(2, largePos = "0,1,1.5"), VehicleImage(3)))
        g.records.save(uid.id, SyncData(vehicles = listOf(Vehicle(id = "v", photoVersion = 1, extraPhotos = extra, updatedAt = 1))))
        listOf("v_1.jpg", "v_2.jpg").forEach { g.files.write(uid.id, "photos", it, byteArrayOf(1)) }
        assertEquals(listOf(PhotoView("v_1.jpg", 50, 50), PhotoView("v_2.jpg", 50, 0)), state(g, uid).photosOf["v"])
    }

    @Test
    fun documentsAndSpecsLikeInTheApp() {
        val uid = g.users.createLocal("doris").user
        val docs = VehicleDoc.encodeList(listOf(VehicleDoc(files = listOf("schein.jpg")), VehicleDoc(type = VehicleDoc.TYPE_OTHER, title = "Garantie", files = listOf("g.pdf"))))
        val specs = Specs.encode(listOf(SpecField(Specs.SECTION, "Motor"), SpecField("oil_spec", "5W-30"), SpecField(Specs.CUSTOM, "42", "Teil")))
        g.records.save(uid.id, SyncData(
            vehicles = listOf(Vehicle(id = "v", documents = docs, specs = specs, updatedAt = 1)),
            services = listOf(ServiceEntry(id = "hu", vehicleId = "v", category = HU_CATEGORY, attachments = "bericht.pdf", updatedAt = 1)),
        ))
        g.files.write(uid.id, "attachments", "schein.jpg", byteArrayOf(1))
        val s = state(g, uid).summaries.getValue("v")
        assertEquals(listOf("Fahrzeugschein", "Garantie", "TÜV-Bericht"), s.documents.map { it.title })
        assertEquals(listOf(true, false, false), s.documents.map { it.pages.single().available })
        val group = s.specs.single()
        assertEquals("Motor" to "engine", group.title to group.kind)
        assertEquals(listOf("Motoröl" to "5W-30", "Teil" to "42"), group.fields.map { it.name to it.value })
    }
}
