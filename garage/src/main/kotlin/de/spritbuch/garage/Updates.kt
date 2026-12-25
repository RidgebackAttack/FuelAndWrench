package de.spritbuch.garage

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Gibt es ein neueres Docker-Image? Gefragt wird die Paketablage von GitHub nach den vorhandenen Versionen; über diesen
 * Server erfährt sie dabei nichts. Eingespielt wird ein Update weiterhin von Hand.
 */
class Updates(private val current: String = VERSION, private val fetch: () -> List<String> = ::publishedVersions) {
    private val log = LoggerFactory.getLogger("garage")

    /** Neuere Version; null = keine bekannt. */
    @Volatile var latest: String? = null
        private set

    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) = scope.launch {
        while (isActive) {
            runCatching { check() }.onFailure { log.info("Nach einer neuen Version konnte nicht gesehen werden: ${it.message}") }
            delay(INTERVAL_MS)
        }
    }

    fun check() {
        val new = fetch().mapNotNull { v -> parts(v)?.let { it to v } }.maxWithOrNull { a, b -> compare(a.first, b.first) } ?: return
        val mine = parts(current) ?: return
        val found = new.second.takeIf { compare(new.first, mine) > 0 }
        if (found != null && found != latest) log.info("Garage $found ist verfügbar (hier läuft $current)")
        latest = found
    }

    private fun parts(v: String): List<Int>? = v.split('.').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 3 }
    private fun compare(a: List<Int>, b: List<Int>): Int = a.zip(b).firstOrNull { (x, y) -> x != y }?.let { (x, y) -> x.compareTo(y) } ?: 0

    private companion object {
        const val INTERVAL_MS = 6 * 3_600_000L
    }
}

private const val IMAGE = "ridgebackattack/garage"
private val http: HttpClient by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build() }
private val json = Json { ignoreUnknownKeys = true }

@Serializable
private class Token(val token: String)

@Serializable
private class Tags(val tags: List<String> = emptyList())

private fun publishedVersions(): List<String> {
    fun get(url: String, token: String? = null): String {
        val r = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(20)).apply { token?.let { header("Authorization", "Bearer $it") } }.build()
        val answer = http.send(r, HttpResponse.BodyHandlers.ofString())
        if (answer.statusCode() != 200) throw IOException("ghcr.io antwortet mit ${answer.statusCode()}")
        return answer.body()
    }
    val token = json.decodeFromString<Token>(get("https://ghcr.io/token?scope=repository:$IMAGE:pull")).token
    return json.decodeFromString<Tags>(get("https://ghcr.io/v2/$IMAGE/tags/list?n=1000", token)).tags
}
