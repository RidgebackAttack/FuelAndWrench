package de.spritbuch.garage

import de.spritbuch.app.SyncCrypto
import de.spritbuch.app.SyncData
import de.spritbuch.app.TOMBSTONE_KEEP_MS
import de.spritbuch.app.withoutTombstonesBefore
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.principal
import io.ktor.server.request.contentLength
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * WebDAV-Zugang für die App: Garage verhält sich wie der Nextcloud-Ordner der App. Neuere Fassungen (ab 1.30)
 * holen hierüber nur Fotos, Belege und Strecken und gleichen die Daten über /api/v1/sync ab; ältere laden wie
 * bei Nextcloud die ganze Datendatei.
 *
 * - `spritbuch.json` wird aus dem Bestand erzeugt (ETag = Änderungszähler des Kontos); Hochladen führt
 *   mit den Regeln aus `shared` zusammen.
 * - `photos/`, `attachments/`, `routes/` liegen als Dateien im Datenordner.
 * - Verschlüsselung gibt es hier nicht: Garage muss die Daten lesen können (Schlüsseldatei wird abgelehnt).
 */
class DavStore(private val g: Garage) {
    /** Zuletzt ausgelieferte bzw. hochgeladene Fassung der Datendatei je Konto (genau diese Bytes, passend zum ETag). */
    class Snapshot(val seq: Long, val bytes: ByteArray)
    private val snapshots = ConcurrentHashMap<String, Snapshot>()

    /**
     * Größe des letzten vollständigen Uploads je Gerät. Die App fragt sie nach dem Hochladen ab, um Abbrüche zu
     * erkennen; der Bestand selbst kann da schon größer sein, weil ein anderes Gerät gleichzeitig gespeichert hat.
     */
    private val uploads = ConcurrentHashMap<String, Int>()

    fun uploaded(deviceId: String, size: Int) { uploads[deviceId] = size }

    fun sizeFor(deviceId: String, current: Snapshot): Int = uploads[deviceId] ?: current.bytes.size

    fun etag(seq: Long) = "\"s$seq\""

    /** Aktuelle Datendatei: die gemerkte Fassung, solange sich nichts geändert hat, sonst neu erzeugt. */
    fun dataFile(userId: String): Snapshot? {
        val seq = g.records.seq(userId)
        if (seq == 0L) return null
        snapshots[userId]?.takeIf { it.seq == seq }?.let { return it }
        val bytes = Records.json.encodeToString(SyncData.serializer(), g.records.all(userId)).toByteArray()
        return Snapshot(seq, bytes).also { snapshots[userId] = it }
    }

    /** Hochladen der Datendatei. Liefert HTTP-Status und neues ETag. */
    fun putData(userId: String, body: ByteArray, ifMatch: String?, ifNoneMatch: Boolean): Pair<HttpStatusCode, String?> {
        if (SyncCrypto.isEncrypted(body)) return HttpStatusCode.Forbidden to null
        synchronized(lockFor(userId)) {
            val current = g.records.seq(userId)
            if (ifNoneMatch && current > 0) return HttpStatusCode.PreconditionFailed to null
            if (ifMatch != null && ifMatch.removePrefix("W/") != etag(current)) return HttpStatusCode.PreconditionFailed to null
            val incoming = Records.json.decodeFromString(SyncData.serializer(), body.decodeToString().ifBlank { "{}" })
            val cutoff = System.currentTimeMillis() - TOMBSTONE_KEEP_MS
            val merged = g.records.mergeFull(userId, incoming, cutoff)
            val seq = g.records.seq(userId)
            // Normalfall: Die App hat vorher zusammengeführt, das Ergebnis ist genau ihre Datei → diese Bytes
            // ausliefern, damit die Größenprüfung der App passt.
            val same = setsEqual(merged, incoming.withoutTombstonesBefore(cutoff))
            snapshots[userId] = Snapshot(seq, if (same) body else Records.json.encodeToString(SyncData.serializer(), merged).toByteArray())
            if (seq != current) g.nextcloud.changed(userId)
            return HttpStatusCode.Created to etag(seq)
        }
    }

    private val locks = ConcurrentHashMap<String, Any>()
    private fun lockFor(userId: String) = locks.computeIfAbsent(userId) { Any() }

    companion object {
        const val DATA = "spritbuch.json"

        fun setsEqual(a: SyncData, b: SyncData) =
            a.vehicles.toSet() == b.vehicles.toSet() && a.refuels.toSet() == b.refuels.toSet() &&
                a.reminders.toSet() == b.reminders.toSet() && a.services.toSet() == b.services.toSet() &&
                a.tireSets.toSet() == b.tireSets.toSet() && a.expenses.toSet() == b.expenses.toSet() &&
                a.trips.toSet() == b.trips.toSet() && a.templatesUpdatedAt == b.templatesUpdatedAt &&
                a.reminderTemplates == b.reminderTemplates
    }
}

private val PROPFIND = HttpMethod("PROPFIND")
private val ROOT_FILES = listOf(DavStore.DATA, SyncCrypto.KEY_FILE, "spritbuch.check")

/**
 * Der in der App gewählte Ordner (z. B. „Fahrzeuge/FuelAndWrench“ von Nextcloud) wird übergangen: Garage hat je
 * Konto nur einen Ordner. Übrig bleibt, was darunter liegt; leer = der Ordner selbst.
 */
internal fun withoutBaseFolder(path: List<String>): List<String> = when {
    path.lastOrNull() in ROOT_FILES -> path.takeLast(1)
    path.size >= 2 && path[path.size - 2] in FileStore.DIRS -> path.takeLast(2)
    path.lastOrNull() in FileStore.DIRS -> path.takeLast(1)
    else -> emptyList()
}
private val MKCOL = HttpMethod("MKCOL")

/** Erreichbar unter /dav und – für die App, die Garage wie eine Nextcloud ansieht – unter deren Pfad. */
fun Route.dav(g: Garage) = listOf("/dav", "/remote.php/dav/files/{user}").forEach { base ->
    route("$base/{path...}") {
        handle {
            val device = call.principal<DevicePrincipal>()!!.device
            val parts = withoutBaseFolder(call.parameters.getAll("path").orEmpty().filter { it.isNotEmpty() })
            withContext(Dispatchers.IO) { call.davRequest(g, device, parts) }
        }
    }
}

/** Inhalt eines Uploads; bricht die Übertragung ab (Funkloch), wird keine halbe Datei gespeichert. */
private suspend fun ApplicationCall.wholeBody(): ByteArray = receiveChannel().toByteArray().also { b ->
    val announced = request.contentLength()
    require(announced == null || announced == b.size.toLong()) { "Die Übertragung ist unvollständig angekommen." }
}

private suspend fun ApplicationCall.davRequest(g: Garage, device: Device, parts: List<String>) {
    val userId = device.userId
    val m = request.httpMethod
    // Basis-Ordner und Unterordner
    if (parts.isEmpty() || (parts.size == 1 && parts[0] in FileStore.DIRS)) {
        val dir = parts.firstOrNull()
        return when (m) {
            PROPFIND -> respondText(multistatus(g, userId, dir), ContentType.parse("application/xml; charset=utf-8"), HttpStatusCode.MultiStatus)
            MKCOL -> respond(HttpStatusCode.MethodNotAllowed) // gibt es schon
            HttpMethod.Options -> { response.header("DAV", "1"); respond(HttpStatusCode.OK) }
            else -> respond(HttpStatusCode.MethodNotAllowed)
        }
    }
    // Datendatei
    if (parts.size == 1 && parts[0] == DavStore.DATA) {
        return when (m) {
            HttpMethod.Get, HttpMethod.Head -> {
                val s = g.dav.dataFile(userId) ?: return respond(HttpStatusCode.NotFound)
                response.header(HttpHeaders.ETag, g.dav.etag(s.seq))
                if (m == HttpMethod.Head) {
                    response.header(HttpHeaders.ContentLength, g.dav.sizeFor(device.id, s).toString())
                    respond(HttpStatusCode.OK)
                } else respondBytes(s.bytes, ContentType.Application.Json)
            }
            HttpMethod.Put -> {
                val body = wholeBody()
                val (status, etag) = g.dav.putData(
                    userId, body, request.headers[HttpHeaders.IfMatch], request.headers[HttpHeaders.IfNoneMatch] == "*",
                )
                etag?.let { response.header(HttpHeaders.ETag, it) }
                if (status == HttpStatusCode.Created) g.dav.uploaded(device.id, body.size)
                if (status == HttpStatusCode.Forbidden) {
                    respondText("Garage speichert unverschlüsselt – bitte die Verschlüsselung in der App ausschalten.", status = status)
                } else respond(status)
            }
            else -> respond(HttpStatusCode.MethodNotAllowed)
        }
    }
    // Schlüssel- und Prüfdatei der Verschlüsselung: gibt es bei Garage nicht
    if (parts.size == 1 && parts[0] in ROOT_FILES) {
        return if (m == HttpMethod.Put) {
            respondText("Garage speichert unverschlüsselt – bitte die Verschlüsselung in der App ausschalten.", status = HttpStatusCode.Forbidden)
        } else respond(HttpStatusCode.NotFound)
    }
    // Fotos, Belege, Strecken
    if (parts.size == 2 && parts[0] in FileStore.DIRS && FileStore.okName(parts[1])) {
        val f = g.files.file(userId, parts[0], parts[1])
        return when (m) {
            HttpMethod.Get -> if (f.isFile) respondBytes(f.readBytes(), ContentType.parse(FileStore.contentType(f.name))) else respond(HttpStatusCode.NotFound)
            HttpMethod.Head -> if (f.isFile) {
                response.header(HttpHeaders.ContentLength, f.length().toString())
                respond(HttpStatusCode.OK)
            } else respond(HttpStatusCode.NotFound)
            HttpMethod.Put -> {
                val body = wholeBody()
                if (SyncCrypto.isEncrypted(body)) {
                    respondText("Garage speichert unverschlüsselt – bitte die Verschlüsselung in der App ausschalten.", status = HttpStatusCode.Forbidden)
                } else {
                    val existed = f.isFile
                    g.files.write(userId, parts[0], parts[1], body)
                    g.nextcloud.changed(userId)
                    respond(if (existed) HttpStatusCode.NoContent else HttpStatusCode.Created)
                }
            }
            HttpMethod.Delete -> respond(if (f.delete()) HttpStatusCode.NoContent else HttpStatusCode.NotFound)
            else -> respond(HttpStatusCode.MethodNotAllowed)
        }
    }
    respond(HttpStatusCode.NotFound)
}

/** Antwort auf PROPFIND (Tiefe 1): Ordner bzw. Dateien mit Größe. */
private fun multistatus(g: Garage, userId: String, dir: String?): String {
    fun entry(href: String, collection: Boolean, size: Long?) = buildString {
        append("<d:response><d:href>").append(href).append("</d:href><d:propstat><d:prop>")
        append(if (collection) "<d:resourcetype><d:collection/></d:resourcetype>" else "<d:resourcetype/>")
        if (size != null) append("<d:getcontentlength>").append(size).append("</d:getcontentlength>")
        append("</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>")
    }
    val body = StringBuilder()
    if (dir == null) {
        body.append(entry("/dav/", true, null))
        FileStore.DIRS.forEach { body.append(entry("/dav/$it/", true, null)) }
        g.dav.dataFile(userId)?.let { body.append(entry("/dav/${DavStore.DATA}", false, it.bytes.size.toLong())) }
    } else {
        body.append(entry("/dav/$dir/", true, null))
        g.files.list(userId, dir).forEach { f: File -> body.append(entry("/dav/$dir/${f.name}", false, f.length())) }
    }
    return """<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">$body</d:multistatus>"""
}
