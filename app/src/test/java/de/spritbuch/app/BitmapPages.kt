package de.spritbuch.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.core.graphics.createBitmap
import java.io.File

/** Seiten der Fahrzeugakte als PNG (Faktor [scale]) für Handbuch und Tests: Robolectric kann kein PDF erzeugen. */
class BitmapPages(private val dir: File, private val prefix: String, private val scale: Float = 1.5f) : Dossier.Pages {
    private var bmp: Bitmap? = null
    private var n = 0

    override fun start(n: Int): Canvas {
        this.n = n
        val b = createBitmap((PAGE_WIDTH * scale).toInt(), (PAGE_HEIGHT * scale).toInt()).also { bmp = it }
        return Canvas(b).apply { drawColor(Color.WHITE); scale(scale, scale) }
    }

    override fun end() {
        bmp?.let { b -> File(dir, "$prefix-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        bmp = null
    }
}
