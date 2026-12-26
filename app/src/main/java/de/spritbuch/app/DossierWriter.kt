package de.spritbuch.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.withClip

/** A4 in Punkt. */
internal const val PAGE_WIDTH = 595f
internal const val PAGE_HEIGHT = 842f
/** Seitenrand. */
private const val M = 42f
private val ink = Color.rgb(28, 32, 40)
private val muted = Color.rgb(100, 108, 120)
private val accent = Color.rgb(23, 51, 95)
private val line = Color.rgb(215, 220, 228)

/** Kleiner Seitensetzer: schreibt von oben nach unten und beginnt bei Bedarf eine neue Seite. */
class DossierWriter(private val pages: Dossier.Pages) {
    private var pageNo = 0
    private var open = false
    private lateinit var c: Canvas
    private var y = 0f
    private val body = paint(10f, ink)
    private val bold = paint(10f, ink, true)
    private val smallP = paint(9f, muted)
    private val smallBold = paint(9f, ink, true)

    init { newPage() }

    private fun paint(size: Float, color: Int, b: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (b) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun newPage() {
        if (open) { footer(); pages.end() }
        pageNo++
        c = pages.start(pageNo)
        open = true
        y = M
    }

    private fun footer() {
        val p = paint(8f, muted)
        c.drawText("Fuel & Wrench", M, PAGE_HEIGHT - 24f, p)
        val t = str(R.string.dossier_page, pageNo)
        c.drawText(t, PAGE_WIDTH - M - p.measureText(t), PAGE_HEIGHT - 24f, p)
    }

    private fun need(h: Float) { if (y + h > PAGE_HEIGHT - 48f) newPage() }

    fun finish() { if (open) { footer(); pages.end() }; open = false }

    fun gap(h: Float) { y += h }

    /** Beginnt eine neue Seite, wenn der folgende Block nicht mehr ganz passt. */
    fun keep(h: Float) = need(h)

    fun title(t: String, name: String, sub: String, photo: Bitmap?) {
        val tw = if (photo != null) PAGE_WIDTH - 2 * M - 170f else PAGE_WIDTH - 2 * M
        c.drawText(t.uppercase(), M, y + 10f, paint(9f, muted, true))
        var yy = y + 34f
        wrap(name, paint(22f, accent, true), tw).forEach { c.drawText(it, M, yy, paint(22f, accent, true)); yy += 26f }
        c.drawText(sub, M, yy, smallP)
        yy += 8f
        if (photo != null) {
            val h = 160f * photo.height / photo.width
            val r = RectF(PAGE_WIDTH - M - 160f, y, PAGE_WIDTH - M, y + h.coerceAtMost(120f))
            val scale = maxOf(r.width() / photo.width, r.height() / photo.height)
            val dw = photo.width * scale; val dh = photo.height * scale
            c.withClip(r) {
                drawBitmap(photo, null, RectF(r.centerX() - dw / 2, r.centerY() - dh / 2, r.centerX() + dw / 2, r.centerY() + dh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            yy = maxOf(yy, r.bottom)
        }
        y = yy + 10f
        c.drawLine(M, y, PAGE_WIDTH - M, y, Paint().apply { color = accent; strokeWidth = 1.5f })
        y += 6f
    }

    fun heading(t: String) {
        need(130f) // Überschrift nie allein am Seitenende: Platz für sie und den ersten Block
        y += 18f
        c.drawText(t, M, y, paint(13f, accent, true))
        y += 8f
    }

    fun subheading(t: String) {
        need(30f)
        y += 12f
        c.drawText(t, M, y, bold)
        y += 4f
    }

    /** Zwischenüberschrift eines Unterbündels: eingerückt, kleiner als [subheading]. */
    fun minorheading(t: String) {
        need(24f)
        y += 6f
        c.drawText(t, M + 10f, y, smallBold)
        y += 2f
    }

    fun text(t: String) = lines(t, body, PAGE_WIDTH - 2 * M)
    fun small(t: String) = lines(t, smallP, PAGE_WIDTH - 2 * M)

    private fun lines(t: String, p: Paint, width: Float) {
        wrap(t, p, width).forEach { need(14f); y += 13f; c.drawText(it, M, y, p) }
    }

    /** Zweispaltig: Bezeichnung links, Wert rechts daneben. */
    fun pairs(items: List<Pair<String, String>>) {
        val lw = 150f
        items.forEach { (k, v) ->
            val vl = wrap(v, body, PAGE_WIDTH - 2 * M - lw)
            need(13f * vl.size + 3f)
            y += 13f
            c.drawText(k, M, y, smallP)
            vl.forEachIndexed { i, s -> c.drawText(s, M + lw, y + i * 13f, body) }
            y += 13f * (vl.size - 1) + 3f
        }
    }

    /** Tabellenzeile mit relativen Spaltenbreiten; lange Zellen brechen um. */
    fun row(cells: List<String>, header: Boolean = false, widths: List<Float>, right: Set<Int> = emptySet()) {
        val total = widths.sum()
        val cw = widths.map { it / total * (PAGE_WIDTH - 2 * M) }
        val p = if (header) bold else body
        val wrapped = cells.mapIndexed { i, s -> s.split("\n").flatMapIndexed { j, part -> wrap(part, if (j > 0) smallP else p, cw[i] - 8f).map { it to (j > 0) } } }
        val h = (wrapped.maxOf { it.size }.coerceAtLeast(1)) * 13f + 6f
        need(h)
        var x = M
        wrapped.forEachIndexed { i, ls ->
            ls.forEachIndexed { j, (s, note) ->
                val pp = if (note) smallP else p
                val tx = if (i in right) x + cw[i] - 4f - pp.measureText(s) else x
                c.drawText(s, tx, y + 13f + j * 13f, pp)
            }
            x += cw[i]
        }
        y += h
        c.drawLine(M, y - 2f, PAGE_WIDTH - M, y - 2f, Paint().apply { color = line; strokeWidth = if (header) 1f else 0.5f })
    }

    private fun wrap(t: String, p: Paint, width: Float): List<String> {
        if (t.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        t.split("\n").forEach { para ->
            var rest = para
            while (rest.isNotEmpty()) {
                var n = p.breakText(rest, true, width, null)
                if (n < rest.length) rest.lastIndexOf(' ', n).takeIf { it > 0 }?.let { n = it }
                out += rest.substring(0, n).trimEnd()
                rest = rest.substring(n).trimStart()
            }
            if (para.isEmpty()) out += ""
        }
        return out
    }
}
