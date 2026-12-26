package de.spritbuch.garage

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Nextcloud-Server: Adressen zusammensetzen, erkennen und anmelden – gleiche Regeln wie in der App. */
object NextcloudServer {
    private const val FILES = "/remote.php/dav/files/"
    private const val UA = "Fuel & Wrench Garage"
    private val json = Json { ignoreUnknownKeys = true }
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build()

    @Serializable private data class ServerStatus(val installed: Boolean = false)
    @Serializable private data class Poll(val token: String, val endpoint: String)
    @Serializable private data class LoginInfo(val poll: Poll, val login: String)

    /** Laufende Anmeldung im Browser: Anmeldeseite sowie Token und Adresse zum Abfragen. */
    class Login(val loginUrl: String, val token: String, val endpoint: String)

    @Serializable data class LoginResult(val loginName: String, val appPassword: String)

    fun normalize(raw: String): String {
        val s = raw.trim().trimEnd('/')
        require(s.isNotEmpty()) { "Bitte die Adresse des Servers eintragen." }
        val url = if (s.startsWith("http://") || s.startsWith("https://")) s else "https://$s"
        require(runCatching { URI.create(url).host }.getOrNull() != null) { "Die Adresse des Servers ist ungültig." }
        return url
    }

    /** Pfad-Teile URL-kodieren, Schrägstriche bleiben erhalten. */
    fun encodePath(path: String): String =
        path.split("/").filter { it.isNotEmpty() }.joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun decode(s: String): String = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    /** WebDAV-Stamm: bei Nextcloud der Dateibereich des Benutzers, sonst die Adresse selbst. */
    fun root(server: String, user: String): String = if (isNextcloud(server)) server + FILES + encodePath(user) else server

    fun url(root: String, folder: String): String = listOf(root, encodePath(folder)).filter { it.isNotEmpty() }.joinToString("/")

    /** Gespeicherte Adresse für die Anzeige zerlegen: Server und Ordner. */
    fun split(url: String): Pair<String, String> {
        val i = url.indexOf(FILES)
        if (i < 0) return url to ""
        return url.take(i) to decode(url.substring(i + FILES.length).substringAfter('/', "").trim('/'))
    }

    /** WebDAV-Stamm einer gespeicherten Adresse (ohne den gewählten Ordner). */
    fun rootOf(url: String): String {
        val i = url.indexOf(FILES)
        return if (i < 0) url else url.take(i) + FILES + url.substring(i + FILES.length).substringBefore('/')
    }

    private fun isNextcloud(server: String): Boolean = runCatching {
        val r = http.send(request("$server/status.php").GET().build(), HttpResponse.BodyHandlers.ofString())
        r.statusCode() == 200 && json.decodeFromString(ServerStatus.serializer(), r.body()).installed
    }.getOrDefault(false)

    /** Nextcloud Login Flow v2: Anmeldeseite für den Browser anfordern. */
    fun startLogin(server: String): Login {
        val r = http.send(request("$server/index.php/login/v2").POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString())
        if (r.statusCode() !in 200..299) throw IOException("Unter dieser Adresse antwortet keine Nextcloud (Fehler ${r.statusCode()}).")
        val i = runCatching { json.decodeFromString(LoginInfo.serializer(), r.body()) }.getOrNull()
            ?: throw IOException("Unter dieser Adresse antwortet keine Nextcloud.")
        if (!i.login.startsWith("https://") && !i.login.startsWith("http://")) throw IOException("Unerwartete Antwort des Servers.")
        return Login(i.login, i.poll.token, i.poll.endpoint)
    }

    /** Ist die Anmeldung im Browser abgeschlossen? Sonst null. */
    fun poll(l: Login): LoginResult? {
        val r = http.send(
            request(l.endpoint).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("token=" + URLEncoder.encode(l.token, "UTF-8"))).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        return if (r.statusCode() == 200) json.decodeFromString(LoginResult.serializer(), r.body()) else null
    }

    fun message(code: Int): String = when (code) {
        401 -> "Nextcloud lehnt die Anmeldung ab – Benutzername oder App-Passwort prüfen."
        else -> "Nextcloud antwortet mit Fehler $code."
    }

    private fun request(url: String) = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).header("User-Agent", UA)
}
