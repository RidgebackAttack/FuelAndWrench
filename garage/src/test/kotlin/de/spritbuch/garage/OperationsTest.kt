package de.spritbuch.garage

import de.spritbuch.app.DeviceStatus
import de.spritbuch.app.Refuel
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncRequest
import de.spritbuch.app.Trip
import de.spritbuch.app.Vehicle
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Betrieb: Protokoll, Version, nächtliche Sicherung und Zustand der Geräte. */
class OperationsTest {
    private val g = Garage(testConfig(), testDb())

    private suspend fun ApplicationTestBuilder.browser(name: String, admin: Boolean = false): Pair<User, HttpClient> {
        val c = g.users.createLocal(name, admin)
        val web = createClient { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val code = Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)
        web.submitForm("/auth/local", parameters { append("name", name); append("password", c.password); append("code", code) })
        return c.user to web
    }

    @Test
    fun onlyAdminsSeeLogAndNewVersion() = testApplication {
        val updates = Updates("0.13.0") { listOf("latest", "0.9.0", "0.13.0", "0.14.1", "0.14.0") }.apply { check() }
        val garage = Garage(g.cfg, g.db, updates)
        application { garage(garage) }
        val (_, chef) = browser("chef", admin = true)
        val (_, guest) = browser("gast")
        assertTrue("\"update\":\"0.14.1\"" in chef.get("/api/web/state").bodyAsText())
        assertTrue("\"update\":null" in guest.get("/api/web/state").bodyAsText())
        assertEquals(HttpStatusCode.Forbidden, guest.get("/api/web/log").status)
        assertEquals(HttpStatusCode.OK, guest.get("/api/web/state").status)

        val log = Records.json.decodeFromString(LogView.serializer(), chef.get("/api/web/log").bodyAsText()).lines
        assertTrue(log.any { "Anmeldung mit eigenem Konto: gast" in it.text })
        assertTrue(log.any { it.level == "WARN" && "GET /api/web/log → 403" in it.text && "gast" in it.text }, "abgewiesene Anfrage")
        assertFalse(log.any { "/api/web/state" in it.text }, "bloßes Lesen steht nicht darin")
        // Die Seite holt nur Neues
        assertTrue(Records.json.decodeFromString(LogView.serializer(), chef.get("/api/web/log?after=${log.last().id}").bodyAsText()).lines.none { it.id <= log.last().id })
    }

    @Test
    fun versionsAreComparedByNumber() {
        fun latest(current: String, vararg tags: String) = Updates(current) { tags.toList() }.apply { check() }.latest
        assertEquals("0.10.0", latest("0.9.3", "0.9.3", "0.10.0", "latest"))
        assertNull(latest("0.10.0", "0.9.3", "0.10.0"))
        assertNull(latest("dev", "0.10.0"))
        assertNull(latest("0.10.0"))
    }

    @Test
    fun standsAreKeptForFiveWeeks() {
        val today = LocalDate.of(2026, 12, 25)
        val daily = (0L..60).map { today.minusDays(it) }.toSet()
        val kept = (daily - Backups.expired(daily, today)).sortedDescending()
        assertEquals((0L..6).map { today.minusDays(it) }, kept.take(7))
        assertTrue(kept.size in 11..12, "$kept")
        assertTrue(kept.drop(6).zipWithNext().all { (a, b) -> a.toEpochDay() - b.toEpochDay() in 1..7 }, "keine Woche ohne Stand: $kept")
        // Jede Nacht aufgeräumt bleiben die Wochenstände erhalten
        val rolling = (60L downTo 0).fold(emptySet<LocalDate>()) { have, d -> (have + today.minusDays(d)).let { it - Backups.expired(it, today.minusDays(d)) } }
        assertTrue(rolling.size in 11..12 && rolling.min() < today.minusDays(25), "${rolling.sorted()}")
    }

    @Test
    fun standBringsBackWhatWasLost() = testApplication {
        application { garage(g) }
        val (u, web) = browser("anna")
        val car = Vehicle(id = "v", name = "Kombi", manualOdometer = 1000, odoUpdatedAt = 5, updatedAt = 5)
        g.records.save(u.id, SyncData(vehicles = listOf(car), refuels = listOf(Refuel(id = "a", vehicleId = "v", note = "alt", updatedAt = 5), Refuel(id = "b", vehicleId = "v", updatedAt = 5), Refuel(id = "gleich", vehicleId = "v", updatedAt = 5))))
        val night = LocalDateTime.of(2026, 12, 20, 3, 5)
        g.backups.tick(night.minusHours(1))
        assertTrue(g.backups.list(u.id).isEmpty(), "noch nicht Nacht")
        g.backups.tick(night)
        g.backups.tick(night.plusDays(1))
        val stand = g.backups.list(u.id).single()

        // Danach: ein Eintrag überschrieben, einer gelöscht, einer neu, Kilometerstand höher, Name geändert
        val later = System.currentTimeMillis() - 1000
        g.records.save(u.id, SyncData(
            vehicles = listOf(car.copy(name = "Falsch", manualOdometer = 1500, odoUpdatedAt = later, updatedAt = later)),
            refuels = listOf(Refuel(id = "a", vehicleId = "v", note = "falsch", updatedAt = later), Refuel(id = "b", vehicleId = "v", deleted = true, updatedAt = later), Refuel(id = "neu", vehicleId = "v", updatedAt = later)),
        ))
        assertEquals(HttpStatusCode.BadRequest, web.post("/api/web/backup/stands/..%2Fx/restore").status)
        assertTrue("3 Einträge" in web.post("/api/web/backup/stands/${stand.name}/restore").bodyAsText())
        val all = g.records.all(u.id)
        assertEquals("Kombi" to 1500, all.vehicles.single().let { it.name to it.manualOdometer })
        assertEquals(setOf("a", "b", "gleich", "neu"), all.refuels.filter { !it.deleted }.map { it.id }.toSet())
        assertEquals("alt", all.refuels.first { it.id == "a" }.note)
        assertEquals(5, all.refuels.first { it.id == "gleich" }.updatedAt, "Unverändertes bleibt unberührt")
        assertEquals(2, g.backups.list(u.id).size, "der Stand davor ist gesichert")
        assertTrue("unverändert vorhanden" in web.post("/api/web/backup/stands/${stand.name}/restore").bodyAsText())
        g.files.deleteAll(u.id)
        assertTrue(g.backups.list(u.id).isEmpty())
    }

    @Test
    fun devicesReportTheirState() = testApplication {
        application { garage(g) }
        val (u, web) = browser("anna")
        val (_, key) = g.users.addDevice(u.id, "Headunit")
        g.users.addDevice(u.id, "Handy")
        val body = Records.json.encodeToString(SyncRequest.serializer(), SyncRequest(status = DeviceStatus(app = "1.35.0", exit = "zu wenig Arbeitsspeicher")))
        assertEquals(HttpStatusCode.OK, client.post("/api/v1/sync") { header("Authorization", "Bearer $key"); contentType(ContentType.Application.Json); setBody(body) }.status)
        assertTrue("zu wenig Arbeitsspeicher" in web.get("/api/web/state").bodyAsText())
        val devices = client.get("/api/v1/devices") { header("Authorization", "Bearer $key") }.bodyAsText()
        assertTrue("\"name\":\"Handy\"" in devices && "1.35.0" in devices)
        assertEquals("ok", client.get("/health").bodyAsText())
    }

    @Test
    fun gapsInTheTripLog() {
        val u = g.users.create("anna")
        val t = 1_800_000_000_000L
        fun trip(id: String, at: Int, a: Int, b: Int) = Trip(id = id, vehicleId = "v", startTime = t + at * 3_600_000L, endTime = t + at * 3_600_000L + 1000, startKm = a, endKm = b, startPlace = "von $id", endPlace = "bis $id", updatedAt = 5)
        g.records.save(u.id, SyncData(vehicles = listOf(Vehicle(id = "v", updatedAt = 5)), trips = listOf(trip("1", 1, 100, 110), trip("2", 2, 110, 120), trip("3", 3, 145, 150))))
        assertEquals(GapView(t + 2 * 3_600_000L + 1000, t + 3 * 3_600_000L, 120, 145, "bis 2", "von 3"), state(g, u).summaries["v"]!!.gaps.single())
    }
}
