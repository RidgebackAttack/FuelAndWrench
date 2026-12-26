package de.spritbuch.app

import android.content.Context
import java.io.IOException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Gemeinsame Datendatei auf einem beliebigen WebDAV-Server: holen, zusammenführen, zurückschreiben. */
internal class SharedDataFile(private val ctx: Context, private val dav: Dav, private val prefs: Prefs, private val store: SyncStore, private val phase: (Int) -> Unit) {
    /** Verschlüsselung dieses Abgleichs. */
    val crypt = Crypt(dav, prefs, ::log)

    private fun log(text: String) = SyncLog.add(ctx, "${now().dateTime()} – $text")

    /** Datei auf dem Server. [data] = null: Es gibt keine oder nur eine beschädigte ([broken]). */
    private class Remote(val data: SyncData?, val broken: Boolean, val encrypted: Boolean, val etag: String?)

    /** ETag des letzten, abgelehnten Versuchs. */
    private var refused: String? = null
    private var etagUnreliable = false

    /** Liefert den Bestand danach und die Zahl der gesendeten Einträge. */
    suspend fun exchange(): Pair<SyncData, Int> {
        listOf("", "photos", AttachmentStore.DIR, Route.DIR).forEach(dav::ensureDir)
        crypt.prepare()
        repeat(5) {
            phase(R.string.sync_phase_load)
            val remote = load()
            // Löschvermerke, die älter als ein Jahr sind, endgültig entfernen (lokal und auf dem Server)
            val cutoff = Purge.cutoff()
            val all = remote.data ?: SyncData()
            val known = Purge.remote(all, cutoff)
            phase(R.string.sync_phase_merge)
            val merged = store.take(known, cutoff)
            val unchanged = remote.data != null && remote.encrypted == crypt.enabled && known == all && merged.sameAs(known)
            if (unchanged || upload(merged, remote)) {
                crypt.finish()
                return merged to if (unchanged) 0 else merged.countNotIn(known)
            }
            // Ein anderes Gerät war schneller: neu zusammenführen
        }
        throw IOException(str(R.string.sync_conflict))
    }

    private fun load(): Remote {
        val got = dav.get(FILE)
        if (got.code == 404) return Remote(null, broken = false, encrypted = false, got.etag)
        if (got.code !in 200..299) throw IOException(httpMessage(got.code))
        val encrypted = got.body?.let { SyncCrypto.isEncrypted(it) } == true
        val data = try {
            json.decodeFromString<SyncData>(got.body?.let { crypt.open(it, str(R.string.e2e_file_data)) }?.decodeToString() ?: "{}")
        } catch (e: SyncCrypto.WrongPassword) {
            // Passt der Schlüssel nachweislich, ist die Datei beschädigt (z. B. abgebrochener Upload) → mit
            // den Daten dieses Geräts ersetzen. Andere Geräte führen ihre Änderungen danach wieder zusammen.
            if (crypt.keyVerified()) null else throw e
        } catch (_: SerializationException) {
            null
        }
        if (data == null) {
            DebugLog.info("Sync: Datendatei auf dem Server beschädigt (${got.body?.size ?: 0} Bytes) – wird ersetzt")
            log(str(R.string.sync_log_repaired))
        }
        return Remote(data, broken = data == null, encrypted, got.etag)
    }

    /** false = Die Datei hat sich inzwischen geändert. */
    private fun upload(merged: SyncData, remote: Remote): Boolean {
        val code = dav.putVerified(
            FILE, crypt.seal(json.encodeToString(merged).toByteArray()), crypt.type("application/json"),
            // Beim Ersetzen einer beschädigten Datei: nur, wenn sie seitdem niemand anders überschrieben hat
            ifMatch = if ((remote.data != null || remote.broken) && !etagUnreliable) remote.etag else null,
            ifNoneMatch = remote.data == null && !remote.broken,
        )
        if (code == 412) {
            // Hat sich die Datei seit dem letzten Versuch gar nicht verändert, ist es kein echter
            // Konflikt, sondern der Server/Proxy vergleicht das ETag nicht korrekt → ohne If-Match hochladen.
            if (remote.etag != null && remote.etag == refused) etagUnreliable = true
            refused = remote.etag
            return false
        }
        if (code !in 200..299) throw IOException(httpMessage(code))
        return true
    }

    private companion object {
        const val FILE = "spritbuch.json"
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }
}

/** Alle Listen eines Bestands. */
private val SyncData.lists: List<List<Any>> get() = listOf(vehicles, refuels, reminders, services, tireSets, expenses, trips)

/** Gleicher Inhalt, die Reihenfolge der Einträge spielt keine Rolle. */
private fun SyncData.sameAs(other: SyncData) = lists.map { it.toSet() } == other.lists.map { it.toSet() } &&
    templatesUpdatedAt == other.templatesUpdatedAt && reminderTemplates == other.reminderTemplates

private fun SyncData.countNotIn(other: SyncData) = lists.zip(other.lists).sumOf { (mine, theirs) -> theirs.toSet().let { known -> mine.toSet().count { it !in known } } }
