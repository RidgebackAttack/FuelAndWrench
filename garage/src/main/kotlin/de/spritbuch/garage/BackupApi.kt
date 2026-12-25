package de.spritbuch.garage

import de.spritbuch.app.BackupZip
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipException

/**
 * Datensicherung im Format der App: in beide Richtungen austauschbar. Hochgeladen wird in Stücken, damit auch große
 * Sicherungen durch einen Reverse Proxy mit kleiner Obergrenze passen.
 */
fun Route.backupApi(g: Garage) = route("/backup") {
    fun part(userId: String) = File(File(g.cfg.dataDir, "tmp").apply { mkdirs() }, "$userId.zip")

    get {
        val u = call.webUser()
        call.response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "FuelAndWrench-${LocalDate.now()}.zip").toString())
        val data = withContext(Dispatchers.IO) { g.records.all(u.id) }
        call.respondOutputStream(ContentType.Application.Zip) { BackupZip.write(this, data) { dir, name -> g.files.file(u.id, dir, name) } }
    }

    // Nächtliche Stände: auflisten, herunterladen, zurückholen
    get("/stands") {
        val u = call.webUser()
        call.respond(withContext(Dispatchers.IO) { g.backups.list(u.id) })
    }
    get("/stands/{name}") {
        val u = call.webUser()
        val f = withContext(Dispatchers.IO) { g.backups.file(u.id, call.parameters["name"].orEmpty()) }
        call.response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "FuelAndWrench-${f.name.substringBefore('_')}.zip").toString())
        call.respondFile(f)
    }
    post("/stands/{name}/restore") {
        val u = call.webUser()
        val n = withContext(Dispatchers.IO) { g.backups.bringBack(u, call.parameters["name"].orEmpty()) }
        if (n > 0) g.nextcloud.changed(u.id)
        call.respond(Message(true, when (n) { 0 -> "Alle Einträge dieses Stands sind unverändert vorhanden."; 1 -> "1 Eintrag zurückgeholt."; else -> "$n Einträge zurückgeholt." }))
    }

    // Nächstes Stück; [offset] 0 beginnt von vorn
    post("/part/{offset}") {
        val u = call.webUser()
        val offset = call.parameters["offset"]?.toLongOrNull() ?: -1
        withContext(Dispatchers.IO) {
            val f = part(u.id)
            if (offset == 0L) f.delete()
            require((if (f.exists()) f.length() else 0L) == offset) { "Das Hochladen ist durcheinandergeraten – bitte erneut versuchen." }
            require(offset < MAX_BACKUP) { "Die Datei ist zu groß." }
            f.appendBytes(call.upload())
        }
        call.respond(Message(true, "ok"))
    }

    // Zusammenführen wie beim Abgleich: Je Eintrag gewinnt die neuere Fassung, vorhandene Dateien bleiben
    post("/restore") {
        val u = call.webUser()
        val message = withContext(Dispatchers.IO) {
            val f = part(u.id)
            try {
                var files = 0
                fun read(store: Boolean) = f.inputStream().use { input ->
                    BackupZip.read(input) { dir, name, content ->
                        if (store && !g.files.file(u.id, dir, name).exists()) { g.files.write(u.id, dir, name, content.readBytes()); files++ }
                    }
                }
                // Erst prüfen, dann ablegen: Eine fremde ZIP-Datei hinterlässt nichts
                val data = runCatching { read(store = false) }.getOrElse { if (it is ZipException || it is kotlinx.serialization.SerializationException) null else throw it }
                requireNotNull(data) { Texts.of("backup_invalid") + "." }
                read(store = true)
                g.records.save(u.id, data)
                g.nextcloud.changed(u.id)
                "Wiederhergestellt: ${data.vehicles.count { !it.deleted }} Fahrzeuge, ${data.refuels.count { !it.deleted }} Betankungen, " +
                    "${data.services.count { !it.deleted }} Service-Einträge, ${data.trips.count { !it.deleted }} Fahrten, $files Dateien. Neuere Einträge in Garage sind geblieben."
            } finally {
                f.delete()
            }
        }
        call.respond(Message(true, message))
    }
}

private const val MAX_BACKUP = 4_000_000_000L
