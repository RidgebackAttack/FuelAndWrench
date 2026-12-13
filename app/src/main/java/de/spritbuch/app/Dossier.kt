package de.spritbuch.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

/**
 * Fahrzeugakte als PDF: Steckbrief, Service-Historie mit HU-Ergebnissen, Radsätze mit Laufleistung, Kosten je Jahr
 * und Verbrauch – zum Weitergeben beim Verkauf oder an die Werkstatt. Wird lokal erzeugt und über Android geteilt.
 */
object Dossier {
    private const val W = 595f // A4 in Punkt
    private const val H = 842f
    private const val M = 42f
    private val ink = Color.rgb(28, 32, 40)
    private val muted = Color.rgb(100, 108, 120)
    private val accent = Color.rgb(23, 51, 95)
    private val line = Color.rgb(215, 220, 228)

    suspend fun share(ctx: Context, v: Vehicle) {
        val file = withContext(Dispatchers.IO) { build(ctx, v) }
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, AttachmentStore.uri(ctx, file))
            .putExtra(Intent.EXTRA_SUBJECT, str(R.string.dossier_title) + " – " + v.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Seitenausgabe: PDF auf dem Gerät, Bilder in Tests (Robolectric kann kein PDF erzeugen). */
    interface Pages {
        fun start(n: Int): Canvas
        fun end()
    }

    private class PdfPages(val doc: PdfDocument) : Pages {
        private var page: PdfDocument.Page? = null
        override fun start(n: Int): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(W.toInt(), H.toInt(), n).create()).also { page = it }.canvas
        override fun end() { page?.let { doc.finishPage(it) }; page = null }
    }

    /** Seiten als PNG (Faktor [scale]) – für Handbuch und Tests. */
    class BitmapPages(val dir: File, val prefix: String, val scale: Float = 1.5f) : Pages {
        private var bmp: Bitmap? = null
        private var n = 0
        override fun start(n: Int): Canvas {
            this.n = n
            val b = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888).also { bmp = it }
            return Canvas(b).apply { drawColor(Color.WHITE); scale(scale, scale) }
        }
        override fun end() {
            bmp?.let { b -> File(dir, "$prefix-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            bmp = null
        }
    }

    /** Erzeugt die PDF im Cache und gibt die Datei zurück. */
    suspend fun build(ctx: Context, v: Vehicle): File {
        val doc = PdfDocument()
        render(ctx, v, PdfPages(doc))
        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
        val safe = v.name.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').ifBlank { "fahrzeug" }
        val out = File(dir, "$safe-${str(R.string.dossier_file)}.pdf")
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out
    }

    /** Setzt die Akte auf die Seiten von [pages]. */
    suspend fun render(ctx: Context, v: Vehicle, pages: Pages) {
        val repo = ctx.repo
        val refuels = repo.db.refuels().forVehicle(v.id).filter { !it.deleted }
        val services = repo.db.services().forVehicle(v.id).filter { !it.deleted }.sortedByDescending { it.timestamp }
        val expenses = repo.db.expenses().forVehicle(v.id).filter { !it.deleted }
        val sets = repo.db.tireSets().forVehicle(v.id).filter { !it.deleted }
        val odo = repo.currentOdometer(v.id)

        val w = Writer(pages)
        val du = v.distanceUnit
        val cur = v.currency

        // Kopf mit Foto rechts
        val photo = v.images().firstOrNull()?.let { PhotoStore.file(ctx, v.id, it.version) }?.takeIf { it.exists() }?.let { decode(it, 360) }
        w.title(str(R.string.dossier_title), v.name, listOf(v.plate.takeIf { it.isNotBlank() }, str(R.string.dossier_created, now().date())).filterNotNull().joinToString(" · "), photo)

        // Fahrzeug
        w.heading(str(R.string.dossier_vehicle))
        w.pairs(
            listOfNotNull(
                str(R.string.vehicle_type) to lbl(v.vehicleType),
                str(R.string.drive_type) to lbl(v.driveType),
                str(R.string.dossier_fuel) to lbl(v.defaultFuelType),
                if (odo > 0) str(R.string.dossier_odometer) to odo.dist(du) else null,
                Registration.describe(v)?.let { str(R.string.reg_title) to it },
            ),
        )

        // Steckbrief
        val specs = Specs.of(v)
        if (specs.isNotEmpty()) {
            w.heading(str(R.string.specs))
            // Abschnitte als Unterüberschrift, Linien entfallen im PDF
            var block = mutableListOf<Pair<String, String>>()
            specs.forEach { f ->
                if (f.isSeparator || f.isSub) {
                    if (block.isNotEmpty()) w.pairs(block); block = mutableListOf()
                    if (f.isSection) w.subheading(f.v)
                    if (f.isSub) w.minorheading(f.v)
                }
                else block += Specs.name(f) to f.v
            }
            if (block.isNotEmpty()) w.pairs(block)
        }

        // Verbrauch und Kosten
        val stats = computeStats(refuels, v.batteryCapacity)
        w.heading(str(R.string.dossier_costs))
        val byYear = (refuels.map { it.timestamp } + services.map { it.timestamp } + expenses.map { it.timestamp })
            .map { year(it) }.distinct().sortedDescending()
        if (byYear.isEmpty()) w.text(str(R.string.dossier_none)) else {
            w.row(listOf(str(R.string.dossier_year), str(R.string.legend_fuel), str(R.string.tab_service), str(R.string.legend_other), str(R.string.dossier_sum)), header = true, widths = listOf(1f, 1.2f, 1.2f, 1.2f, 1.2f), right = setOf(1, 2, 3, 4))
            byYear.forEach { y ->
                val f = refuels.filter { year(it.timestamp) == y }.sumOf { it.totalPrice }
                val s = services.filter { year(it.timestamp) == y }.sumOf { it.cost }
                val o = expenses.filter { year(it.timestamp) == y }.sumOf { it.amount }
                w.row(listOf(y.toString(), money(f, cur), money(s, cur), money(o, cur), money(f + s + o, cur)), widths = listOf(1f, 1.2f, 1.2f, 1.2f, 1.2f), right = setOf(1, 2, 3, 4))
            }
            val total = refuels.sumOf { it.totalPrice } + services.sumOf { it.cost } + expenses.sumOf { it.amount }
            w.row(listOf(str(R.string.dossier_sum), "", "", "", money(total, cur)), header = true, widths = listOf(1f, 1.2f, 1.2f, 1.2f, 1.2f), right = setOf(4))
            w.gap(4f)
            w.small(
                listOfNotNull(
                    plural(R.plurals.pl_refuels, refuels.size),
                    stats.avg?.let { "Ø " + Units.consumption(v, v.defaultFuelType, it) },
                ).joinToString(" · "),
            )
        }

        // Service-Historie
        w.heading(str(R.string.dossier_services))
        if (services.isEmpty()) w.text(str(R.string.dossier_none)) else {
            val widths = listOf(1.05f, 1f, 3.4f, 1f)
            w.row(listOf(str(R.string.dossier_date), du, str(R.string.dossier_work), str(R.string.cost)), header = true, widths = widths, right = setOf(1, 3))
            services.forEach { s ->
                val what = buildString {
                    append(s.title.ifBlank { lbl(s.category) })
                    if (s.title.isNotBlank() && !s.title.equals(lbl(s.category), ignoreCase = true)) append(" (").append(lbl(s.category)).append(")")
                    if (s.huResult.isNotBlank()) append(" – ").append(lbl(s.huResult))
                    if (s.workshop.isNotBlank()) append(" · ").append(s.workshop)
                    if (s.note.isNotBlank()) append("\n").append(s.note.trim())
                }
                w.row(listOf(s.timestamp.date(), if (s.odometer > 0) s.odometer.dist(du) else "–", what, if (s.cost > 0) money(s.cost, cur) else ""), widths = widths, right = setOf(1, 3))
            }
        }

        // Radsätze
        if (sets.isNotEmpty()) {
            val tireHistory = services.filter { it.category == "Reifen" }
            val odoNow = maxOf(odo, services.maxOfOrNull { it.odometer } ?: 0)
            w.heading(str(R.string.tire_sets))
            sets.forEach { set ->
                val m = TireMileage.compute(set.id, tireHistory, odoNow)
                val tread = lastTreadOf(set, tireHistory)
                val sum = tireSummary(v, set, tread, m)
                // Je Achse: Zusatz, Alter, Laufleistung, Profil mit Herkunft – bei gleichen Achsen nur eine Zeile
                fun axleLine(r: AxleRow, all: Boolean) = listOfNotNull(
                    r.age?.let { str(R.string.tire_age_years, it.fmt(1)) },
                    r.km,
                    (if (all) tread?.values?.values?.joinToString(" / ") { it.fmt(1) }?.let { "$it mm" } else r.tread?.replace(" · ", " / "))
                        ?.let { str(R.string.col_tread) + " " + it + (r.source?.let { s -> " (" + s.text() + ")" } ?: "") },
                ).joinToString(" · ")
                val axleLines = if (sum.differs) sum.rows.map { r ->
                    (r.label + (r.sub.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") + ": " + axleLine(r, false)).trimEnd(' ', ':')
                } else listOf(axleLine(sum.rows.first(), true)).filter { it.isNotBlank() }
                val lines = listOfNotNull(
                    sum.title.takeIf { it.isNotBlank() },
                    listOf(set.dotFront, set.dotRear).filter { it.isNotBlank() }.distinct().takeIf { it.isNotEmpty() }?.let { "DOT " + it.joinToString(" / ") },
                ) + axleLines + listOfNotNull(
                    TireMileage.limitMm(set.season, v.vehicleType == "Motorrad").let { lim ->
                        m.remainingKm(null, lim)?.let { km ->
                            str(R.string.tire_remaining, lim.fmt(0) + " mm",
                                if (km <= 0) str(R.string.tire_limit_reached) else str(R.string.tire_remaining_approx, ((km + 250) / 500 * 500).coerceAtLeast(500).dist(du)))
                        }
                    },
                )
                w.keep(lines.size * 13f + 34f) // Radsatz nicht über zwei Seiten verteilen
                w.subheading(lbl(set.season).ifBlank { str(R.string.tire_set) })
                lines.forEach { w.small(it) }
                w.gap(4f)
            }
        }

        w.finish()
    }

    private fun year(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)
    private fun money(x: Double, cur: String) = x.fmt(2) + " " + cur

    private fun decode(f: File, maxPx: Int): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }.getOrNull()

    /** Kleiner Seitensetzer: schreibt von oben nach unten und beginnt bei Bedarf eine neue Seite. */
    private class Writer(val pages: Pages) {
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
            c.drawText("Fuel & Wrench", M, H - 24f, p)
            val t = str(R.string.dossier_page, pageNo)
            c.drawText(t, W - M - p.measureText(t), H - 24f, p)
        }

        private fun need(h: Float) { if (y + h > H - 48f) newPage() }

        fun finish() { if (open) { footer(); pages.end() }; open = false }

        fun gap(h: Float) { y += h }

        /** Beginnt eine neue Seite, wenn der folgende Block nicht mehr ganz passt. */
        fun keep(h: Float) = need(h)

        fun title(t: String, name: String, sub: String, photo: Bitmap?) {
            val tw = if (photo != null) W - 2 * M - 170f else W - 2 * M
            c.drawText(t.uppercase(), M, y + 10f, paint(9f, muted, true))
            var yy = y + 34f
            wrap(name, paint(22f, accent, true), tw).forEach { c.drawText(it, M, yy, paint(22f, accent, true)); yy += 26f }
            c.drawText(sub, M, yy, smallP)
            yy += 8f
            if (photo != null) {
                val h = 160f * photo.height / photo.width
                val r = RectF(W - M - 160f, y, W - M, y + h.coerceAtMost(120f))
                c.save(); c.clipRect(r)
                val scale = maxOf(r.width() / photo.width, r.height() / photo.height)
                val dw = photo.width * scale; val dh = photo.height * scale
                c.drawBitmap(photo, null, RectF(r.centerX() - dw / 2, r.centerY() - dh / 2, r.centerX() + dw / 2, r.centerY() + dh / 2), Paint(Paint.FILTER_BITMAP_FLAG))
                c.restore()
                yy = maxOf(yy, r.bottom)
            }
            y = yy + 10f
            c.drawLine(M, y, W - M, y, Paint().apply { color = accent; strokeWidth = 1.5f })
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

        fun text(t: String) = lines(t, body, W - 2 * M)
        fun small(t: String) = lines(t, smallP, W - 2 * M)

        private fun lines(t: String, p: Paint, width: Float) {
            wrap(t, p, width).forEach { need(14f); y += 13f; c.drawText(it, M, y, p) }
        }

        /** Zweispaltig: Bezeichnung links, Wert rechts daneben. */
        fun pairs(items: List<Pair<String, String>>) {
            val lw = 150f
            items.forEach { (k, v) ->
                val vl = wrap(v, body, W - 2 * M - lw)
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
            val cw = widths.map { it / total * (W - 2 * M) }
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
            c.drawLine(M, y - 2f, W - M, y - 2f, Paint().apply { color = line; strokeWidth = if (header) 1f else 0.5f })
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
}
