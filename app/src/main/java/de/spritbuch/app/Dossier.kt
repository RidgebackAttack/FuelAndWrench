package de.spritbuch.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import androidx.core.graphics.createBitmap
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Fahrzeugakte als PDF: Steckbrief, Service-Historie mit HU-Ergebnissen, Radsätze mit Laufleistung, Kosten je Jahr
 * und Verbrauch – zum Weitergeben beim Verkauf oder an die Werkstatt. Wird lokal erzeugt und über Android geteilt.
 */
object Dossier {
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
        override fun start(n: Int): Canvas = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH.toInt(), PAGE_HEIGHT.toInt(), n).create()).also { page = it }.canvas
        override fun end() { page?.let { doc.finishPage(it) }; page = null }
    }

    /** Seiten als PNG (Faktor [scale]) – für Handbuch und Tests. */
    class BitmapPages(val dir: File, val prefix: String, val scale: Float = 1.5f) : Pages {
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

    /** Erzeugt die PDF im Cache und gibt die Datei zurück. */
    suspend fun build(ctx: Context, v: Vehicle): File {
        val doc = PdfDocument()
        render(ctx, v, PdfPages(doc))
        val dir = File(ctx.cacheDir, "export").apply { mkdirs() }
        val safe = SafeName.forFile(v.name)
        val out = File(dir, "$safe-${str(R.string.dossier_file)}.pdf")
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out
    }

    /** Setzt die Akte auf die Seiten von [pages]. */
    suspend fun render(ctx: Context, v: Vehicle, pages: Pages) {
        val db = ctx.repo.db
        val writer = DossierWriter(pages)
        val photo = v.images().firstOrNull()?.let { PhotoStore.file(ctx, v.id, it.version) }?.takeIf { it.exists() }?.let { decode(it, 360) }
        writer.title(str(R.string.dossier_title), v.name, listOf(v.plate, str(R.string.dossier_created, now().date())).filter { it.isNotBlank() }.joinToString(" · "), photo)
        Chapters(
            writer, v, ctx.repo.currentOdometer(v.id),
            refuels = db.refuels().forVehicle(v.id).filter { !it.deleted },
            services = db.services().forVehicle(v.id).filter { !it.deleted }.sortedByDescending { it.timestamp },
            expenses = db.expenses().forVehicle(v.id).filter { !it.deleted },
            tireSets = db.tireSets().forVehicle(v.id).filter { !it.deleted },
        ).run { vehicle(); specs(); costs(); services(); tires() }
        writer.finish()
    }

    private fun decode(f: File, maxPx: Int): Bitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= maxPx && o.outHeight / (s * 2) >= maxPx) s *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
    }.getOrNull()

    /** Die Abschnitte der Akte. */
    private class Chapters(
        private val w: DossierWriter, private val v: Vehicle, private val odometer: Int,
        private val refuels: List<Refuel>, private val services: List<ServiceEntry>, private val expenses: List<Expense>, private val tireSets: List<TireSet>,
    ) {
        private fun money(x: Double) = x.fmt(2) + " " + v.currency
        private fun year(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.YEAR)

        fun vehicle() {
            w.heading(str(R.string.dossier_vehicle))
            w.pairs(
                listOfNotNull(
                    str(R.string.vehicle_type) to lbl(v.vehicleType),
                    str(R.string.drive_type) to lbl(v.driveType),
                    str(R.string.dossier_fuel) to lbl(v.defaultFuelType),
                    if (odometer > 0) str(R.string.dossier_odometer) to odometer.dist(v.distanceUnit) else null,
                    Registration.describe(v)?.let { str(R.string.reg_title) to it },
                ),
            )
        }

        /** Steckbrief: Abschnitte als Unterüberschrift, Linien entfallen im PDF. */
        fun specs() {
            val specs = Specs.of(v)
            if (specs.isEmpty()) return
            w.heading(str(R.string.specs))
            val block = mutableListOf<Pair<String, String>>()
            fun flush() { w.pairs(block); block.clear() }
            for (f in specs) when {
                f.isSection -> { flush(); w.subheading(f.v) }
                f.isSub -> { flush(); w.minorheading(f.v) }
                f.isSeparator -> flush()
                else -> block += Specs.name(f) to f.v
            }
            flush()
        }

        /** Kosten je Jahr und Verbrauch. */
        fun costs() {
            w.heading(str(R.string.dossier_costs))
            val years = (refuels.map { it.timestamp } + services.map { it.timestamp } + expenses.map { it.timestamp }).map(::year).distinct().sortedDescending()
            if (years.isEmpty()) return w.text(str(R.string.dossier_none))
            val widths = listOf(1f, 1.2f, 1.2f, 1.2f, 1.2f)
            fun row(cells: List<String>, header: Boolean = false) = w.row(cells, header, widths, right = setOf(1, 2, 3, 4))
            row(listOf(str(R.string.dossier_year), str(R.string.legend_fuel), str(R.string.tab_service), str(R.string.legend_other), str(R.string.dossier_sum)), header = true)
            for (y in years) {
                val fuel = refuels.filter { year(it.timestamp) == y }.sumOf { it.totalPrice }
                val service = services.filter { year(it.timestamp) == y }.sumOf { it.cost }
                val other = expenses.filter { year(it.timestamp) == y }.sumOf { it.amount }
                row(listOf(y.toString(), money(fuel), money(service), money(other), money(fuel + service + other)))
            }
            row(listOf(str(R.string.dossier_sum), "", "", "", money(refuels.sumOf { it.totalPrice } + services.sumOf { it.cost } + expenses.sumOf { it.amount })), header = true)
            w.gap(4f)
            val average = computeStats(refuels, v.batteryCapacity).avg?.let { "Ø " + Units.consumption(v, v.defaultFuelType, it) }
            w.small(listOfNotNull(plural(R.plurals.pl_refuels, refuels.size), average).joinToString(" · "))
        }

        fun services() {
            w.heading(str(R.string.dossier_services))
            if (services.isEmpty()) return w.text(str(R.string.dossier_none))
            fun row(cells: List<String>, header: Boolean = false) = w.row(cells, header, widths = listOf(1.05f, 1f, 3.4f, 1f), right = setOf(1, 3))
            row(listOf(str(R.string.dossier_date), v.distanceUnit, str(R.string.dossier_work), str(R.string.cost)), header = true)
            for (s in services) row(
                listOf(s.timestamp.date(), if (s.odometer > 0) s.odometer.dist(v.distanceUnit) else "–", work(s), if (s.cost > 0) money(s.cost) else ""),
            )
        }

        /** Titel mit Kategorie, Prüfergebnis und Werkstatt; die Notiz steht darunter. */
        private fun work(s: ServiceEntry) = buildString {
            append(s.title.ifBlank { lbl(s.category) })
            if (s.title.isNotBlank() && !s.title.equals(lbl(s.category), ignoreCase = true)) append(" (").append(lbl(s.category)).append(")")
            if (s.huResult.isNotBlank()) append(" – ").append(lbl(s.huResult))
            if (s.workshop.isNotBlank()) append(" · ").append(s.workshop)
            if (s.note.isNotBlank()) append("\n").append(s.note.trim())
        }

        fun tires() {
            if (tireSets.isEmpty()) return
            val history = services.filter { it.category == "Reifen" }
            val latest = maxOf(odometer, services.maxOfOrNull { it.odometer } ?: 0)
            w.heading(str(R.string.tire_sets))
            for (set in tireSets) {
                val lines = tireLines(set, history, latest)
                w.keep(lines.size * 13f + 34f) // Radsatz nicht über zwei Seiten verteilen
                w.subheading(lbl(set.season).ifBlank { str(R.string.tire_set) })
                lines.forEach { w.small(it) }
                w.gap(4f)
            }
        }

        private fun tireLines(set: TireSet, history: List<ServiceEntry>, odometer: Int): List<String> {
            val mileage = TireMileage.compute(set.id, history, odometer)
            val tread = lastTreadOf(set, history)
            val sum = tireSummary(v, set, tread, mileage)
            // Bei gleichen Achsen nur eine Zeile
            val axles = if (sum.differs) sum.rows.map { r ->
                (r.label + (if (r.sub.isNotBlank()) " (${r.sub})" else "") + ": " + axleLine(r, r.tread?.replace(" · ", " / "))).trimEnd(' ', ':')
            } else listOf(axleLine(sum.rows.first(), tread?.values?.values?.joinToString(" / ") { it.fmt(1) }?.let { "$it mm" })).filter { it.isNotBlank() }
            val dot = listOf(set.dotFront, set.dotRear).filter { it.isNotBlank() }.distinct()
            val limit = TireMileage.limitMm(set.season, v.vehicleType == "Motorrad")
            val remaining = mileage.remainingKm(null, limit)?.let { km ->
                val left = if (km <= 0) str(R.string.tire_limit_reached) else str(R.string.tire_remaining_approx, ((km + 250) / 500 * 500).coerceAtLeast(500).dist(v.distanceUnit))
                str(R.string.tire_remaining, limit.fmt(0) + " mm", left)
            }
            return listOfNotNull(sum.title.takeIf { it.isNotBlank() }, if (dot.isEmpty()) null else "DOT " + dot.joinToString(" / ")) + axles + listOfNotNull(remaining)
        }

        /** Alter, Laufleistung und Profil ([tread]) mit Herkunft. */
        private fun axleLine(r: AxleRow, tread: String?) = listOfNotNull(
            r.age?.let { str(R.string.tire_age_years, it.fmt(1)) },
            r.km,
            tread?.let { str(R.string.col_tread) + " " + it + (r.source?.let { s -> " (" + s.text() + ")" } ?: "") },
        ).joinToString(" · ")
    }
}
