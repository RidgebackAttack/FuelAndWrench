package de.spritbuch.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation

/** Grenzen einer Temperatur in °C: betriebswarm ab [warm], zu heiß ab [hot]. */
data class TempLimits(val warm: Int, val hot: Int) {
    enum class Zone { COLD, WARM, HOT }

    fun zone(t: Int) = if (t >= hot) Zone.HOT else if (t >= warm) Zone.WARM else Zone.COLD

    /** Stelle auf der Farbskala, 0–1; jede Zone füllt ihren Teil ([PARTS]). */
    fun position(t: Int): Float {
        val (cold, ok, hotPart) = PARTS
        fun part(from: Int, width: Int) = ((t - from).toFloat() / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        return when (zone(t)) {
            Zone.COLD -> part(warm - 50, 50) * cold
            Zone.WARM -> cold + part(warm, hot - warm) * ok
            Zone.HOT -> cold + ok + part(hot, 20) * hotPart
        }
    }

    companion object {
        val PARTS = Triple(0.3f, 0.5f, 0.2f)
        val COOLANT = TempLimits(70, 110)
        val OIL = TempLimits(80, 130)
    }
}

/**
 * Durchsichtige Kachel mit einem Feld je Wert: Name, große Zahl, Skala und Wort oder Einheit. Schrift und Skala sind dunkel
 * umrandet, damit sie über hellen wie dunklen Karten lesbar bleiben.
 */
class LiveTileView(ctx: Context) : View(ctx) {
    /** [text] = angezeigte Zahl, [word] steht unter der Skala oder, ohne Skala, als Einheit unter der Zahl; [alarm] färbt das Feld rot. */
    class Cell(val name: String, val text: String, val word: String? = null, val scale: Scale? = null, val alarm: Boolean = false)

    sealed interface Scale
    /** Farbige Bereiche mit ihrem Anteil und die Stelle des Werts darauf (0–1). */
    class Zones(val parts: List<Pair<Int, Float>>, val mark: Float?) : Scale
    /** Balken, gefüllt bis [now], mit einem Strich beim Höchstwert [top] (0–1). */
    class Level(val now: Float, val top: Float) : Scale

    private var cells: List<Cell> = emptyList()
    private var columns = 1
    private val rows get() = (cells.size + columns - 1) / columns
    /** Pixel je Einheit der Zeichnung. */
    private var unit = 1f

    /** Kreuz zum Schließen anzeigen. */
    var closable = false
        set(v) { field = v; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); strokeJoin = Paint.Join.ROUND }

    /** [rows]: gewünschte Reihen; passt eine nicht auf den Bildschirm, werden es mehr. */
    fun fill(cells: List<Cell>, rows: Int, scale: Float) {
        val screen = resources.displayMetrics
        this.cells = cells
        unit = screen.density * scale
        columns = ((cells.size + rows - 1) / rows).coerceAtMost((screen.widthPixels / (CELL * unit)).toInt()).coerceAtLeast(1)
        contentDescription = cells.joinToString { "${it.name} ${it.text}" }
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension((columns * CELL * unit).toInt(), (rows * ROW * unit).toInt())

    /** Liegt die Stelle auf dem Kreuz? */
    fun onCross(x: Float, y: Float) = closable && x > (columns * CELL - CROSS) * unit && y < CROSS * unit

    override fun onDraw(c: Canvas) = c.withScale(unit, unit) {
        fill.color = Color.argb(97, 14, 22, 38)
        c.drawRoundRect(0f, 0f, columns * CELL, rows * ROW, 14f, 14f, fill)
        cells.chunked(columns).forEachIndexed { r, row ->
            // Eine unvollständige letzte Reihe steht in der Mitte
            val left = (columns - row.size) * CELL / 2
            row.forEachIndexed { i, cell -> draw(c, cell, left + i * CELL, r * ROW) }
        }
        if (closable) {
            fill.color = DARK
            val x = columns * CELL - 26
            c.drawCircle(x, 26f, 21f, fill)
            fill.color = Color.WHITE
            fill.strokeWidth = 3.5f
            c.drawLine(x - 8, 18f, x + 8, 34f, fill)
            c.drawLine(x - 8, 34f, x + 8, 18f, fill)
        }
    }

    private fun draw(c: Canvas, cell: Cell, left: Float, top: Float) = c.withTranslation(left, top) {
        if (cell.alarm) {
            fill.color = Color.argb(225, 163, 45, 45)
            c.drawRoundRect(3f, 3f, CELL - 3, ROW - 3, 12f, 12f, fill)
        }
        write(c, cell.name, 24f, 14f)
        write(c, cell.text, 66f, 40f)
        when (val scale = cell.scale) {
            is Zones -> {
                var at = BAR_LEFT
                for ((color, part) in scale.parts) { bar(c, at, at + part * BAR - 2, color); at += part * BAR }
                scale.mark?.let { mark(c, BAR_LEFT + it * BAR, 5f) }
            }
            is Level -> {
                bar(c, BAR_LEFT, BAR_LEFT + BAR, EMPTY)
                fill.color = LEVEL
                c.drawRect(BAR_LEFT, 78f, BAR_LEFT + scale.now * BAR, 85f, fill)
                if (scale.top > 0) mark(c, BAR_LEFT + scale.top * BAR, 2.5f)
            }
            null -> {}
        }
        cell.word?.let { write(c, it, if (cell.scale == null) 90f else 106f, 14f) }
    }

    private fun bar(c: Canvas, from: Float, to: Float, color: Int) {
        fill.color = DARK
        c.drawRect(from - 0.5f, 77.5f, to + 0.5f, 85.5f, fill)
        fill.color = color
        c.drawRect(from, 78f, to, 85f, fill)
    }

    private fun mark(c: Canvas, x: Float, width: Float) {
        fill.color = DARK
        c.drawRoundRect(x - width / 2 - 1, 73f, x + width / 2 + 1, 90f, 3f, 3f, fill)
        fill.color = Color.WHITE
        c.drawRoundRect(x - width / 2, 74f, x + width / 2, 89f, 2f, 2f, fill)
    }

    private fun write(c: Canvas, s: String, y: Float, size: Float) {
        text.textSize = size
        text.style = Paint.Style.STROKE
        text.strokeWidth = 3f
        text.color = DARK
        c.drawText(s, CELL / 2, y, text)
        text.style = Paint.Style.FILL
        text.color = Color.WHITE
        c.drawText(s, CELL / 2, y, text)
    }

    companion object {
        /** Größe eines Felds in dp. */
        const val CELL = 136f
        const val ROW = 118f
        private const val BAR = 104f
        private const val BAR_LEFT = (CELL - BAR) / 2
        /** Fläche in der Ecke, die beim Schließen zählt – größer als das gezeichnete Kreuz. */
        private const val CROSS = 64f
        private val DARK = Color.rgb(14, 22, 38)
        private val EMPTY = Color.rgb(112, 118, 132)
        private val LEVEL = Color.rgb(200, 160, 235)
        val COLD = Color.rgb(133, 183, 235)
        val OK = Color.rgb(93, 202, 165)
        val BAD = Color.rgb(240, 149, 149)
    }
}
