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
import de.spritbuch.app.garage.GarageApi
import de.spritbuch.app.garage.GarageClient
import de.spritbuch.app.garage.GarageState
import de.spritbuch.app.garage.deviceStatus
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
    /** Was der laufende Abgleich gerade tut (leer = nichts) – für die Statuszeile. */
    val phase = MutableStateFlow("")
    /** Ergebnis des letzten Abgleichs in diesem Lauf der App (null = noch keiner, dann gilt der gespeicherte). */
    val last = MutableStateFlow<SyncResult?>(null)
    private fun phase(id: Int) { phase.value = str(id) }
    /** Verbindung zum Server; Tests setzen hier einen Speicher-Server ein. */
    internal var connect: (Prefs) -> Dav = { WebDavClient(it.url, it.user, it.password) }
    /** Garage-Server, falls die Gegenstelle einer ist. */
    internal var garage: (Dav, Prefs) -> GarageApi? = { dav, prefs -> if (dav is WebDavClient) GarageClient.detect(prefs) else null }

    suspend fun sync(ctx: Context): SyncResult = mutex.withLock {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        if (!prefs.configured) {
            return@withLock SyncResult(true, str(R.string.sync_not_configured))
        }
        running.value = true
        // Eigenen OBD-Stand (bleibt sonst auf dem Gerät) vor dem Abgleich ins Fahrzeug übernehmen, wenn er höher ist –
        // so bekommt z. B. das Handy den Stand vom Headunit mit jedem Abgleich, nicht erst am Fahrtende
        runCatching {
            app.repo.db.vehicles().getAll().filter { ObdPrefs.lastAt(app, it.id) > 0 }
                .forEach { app.repo.takeObdOdometer(it.id) }
        }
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
            // Kein Netz oder Server nicht erreichbar: eine Zeile genügt, sonst verdrängt das alles andere aus dem Protokoll
            if (e is SocketException || e is SocketTimeoutException || e is UnknownHostException) {
                DebugLog.info("Synchronisierung fehlgeschlagen: ${e.javaClass.simpleName} ${e.message}")
            } else DebugLog.error("Synchronisierung fehlgeschlagen", e)
            if (LocalNet.missing(app, prefs.url)) SyncResult(false, str(R.string.lan_permission_needed))
            else SyncResult(false, str(R.string.error_prefix, e.message ?: e.javaClass.simpleName))
        } finally {
            running.value = false
            phase.value = ""
        }
        val stamped = "${now().dateTime()} – ${result.message}"
        prefs.lastSyncOk = result.ok
        prefs.lastSyncError = if (result.ok) "" else result.message
        last.value = result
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

    /** Ergebnis des Datenaustauschs: Bestand danach, gesendete und endgültig gelöschte Einträge. */
    private class Exchange(val data: SyncData, val up: Int, val purged: Int, val crypt: Crypt)

    private suspend fun doSync(ctx: Context, prefs: Prefs): String {
        down = 0
        details = ""
        unreadable.clear()
        lastCrypt = null
        phase(R.string.sync_phase_connect)
        val dav = connect(prefs)
        val x = garage(dav, prefs)?.let { exchangeChanges(ctx, it, dav, prefs) } ?: exchangeFile(ctx, dav, prefs)
        val merged = x.data
        val crypt = x.crypt

        val reupload = prefs.reuploadFiles
        phase(R.string.sync_phase_photos)
        val photos = syncPhotos(ctx, dav, prefs, crypt, reupload, merged.vehicles)
        phase(R.string.sync_phase_files)
        val files = syncAttachments(
            ctx, dav, prefs, crypt, reupload,
            SyncFiles.attachments(merged) { prefs.shows(it) },
        )
        phase(R.string.sync_phase_routes)
        val routes = syncRoutes(ctx, dav, prefs, crypt, reupload, merged.trips)
        if (reupload) prefs.reuploadFiles = false
        details = str(R.string.sync_log_details, down, x.up, photos.second + files.second + routes.second, photos.first + files.first + routes.first) +
            (if (x.purged > 0) " · " + plural(R.plurals.pl_sync_purged, x.purged) else "") +
            (if (unreadable.isNotEmpty()) " · " + str(R.string.e2e_unreadable, unreadable.joinToString(", ")) else "")
        ReminderChecker.checkAll(ctx)
        // TÜV-Berichte von Geräten mit älterer Version in den Service übernehmen (beim nächsten Sync hochgeladen)
        runCatching { ctx.repo.convertInspectionDocs() }
        FuelWidget.refresh(ctx)
        val v = merged.vehicles.count { !it.deleted }
        val t = merged.refuels.count { !it.deleted }
        prefs.syncKeyId = if (crypt.enabled) crypt.keyId else ""
        runCatching { crypt.ensureCheck() }
        val ok = str(R.string.sync_ok, plural(R.plurals.pl_vehicles, v), plural(R.plurals.pl_refuels, t))
        return if (unreadable.isEmpty()) ok else ok + " " + str(R.string.e2e_unreadable, unreadable.joinToString(", "))
    }

    /** Garage: nur geänderte Einträge senden und holen; der gemerkte Stand sagt, was der Server schon kennt. */
    private suspend fun exchangeChanges(ctx: Context, api: GarageApi, dav: Dav, prefs: Prefs): Exchange {
        // Garage muss die Daten lesen können: Verschlüsselung (z. B. noch von Nextcloud eingeschaltet) gilt hier nicht
        if (prefs.syncEncrypt || prefs.syncEncryptChanged) {
            prefs.syncEncrypt = false
            prefs.syncEncryptChanged = false
            SyncLog.add(ctx, "${now().dateTime()} – ${str(R.string.garage_no_encryption)}")
        }
        val db = ctx.repo.db
        val purged = db.withTransaction { Purge.local(db, Purge.cutoff()) }
        var state = GarageState.load(ctx)
        phase(R.string.sync_phase_merge)
        var sent = state.changes(localData(db, prefs))
        val status = deviceStatus(ctx)
        var response = api.sync(SyncRequest(state.seq, sent, status))
        if (response.reset || (state.account.isNotEmpty() && response.account != state.account)) {
            // Anderes Konto oder zurückgesetzter Server: einmal vollständig
            state = DeltaState()
            sent = localData(db, prefs)
            response = api.sync(SyncRequest(0, sent, status))
        }
        takeTemplates(prefs, response.changes)
        val merged = db.withTransaction { mergeIntoDb(db, response.changes, remoteWinsTies = true) }
            .copy(reminderTemplates = templates(prefs), templatesUpdatedAt = prefs.templatesUpdatedAt)
        GarageState.save(ctx, state.after(sent, response, merged))
        return Exchange(merged, sent.count(), purged, Crypt(dav, prefs))
    }

    /** Alle anderen Server: gemeinsame Datendatei holen, zusammenführen, zurückschreiben. */
    private suspend fun exchangeFile(ctx: Context, dav: Dav, prefs: Prefs): Exchange {
        dav.ensureDir("")
        dav.ensureDir("photos")
        dav.ensureDir(AttachmentStore.DIR)
        dav.ensureDir(Route.DIR)
        val db = ctx.repo.db
        val crypt = Crypt(dav, prefs) { SyncLog.add(ctx, "${now().dateTime()} – $it") }
        crypt.prepare()
        lastCrypt = crypt

        var previousEtag: String? = null
        var etagUnreliable = false
        repeat(5) {
            phase(R.string.sync_phase_load)
            val remote = dav.get(FILE)
            val remoteEncrypted = remote.body?.let { SyncCrypto.isEncrypted(it) } == true
            var repair = false
            val remoteData: SyncData? = when {
                remote.code == 404 -> null
                remote.code in 200..299 -> try {
                    json.decodeFromString<SyncData>(remote.body?.let { crypt.open(it, str(R.string.e2e_file_data)) }?.decodeToString() ?: "{}")
                } catch (e: SyncCrypto.WrongPassword) {
                    // Passt der Schlüssel nachweislich, ist die Datei beschädigt (z. B. abgebrochener Upload) → mit
                    // den Daten dieses Geräts ersetzen. Andere Geräte führen ihre Änderungen danach wieder zusammen.
                    if (crypt.keyVerified()) { repair = true; null } else throw e
                } catch (e: SerializationException) {
                    repair = true; null
                }
                else -> throw IOException(httpMessage(remote.code))
            }
            if (repair) {
                DebugLog.info("Sync: Datendatei auf dem Server beschädigt (${remote.body?.size ?: 0} Bytes) – wird ersetzt")
                SyncLog.add(ctx, "${now().dateTime()} – ${str(R.string.sync_log_repaired)}")
            }
            // Löschvermerke, die älter als ein Jahr sind, endgültig entfernen (lokal und auf dem Server)
            val cutoff = Purge.cutoff()
            val rAll = remoteData ?: SyncData()
            val r = Purge.remote(rAll, cutoff)
            val remotePurged = r != rAll

            takeTemplates(prefs, r)
            val tplList = templates(prefs)
            val tplTs = prefs.templatesUpdatedAt

            var purged = 0
            phase(R.string.sync_phase_merge)
            val merged = db.withTransaction {
                purged = Purge.local(db, cutoff)
                mergeIntoDb(db, r).copy(reminderTemplates = tplList, templatesUpdatedAt = tplTs)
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
                val code = putVerified(
                    dav, FILE,
                    crypt.seal(json.encodeToString(merged).toByteArray()),
                    crypt.type("application/json"),
                    // Beim Ersetzen einer beschädigten Datei: nur, wenn sie seitdem niemand anders überschrieben hat
                    ifMatch = if ((remoteData != null || repair) && !etagUnreliable) remote.etag else null,
                    ifNoneMatch = remoteData == null && !repair,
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

            return Exchange(merged, up, purged, crypt)
        }
        throw IOException(str(R.string.sync_conflict))
    }

    /** Alles, was auf dem Gerät gespeichert ist, auch Gelöschtes. */
    suspend fun localData(db: AppDatabase, prefs: Prefs) = SyncData(
        vehicles = db.vehicles().getAllRaw(),
        refuels = db.refuels().getAllRaw(),
        reminders = db.reminders().getAllRaw(),
        services = db.services().getAllRaw(),
        tireSets = db.tireSets().getAllRaw(),
        expenses = db.expenses().getAllRaw(),
        trips = db.trips().getAllRaw(),
        reminderTemplates = templates(prefs),
        templatesUpdatedAt = prefs.templatesUpdatedAt,
    )

    /**
     * Einträge vom Server übernehmen (in einer Transaktion aufrufen); liefert den Bestand danach, ohne Vorlagen.
     * [remoteWinsTies]: Garage entscheidet bei gleichem Zeitstempel, sonst würde das Gerät den Eintrag immer wieder senden.
     */
    private suspend fun mergeIntoDb(db: AppDatabase, r: SyncData, remoteWinsTies: Boolean = false) = SyncData(
        vehicles = mergeVehicles(db.vehicles().getAllRaw(), r.vehicles) { db.vehicles().upsert(it); down++ },
        refuels = mergeInto(db.refuels().getAllRaw(), r.refuels, { it.id }, { it.updatedAt }, remoteWinsTies) { db.refuels().upsert(it) },
        reminders = mergeInto(db.reminders().getAllRaw(), r.reminders, { it.id }, { it.updatedAt }, remoteWinsTies) { db.reminders().upsert(it) },
        services = mergeInto(db.services().getAllRaw(), r.services, { it.id }, { it.updatedAt }, remoteWinsTies) { db.services().upsert(it) },
        tireSets = mergeInto(db.tireSets().getAllRaw(), r.tireSets, { it.id }, { it.updatedAt }, remoteWinsTies) { db.tireSets().upsert(it) },
        expenses = mergeInto(db.expenses().getAllRaw(), r.expenses, { it.id }, { it.updatedAt }, remoteWinsTies) { db.expenses().upsert(it) },
        trips = mergeInto(db.trips().getAllRaw(), r.trips, { it.id }, { it.updatedAt }, remoteWinsTies) { db.trips().upsert(it) },
    )

    private fun templates(prefs: Prefs) = prefs.reminderTemplates.map { TemplateItem(it.title, it.km, it.months) }

    /** Vorlagen für Standard-Erinnerungen: die zuletzt geänderte Liste gewinnt. */
    private fun takeTemplates(prefs: Prefs, r: SyncData) {
        if (r.templatesUpdatedAt > prefs.templatesUpdatedAt) {
            prefs.setTemplatesFromSync(r.reminderTemplates.map { ReminderTemplate(it.title, it.km, it.months) }, r.templatesUpdatedAt)
        }
    }

    /**
     * Hochladen und prüfen, ob die Datei vollständig angekommen ist. Abgebrochene Uploads (z. B. Funkloch)
     * kann ein Server als Bruchstück speichern; dann sofort neu hochladen. Eine Sperre vom abgebrochenen
     * Upload (423) gibt Nextcloud nach kurzer Zeit frei.
     */
    private fun putVerified(dav: Dav, path: String, data: ByteArray, type: String, ifMatch: String? = null, ifNoneMatch: Boolean = false): Int {
        var match = ifMatch
        var noneMatch = ifNoneMatch
        repeat(4) { attempt ->
            val code = dav.put(path, data, type, match, noneMatch)
            if (code == 423) { Thread.sleep(3_000L * (attempt + 1)); return@repeat }
            if (code !in 200..299) return code
            val size = runCatching { dav.size(path) }.getOrNull()
            if (size == null || size == data.size.toLong()) return code
            DebugLog.info("Sync: $path unvollständig auf dem Server ($size von ${data.size} Bytes) – neu hochladen")
            // Unsere eigene, nur unvollständige Fassung: ohne Vorbedingung ersetzen
            match = null; noneMatch = false
        }
        throw IOException(str(R.string.sync_upload_incomplete))
    }

    private suspend fun <T> mergeInto(
        local: List<T>, remote: List<T>,
        id: (T) -> String, ts: (T) -> Long, remoteWinsTies: Boolean,
        write: suspend (T) -> Unit,
    ): List<T> {
        val (merged, changed) = mergeRecords(local, remote, id, ts, remoteWinsTies)
        for (item in changed) write(item)
        down += changed.size
        return merged
    }

    /**
     * Dateien eines Ordners abgleichen: fehlende hochladen bzw. herunterladen. Namen sind eindeutig, Inhalte ändern sich
     * nie – was einmal oben ist ([uploaded]), wird nicht mehr nachgefragt.
     */
    private class FileSync(
        private val dav: Dav, private val crypt: Crypt, private val reupload: Boolean, private val dir: String, known: Set<String>,
    ) {
        val uploaded = known.toMutableSet()
        private var up = 0
        private var down = 0

        /**
         * Inhalt des Ordners auf dem Server, einmal geholt, sobald er gebraucht wird. Einzeln nachzufragen ergäbe viele
         * „nicht gefunden“ hintereinander – das ist langsam, und Schutzprogramme (z. B. CrowdSec) sperren das Gerät dafür aus.
         * null = der Server gibt keine Liste heraus.
         */
        private val listing: Set<String>? by lazy {
            try {
                dav.listFiles(dir)?.mapTo(HashSet()) { it.first }
            } catch (e: IOException) {
                DebugLog.info("Sync: Ordner $dir nicht aufgelistet: ${e.message}")
                null
            }
        }

        private fun onServer(name: String) = listing?.contains(name) ?: (dav.head("$dir/$name") != 404)

        /** [label]: Bezeichnung im Ergebnis, wenn die Datei nicht lesbar ist (null = nur ins Protokoll); [missing]: Datei fehlt auf dem Server; [stored]: Datei wurde geholt. */
        fun exchange(file: File, type: String, label: String?, missing: () -> Unit = {}, stored: () -> Unit = {}) {
            val name = file.name
            val remote = "$dir/$name"
            if (file.exists()) {
                if (name in uploaded && !reupload) return
                if (reupload || !onServer(name)) {
                    if (putVerified(dav, remote, crypt.seal(file.readBytes()), crypt.type(type)) !in 200..299) return
                    up++
                }
                uploaded += name
                return
            }
            if (!onServer(name)) return missing()
            val got = dav.get(remote)
            val body = got.body
            if (got.code !in 200..299 || body == null) return
            val plain = try {
                crypt.open(body)
            } catch (e: SyncCrypto.WrongPassword) {
                DebugLog.info("Sync: $remote nicht lesbar")
                label?.let { unreadable += it }
                return
            }
            file.writeSafely(plain)
            uploaded += name
            down++
            stored()
        }

        fun delete(name: String) {
            if (uploaded.remove(name) && onServer(name)) dav.delete("$dir/$name")
        }

        /** Führt [block] aus und merkt sich den Stand auch nach einem Abbruch: Der nächste Abgleich macht dort weiter. */
        fun run(remember: (Set<String>) -> Unit, block: FileSync.() -> Unit): Pair<Int, Int> {
            try { block() } finally { remember(uploaded.toSet()) }
            return up to down
        }
    }

    /** Belege. Alle drei liefern (hochgeladen, heruntergeladen). */
    private fun syncAttachments(ctx: Context, dav: Dav, prefs: Prefs, crypt: Crypt, reupload: Boolean, names: Set<String>): Pair<Int, Int> =
        FileSync(dav, crypt, reupload, AttachmentStore.DIR, prefs.uploadedAttachments).run({ prefs.uploadedAttachments = it }) {
            for (name in names) {
                if (!SafeName.ok(name)) { DebugLog.info("Sync: ungültiger Belegname übersprungen"); continue }
                exchange(AttachmentStore.file(ctx, name), AttachmentStore.mime(name), str(R.string.e2e_file_attachment, name))
            }
        }

    /**
     * Streckenverläufe des Fahrtenbuchs: kleine Dateien je Fahrt (Linie, Uhrzeiten, Geschwindigkeiten, Motorwerte).
     * Gelöschte Fahrten: Strecke auch auf dem Server und lokal entfernen.
     */
    private fun syncRoutes(ctx: Context, dav: Dav, prefs: Prefs, crypt: Crypt, reupload: Boolean, trips: List<Trip>): Pair<Int, Int> =
        FileSync(dav, crypt, reupload, Route.DIR, prefs.uploadedRoutes).run({ prefs.uploadedRoutes = it }) {
            for (t in trips) {
                if (!t.route || !prefs.shows(t.vehicleId)) continue
                if (t.deleted) {
                    SyncFiles.routeNames(t.id).forEach { delete(it) }
                    Route.delete(ctx, t.id)
                    continue
                }
                for (file in Route.files(ctx, t.id)) {
                    val optional = SyncFiles.routeOptional(file.name)
                    if (optional && !file.exists() && file.name in uploaded) continue
                    exchange(
                        file, "text/plain", null,
                        // Ältere Fahrt ohne diese Angaben: nicht bei jedem Abgleich erneut nachfragen
                        missing = { if (optional && System.currentTimeMillis() - t.updatedAt > 3_600_000L) uploaded += file.name },
                        stored = { Route.forget(t.id) },
                    )
                }
            }
        }

    /** Alle Bilder aller (auf diesem Gerät sichtbaren) Fahrzeuge. */
    private fun syncPhotos(ctx: Context, dav: Dav, prefs: Prefs, crypt: Crypt, reupload: Boolean, vehicles: List<Vehicle>): Pair<Int, Int> =
        FileSync(dav, crypt, reupload, "photos", prefs.uploadedPhotos).run({ prefs.uploadedPhotos = it }) {
            for (v in vehicles) {
                if (v.deleted || !prefs.shows(v.id) || !SafeName.ok(v.id)) continue
                for (image in v.images()) {
                    val file = PhotoStore.file(ctx, v.id, image.version)
                    exchange(file, "image/jpeg", str(R.string.e2e_file_photo, v.name, file.name))
                }
            }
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
    private companion object {
        /** Kleine verschlüsselte Datei, an der sich das Sync-Passwort prüfen lässt (unabhängig von der Datendatei). */
        const val CHECK_FILE = "spritbuch.check"
        const val CHECK_TEXT = "fuel-and-wrench-check-1"
    }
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

    /**
     * Ist sicher, dass das Sync-Passwort stimmt? Ja, wenn sich die kleine Prüfdatei entschlüsseln lässt oder –
     * solange es sie noch nicht gibt – wenn dieser Schlüssel beim letzten erfolgreichen Abgleich schon galt.
     * Nur dann darf eine nicht lesbare Datendatei als beschädigt gelten und ersetzt werden.
     */
    fun keyVerified(): Boolean {
        if (!enabled) return false
        val k = runCatching { key() }.getOrNull() ?: return false
        val check = dav.get(CHECK_FILE)
        if (check.code in 200..299) {
            val b = check.body ?: return false
            return SyncCrypto.isEncrypted(b) && runCatching { SyncCrypto.decrypt(k, b).decodeToString() == CHECK_TEXT }.getOrDefault(false)
        }
        return check.code == 404 && keyId.isNotEmpty() && keyId == prefs.syncKeyId
    }

    /** Prüfdatei anlegen, falls sie fehlt (einmal je Schlüssel). */
    fun ensureCheck() {
        if (!enabled || keyId.isEmpty() || prefs.syncCheckFor == keyId) return
        val head = dav.head(CHECK_FILE)
        if (head == 404) dav.put(CHECK_FILE, SyncCrypto.encrypt(key(), CHECK_TEXT.toByteArray()), "application/octet-stream")
        if (head in 200..299 || head == 404) prefs.syncCheckFor = keyId
    }

    /** Nach erfolgreichem Hochladen: beim Ausschalten erst jetzt die Schlüsseldatei entfernen. */
    fun finish() {
        if (prefs.syncEncryptChanged && enabled && salt != null) {
            // Neu eingeschaltet bzw. neues Passwort: alte Prüfdatei passt evtl. nicht mehr
            dav.delete(CHECK_FILE); prefs.syncCheckFor = ""
        }
        if (!prefs.syncEncryptChanged) return
        if (!enabled && salt != null) {
            dav.delete(CHECK_FILE); prefs.syncCheckFor = ""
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
        // Festeinbau: Hat das Gerät die App im Stand beendet, läuft die Fahrterkennung damit wieder an
        FixedInstall.ensure(applicationContext)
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

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).run { cancelUniqueWork("sync-periodic"); cancelUniqueWork("sync-now") }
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
