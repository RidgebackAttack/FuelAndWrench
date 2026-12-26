package de.spritbuch.app

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

fun httpMessage(code: Int): String = when (code) {
    401 -> str(R.string.http_401)
    403 -> str(R.string.http_403)
    404 -> str(R.string.http_404)
    409 -> str(R.string.http_409)
    507 -> str(R.string.http_507)
    else -> str(R.string.http_other, code)
}

/**
 * Gemeinsame HTTP-Verbindungen: ein Verbindungs- und Thread-Vorrat für die ganze App statt einem je Dienst
 * (weniger Speicher, offene Verbindungen werden wiederverwendet – auch von Sync zu Sync).
 */
object Http {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder().addNetworkInterceptor { chain ->
            chain.proceed(chain.request()).also { r ->
                // Zwischengespeicherte Antworten (mit „Age“) tragen eine alte Uhrzeit
                if (r.header("Age") == null) r.headers.getDate("Date")?.let { TrueTime.server(it.time) }
            }
        }.build()
    }
    val short: OkHttpClient by lazy { base.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build() }
    val sync: OkHttpClient by lazy {
        base.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }
}

class WebDavClient(baseUrl: String, user: String, password: String) : Dav {
    private val base = baseUrl.trim().trimEnd('/')
    private val auth = Credentials.basic(user.trim(), password)
    private val client = Http.sync

    class Result(val code: Int, val body: ByteArray?, val etag: String?)

    private fun req(path: String) = Request.Builder()
        .url(if (path.isEmpty()) "$base/" else "$base/${encodePath(path)}")
        .header("Authorization", auth)
        // Ohne Komprimierung: Reverse-Proxys (z. B. nginx mit gzip) machen ETags sonst „schwach“ (W/…),
        // und If-Match schlägt dann immer fehl.
        .header("Accept-Encoding", "identity")

    private fun exec(r: Request): Result = client.newCall(r).execute().use {
        Result(it.code, if (it.isSuccessful) it.body.bytes() else null, it.header("ETag"))
    }

    override fun get(path: String) = exec(req(path).get().build())

    fun propfind(path: String, xml: String): Result {
        val url = if (path.isEmpty()) "$base/" else "$base/${encodePath(path)}/"
        return exec(
            Request.Builder().url(url).header("Authorization", auth).header("Depth", "1")
                .method("PROPFIND", xml.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .build()
        )
    }
    override fun head(path: String): Int = exec(req(path).head().build()).code
    override fun size(path: String): Long? = client.newCall(req(path).head().build()).execute().use {
        if (it.isSuccessful) it.header("Content-Length")?.toLongOrNull() else null
    }
    override fun delete(path: String): Int = exec(req(path).delete().build()).code

    override fun put(path: String, data: ByteArray, type: String, ifMatch: String?, ifNoneMatch: Boolean): Int {
        val b = req(path).put(data.toRequestBody(type.toMediaType()))
        if (ifMatch != null) b.header("If-Match", ifMatch.removePrefix("W/"))
        if (ifNoneMatch) b.header("If-None-Match", "*")
        return exec(b.build()).code
    }

    override fun listFiles(path: String): List<Pair<String, Long>> = listFilesWithSize(path)

    /** Legt einen Ordner an; "existiert schon" (405) ist ok. */
    override fun ensureDir(path: String) {
        val code = exec(req(path).method("MKCOL", null).build()).code
        if (code != 405 && code !in 200..299) throw IOException(httpMessage(code))
    }
}

/** Was der Sync vom Server braucht (in Tests durch einen Speicher-Server ersetzbar). */
interface Dav {
    fun get(path: String): WebDavClient.Result
    fun head(path: String): Int
    fun delete(path: String): Int
    fun put(path: String, data: ByteArray, type: String, ifMatch: String? = null, ifNoneMatch: Boolean = false): Int
    fun ensureDir(path: String)
    /** Größe einer Datei auf dem Server; null = unbekannt (Datei fehlt oder Server sagt es nicht). */
    fun size(path: String): Long? = null
    /** Dateien eines Ordners mit Größe; null = kann der Server (bzw. Test-Server) nicht. */
    fun listFiles(path: String): List<Pair<String, Long>>? = null
}

/**
 * Hochladen und prüfen, ob die Datei vollständig angekommen ist. Abgebrochene Uploads (z. B. Funkloch)
 * kann ein Server als Bruchstück speichern; dann sofort neu hochladen. Eine Sperre vom abgebrochenen
 * Upload (423) gibt Nextcloud nach kurzer Zeit frei.
 */
fun Dav.putVerified(path: String, data: ByteArray, type: String, ifMatch: String? = null, ifNoneMatch: Boolean = false): Int {
    var match = ifMatch
    var noneMatch = ifNoneMatch
    repeat(4) { attempt ->
        val code = put(path, data, type, match, noneMatch)
        if (code == 423) { Thread.sleep(3_000L * (attempt + 1)); return@repeat }
        if (code !in 200..299) return code
        val size = runCatching { size(path) }.getOrNull()
        if (size == null || size == data.size.toLong()) return code
        DebugLog.info("Sync: $path unvollständig auf dem Server ($size von ${data.size} Bytes) – neu hochladen")
        // Unsere eigene, nur unvollständige Fassung: ohne Vorbedingung ersetzen
        match = null; noneMatch = false
    }
    throw IOException(str(R.string.sync_upload_incomplete))
}
