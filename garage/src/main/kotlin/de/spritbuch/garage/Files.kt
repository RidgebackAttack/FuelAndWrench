package de.spritbuch.garage

import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Fotos, Belege und Strecken je Konto im Datenordner: `<dataDir>/files/<Konto>/<Ordner>/<Name>`.
 * Gleiche Ordner und Namen wie im Nextcloud-Ordner der App.
 */
class FileStore(private val dataDir: File) {
    private val root = File(dataDir, "files")

    /** Nächtliche Sicherungen des Kontos ([Backups]). */
    fun backupDir(userId: String): File = File(File(dataDir, "backups"), userId.also { require(okName(it)) { "Ungültiges Konto" } })

    /** Ordner, die die App benutzt (Fotos, Belege, Strecken). */
    fun file(userId: String, dir: String, name: String): File {
        require(dir in DIRS) { "Unbekannter Ordner" }
        require(okName(name)) { "Ungültiger Dateiname" }
        require(okName(userId)) { "Ungültiges Konto" }
        return File(File(File(root, userId), dir), name)
    }

    fun list(userId: String, dir: String): List<File> =
        file(userId, dir, "x").parentFile.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }.orEmpty()

    fun write(userId: String, dir: String, name: String, data: ByteArray) = write(file(userId, dir, name), data)

    /** Vorschaubild zu einem Beleg; der Ordner gehört nicht zu [DIRS] und geht deshalb an kein Gerät. */
    fun preview(userId: String, name: String): File = File(File(file(userId, "attachments", name).parentFile.parentFile, "previews"), "$name.jpg")

    /** Profilbild des Kontos; liegt außerhalb von [DIRS] und geht deshalb an kein Gerät. */
    private fun avatar(userId: String) = File(file(userId, "photos", "x").parentFile.parentFile, "profile.jpg")
    fun avatarFile(userId: String): File? = avatar(userId).takeIf { it.isFile }
    /** Zeitpunkt der letzten Änderung (macht die Adresse des Bildes eindeutig); null = kein Bild. */
    fun avatarVersion(userId: String): Long? = avatarFile(userId)?.lastModified()
    fun writeAvatar(userId: String, data: ByteArray) = write(avatar(userId), data)
    fun deleteAvatar(userId: String) { avatar(userId).delete() }

    fun writePreview(userId: String, name: String, data: ByteArray) {
        val f = preview(userId, name)
        write(f, data)
        // Bilder zu inzwischen gelöschten Belegen gleich mit entfernen
        f.parentFile.listFiles()?.filter { !file(userId, "attachments", it.name.removeSuffix(".jpg").trimStart('.')).isFile }?.forEach { it.delete() }
    }

    private fun write(f: File, data: ByteArray) {
        f.parentFile.mkdirs()
        if (!f.parentFile.canWrite()) throw IOException(NOT_WRITABLE)
        // Erst vollständig schreiben, dann umbenennen: nie eine halbe Datei
        // (eigener Name je Versuch, falls dieselbe Datei gerade zweimal ankommt)
        val tmp = File(f.parentFile, ".${f.name}.${UUID.randomUUID()}.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(f)) {
            f.delete()
            check(tmp.renameTo(f)) { "Datei konnte nicht gespeichert werden" }
        }
    }

    /** Darf Garage in den Datenordner schreiben? (Beim Start geprüft, damit es nicht erst beim ersten Foto auffällt.) */
    fun writable(): Boolean = (root.isDirectory || root.mkdirs()) && root.canWrite()

    /** Alles zu einem gelöschten Konto entfernen, auch die Sicherungen. */
    fun deleteAll(userId: String) = listOf(File(root, userId), backupDir(userId)).forEach { it.deleteRecursively() }

    companion object {
        val DIRS = listOf("photos", "attachments", "routes")
        const val NOT_WRITABLE = "Garage darf nicht in den Datenordner schreiben – er muss dem Benutzer 1000 gehören (chown -R 1000:1000 data)."

        /** Wie SafeName.ok in der App: Buchstaben, Ziffern, Punkt, Unterstrich, Bindestrich; nicht mit Punkt beginnend. */
        fun okName(n: String) = n.isNotEmpty() && n.length <= 200 && !n.startsWith(".") &&
            n.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' }

        fun contentType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "pdf" -> "application/pdf"
            "poly", "ptime", "pspeed" -> "text/plain"
            else -> "application/octet-stream"
        }
    }
}
