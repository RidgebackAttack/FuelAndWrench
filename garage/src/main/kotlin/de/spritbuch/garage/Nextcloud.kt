package de.spritbuch.garage

import de.spritbuch.app.SyncCrypto
import de.spritbuch.app.SyncData
import de.spritbuch.app.SyncFiles
import de.spritbuch.app.TOMBSTONE_KEEP_MS
import de.spritbuch.app.withoutTombstonesBefore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.SecretKey

/** Zugang zum Nextcloud-Ordner der App – dieselben Angaben wie in der App unter „Synchronisation“. */
data class NextcloudLink(
    val userId: String,
    val url: String,
    val username: String,
    val password: String,
    /** Passwort der Ende-zu-Ende-Verschlüsselung, falls die App sie nutzt. */
    val e2ePassword: String?,
    val lastSync: Long = 0,
    val lastOk: Boolean = false,
    val lastMessage: String = "",
)

/** Was die Weboberfläche über den Abgleich anzeigt (ohne Passwörter). */
@Serializable
data class NextcloudStatus(
    val server: String,
    val folder: String,
    val username: String,
    val encrypted: Boolean,
    val running: Boolean,
    val lastSync: Long,
    val lastOk: Boolean,
    val lastMessage: String,
)

class NextcloudLinks(private val db: Db) {
    fun get(userId: String): NextcloudLink? = db.tx { c ->
        c.list("SELECT * FROM nextcloud_links WHERE user_id = ?", userId) {
            NextcloudLink(
                it.getString("user_id"), it.getString("url"), it.getString("username"), it.getString("password"),
                it.getString("e2e_password"), it.getLong("last_sync"), it.getBoolean("last_ok"), it.getString("last_message"),
            )
        }.firstOrNull()
    }

    fun all(): List<String> = db.tx { c -> c.list("SELECT user_id FROM nextcloud_links") { it.getString(1) } }

    fun save(l: NextcloudLink) = db.tx { c ->
        val n = c.update(
            "UPDATE nextcloud_links SET url = ?, username = ?, password = ?, e2e_password = ?, last_sync = 0, last_ok = FALSE, last_message = '' WHERE user_id = ?",
            l.url, l.username, l.password, l.e2ePassword, l.userId,
        )
        if (n == 0) {
            c.update(
                "INSERT INTO nextcloud_links (user_id, url, username, password, e2e_password) VALUES (?, ?, ?, ?, ?)",
                l.userId, l.url, l.username, l.password, l.e2ePassword,
            )
        }
    }

    fun remove(userId: String) = db.tx { c -> c.update("DELETE FROM nextcloud_links WHERE user_id = ?", userId) }

    fun result(userId: String, ok: Boolean, message: String) = db.tx { c ->
        c.update("UPDATE nextcloud_links SET last_sync = ?, last_ok = ?, last_message = ? WHERE user_id = ?", System.currentTimeMillis(), ok, message, userId)
    }
}

/** Minimaler WebDAV-Zugriff: eine Datei lesen und schreiben (mit ETag gegen gleichzeitiges Schreiben). */
interface DavFiles {
    class Response(val code: Int, val body: ByteArray?, val etag: String?)
    fun get(name: String): Response
    fun put(name: String, data: ByteArray, type: String, ifMatch: String?, ifNoneMatch: Boolean): Int
    /** Dateinamen in einem Unterordner; null = Ordner fehlt. */
    fun list(dir: String): List<String>?
    fun mkdir(dir: String)
    fun delete(name: String): Int
}

class WebDavFiles(baseUrl: String, user: String, password: String) : DavFiles {
    private val base = baseUrl.trimEnd('/') + "/"
    private val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray())

    private fun req(name: String) = HttpRequest.newBuilder(URI.create(base + name)).timeout(Duration.ofSeconds(60)).header("Authorization", auth)

    override fun get(name: String): DavFiles.Response {
        val r = http.send(req(name).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
        return DavFiles.Response(r.statusCode(), r.body(), r.headers().firstValue("ETag").orElse(null))
    }

    override fun put(name: String, data: ByteArray, type: String, ifMatch: String?, ifNoneMatch: Boolean): Int {
        val b = req(name).PUT(HttpRequest.BodyPublishers.ofByteArray(data)).header("Content-Type", type)
        if (ifMatch != null) b.header("If-Match", ifMatch.removePrefix("W/"))
        if (ifNoneMatch) b.header("If-None-Match", "*")
        return http.send(b.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
    }

    override fun list(dir: String): List<String>? = entries(dir)?.filter { !it.second }?.map { it.first }

    /** Namen der Unterordner für die Ordnerauswahl; null = Ordner fehlt. [dir] ist bereits URL-kodiert. */
    fun folders(dir: String): List<String>? =
        entries(dir)?.filter { (n, isDir) -> isDir && !n.startsWith(".") }?.map { it.first }?.sortedBy { it.lowercase() }

    /** Inhalt eines Ordners (PROPFIND, Tiefe 1) als Name und „ist Ordner“, ohne den Ordner selbst. */
    private fun entries(dir: String): List<Pair<String, Boolean>>? {
        val xml = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val r = http.send(
            req(if (dir.isEmpty()) "" else "$dir/").method("PROPFIND", HttpRequest.BodyPublishers.ofString(xml)).header("Depth", "1")
                .header("Content-Type", "application/xml; charset=utf-8").build(),
            HttpResponse.BodyHandlers.ofByteArray(),
        )
        if (r.statusCode() == 404) return null
        if (r.statusCode() !in 200..299) throw IOException(NextcloudServer.message(r.statusCode()))
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(r.body().inputStream())
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        // Erster Eintrag ist der Ordner selbst
        return (1 until responses.length).mapNotNull { i ->
            val e = responses.item(i) as org.w3c.dom.Element
            val href = e.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent ?: return@mapNotNull null
            NextcloudServer.decode(href.trimEnd('/').substringAfterLast('/')) to (e.getElementsByTagNameNS("DAV:", "collection").length > 0)
        }
    }

    override fun mkdir(dir: String) {
        val code = http.send(req(dir).method("MKCOL", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding()).statusCode()
        if (code != 405 && code !in 200..299) throw IOException("Ordner ließ sich nicht anlegen (Fehler $code).")
    }

    override fun delete(name: String): Int = http.send(req(name).DELETE().build(), HttpResponse.BodyHandlers.discarding()).statusCode()
}

/** Eine Verbindungsverwaltung für alle Abgleiche: hält Verbindungen offen, statt je Durchlauf neue Threads zu starten. */
private val http: HttpClient by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build() }

/**
 * Garage als weiteres Gerät am Nextcloud-Abgleich: Datei lesen, mit dem Bestand in Garage zusammenführen
 * (Regeln aus `shared`) und das Ergebnis zurückschreiben, wenn sich etwas geändert hat. Danach Fotos, Belege
 * und Strecken in beide Richtungen ergänzen – nur, was der Bestand braucht.
 */
class NextcloudSync(
    private val links: NextcloudLinks,
    private val records: Records,
    private val files: FileStore,
    private val dav: (NextcloudLink) -> DavFiles = { WebDavFiles(it.url, it.username, it.password) },
) {
    private val log = LoggerFactory.getLogger("nextcloud")
    private val running = ConcurrentHashMap.newKeySet<String>()
    /** Konten, deren Bestand sich durch ein Gerät geändert hat → bald abgleichen. */
    private val dirty = ConcurrentHashMap<String, Long>()

    /** Nach einer Änderung über Garage: in Kürze an Nextcloud weitergeben. */
    fun changed(userId: String) {
        dirty.putIfAbsent(userId, System.currentTimeMillis())
    }

    /** Zustand für die Anzeige; null = nicht eingerichtet. */
    fun status(userId: String): NextcloudStatus? = links.get(userId)?.let {
        val (server, folder) = NextcloudServer.split(it.url)
        NextcloudStatus(server, folder, it.username, !it.e2ePassword.isNullOrEmpty(), userId in running, it.lastSync, it.lastOk, it.lastMessage)
    }

    /** Abgleich jetzt; liefert das Ergebnis (auch gespeichert für die Anzeige). */
    fun run(userId: String): Pair<Boolean, String> {
        val link = links.get(userId) ?: return false to "Kein Nextcloud-Abgleich eingerichtet."
        if (!running.add(userId)) return false to "Abgleich läuft bereits."
        dirty.remove(userId)
        val result = try {
            true to syncOnce(link)
        } catch (e: SyncCrypto.WrongPassword) {
            false to "Das Passwort der Verschlüsselung passt nicht."
        } catch (e: Exception) {
            log.warn("Nextcloud-Abgleich für ${link.username} fehlgeschlagen: ${e.message}")
            false to (e.message ?: e.javaClass.simpleName)
        } finally {
            running.remove(userId)
        }
        links.result(userId, result.first, result.second)
        return result
    }

    private fun syncOnce(link: NextcloudLink): String {
        val d = dav(link)
        val key = key(d, link)
        var previousEtag: String? = null
        var etagUnreliable = false
        repeat(5) {
            val remote = d.get(FILE)
            val remoteEncrypted = remote.body?.let { SyncCrypto.isEncrypted(it) } == true
            val data: SyncData? = when {
                remote.code == 404 -> null
                remote.code in 200..299 -> {
                    val b = remote.body ?: ByteArray(0)
                    val plain = when {
                        !remoteEncrypted -> b
                        key == null -> throw IOException("Die Datei in Nextcloud ist verschlüsselt – bitte das Passwort der Verschlüsselung eintragen.")
                        else -> SyncCrypto.decrypt(key, b)
                    }
                    Records.json.decodeFromString(SyncData.serializer(), plain.decodeToString().ifBlank { "{}" })
                }
                else -> throw IOException(NextcloudServer.message(remote.code))
            }
            val cutoff = System.currentTimeMillis() - TOMBSTONE_KEEP_MS
            val r = (data ?: SyncData()).withoutTombstonesBefore(cutoff)
            val merged = records.mergeFull(link.userId, r, cutoff)
            val changed = data == null || r != data || remoteEncrypted != (key != null) || differs(merged, r)
            if (!changed) return "Abgeglichen" + syncFiles(d, link.userId, key, merged) + "."
            val body = Records.json.encodeToString(SyncData.serializer(), merged).toByteArray()
            val code = d.put(
                FILE,
                if (key != null) SyncCrypto.encrypt(key, body) else body,
                if (key != null) "application/octet-stream" else "application/json",
                ifMatch = if (data != null && !etagUnreliable) remote.etag else null,
                ifNoneMatch = data == null,
            )
            if (code == 412) {
                // Gleiches ETag wie beim letzten Versuch: kein echter Konflikt, der Server vergleicht falsch
                if (remote.etag != null && remote.etag == previousEtag) etagUnreliable = true
                previousEtag = remote.etag
                return@repeat
            }
            if (code == 404 || code == 409) throw IOException("Den gewählten Ordner gibt es in Nextcloud nicht – bitte neu wählen.")
            if (code !in 200..299) throw IOException("Hochladen fehlgeschlagen (Fehler $code).")
            return "Abgeglichen" + syncFiles(d, link.userId, key, merged) + "."
        }
        throw IOException("Die Datei wurde ständig gleichzeitig geändert – später erneut versuchen.")
    }

    /**
     * Fotos, Belege und Strecken: was in Nextcloud fehlt, hochladen; was in Garage fehlt, holen. Gelöscht wird
     * auf beiden Seiten nur, was zu gelöschten Fahrten gehört (wie in der App); verwaiste Dateien räumt die App auf.
     */
    private fun syncFiles(d: DavFiles, userId: String, key: SecretKey?, data: SyncData): String {
        val needed = SyncFiles.referenced(data)
        var up = 0
        var down = 0
        val missing = mutableListOf<String>()
        val deletedTrips = data.trips.filter { it.deleted }.flatMap { SyncFiles.routeNames(it.id) }.toSet()
        for ((dir, names) in needed) {
            val gone = if (dir == SyncFiles.ROUTES) deletedTrips - names else emptySet()
            if (names.isEmpty() && gone.isEmpty()) continue
            val remote = d.list(dir)?.toSet() ?: emptySet<String>().also { d.mkdir(dir) }
            gone.filter { it in remote }.forEach { d.delete("$dir/$it") }
            files.list(userId, dir).filter { it.name in gone }.forEach { it.delete() }
            val local = files.list(userId, dir).map { it.name }.toSet()
            for (n in names) {
                if (n in local && n !in remote) {
                    val plain = files.file(userId, dir, n).readBytes()
                    val code = d.put("$dir/$n", if (key != null) SyncCrypto.encrypt(key, plain) else plain,
                        if (key != null) "application/octet-stream" else FileStore.contentType(n), null, false)
                    if (code in 200..299) up++
                } else if (n !in local) {
                    val plain = if (n in remote) d.get("$dir/$n").takeIf { it.code in 200..299 }?.body?.let { open(it, key) } else null
                    if (plain != null) {
                        files.write(userId, dir, n, plain)
                        down++
                    } else if (!SyncFiles.routeOptional(n)) missing += "$dir/$n"
                }
            }
        }
        if (missing.isNotEmpty()) log.warn("Weder in Garage noch in Nextcloud lesbar: ${missing.joinToString()}")
        return (if (up + down == 0) "" else ", Dateien: $down geholt, $up hochgeladen") +
            (if (missing.isEmpty()) "" else ", ${missing.size} fehlen noch (auf keinem der beiden Server lesbar)")
    }

    /** Dateiinhalt, bei Bedarf entschlüsselt; null = nicht lesbar. */
    private fun open(body: ByteArray, key: SecretKey?): ByteArray? = when {
        !SyncCrypto.isEncrypted(body) -> body
        key != null -> runCatching { SyncCrypto.decrypt(key, body) }.getOrNull()
        else -> null
    }

    /** Schlüssel, wenn die App die Verschlüsselung eingeschaltet hat (Schlüsseldatei vorhanden). */
    private fun key(d: DavFiles, link: NextcloudLink): SecretKey? {
        val kf = d.get(SyncCrypto.KEY_FILE)
        return when {
            kf.code == 404 -> null
            kf.code in 200..299 -> {
                val salt = kf.body?.let { SyncCrypto.saltFrom(it) } ?: throw IOException("Die Schlüsseldatei in Nextcloud ist beschädigt.")
                val pw = link.e2ePassword?.takeIf { it.isNotEmpty() }
                    ?: throw IOException("Der Abgleich in Nextcloud ist verschlüsselt – bitte das Passwort der Verschlüsselung eintragen.")
                SyncCrypto.derive(pw, salt)
            }
            else -> throw IOException(NextcloudServer.message(kf.code))
        }
    }

    private fun differs(a: SyncData, b: SyncData) =
        a.vehicles.toSet() != b.vehicles.toSet() || a.refuels.toSet() != b.refuels.toSet() ||
            a.reminders.toSet() != b.reminders.toSet() || a.services.toSet() != b.services.toSet() ||
            a.tireSets.toSet() != b.tireSets.toSet() || a.expenses.toSet() != b.expenses.toSet() ||
            a.trips.toSet() != b.trips.toSet() || a.templatesUpdatedAt != b.templatesUpdatedAt ||
            a.reminderTemplates != b.reminderTemplates

    /**
     * Im Hintergrund: Konten mit Änderungen nach [DEBOUNCE_MS] abgleichen, alle übrigen alle [INTERVAL_MS],
     * damit auch Änderungen der Geräte am Nextcloud-Abgleich ankommen.
     */
    fun start(scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)) = scope.launch {
        while (isActive) {
            // Ein Fehler (z. B. Datenbank kurz nicht erreichbar) darf den Abgleich nicht bis zum Neustart anhalten
            runCatching { tick() }.onFailure { log.warn("Nextcloud-Abgleich übersprungen: ${it.message}") }
            delay(TICK_MS)
        }
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        for (uid in links.all()) {
            val since = dirty[uid]
            val last = links.get(uid)?.lastSync ?: 0
            if ((since != null && now - since >= DEBOUNCE_MS) || now - last >= INTERVAL_MS) run(uid)
        }
    }

    companion object {
        /** Name der Datei im Ordner – wie in der App. */
        const val FILE = "spritbuch.json"
        const val DEBOUNCE_MS = 10_000L
        const val INTERVAL_MS = 5 * 60_000L
        const val TICK_MS = 5_000L
    }
}
