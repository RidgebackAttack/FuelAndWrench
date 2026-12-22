package de.spritbuch.garage

import com.sun.net.httpserver.HttpServer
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
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Anmeldung und Ordnerauswahl gegen eine nachgestellte Nextcloud, die über echtes HTTP antwortet. */
class NextcloudServerTest {
    private val folders = ConcurrentHashMap.newKeySet<String>().apply { addAll(listOf("Fahrzeuge", "Fahrzeuge/Öl + Reifen")) }
    private val files: MutableMap<String, ByteArray> = ConcurrentHashMap()
    @Volatile private var loginConfirmed = false
    private val cloud = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val base get() = "http://127.0.0.1:${cloud.address.port}"
    private val g = Garage(testConfig(), testDb())

    init {
        cloud.createContext("/") { x ->
            val path = x.requestURI.rawPath
            val root = "/remote.php/dav/files/martin"
            fun answer(code: Int, body: String = "") {
                val b = body.toByteArray()
                x.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong())
                if (b.isNotEmpty()) x.responseBody.write(b)
            }
            val authOk = x.requestHeaders.getFirst("Authorization") == "Basic " + Base64.getEncoder().encodeToString("martin:geheim".toByteArray())
            when {
                path == "/status.php" -> answer(200, """{"installed":true,"version":"35"}""")
                path == "/index.php/login/v2" -> answer(200, """{"poll":{"token":"abc","endpoint":"$base/poll"},"login":"$base/login/flow"}""")
                path == "/poll" -> if (loginConfirmed) answer(200, """{"server":"$base","loginName":"martin","appPassword":"geheim"}""") else answer(404, "[]")
                !authOk -> answer(401)
                !path.startsWith(root) -> answer(404)
                else -> {
                    val name = NextcloudServer.decode(path.removePrefix(root).trim('/'))
                    when (x.requestMethod) {
                        "PROPFIND" -> if (name.isNotEmpty() && name !in folders) answer(404) else {
                            val children = folders.filter { it.substringBeforeLast('/', "") == name }
                            fun entry(p: String) = "<d:response><d:href>$root/${NextcloudServer.encodePath(p)}/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>"
                            answer(207, """<?xml version="1.0"?><d:multistatus xmlns:d="DAV:">${(listOf(name) + children).joinToString("") { entry(it) }}</d:multistatus>""")
                        }
                        "MKCOL" -> { folders += name; answer(201) }
                        "GET" -> files[name]?.let { answer(200, it.decodeToString()) } ?: answer(404)
                        "PUT" -> if (name.substringBeforeLast('/', "") !in folders) answer(409) else { files[name] = x.requestBody.readBytes(); answer(201) }
                        else -> answer(405)
                    }
                }
            }
            x.close()
        }
        cloud.start()
    }

    @AfterTest
    fun stop() = cloud.stop(0)

    private suspend fun ApplicationTestBuilder.web(): HttpClient {
        application { garage(g) }
        val c = g.users.createLocal("martin")
        val web = createClient { install(HttpCookies) }
        web.submitForm("/auth/local", parameters { append("name", "martin"); append("password", c.password); append("code", Totp.codeAt(c.totpSecret, System.currentTimeMillis() / 1000 / 30)) })
        return web
    }

    private suspend fun HttpClient.send(path: String, f: NextcloudForm): HttpResponse =
        post(path) { contentType(ContentType.Application.Json); setBody(Records.json.encodeToString(NextcloudForm.serializer(), f)) }

    @Test
    fun addressesAreSplitAndJoined() {
        val url = NextcloudServer.url("https://c.example/remote.php/dav/files/martin", "Fahrzeuge/Öl + Reifen")
        assertEquals("https://c.example/remote.php/dav/files/martin/Fahrzeuge/%C3%96l%20%2B%20Reifen", url)
        assertEquals("https://c.example" to "Fahrzeuge/Öl + Reifen", NextcloudServer.split(url))
        assertEquals("https://c.example/remote.php/dav/files/martin", NextcloudServer.rootOf(url))
        assertEquals("https://dav.example/ordner" to "", NextcloudServer.split("https://dav.example/ordner"))
        assertEquals("https://c.example", NextcloudServer.normalize(" c.example/ "))
    }

    @Test
    fun loginFolderAndSync() = testApplication {
        val web = web()
        val start = web.send("/api/web/nextcloud/login", NextcloudForm(base))
        assertTrue("/login/flow" in start.bodyAsText())
        assertEquals(HttpStatusCode.NoContent, web.post("/api/web/nextcloud/login/poll").status)
        loginConfirmed = true
        assertTrue("geheim" in web.post("/api/web/nextcloud/login/poll").bodyAsText())

        val access = NextcloudForm(base, "martin", "geheim")
        assertEquals("""{"folders":["Fahrzeuge"]}""", web.send("/api/web/nextcloud/folders", access).bodyAsText())
        assertEquals("""{"folders":["Öl + Reifen"]}""", web.send("/api/web/nextcloud/folders", access.copy(folder = "Fahrzeuge")).bodyAsText())
        assertEquals(HttpStatusCode.OK, web.send("/api/web/nextcloud/folders/new", access.copy(folder = "Fahrzeuge/Neu")).status)
        assertTrue("Fahrzeuge/Neu" in folders)

        assertTrue("\"ok\":true" in web.send("/api/web/nextcloud", access.copy(folder = "Fahrzeuge/Neu")).bodyAsText())
        assertTrue("Fahrzeuge/Neu/spritbuch.json" in files)
        val st = Records.json.decodeFromString(SyncState.serializer(), web.get("/api/web/sync-state").bodyAsText()).nextcloud!!
        assertEquals(Triple(base, "Fahrzeuge/Neu", true), Triple(st.server, st.folder, st.lastOk))
        assertFalse(st.running)
        // Passwort unverändert lassen: gleicher Server ja, anderer Server nein
        assertEquals(HttpStatusCode.OK, web.send("/api/web/nextcloud/folders", access.copy(password = KEEP)).status)
        assertEquals(HttpStatusCode.BadRequest, web.send("/api/web/nextcloud/folders", access.copy(server = "http://localhost:${cloud.address.port}", password = KEEP)).status)
    }

    @Test
    fun errorsAreReadable() = testApplication {
        val web = web()
        val wrong = web.send("/api/web/nextcloud/folders", NextcloudForm(base, "martin", "falsch"))
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
        assertTrue("App-Passwort" in wrong.bodyAsText())
        val missing = web.send("/api/web/nextcloud", NextcloudForm(base, "martin", "geheim", folder = "gibt/es/nicht"))
        assertTrue("Ordner" in missing.bodyAsText() && "\"ok\":false" in missing.bodyAsText())
    }
}
