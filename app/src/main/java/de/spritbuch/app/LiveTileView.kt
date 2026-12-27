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
 * Durchsichtige Kachel mit einem Feld je Wert: Name, große Zahl mit Einheit, Skala und Wort. Schrift und Skala sind dunkel
 * umrandet, damit sie über hellen wie dunklen Karten lesbar bleiben.
 */
class LiveTileView(ctx: Context) : View(ctx) {
    /** [text] = angezeigte Zahl mit [unit] dahinter, [word] steht unter der Skala; [alarm] färbt das Feld rot. */
    data class Cell(val name: String, val text: String, val unit: String? = null, val scale: Scale? = null, val word: String? = null, val alarm: Boolean = false)

    sealed interface Scale
    /** Farbige Bereiche mit ihrem Anteil und die Stelle des Werts darauf (0–1). */
    data class Zones(val parts: List<Pair<Int, Float>>, val mark: Float?) : Scale
    /** Balken, gefüllt bis [now], mit einem Strich beim Höchstwert [top] (0–1). */
    data class Level(val now: Float, val top: Float) : Scale

    /** Grundlinie und Schriftgröße einer Zeile. */
    private class Line(val y: Float, val size: Float)

    /** Maße eines Felds in dp; [low] ist seine Höhe, wenn in der Reihe kein Wert eine Skala hat. */
    private enum class Field(val width: Float, val high: Float, val low: Float, val title: Line, val number: Line, val unitSize: Float, val bar: Float, val word: Line) {
        WIDE(136f, 118f, 82f, Line(24f, 14f), Line(66f, 40f), 16f, 78f, Line(106f, 14f)),
        NARROW(128f, 84f, 58f, Line(17f, 13f), Line(46f, 30f), 14f, 55f, Line(78f, 13f));

        fun height(row: List<Cell>) = if (row.any { it.scale != null }) high else low
    }

    /** Was gerade zu sehen ist; gezeichnet wird in dp, [unit] = Pixel je dp. */
    private data class Plan(val field: Field, val rows: List<List<Cell>>, val unit: Float) {
        val width = rows.maxOf { it.size } * field.width
        val height = rows.height(field)
        val pixels = (width * unit).toInt() to (height * unit).toInt()
    }

    private var plan = Plan(Field.WIDE, listOf(emptyList()), 1f)

    /** Kreuz zum Schließen anzeigen. */
    var closable = false
        set(v) { field = v; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); strokeJoin = Paint.Join.ROUND }

    /**
     * Neue Werte; ohne Änderung wird nicht neu gezeichnet. Was in der gewünschten Größe [scale] nicht nebeneinander passt,
     * bekommt weitere Reihen, was nicht untereinander passt, wird kleiner.
     */
    fun fill(cells: List<Cell>, layout: LiveLayout, scale: Float) {
        val screen = resources.displayMetrics
        val wanted = screen.density * scale
        val field = if (layout == LiveLayout.COLUMN) Field.NARROW else Field.WIDE
        val columns = when (layout) {
            LiveLayout.ONE_ROW -> cells.size
            LiveLayout.TWO_ROWS -> (cells.size + 1) / 2
            LiveLayout.COLUMN -> 1
        }.coerceAtMost((screen.widthPixels / (field.width * wanted)).toInt()).coerceAtLeast(1)
        val rows = cells.chunked(columns)
        val next = Plan(field, rows, minOf(wanted, screen.heightPixels / rows.height(field)))
        if (next == plan) return
        if (next.pixels != plan.pixels) requestLayout()
        plan = next
        contentDescription = cells.joinToString { listOfNotNull(it.name, it.text, it.unit).joinToString(" ") }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(plan.pixels.first, plan.pixels.second)

    /** Liegt die Stelle auf dem Kreuz? */
    fun onCross(x: Float, y: Float) = closable && x > (plan.width - CROSS) * plan.unit && y < CROSS * plan.unit

    override fun onDraw(c: Canvas) = c.withScale(plan.unit, plan.unit) {
        val field = plan.field
        paint.color = BACKGROUND
        c.drawRoundRect(0f, 0f, plan.width, plan.height, 14f, 14f, paint)
        var top = 0f
        for (row in plan.rows) {
            // Eine unvollständige letzte Reihe steht in der Mitte
            val left = (plan.width - row.size * field.width) / 2
            val height = field.height(row)
            row.forEachIndexed { i, cell -> c.withTranslation(left + i * field.width, top) { draw(c, cell, field, height) } }
            top += height
        }
        if (closable) cross(c, plan.width - 26, 26f)
    }

    private fun cross(c: Canvas, x: Float, y: Float) {
        paint.color = DARK
        c.drawCircle(x, y, 21f, paint)
        paint.color = Color.WHITE
        paint.strokeWidth = 3.5f
        c.drawLine(x - 8, y - 8, x + 8, y + 8, paint)
        c.drawLine(x - 8, y + 8, x + 8, y - 8, paint)
    }

    private fun draw(c: Canvas, cell: Cell, field: Field, height: Float) {
        if (cell.alarm) {
            paint.color = ALARM
            c.drawRoundRect(3f, 3f, field.width - 3, height - 3, 12f, 12f, paint)
        }
        write(c, cell.name, field.width / 2, field.title.y, field.title.size)
        writeNumber(c, cell, field)
        val left = (field.width - BAR) / 2
        when (val scale = cell.scale) {
            is Zones -> {
                var at = left
                for ((color, part) in scale.parts) { bar(c, at, at + part * BAR - 2, field.bar, color); at += part * BAR }
                scale.mark?.let { mark(c, left + it * BAR, field.bar, 5f) }
            }
            is Level -> {
                bar(c, left, left + BAR, field.bar, EMPTY)
                paint.color = LEVEL
                c.drawRect(left, field.bar, left + scale.now * BAR, field.bar + 7, paint)
                if (scale.top > 0) mark(c, left + scale.top * BAR, field.bar, 2.5f)
            }
            null -> {}
        }
        cell.word?.let { write(c, it, field.width / 2, field.word.y, field.word.size) }
    }

    /** Zahl mit kleiner Einheit dahinter, zusammen in der Mitte des Felds; was zu breit ist, wird kleiner. */
    private fun writeNumber(c: Canvas, cell: Cell, field: Field) {
        val number = widthOf(cell.text, field.number.size)
        val unit = cell.unit?.let { widthOf(it, field.unitSize) } ?: 0f
        val whole = number + if (cell.unit == null) 0f else UNIT_GAP + unit
        val fit = minOf(1f, (field.width - 2 * MARGIN) / whole)
        val left = (field.width - whole * fit) / 2
        write(c, cell.text, left + number / 2 * fit, field.number.y, field.number.size * fit)
        cell.unit?.let { write(c, it, left + (whole - unit / 2) * fit, field.number.y, field.unitSize * fit) }
    }

    private fun bar(c: Canvas, from: Float, to: Float, y: Float, color: Int) {
        paint.color = DARK
        c.drawRect(from - 0.5f, y - 0.5f, to + 0.5f, y + 7.5f, paint)
        paint.color = color
        c.drawRect(from, y, to, y + 7, paint)
    }

    private fun mark(c: Canvas, x: Float, y: Float, width: Float) {
        paint.color = DARK
        c.drawRoundRect(x - width / 2 - 1, y - 5, x + width / 2 + 1, y + 12, 3f, 3f, paint)
        paint.color = Color.WHITE
        c.drawRoundRect(x - width / 2, y - 4, x + width / 2, y + 11, 2f, 2f, paint)
    }

    private fun widthOf(s: String, size: Float): Float {
        text.textSize = size
        return text.measureText(s)
    }

    /** Heller Text mit dunklem Rand, [x] ist seine Mitte. */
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
        private fun List<List<Cell>>.height(field: Field) = fold(0f) { sum, row -> sum + field.height(row) }

        /** Länge der Skala in dp. */
        private const val BAR = 104f
        /** Freier Rand neben der Zahl und Abstand zur Einheit. */
        private const val MARGIN = 6f
        private const val UNIT_GAP = 3f
        /** Fläche in der Ecke, die beim Schließen zählt – größer als das gezeichnete Kreuz. */
        private const val CROSS = 64f
        private val BACKGROUND = Color.argb(97, 14, 22, 38)
        private val ALARM = Color.argb(225, 163, 45, 45)
        private val DARK = Color.rgb(14, 22, 38)
        private val EMPTY = Color.rgb(112, 118, 132)
        private val LEVEL = Color.rgb(200, 160, 235)
        val COLD = Color.rgb(133, 183, 235)
        val OK = Color.rgb(93, 202, 165)
        val BAD = Color.rgb(240, 149, 149)
    }
}
