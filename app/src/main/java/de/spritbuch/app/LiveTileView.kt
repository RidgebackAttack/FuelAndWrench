package de.spritbuch.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View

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
 * Durchsichtige Kachel mit zwei Werten nebeneinander: Name, große Zahl und bei Temperaturen Farbskala und Wort. Schrift und
 * Skala sind dunkel umrandet, damit sie über hellen wie dunklen Karten lesbar bleiben.
 */
@SuppressLint("ViewConstructor")
class LiveTileView(ctx: Context, scale: Float) : View(ctx) {
    /** [t] und [limits] nur bei Temperaturen; [text] = angezeigte Zahl. */
    class Cell(val name: String, val text: String, val t: Int? = null, val limits: TempLimits? = null)

    var cells: List<Cell> = emptyList()
        set(v) {
            field = v
            contentDescription = v.joinToString { "${it.name} ${it.text}" }
            invalidate()
        }
    /** Kreuz zum Schließen anzeigen. */
    var closable = false
        set(v) { field = v; invalidate() }

    private val unit = ctx.resources.displayMetrics.density * scale
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); strokeJoin = Paint.Join.ROUND }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension((WIDTH * unit).toInt(), (HEIGHT * unit).toInt())

    /** Liegt die Stelle auf dem Kreuz? */
    fun onCross(x: Float, y: Float) = closable && x > (WIDTH - CROSS) * unit && y < CROSS * unit

    override fun onDraw(c: Canvas) {
        c.save()
        c.scale(unit, unit)
        fill.color = Color.argb(97, 14, 22, 38)
        c.drawRoundRect(0f, 0f, WIDTH, HEIGHT, 14f, 14f, fill)
        val w = WIDTH / cells.size.coerceAtLeast(1)
        cells.forEachIndexed { i, cell -> draw(c, cell, i * w, w) }
        if (closable) {
            fill.color = DARK
            val x = WIDTH - 26
            c.drawCircle(x, 26f, 21f, fill)
            fill.color = Color.WHITE
            fill.strokeWidth = 3.5f
            c.drawLine(x - 8, 18f, x + 8, 34f, fill)
            c.drawLine(x - 8, 34f, x + 8, 18f, fill)
        }
        c.restore()
    }

    private fun draw(c: Canvas, cell: Cell, left: Float, width: Float) {
        val x = left + width / 2
        val zone = cell.t?.let { cell.limits?.zone(it) }
        if (zone == TempLimits.Zone.HOT) {
            fill.color = Color.argb(225, 163, 45, 45)
            c.drawRoundRect(left + 3, 3f, left + width - 3, HEIGHT - 3, 12f, 12f, fill)
        }
        write(c, cell.name, x, 24f, 14f)
        write(c, cell.text, x, 66f, 40f)
        if (cell.limits == null) return
        val from = x - BAR / 2
        var at = from
        for ((color, part) in listOf(COLD to TempLimits.PARTS.first, OK to TempLimits.PARTS.second, HOT to TempLimits.PARTS.third)) {
            fill.color = DARK
            c.drawRect(at - 0.5f, 77.5f, at + part * BAR - 1.5f, 85.5f, fill)
            fill.color = color
            c.drawRect(at, 78f, at + part * BAR - 2, 85f, fill)
            at += part * BAR
        }
        if (cell.t == null || zone == null) return
        val mark = from + cell.limits.position(cell.t) * BAR
        fill.color = DARK
        c.drawRoundRect(mark - 3.5f, 73f, mark + 3.5f, 90f, 3f, 3f, fill)
        fill.color = Color.WHITE
        c.drawRoundRect(mark - 2.5f, 74f, mark + 2.5f, 89f, 2f, 2f, fill)
        val word = when (zone) {
            TempLimits.Zone.COLD -> R.string.live_cold
            TempLimits.Zone.WARM -> R.string.live_warm
            TempLimits.Zone.HOT -> R.string.live_hot
        }
        write(c, context.getString(word), x, 106f, 14f)
    }

    private fun write(c: Canvas, s: String, x: Float, y: Float, size: Float) {
        text.textSize = size
        text.style = Paint.Style.STROKE
        text.strokeWidth = 3f
        text.color = DARK
        c.drawText(s, x, y, text)
        text.style = Paint.Style.FILL
        text.color = Color.WHITE
        c.drawText(s, x, y, text)
    }

    companion object {
        /** Grundgröße in dp. */
        const val WIDTH = 272f
        const val HEIGHT = 118f
        private const val BAR = 104f
        /** Fläche in der Ecke, die beim Schließen zählt – größer als das gezeichnete Kreuz. */
        private const val CROSS = 64f
        private val DARK = Color.rgb(14, 22, 38)
        private val COLD = Color.rgb(133, 183, 235)
        private val OK = Color.rgb(93, 202, 165)
        private val HOT = Color.rgb(240, 149, 149)
    }
}
