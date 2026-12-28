package de.spritbuch.garage

import de.spritbuch.app.Expense
import de.spritbuch.app.HU_CATEGORY
import de.spritbuch.app.OIL_TOPUP
import de.spritbuch.app.Refuel
import de.spritbuch.app.ServiceEntry
import de.spritbuch.app.SpecField
import de.spritbuch.app.Specs
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.SyncResponse
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import de.spritbuch.app.VehicleDoc
import de.spritbuch.app.VehicleImage
import de.spritbuch.garage.export.Content
import io.ktor.client.request.basicAuth
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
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
    fun assetsAreCompressedAndOnlySentWhenNew() = testApplication {
        application { garage(g) }
        val gz = client.get("/static/app.js") { header(HttpHeaders.AcceptEncoding, "gzip") }
        assertEquals("gzip", gz.headers[HttpHeaders.ContentEncoding])
        val plain = client.get("/static/app.js")
        assertTrue("async function reload()" in plain.bodyAsText())
        val again = client.get("/static/app.js") { header(HttpHeaders.IfNoneMatch, plain.headers[HttpHeaders.ETag]!!) }
        assertEquals(HttpStatusCode.NotModified, again.status)
        assertEquals(HttpStatusCode.OK, client.get("/static/app.js") { header(HttpHeaders.IfNoneMatch, "\"alt\"") }.status)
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
        // Jede Datei, die die Seite lädt, muss es auch geben
        val files = Regex("(?:src|href)=\"(/static/[^\"]+)\"").findAll(web.get("/").bodyAsText()).map { it.groupValues[1] }.toList()
        assertTrue("/static/app.js" in files)
        files.forEach { assertEquals(HttpStatusCode.OK, client.get(it).status, it) }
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
    fun arrangeVehiclesInBrowser() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("otto")
        g.records.save(c.user.id, SyncData(vehicles = listOf("a", "b", "c").map { Vehicle(id = it, name = it, archived = it == "c", updatedAt = 1) }))
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", "otto"); append("password", c.password); append("code", code) })
        fun order() = state(g, c.user).data.vehicles.map { it.id }
        assertEquals(listOf("a", "b", "c"), order())
        val ok = web.post("/api/web/vehicles/order") { contentType(ContentType.Application.Json); setBody("""{"ids":["b","a"]}""") }
        assertEquals(HttpStatusCode.OK, ok.status)
        assertEquals(listOf("b", "a", "c"), order())
        assertTrue(g.records.all(c.user.id).vehicles.all { it.updatedAt == 1L }, "Nur der Platz ist neu")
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
        assertEquals(listOf(PhotoView("v_1.jpg", "0,0,1", "0,0,1"), PhotoView("v_2.jpg", "0,1,1.5", "0,0,1")), state(g, uid).photosOf["v"])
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

    @Test
    fun analysisLikeInTheApp() {
        val uid = g.users.createLocal("rosa").user
        val now = System.currentTimeMillis()
        g.records.save(uid.id, SyncData(
            vehicles = listOf(Vehicle(id = "v", updatedAt = 1), Vehicle(id = "leer", updatedAt = 1)),
            refuels = listOf(
                Refuel(id = "a", vehicleId = "v", timestamp = now - 2, odometer = 1_000, amount = 40.0, totalPrice = 60.0, updatedAt = 1),
                Refuel(id = "b", vehicleId = "v", timestamp = now - 1, odometer = 1_600, amount = 40.0, totalPrice = 70.0, updatedAt = 1),
            ),
            services = listOf(ServiceEntry(id = "oel", vehicleId = "v", timestamp = now, odometer = 1_600, category = OIL_TOPUP, oilAmount = 0.6, cost = 10.0, updatedAt = 1)),
            expenses = listOf(Expense(id = "e", vehicleId = "v", timestamp = now, amount = 30.0, updatedAt = 1)),
        ))
        val summaries = state(g, uid).summaries
        val a = summaries.getValue("v").analysis
        assertEquals(mapOf("b" to 600), a.distances)
        assertEquals(170.0, a.forecast!!.soFar)
        assertEquals(170.0 / 600, a.forecast.perKm)
        assertEquals(1.0, a.oil.single().per1000)
        assertEquals(null, summaries.getValue("leer").analysis.forecast)
    }

    @Test
    fun exportInEveryFormat() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("erna")
        val other = g.users.createLocal("otto").user
        g.records.save(other.id, SyncData(vehicles = listOf(Vehicle(id = "fremd", updatedAt = 1))))
        val docs = VehicleDoc.encodeList(listOf(VehicleDoc(files = listOf("schein.pdf"))))
        g.records.save(c.user.id, SyncData(
            vehicles = listOf(Vehicle(id = "v", name = "Müllers Kombi", documents = docs, updatedAt = 1)),
            refuels = listOf(
                Refuel(id = "r1", vehicleId = "v", timestamp = 1_700_000_000_000, odometer = 1000, amount = 40.0, totalPrice = 70.0, stationBrand = "A & B <C>", updatedAt = 1),
                Refuel(id = "r2", vehicleId = "v", timestamp = 1_780_000_000_000, odometer = 1500, amount = 30.5, totalPrice = 55.25, note = "ok 🚗", updatedAt = 1),
            ),
            trips = listOf(Trip(id = "t", vehicleId = "v", startTime = 1_780_000_000_000, endTime = 1_780_000_600_000, endKm = 9, route = true, updatedAt = 1)),
        ))
        g.files.write(c.user.id, "routes", "t.poly", "_p~iF~ps|U_ulLnnqC".toByteArray())
        g.files.write(c.user.id, "attachments", "schein.pdf", byteArrayOf(7))
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", "erna"); append("password", c.password); append("code", code) })

        val start = mapOf("pdf" to "%PDF", "odt" to "PK", "ods" to "PK", "docx" to "PK", "xlsx" to "PK")
        for (content in Content.entries) for ((ext, magic) in start) {
            val r = web.get("/api/web/export/${content.slug}?vehicle=v&format=$ext")
            assertEquals(HttpStatusCode.OK, r.status, "$content $ext")
            assertTrue(String(r.readRawBytes(), Charsets.ISO_8859_1).startsWith(magic), "$content $ext")
        }
        val csv = web.get("/api/web/export/betankungen?vehicle=v&format=csv&year=2026&zone=Europe/Berlin")
        assertEquals("attachment; filename*=utf-8''M%C3%BCllers_Kombi-Betankungen-2026.csv", csv.headers["Content-Disposition"]?.replace("UTF-8", "utf-8"))
        val lines = csv.bodyAsText().trim().lines()
        assertEquals(2, lines.size, "nur das gewählte Jahr")
        // Verbrauch der ersten Betankung im Jahr rechnet mit der letzten davor
        assertTrue(";1500;30,50;" in lines[1] && ";55,25;6,10;" in lines[1], lines[1])
        assertTrue("<trkpt lat=\"38.5\"" in web.get("/api/web/export/fahrtenbuch?vehicle=v&format=gpx").bodyAsText())
        // Vorschau: erste Seite eines echten PDF als Bild; beschädigte Datei ohne Vorschau
        g.files.write(c.user.id, "attachments", "akte.pdf", web.get("/api/web/export/akte?vehicle=v&format=pdf").readRawBytes())
        val preview = web.get("/api/web/preview/akte.pdf")
        assertEquals(ContentType.Image.JPEG, preview.contentType())
        assertEquals(560, javax.imageio.ImageIO.read(preview.readRawBytes().inputStream()).height)
        assertEquals(HttpStatusCode.NotFound, web.get("/api/web/preview/schein.pdf").status)
        assertEquals(listOf("akte.pdf.jpg"), g.files.preview(c.user.id, "akte.pdf").parentFile.list()?.toList())
        assertEquals(HttpStatusCode.OK, web.get("/api/web/export/dokumente?vehicle=v&format=zip").status)
        assertEquals(HttpStatusCode.OK, web.get("/api/web/export/auswertung?format=pdf").status)
        assertEquals(HttpStatusCode.BadRequest, web.get("/api/web/export/akte?vehicle=fremd&format=pdf").status)
        assertEquals(HttpStatusCode.BadRequest, web.get("/api/web/export/akte?vehicle=v&format=exe").status)
    }

    @Test
    fun importThroughTheBrowser() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("ida")
        g.records.save(c.user.id, SyncData(vehicles = listOf(Vehicle(id = "v", updatedAt = 1))))
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", "ida"); append("password", c.password); append("code", code) })
        suspend fun post(path: String, body: String = "{}") = web.post("/api/web/import$path") { contentType(ContentType.Application.Json); setBody(body) }
        val csv = java.util.Base64.getEncoder().encodeToString("Datum;Kostenart;Gesamtkosten\n01.02.2026;Parkgebühren;4,50\n".toByteArray())
        val shown = post("/preview", """{"vehicleId":"v","data":"$csv"}""").bodyAsText()
        assertTrue(g.records.all(c.user.id).expenses.isEmpty(), "Vorschau speichert nichts")
        val items = Regex(""""items":(\[.*?\])""").find(shown)!!.groupValues[1]
        assertEquals(HttpStatusCode.OK, post("", """{"items":$items}""").status)
        assertEquals("Parken" to 4.5, g.records.all(c.user.id).expenses.single().let { it.category to it.amount })
        assertEquals(HttpStatusCode.OK, post("/undo").status)
        assertTrue(g.records.all(c.user.id).expenses.single().deleted)
        assertEquals(HttpStatusCode.BadRequest, post("/undo").status)
    }
}
