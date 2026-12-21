package de.spritbuch.garage

import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncData
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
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
    }
}
