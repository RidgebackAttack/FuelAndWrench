package de.spritbuch.app

import android.content.Context
import de.spritbuch.app.garage.GarageApi
import de.spritbuch.app.garage.GarageClient
import de.spritbuch.app.garage.GarageState
import de.spritbuch.app.garage.deviceStatus
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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

    /** Zähler des laufenden Abgleichs fürs Protokoll (nur unter [mutex] benutzt). */
    private var details = ""
    private var lastCrypt: Crypt? = null

    private suspend fun doSync(ctx: Context, prefs: Prefs): String {
        details = ""
        lastCrypt = null
        phase(R.string.sync_phase_connect)
        val dav = connect(prefs)
        val api = garage(dav, prefs)
        val store = SyncStore(ctx.repo.db, prefs)
        val (merged, sent) = if (api != null) exchangeChanges(ctx, api, prefs, store) else
            SharedDataFile(ctx, dav, prefs, store) { phase(it) }.also { lastCrypt = it.crypt }.exchange()
        val crypt = lastCrypt ?: Crypt(dav, prefs)

        val folders = SyncFolders(ctx, dav, prefs, crypt)
        phase(R.string.sync_phase_photos)
        val photos = folders.photos(merged.vehicles)
        phase(R.string.sync_phase_files)
        val files = folders.attachments(SyncFiles.attachments(merged) { prefs.shows(it) })
        phase(R.string.sync_phase_routes)
        val routes = folders.routes(merged.trips)
        folders.done()
        val unreadable = if (folders.unreadable.isEmpty()) "" else str(R.string.e2e_unreadable, folders.unreadable.joinToString(", "))
        details = listOfNotNull(
            str(R.string.sync_log_details, store.taken, sent, photos.second + files.second + routes.second, photos.first + files.first + routes.first),
            if (store.purged > 0) plural(R.plurals.pl_sync_purged, store.purged) else null,
            unreadable.ifEmpty { null },
        ).joinToString(" · ")
        ReminderChecker.checkAll(ctx)
        // TÜV-Berichte von Geräten mit älterer Version in den Service übernehmen (beim nächsten Sync hochgeladen)
        runCatching { ctx.repo.convertInspectionDocs() }
        FuelWidget.refresh(ctx)
        prefs.syncKeyId = if (crypt.enabled) crypt.keyId else ""
        runCatching { crypt.ensureCheck() }
        val counts = arrayOf(plural(R.plurals.pl_vehicles, merged.vehicles.count { !it.deleted }), plural(R.plurals.pl_refuels, merged.refuels.count { !it.deleted }))
        return listOf(str(R.string.sync_ok, *counts), unreadable).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** Garage: nur geänderte Einträge senden und holen; der gemerkte Stand sagt, was der Server schon kennt. */
    private suspend fun exchangeChanges(ctx: Context, api: GarageApi, prefs: Prefs, store: SyncStore): Pair<SyncData, Int> {
        // Garage muss die Daten lesen können: Verschlüsselung (z. B. noch von Nextcloud eingeschaltet) gilt hier nicht
        if (prefs.syncEncrypt || prefs.syncEncryptChanged) {
            prefs.syncEncrypt = false
            prefs.syncEncryptChanged = false
            SyncLog.add(ctx, "${now().dateTime()} – ${str(R.string.garage_no_encryption)}")
        }
        store.purge(Purge.cutoff())
        var state = GarageState.load(ctx)
        phase(R.string.sync_phase_merge)
        var sent = state.changes(store.all())
        val status = deviceStatus(ctx)
        var response = api.sync(SyncRequest(state.seq, sent, status))
        if (response.reset || (state.account.isNotEmpty() && response.account != state.account)) {
            // Anderes Konto oder zurückgesetzter Server: einmal vollständig
            state = DeltaState()
            sent = store.all()
            response = api.sync(SyncRequest(0, sent, status))
        }
        val merged = store.take(response.changes, remoteWinsTies = true)
        GarageState.save(ctx, state.after(sent, response, merged))
        return merged to sent.count()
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
