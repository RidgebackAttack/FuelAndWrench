package de.spritbuch.app

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Datensicherung als ZIP: `backup.json` mit allen Daten samt Löschvermerken, dazu Fotos, Belege und Strecken in ihren Ordnern. */
object BackupZip {
    private const val DATA = "backup.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** [extra]: weitere Dateien (CSV-Tabellen); [file]: Ort einer Datei. Liefert die Zahl der mitgesicherten Dateien. */
    fun write(out: OutputStream, data: SyncData, extra: Map<String, String> = emptyMap(), file: (dir: String, name: String) -> File): Int {
        var files = 0
        val zip = ZipOutputStream(out)
        fun entry(name: String, write: () -> Unit) { zip.putNextEntry(ZipEntry(name)); write(); zip.closeEntry() }
        entry(DATA) { zip.write(json.encodeToString(data).toByteArray()) }
        for ((dir, names) in SyncFiles.referenced(data)) for (n in names) {
            val f = file(dir, n).takeIf { it.isFile } ?: continue
            entry("$dir/$n") { f.inputStream().use { it.copyTo(zip) } }
            files++
        }
        extra.forEach { (name, text) -> entry(name) { zip.write(text.toByteArray()) } }
        zip.finish()
        zip.flush()
        return files
    }

    /** Liest eine Sicherung; [file] bekommt jede Datei mit Ordner und geprüftem Namen. null = keine Sicherung der App. */
    fun read(input: InputStream, file: (dir: String, name: String, content: InputStream) -> Unit): SyncData? {
        var data: SyncData? = null
        val zip = ZipInputStream(input.buffered())
        while (true) {
            val e = zip.nextEntry ?: break
            if (e.isDirectory) continue
            if (e.name == DATA) { data = json.decodeFromString<SyncData>(zip.readBytes().decodeToString()); continue }
            // Nur bekannte Ordner und flache, harmlose Namen (kein „../“)
            val dir = e.name.substringBefore('/')
            val name = e.name.substringAfter('/')
            if (dir in DIRS && SafeName.ok(name)) file(dir, name, zip)
        }
        return data
    }

    private val DIRS = setOf(SyncFiles.PHOTOS, SyncFiles.ATTACHMENTS, SyncFiles.ROUTES)
}
