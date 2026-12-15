package de.spritbuch.app

import android.content.Context
import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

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
    val base: OkHttpClient by lazy { OkHttpClient() }
    val short: OkHttpClient by lazy { base.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build() }
    val sync: OkHttpClient by lazy {
        base.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    }
}

/** Was der Sync vom Server braucht (in Tests durch einen Speicher-Server ersetzbar). */
interface Dav {
    fun get(path: String): WebDavClient.Result
    fun head(path: String): Int
    fun delete(path: String): Int
    fun put(path: String, data: ByteArray, type: String, ifMatch: String? = null, ifNoneMatch: Boolean = false): Int
    fun ensureDir(path: String)
    /** Dateien eines Ordners mit Größe; null = kann der Server (bzw. Test-Server) nicht. */
    fun listFiles(path: String): List<Pair<String, Long>>? = null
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
        Result(it.code, if (it.isSuccessful) it.body?.bytes() else null, it.header("ETag"))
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

@Serializable
data class SyncData(
    val format: Int = 1,
    val vehicles: List<Vehicle> = emptyList(),
    val refuels: List<Refuel> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val services: List<ServiceEntry> = emptyList(),
    val tireSets: List<TireSet> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val trips: List<Trip> = emptyList(),
    val reminderTemplates: List<TemplateItem> = emptyList(),
    val templatesUpdatedAt: Long = 0,
)

@Serializable
data class TemplateItem(val title: String, val km: Int, val months: Int = 0)

data class SyncResult(val ok: Boolean, val message: String)

/**
 * Synchronisation über eine gemeinsame JSON-Datei im WebDAV-Ordner.
 * - Jeder Datensatz hat eine UUID und einen Änderungszeitstempel; pro Datensatz gewinnt die neuere Version.
 * - Löschungen werden als "deleted" markiert, damit sie auf alle Geräte übertragen werden.
 * - Hochladen nur mit If-Match (ETag): Hat ein anderes Gerät zwischenzeitlich geschrieben,
 *   lehnt der Server ab (412) und es wird neu zusammengeführt. So geht bei gleichzeitiger
 *   Nutzung auf mehreren Geräten nichts verloren.
 */
object SyncManager {
    private const val FILE = "spritbuch.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    val running = MutableStateFlow(false)
    val status = MutableStateFlow("")
    /** Verbindung zum Server; Tests setzen hier einen Speicher-Server ein. */
    internal var connect: (Prefs) -> Dav = { WebDavClient(it.url, it.user, it.password) }

    suspend fun sync(ctx: Context): SyncResult = mutex.withLock {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (!prefs.configured) {
            return@withLock SyncResult(true, str(R.string.sync_not_configured))
        }
        running.value = true
        val result = try {
            SyncResult(true, withContext(Dispatchers.IO) { doSync(app, prefs) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: SyncCrypto.WrongPassword) {
            DebugLog.info("Sync: Entschlüsseln fehlgeschlagen: ${e.file}")
            val id = lastCrypt?.keyId.orEmpty()
            SyncResult(
                false,
                str(R.string.e2e_wrong_password) + (if (e.file.isNotEmpty()) " (" + e.file + ")" else "") +
                    (if (id.isNotEmpty()) " · " + str(R.string.e2e_key_here, id) else ""),
            )
        } catch (e: Exception) {
            DebugLog.error("Synchronisierung fehlgeschlagen", e)
            if (LocalNet.missing(app, prefs.url)) SyncResult(false, str(R.string.lan_permission_needed))
            else SyncResult(false, str(R.string.error_prefix, e.message ?: e.javaClass.simpleName))
        } finally {
            running.value = false
        }
        val stamped = "${now().dateTime()} – ${result.message}"
        prefs.lastSync = stamped
        status.value = stamped
        SyncLog.add(app, if (result.ok) "$stamped · $details" else stamped)
        result
    }

    /** Zähler des laufenden Syncs fürs Protokoll (nur unter [mutex] benutzt). */
    private var down = 0
    private var details = ""
    private var lastCrypt: Crypt? = null
    /** Fotos/Belege, die sich nicht entschlüsseln ließen – werden übersprungen statt den ganzen Sync abzubrechen. */
    private val unreadable = mutableListOf<String>()

    private suspend fun doSync(ctx: Context, prefs: Prefs): String {
        down = 0
        details = ""
        unreadable.clear()
        lastCrypt = null
        val dav = connect(prefs)
        dav.ensureDir("")
        dav.ensureDir("photos")
        dav.ensureDir(AttachmentStore.DIR)
        val db = ctx.repo.db
        val crypt = Crypt(dav, prefs) { SyncLog.add(ctx, "${now().dateTime()} – $it") }
        crypt.prepare()
        lastCrypt = crypt

        var previousEtag: String? = null
        var etagUnreliable = false
        repeat(5) {
            val remote = dav.get(FILE)
            val remoteEncrypted = remote.body?.let { SyncCrypto.isEncrypted(it) } == true
            val remoteData: SyncData? = when {
                remote.code == 404 -> null
                remote.code in 200..299 -> json.decodeFromString<SyncData>(remote.body?.let { crypt.open(it, str(R.string.e2e_file_data)) }?.decodeToString() ?: "{}")
                else -> throw IOException(httpMessage(remote.code))
            }
            // Löschvermerke, die älter als ein Jahr sind, endgültig entfernen (lokal und auf dem Server)
            val cutoff = Purge.cutoff()
            val rAll = remoteData ?: SyncData()
            val r = Purge.remote(rAll, cutoff)
            val remotePurged = r != rAll

            // Vorlagen für Standard-Erinnerungen: die zuletzt geänderte Liste gewinnt
            val remoteTplNewer = r.templatesUpdatedAt > prefs.templatesUpdatedAt
            if (remoteTplNewer) {
                prefs.setTemplatesFromSync(r.reminderTemplates.map { ReminderTemplate(it.title, it.km, it.months) }, r.templatesUpdatedAt)
            }
            val tplList = prefs.reminderTemplates.map { TemplateItem(it.title, it.km, it.months) }
            val tplTs = prefs.templatesUpdatedAt

            var purged = 0
            val merged = db.withTransaction {
                purged = Purge.local(db, cutoff)
                SyncData(
                    reminderTemplates = tplList,
                    templatesUpdatedAt = tplTs,
                    vehicles = mergeVehicles(db.vehicles().getAllRaw(), r.vehicles) { db.vehicles().upsert(it); down++ },
                    refuels = mergeInto(db.refuels().getAllRaw(), r.refuels, { it.id }, { it.updatedAt }) { db.refuels().upsert(it) },
                    reminders = mergeInto(db.reminders().getAllRaw(), r.reminders, { it.id }, { it.updatedAt }) { db.reminders().upsert(it) },
                    services = mergeInto(db.services().getAllRaw(), r.services, { it.id }, { it.updatedAt }) { db.services().upsert(it) },
                    tireSets = mergeInto(db.tireSets().getAllRaw(), r.tireSets, { it.id }, { it.updatedAt }) { db.tireSets().upsert(it) },
                    expenses = mergeInto(db.expenses().getAllRaw(), r.expenses, { it.id }, { it.updatedAt }) { db.expenses().upsert(it) },
                    trips = mergeInto(db.trips().getAllRaw(), r.trips, { it.id }, { it.updatedAt }) { db.trips().upsert(it) },
                )
            }

            val remoteChanged = remoteData == null || remoteEncrypted != crypt.enabled || remotePurged ||
                merged.vehicles.toSet() != r.vehicles.toSet() ||
                merged.refuels.toSet() != r.refuels.toSet() ||
                merged.reminders.toSet() != r.reminders.toSet() ||
                merged.services.toSet() != r.services.toSet() ||
                merged.tireSets.toSet() != r.tireSets.toSet() ||
                merged.expenses.toSet() != r.expenses.toSet() ||
                merged.trips.toSet() != r.trips.toSet() ||
                merged.templatesUpdatedAt != r.templatesUpdatedAt || merged.reminderTemplates != r.reminderTemplates

            if (remoteChanged) {
                val code = dav.put(
                    FILE,
                    crypt.seal(json.encodeToString(merged).toByteArray()),
                    crypt.type("application/json"),
                    ifMatch = if (remoteData != null && !etagUnreliable) remote.etag else null,
                    ifNoneMatch = remoteData == null,
                )
                if (code == 412) {
                    // Hat sich die Datei seit dem letzten Versuch gar nicht verändert, ist es kein echter
                    // Konflikt, sondern der Server/Proxy vergleicht das ETag nicht korrekt → ohne If-Match hochladen.
                    if (remote.etag != null && remote.etag == previousEtag) etagUnreliable = true
                    previousEtag = remote.etag
                    return@repeat // sonst: anderes Gerät war schneller → neu zusammenführen
                }
                if (code !in 200..299) throw IOException(httpMessage(code))
            }
            crypt.finish()

            val up = if (!remoteChanged) 0 else
                (merged.vehicles.toSet() - r.vehicles.toSet()).size + (merged.refuels.toSet() - r.refuels.toSet()).size +
                    (merged.reminders.toSet() - r.reminders.toSet()).size + (merged.services.toSet() - r.services.toSet()).size +
                    (merged.tireSets.toSet() - r.tireSets.toSet()).size + (merged.expenses.toSet() - r.expenses.toSet()).size +
                    (merged.trips.toSet() - r.trips.toSet()).size

            val reupload = prefs.reuploadFiles
            val photos = syncPhotos(ctx, dav, prefs, crypt, reupload, merged.vehicles)
            val files = syncAttachments(
                ctx, dav, prefs, crypt, reupload,
                merged.services.filter { !it.deleted && prefs.shows(it.vehicleId) }.flatMap { it.attachmentList() } +
                    merged.expenses.filter { !it.deleted && prefs.shows(it.vehicleId) }.flatMap { it.attachmentList() } +
                    merged.vehicles.filter { !it.deleted && prefs.shows(it.id) }.flatMap { v -> v.documentList().flatMap { it.files } },
            )
            if (reupload) prefs.reuploadFiles = false
            details = str(R.string.sync_log_details, down, up, photos.second + files.second, photos.first + files.first) +
                (if (purged > 0) " · " + str(R.string.sync_log_purged, purged) else "") +
                (if (unreadable.isNotEmpty()) " · " + str(R.string.e2e_unreadable, unreadable.joinToString(", ")) else "")
            ReminderChecker.checkAll(ctx)
            // TÜV-Berichte von Geräten mit älterer Version in den Service übernehmen (beim nächsten Sync hochgeladen)
            runCatching { ctx.repo.convertInspectionDocs() }
            FuelWidget.refresh(ctx)
            val v = merged.vehicles.count { !it.deleted }
            val t = merged.refuels.count { !it.deleted }
            prefs.syncKeyId = if (crypt.enabled) crypt.keyId else ""
            val ok = str(R.string.sync_ok, plural(R.plurals.pl_vehicles, v), plural(R.plurals.pl_refuels, t))
            return if (unreadable.isEmpty()) ok else ok + " " + str(R.string.e2e_unreadable, unreadable.joinToString(", "))
        }
        throw IOException(str(R.string.sync_conflict))
    }

    private suspend fun <T> mergeInto(
        local: List<T>, remote: List<T>,
        id: (T) -> String, ts: (T) -> Long,
        write: suspend (T) -> Unit,
    ): List<T> {
        val (merged, changed) = mergeRecords(local, remote, id, ts)
        for (item in changed) write(item)
        down += changed.size
        return merged
    }

    /** Belege: fehlende hochladen bzw. herunterladen (Dateinamen sind eindeutig, Inhalte ändern sich nie). */
    /** Liefert (hochgeladen, heruntergeladen). */
    private fun syncAttachments(ctx: Context, dav: Dav, prefs: Prefs, crypt: Crypt, reupload: Boolean, names: List<String>): Pair<Int, Int> {
        var nUp = 0
        var nDown = 0
        val uploaded = prefs.uploadedAttachments.toMutableSet()
        for (name in names.distinct()) {
            if (!SafeName.ok(name)) { DebugLog.info("Sync: ungültiger Belegname übersprungen"); continue }
            val file = AttachmentStore.file(ctx, name)
            val remotePath = AttachmentStore.DIR + "/" + name
            if (file.exists()) {
                if (name in uploaded && !reupload) continue
                if (reupload || dav.head(remotePath) == 404) {
                    val code = dav.put(remotePath, crypt.seal(file.readBytes()), crypt.type(AttachmentStore.mime(name)))
                    if (code !in 200..299) continue
                    nUp++
                }
                uploaded += name
            } else {
                val got = dav.get(remotePath)
                val body = got.body
                if (got.code in 200..299 && body != null) {
                    val plain = try {
                        crypt.open(body, str(R.string.e2e_file_attachment, name))
                    } catch (e: SyncCrypto.WrongPassword) {
                        DebugLog.info("Sync: Beleg $name nicht lesbar")
                        unreadable += e.file
                        continue
                    }
                    file.writeBytes(plain)
                    uploaded += name
                    nDown++
                }
            }
        }
        prefs.uploadedAttachments = uploaded
        return nUp to nDown
    }

    private fun syncPhotos(ctx: Context, dav: Dav, prefs: Prefs, crypt: Crypt, reupload: Boolean, vehicles: List<Vehicle>): Pair<Int, Int> {
        var nUp = 0
        var nDown = 0
        val uploaded = prefs.uploadedPhotos.toMutableSet()
        // Alle Bilder aller (auf diesem Gerät sichtbaren) Fahrzeuge
        val all = vehicles.filter { !it.deleted && prefs.shows(it.id) }.flatMap { v -> v.images().map { v.id to it.version } }
        for ((vehicleId, version) in all) {
            if (!SafeName.ok(vehicleId)) continue
            val name = PhotoStore.name(vehicleId, version)
            val file = PhotoStore.file(ctx, vehicleId, version)
            if (file.exists()) {
                if (name in uploaded && !reupload) continue
                if (reupload || dav.head("photos/$name") == 404) {
                    val code = dav.put("photos/$name", crypt.seal(file.readBytes()), crypt.type("image/jpeg"))
                    if (code !in 200..299) continue
                    nUp++
                }
                uploaded += name
            } else {
                val got = dav.get("photos/$name")
                val body = got.body
                if (got.code in 200..299 && body != null) {
                    val owner = vehicles.firstOrNull { it.id == vehicleId }?.name ?: vehicleId
                    val plain = try {
                        crypt.open(body, str(R.string.e2e_file_photo, owner, name))
                    } catch (e: SyncCrypto.WrongPassword) {
                        DebugLog.info("Sync: Foto $name nicht lesbar")
                        unreadable += e.file
                        continue
                    }
                    file.parentFile?.mkdirs()
                    file.writeBytes(plain)
                    uploaded += name
                    nDown++
                }
            }
        }
        prefs.uploadedPhotos = uploaded
        return nUp to nDown
    }

    /**
     * Verwaiste Dateien suchen: auf diesem Gerät und – wenn Sync eingerichtet – auf dem Server.
     * Vorher wird synchronisiert, damit Belege anderer Geräte nicht als verwaist gelten.
     */
    suspend fun findOrphans(ctx: Context): StorageCleanup.Found = mutex.withLock {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        withContext(Dispatchers.IO) {
            val synced = prefs.configured && runCatching { doSync(app, prefs) }.isSuccess
            val (att, photos) = StorageCleanup.referenced(app.repo.db)
            val local = StorageCleanup.localOrphans(app, att, photos)
            val remote = if (!synced) emptyList() else runCatching {
                val dav = connect(prefs)
                (dav.listFiles(AttachmentStore.DIR) ?: emptyList()).filter { it.first !in att }.map { (AttachmentStore.DIR + "/" + it.first) to it.second } +
                    (dav.listFiles("photos") ?: emptyList()).filter { it.first !in photos }.map { ("photos/" + it.first) to it.second }
            }.getOrDefault(emptyList())
            StorageCleanup.Found(local, remote)
        }
    }

    suspend fun deleteOrphans(ctx: Context, found: StorageCleanup.Found) = mutex.withLock {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        withContext(Dispatchers.IO) {
            StorageCleanup.deleteLocal(app, found.local)
            if (found.remote.isNotEmpty() && prefs.configured) {
                val dav = connect(prefs)
                found.remote.forEach { runCatching { dav.delete(it.first) } }
                val names = found.remote.map { it.first.substringAfterLast('/') }.toSet()
                prefs.uploadedAttachments = prefs.uploadedAttachments - names
                prefs.uploadedPhotos = prefs.uploadedPhotos - names
            }
        }
    }
}

/**
 * Ver- und Entschlüsseln für einen Sync-Durchlauf. Ob verschlüsselt wird, entscheidet der Server:
 * Liegt dort [SyncCrypto.KEY_FILE], verschlüsseln alle Geräte. Ein- und ausgeschaltet wird auf einem Gerät;
 * die anderen ziehen beim nächsten Sync nach (und brauchen dafür dasselbe Sync-Passwort).
 */
private class Crypt(private val dav: Dav, private val prefs: Prefs, private val log: (String) -> Unit = {}) {
    private var salt: ByteArray? = null
    private var key: javax.crypto.SecretKey? = null
    /** Kennung des in diesem Durchlauf benutzten Schlüssels. */
    var keyId = ""
        private set
    /** Wird beim Hochladen verschlüsselt? */
    var enabled = false
        private set

    private fun readSalt(): ByteArray? {
        val kf = dav.get(SyncCrypto.KEY_FILE)
        return when {
            kf.code in 200..299 -> kf.body?.let { SyncCrypto.saltFrom(it) } ?: throw IOException(str(R.string.e2e_key_file_broken))
            kf.code == 404 -> null
            else -> throw IOException(httpMessage(kf.code))
        }
    }

    /** Zustand vom Server holen bzw. eine hier gewählte Änderung vorbereiten. */
    fun prepare() {
        salt = readSalt()
        if (prefs.syncEncryptChanged) {
            enabled = prefs.syncEncrypt
            if (enabled && salt == null) {
                if (prefs.syncPassphrase.isBlank()) throw IOException(str(R.string.e2e_need_password))
                val s = SyncCrypto.newSalt()
                val code = dav.put(SyncCrypto.KEY_FILE, SyncCrypto.keyFile(s), "application/octet-stream", ifNoneMatch = true)
                salt = if (code == 412) readSalt() else if (code in 200..299) s else throw IOException(httpMessage(code))
                if (code in 200..299) log(str(R.string.e2e_log_created))
            }
            prefs.reuploadFiles = true
        } else {
            enabled = salt != null
            if (enabled != prefs.syncEncrypt) {
                // Ein anderes Gerät hat umgeschaltet → übernehmen und eigene Dateien im neuen Format hochladen
                log(str(if (enabled) R.string.e2e_log_took_on else R.string.e2e_log_took_off))
                prefs.syncEncrypt = enabled
                prefs.reuploadFiles = true
            }
        }
        if (enabled && prefs.syncPassphrase.isBlank()) throw IOException(str(R.string.e2e_need_password))
    }

    /** Nach erfolgreichem Hochladen: beim Ausschalten erst jetzt die Schlüsseldatei entfernen. */
    fun finish() {
        if (!prefs.syncEncryptChanged) return
        if (!enabled && salt != null) {
            val code = dav.delete(SyncCrypto.KEY_FILE)
            if (code !in 200..299 && code != 404) throw IOException(httpMessage(code))
            log(str(R.string.e2e_log_removed))
        }
        prefs.syncEncryptChanged = false
    }

    private fun key(): javax.crypto.SecretKey {
        key?.let { return it }
        val s = salt ?: throw IOException(str(R.string.e2e_key_file_broken))
        val pass = prefs.syncPassphrase.ifBlank { throw IOException(str(R.string.e2e_need_password)) }
        return SyncCrypto.derive(pass, s).also { key = it; keyId = SyncCrypto.keyId(it) }
    }

    fun open(b: ByteArray, name: String = ""): ByteArray = try {
        if (SyncCrypto.isEncrypted(b)) SyncCrypto.decrypt(key(), b) else b
    } catch (e: SyncCrypto.WrongPassword) {
        throw SyncCrypto.WrongPassword(name)
    }
    fun seal(b: ByteArray): ByteArray = if (enabled) SyncCrypto.encrypt(key(), b) else b
    fun type(plain: String) = if (enabled) "application/octet-stream" else plain
}

class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val res = SyncManager.sync(applicationContext)
        return if (res.ok) Result.success() else if (runAttemptCount < 3) Result.retry() else Result.failure()
    }
}

object SyncScheduler {
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Regelmäßiger Abgleich im Hintergrund (Android-Minimum: alle 15 Minuten). */
    fun schedulePeriodic(ctx: Context) {
        if (!Prefs(ctx).configured) return
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(network).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("sync-periodic", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Abgleich direkt nach einer Änderung bzw. beim Öffnen der App. */
    fun syncSoon(ctx: Context, delaySeconds: Long = 2) {
        if (!Prefs(ctx).configured) return
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setConstraints(network)
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("sync-now", ExistingWorkPolicy.REPLACE, req)
    }
}

/**
 * Fahrzeuge zusammenführen: das Fahrzeug selbst nach updatedAt (Gleichstand: Server), Steckbrief und
 * Dokumente getrennt nach ihren eigenen Zeitstempeln. Liefert den zusammengeführten Stand; geänderte
 * lokale Datensätze werden über [write] gespeichert.
 */
suspend fun mergeVehicles(local: List<Vehicle>, remote: List<Vehicle>, write: suspend (Vehicle) -> Unit): List<Vehicle> {
    val result = local.associateBy { it.id }.toMutableMap()
    for (r in remote) {
        val l = result[r.id]
        val m = if (l == null) r else if (l.updatedAt > r.updatedAt) mergeVehicleParts(l, r) else mergeVehicleParts(r, l)
        if (m != l) {
            result[r.id] = m
            write(m)
        }
    }
    return result.values.toList()
}

/**
 * Führt zwei Datenstände zusammen: je Datensatz gewinnt die neuere Änderung (updatedAt).
 * Gelöschte Einträge sind nur markiert und setzen sich so ebenfalls durch.
 * Liefert den zusammengeführten Stand und die Einträge, die lokal übernommen werden müssen.
 */
fun <T> mergeRecords(local: List<T>, remote: List<T>, id: (T) -> String, ts: (T) -> Long): Pair<List<T>, List<T>> {
    val result = local.associateBy(id).toMutableMap()
    val changed = mutableListOf<T>()
    for (item in remote) {
        val l = result[id(item)]
        if (l == null || ts(item) > ts(l)) {
            result[id(item)] = item
            changed += item
        }
    }
    return result.values.toList() to changed
}
