package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncData
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.post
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
        assertEquals("r1", resp.changes.refuels.single().id)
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
}
