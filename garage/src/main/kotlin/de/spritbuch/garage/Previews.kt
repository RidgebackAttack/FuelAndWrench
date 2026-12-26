package de.spritbuch.garage

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import org.apache.pdfbox.Loader
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.slf4j.LoggerFactory

/** Kleines Bild der ersten Seite eines PDF-Belegs; einmal erzeugt und dann neben den Dateien des Kontos aufgehoben. */
class Previews(private val files: FileStore) {
    private val log = LoggerFactory.getLogger(Previews::class.java)

    /** null, wenn es die Datei nicht gibt oder sie sich nicht darstellen lässt (kein PDF, Passwort, beschädigt). */
    fun of(userId: String, name: String): File? {
        val source = files.file(userId, ATTACHMENTS, name)
        if (!source.isFile || !name.endsWith(".pdf", ignoreCase = true)) return null
        val preview = files.preview(userId, name)
        // Nacheinander: Große Scans brauchen viel Speicher
        synchronized(this) {
            if (preview.isFile && preview.lastModified() >= source.lastModified()) return preview
            val image = try {
                render(source)
            } catch (e: Exception) {
                log.warn("Keine Vorschau für {}: {}", name, e.toString())
                null
            } ?: return null
            files.writePreview(userId, name, ByteArrayOutputStream().also { ImageIO.write(image, "jpg", it) }.toByteArray())
            return preview
        }
    }

    private fun render(f: File): BufferedImage? = Loader.loadPDF(f).use { doc ->
        if (doc.numberOfPages == 0) return null
        val box = doc.getPage(0).cropBox
        val image = PDFRenderer(doc).apply { isSubsamplingAllowed = true }.renderImage(0, SIZE / maxOf(box.width, box.height), ImageType.RGB)
        // Bildformate, die Java nicht kennt, ergeben ein leeres Blatt – dann lieber gar keine Vorschau
        image.takeUnless(::blank)
    }

    private fun blank(i: BufferedImage): Boolean {
        val first = i.getRGB(0, 0)
        return i.getRGB(0, 0, i.width, i.height, null, 0, i.width).all { it == first }
    }

    private companion object {
        const val ATTACHMENTS = "attachments"
        /** Längere Seite in Pixeln (scharf auch auf Bildschirmen mit doppelter Auflösung). */
        const val SIZE = 560f
    }
}
