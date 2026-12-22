package de.spritbuch.garage

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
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
import jakarta.mail.internet.MimeMultipart
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MailTest {
    private val smtp = GreenMail(ServerSetup(0, "127.0.0.1", ServerSetup.PROTOCOL_SMTP)).apply { start(); setUser("garage@example.org", "geheim") }
    private val g = Garage(testConfig(), testDb())

    @AfterTest fun stop() = smtp.stop()

    private fun mailServer(password: String = "geheim") =
        g.mailer.save(MailConfig("127.0.0.1", smtp.smtp.port, "none", "garage@example.org", password, "garage@example.org"))

    private fun code(secret: String) = Totp.codeAt(secret, System.currentTimeMillis() / 1000 / 30)
    private fun ApplicationTestBuilder.fresh() = createClient { install(HttpCookies) }
    private suspend fun HttpClient.signIn(name: String, password: String, secret: String) =
        submitForm("/auth/local", parameters { append("name", name); append("password", password); append("code", code(secret)) })
    private suspend fun HttpClient.json(path: String, body: String = "{}"): HttpResponse = post("/api/web/$path") { contentType(ContentType.Application.Json); setBody(body) }
    private suspend fun HttpClient.signedIn() = "\"version\"" in get("/api/web/state").bodyAsText()

    /** Klartext der n-ten Mail. */
    private fun text(n: Int): String {
        assertTrue(smtp.waitForIncomingEmail(10_000, n + 1), "Mail ${n + 1} fehlt")
        return (smtp.receivedMessages[n].content as MimeMultipart).getBodyPart(0).content.toString()
    }
    private fun link(n: Int) = Regex("""http://localhost(/zugang/\S+)""").find(text(n))!!.groupValues[1]

    @Test
    fun forgottenPasswordNeedsLinkAndCode() = testApplication {
        application { garage(g) }
        mailServer()
        val c = g.users.createLocal("paula")
        g.users.setEmail(c.user.id, "paula@example.org")
        val old = fresh().also { it.signIn("paula", c.password, c.totpSecret) }
        assertTrue(old.signedIn())
        client.get("/login").bodyAsText().let { assertTrue("Passwort vergessen?" in it, it) }

        // Unbekannt oder bekannt: dieselbe Antwort
        val unknown = client.submitForm("/vergessen", parameters { append("name", "niemand") }).bodyAsText()
        assertEquals(unknown, client.submitForm("/vergessen", parameters { append("name", "PAULA@example.org") }).bodyAsText())
        val page = link(0)
        assertEquals(1, smtp.receivedMessages.size)
        assertEquals("no-referrer", client.get(page).headers["Referrer-Policy"])

        suspend fun set(password: String, repeat: String, code: String) =
            client.submitForm(page, parameters { append("password", password); append("repeat", repeat); append("code", code) }).bodyAsText()
        assertTrue("mindestens 10" in set("kurz", "kurz", code(c.totpSecret)))
        assertTrue("verschieden" in set("langes Passwort", "anderes Passwort", code(c.totpSecret)))
        assertTrue("Code stimmt nicht" in set("langes Passwort", "langes Passwort", "000000"))
        assertNotNull(g.users.checkLocal("paula", c.password, code(c.totpSecret)), "bis dahin gilt das alte")
        assertTrue("gespeichert" in set("langes Passwort", "langes Passwort", code(c.totpSecret)))

        assertNull(g.users.checkLocal("paula", c.password, code(c.totpSecret)))
        assertNotNull(g.users.checkLocal("paula", "langes Passwort", code(c.totpSecret)))
        assertFalse(old.signedIn(), "alte Anmeldungen enden")
        assertTrue("abgelaufen" in client.get(page).bodyAsText(), "nur einmal")
        assertTrue("neu festgelegt" in text(1))
    }

    @Test
    fun invitationSetsUpPasswordAndCode() = testApplication {
        application { garage(g) }
        mailServer()
        val chef = g.users.createLocal("chef", admin = true)
        val web = fresh().also { it.signIn("chef", chef.password, chef.totpSecret) }
        val r = web.json("users", """{"name":"gast","admin":false,"local":true,"email":"gast@example.org","invite":true}""").bodyAsText()
        assertTrue("verschickt" in r && chef.password !in r, r)
        assertFalse(g.users.byName("gast")!!.hasLocalLogin, "erst nach dem Einrichten")
        val page = link(0)
        val secret = client.get(page).bodyAsText().let { Regex("secret=([A-Z2-7]+)").find(it)!!.groupValues[1] }
        client.submitForm(page, parameters { append("password", "Kaffeetasse 7"); append("repeat", "Kaffeetasse 7"); append("code", code(secret)) })
        assertTrue(fresh().also { it.signIn("gast", "Kaffeetasse 7", secret) }.signedIn())
    }

    @Test
    fun failedInvitationKeepsTheAccountAndSaysWhy() = testApplication {
        application { garage(g) }
        mailServer(password = "falsch")
        val chef = g.users.createLocal("chef", admin = true)
        val web = fresh().also { it.signIn("chef", chef.password, chef.totpSecret) }
        assertTrue("lehnt die Anmeldung ab" in web.json("users", """{"name":"gast","admin":false,"email":"gast@example.org","invite":true}""").bodyAsText())
        assertNotNull(g.users.byName("gast"))
    }

    @Test
    fun settingsAreForAdminsAndKeepThePasswordSecret() = testApplication {
        application { garage(g) }
        val chef = g.users.createLocal("chef", admin = true)
        val other = g.users.createLocal("andere")
        val web = fresh().also { it.signIn("chef", chef.password, chef.totpSecret) }
        assertFalse("Passwort vergessen?" in client.get("/login").bodyAsText())
        fun body(host: String, password: String) = """{"host":"$host","port":${smtp.smtp.port},"security":"none","username":"garage@example.org","password":"$password","from":"garage@example.org"}"""
        assertEquals(HttpStatusCode.OK, web.json("mail", body("127.0.0.1", "geheim")).status)
        assertFalse("geheim" in web.get("/api/web/mail").bodyAsText())
        // Unverändertes Passwort bleibt, geht aber nicht an einen anderen Server
        assertEquals(HttpStatusCode.OK, web.json("mail", body("127.0.0.1", "\\u0000keep")).status)
        assertEquals(HttpStatusCode.BadRequest, web.json("mail", body("mail.fremd.example", "\\u0000keep")).status)
        assertEquals(HttpStatusCode.OK, web.json("mail/test", """{"email":"chef@example.org"}""").status)
        assertTrue("funktioniert" in text(0))
        val guest = fresh().also { it.signIn("andere", other.password, other.totpSecret) }
        assertEquals(HttpStatusCode.Forbidden, guest.get("/api/web/mail").status)
        assertEquals(HttpStatusCode.Forbidden, guest.json("mail", body("x.example", "x")).status)
        assertEquals(HttpStatusCode.Forbidden, guest.json("mail/test", """{"email":"a@example.org"}""").status)
    }

    @Test
    fun changingThePasswordKeepsOnlyThisBrowser() = testApplication {
        application { garage(g) }
        val c = g.users.createLocal("inga")
        val here = fresh().also { it.signIn("inga", c.password, c.totpSecret) }
        val there = fresh().also { it.signIn("inga", c.password, c.totpSecret) }
        assertEquals(HttpStatusCode.BadRequest, here.json("account/password", """{"old":"falsch","new":"Neues Passwort 1"}""").status)
        assertEquals(HttpStatusCode.OK, here.json("account/password", """{"old":"${c.password}","new":"Neues Passwort 1"}""").status)
        assertTrue(here.signedIn())
        assertFalse(there.signedIn())
    }

    @Test
    fun floodingOneAccountIsLimited() {
        mailServer()
        val u = g.users.createLocal("otto").user
        g.users.setEmail(u.id, "otto@example.org")
        repeat(8) { kotlinx.coroutines.runBlocking { g.letters.forgotten("otto").join() } }
        assertTrue(smtp.waitForIncomingEmail(10_000, 4))
        Thread.sleep(500)
        assertEquals(4, smtp.receivedMessages.size)
    }

    @Test
    fun linksExpireAndAddressesAreChecked() {
        var now = 1_000L
        val u = g.users.createLocal("ida").user
        val links = AccessLinks(g.db, g.users) { now }
        val first = links.forReset(u)
        val second = links.forReset(u)
        assertNull(links.open(first), "nur der neueste gilt")
        now += AccessLinks.RESET_MS + 1
        assertNull(links.open(second))
        listOf("ohne", "a@b", "a@b.de\nBcc: x@y.de", "a@b.de, c@d.de").forEach { assertFailsWith<IllegalArgumentException> { Mailer.address(it) } }
        assertTrue("&lt;b&gt;" in Mailer.html(Letter("<b>", listOf("x"))))
    }
}
