package de.spritbuch.garage.export

import java.io.File
import java.util.Locale
import javax.imageio.ImageIO

/** Fahrzeugfoto (JPEG, wie es die App ablegt) mit seinem Seitenverhältnis. */
class Photo private constructor(val jpeg: ByteArray, private val ratio: Double) {
    /** Breite in cm zu einer Höhe in cm. */
    fun width(height: Double): String = "%.2f".format(Locale.ROOT, height * ratio)

    companion object {
        /** null, wenn es kein Foto gibt oder die Datei kein lesbares JPEG ist. */
        fun load(f: File?): Photo? = runCatching {
            if (f == null || !f.isFile) return null
            ImageIO.createImageInputStream(f).use { input ->
                val reader = ImageIO.getImageReaders(input).next()
                if (!reader.formatName.equals("jpeg", ignoreCase = true)) return null
                reader.input = input
                Photo(f.readBytes(), reader.getWidth(0).toDouble() / reader.getHeight(0)).also { reader.dispose() }
            }
        }.getOrNull()
    }
}
