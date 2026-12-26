package de.spritbuch.app

import android.content.Context
import java.io.File
import java.io.IOException

/** Fotos, Belege und Strecken abgleichen; jeweils (hochgeladen, heruntergeladen). */
internal class SyncFolders(private val ctx: Context, private val dav: Dav, private val prefs: Prefs, private val crypt: Crypt) {
    /** Dateien, die sich nicht entschlüsseln ließen – werden übersprungen statt den ganzen Abgleich abzubrechen. */
    val unreadable = mutableListOf<String>()
    private val reupload = prefs.reuploadFiles

    private fun folder(dir: String, known: Set<String>) = FolderSync(dav, crypt, reupload, dir, known, unreadable)

    fun done() { if (reupload) prefs.reuploadFiles = false }

    fun attachments(names: Set<String>) =
        folder(AttachmentStore.DIR, prefs.uploadedAttachments).run({ prefs.uploadedAttachments = it }) {
            for (name in names) {
                if (!SafeName.ok(name)) { DebugLog.info("Sync: ungültiger Belegname übersprungen"); continue }
                exchange(AttachmentStore.file(ctx, name), AttachmentStore.mime(name), str(R.string.e2e_file_attachment, name))
            }
        }

    /**
     * Streckenverläufe des Fahrtenbuchs: kleine Dateien je Fahrt (Linie, Uhrzeiten, Geschwindigkeiten, Motorwerte).
     * Gelöschte Fahrten: Strecke auch auf dem Server und lokal entfernen.
     */
    fun routes(trips: List<Trip>) =
        folder(Route.DIR, prefs.uploadedRoutes).run({ prefs.uploadedRoutes = it }) {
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
    fun photos(vehicles: List<Vehicle>) =
        folder("photos", prefs.uploadedPhotos).run({ prefs.uploadedPhotos = it }) {
            for (v in vehicles) {
                if (v.deleted || !prefs.shows(v.id) || !SafeName.ok(v.id)) continue
                for (image in v.images()) {
                    val file = PhotoStore.file(ctx, v.id, image.version)
                    exchange(file, "image/jpeg", str(R.string.e2e_file_photo, v.name, file.name))
                }
            }
        }
}

/**
 * Dateien eines Ordners abgleichen: fehlende hochladen bzw. herunterladen. Namen sind eindeutig, Inhalte ändern sich
 * nie – was einmal oben ist ([uploaded]), wird nicht mehr nachgefragt.
 */
private class FolderSync(
    private val dav: Dav, private val crypt: Crypt, private val reupload: Boolean, private val dir: String, known: Set<String>, private val unreadable: MutableList<String>,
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
                if (dav.putVerified(remote, crypt.seal(file.readBytes()), crypt.type(type)) !in 200..299) return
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
    fun run(remember: (Set<String>) -> Unit, block: FolderSync.() -> Unit): Pair<Int, Int> {
        try { block() } finally { remember(uploaded.toSet()) }
        return up to down
    }
}
